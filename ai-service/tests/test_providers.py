"""Tests for OpenAI-compatible and Anthropic providers (retry, fail-fast, reasoning, SSE)."""

from __future__ import annotations

import json
import logging

import httpx
import pytest
from app.config.models import LlmConfig, ProviderConfig, ProviderProtocol, ReasoningEffort
from app.providers import (
    AnthropicProvider,
    ChatMsg,
    ChatRequest,
    MessageRole,
    OpenAiCompatProvider,
    ProviderConfigError,
    ProviderError,
    ToolCall,
    build_provider,
)


async def test_openai_compat_retries_transient_and_preserves_reasoning() -> None:
    seen_bodies: list[dict[str, object]] = []
    statuses = [429, 503, 200]

    def _handler(request: httpx.Request) -> httpx.Response:
        seen_bodies.append(json.loads(request.content.decode("utf-8")))
        code = statuses.pop(0)
        if code != 200:
            return httpx.Response(code, json={"error": "transient"})
        return httpx.Response(
            200,
            json={
                "model": "deepseek-flash",
                "choices": [
                    {
                        "message": {
                            "role": "assistant",
                            "content": '{"ok": true}',
                            "reasoning_content": "step-by-step",
                        },
                        "finish_reason": "stop",
                    }
                ],
                "usage": {
                    "prompt_tokens": 100,
                    "completion_tokens": 25,
                    "prompt_cache_hit_tokens": 80,
                    "prompt_cache_miss_tokens": 20,
                },
            },
        )

    client = httpx.AsyncClient(transport=httpx.MockTransport(_handler))
    provider = OpenAiCompatProvider(
        base_url="https://api.deepseek.com",
        api_key="sk-test",
        model="deepseek-flash",
        client=client,
        retry_base_delay=0.001,
    )
    req = ChatRequest(
        messages=(
            ChatMsg(role=MessageRole.USER, content="check plan"),
            ChatMsg(
                role=MessageRole.ASSISTANT,
                content="",
                reasoning_content="need plan_query",
                tool_calls=(ToolCall("call_1", "plan_query", '{"range":"THIS_WEEK"}'),),
            ),
            ChatMsg(role=MessageRole.TOOL, content="{}", tool_call_id="call_1"),
        ),
        json_mode=True,
        user_id="raw-user-id-123",
    )
    resp = await provider.generate(req)
    await client.aclose()

    assert len(seen_bodies) == 3
    payload = seen_bodies[0]
    assert payload["response_format"] == {"type": "json_object"}
    assert payload["user"] != "raw-user-id-123"
    msgs = payload["messages"]
    assert isinstance(msgs, list)
    assert msgs[1]["reasoning_content"] == "need plan_query"
    assert resp.reasoning_content == "step-by-step"
    assert resp.usage.cache_hit_tokens == 80
    assert resp.usage.input_tokens == 100


@pytest.mark.parametrize("status_code", [400, 401, 402, 413, 422])
async def test_openai_compat_fail_fast_on_non_retryable(status_code: int) -> None:
    attempts = 0

    def _handler(_req: httpx.Request) -> httpx.Response:
        nonlocal attempts
        attempts += 1
        return httpx.Response(status_code, json={"error": "bad"})

    client = httpx.AsyncClient(transport=httpx.MockTransport(_handler))
    provider = OpenAiCompatProvider(
        base_url="https://api.deepseek.com",
        api_key="sk-test",
        model="deepseek-flash",
        client=client,
        retry_base_delay=0.001,
    )
    with pytest.raises(ProviderError) as info:
        await provider.generate(
            ChatRequest(messages=(ChatMsg(role=MessageRole.USER, content="hi"),))
        )
    await client.aclose()
    assert attempts == 1
    assert info.value.retryable is False


async def test_openai_compat_stream_skips_keepalive_and_parses_usage() -> None:
    usage_line = (
        'data: {"choices":[],"usage":{"prompt_tokens":50,'
        '"completion_tokens":10,"prompt_cache_hit_tokens":40}}\n\n'
    )
    sse_body = (
        ": keep-alive\n\n"
        'data: {"choices":[{"delta":{"content":"Hel"}}]}\n\n'
        ": keep-alive\n"
        'data: {"choices":[{"delta":{"content":"lo"},"finish_reason":"stop"}]}\n\n'
        f"{usage_line}"
        "data: [DONE]\n\n"
    )

    def _handler(_req: httpx.Request) -> httpx.Response:
        return httpx.Response(200, content=sse_body.encode("utf-8"))

    client = httpx.AsyncClient(transport=httpx.MockTransport(_handler))
    provider = OpenAiCompatProvider(
        base_url="https://api.deepseek.com",
        api_key="sk-test",
        model="deepseek-flash",
        client=client,
    )
    chunks = [
        c
        async for c in provider.stream(
            ChatRequest(messages=(ChatMsg(role=MessageRole.USER, content="hi"),))
        )
    ]
    await client.aclose()
    assert "".join(c.delta for c in chunks) == "Hello"
    usages = [c.usage for c in chunks if c.usage is not None]
    assert usages and usages[-1].cache_hit_tokens == 40


async def test_anthropic_stream_and_factory_tiers() -> None:
    start_line = (
        'data: {"type":"message_start","message":'
        '{"usage":{"input_tokens":30,"cache_read_input_tokens":20}}}\n\n'
    )
    delta_line = (
        'data: {"type":"message_delta","delta":'
        '{"stop_reason":"end_turn"},"usage":{"output_tokens":5}}\n\n'
    )
    sse_body = (
        ": keep-alive\n\n"
        f"{start_line}"
        'data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Hi"}}\n\n'
        f"{delta_line}"
    )
    client = httpx.AsyncClient(
        transport=httpx.MockTransport(lambda _r: httpx.Response(200, content=sse_body.encode()))
    )
    provider = AnthropicProvider(
        base_url="https://api.anthropic.com",
        api_key="ant-key",
        model="claude-sonnet-4-5",
        client=client,
    )
    chunks = [
        c
        async for c in provider.stream(
            ChatRequest(messages=(ChatMsg(role=MessageRole.USER, content="hi"),))
        )
    ]
    await client.aclose()
    assert "".join(c.delta for c in chunks) == "Hi"
    assert chunks[-1].usage is not None and chunks[-1].usage.cache_hit_tokens == 20

    cfg = LlmConfig(
        active_provider="deepseek",
        providers={
            "deepseek": ProviderConfig(
                protocol=ProviderProtocol.OPENAI_COMPATIBLE,
                base_url="https://api.deepseek.com",
                api_key="sk-key",
                model="deepseek-flash",
                pro_model="deepseek-flash",
                reasoning_effort=ReasoningEffort.MEDIUM,
            ),
            "empty": ProviderConfig(
                protocol=ProviderProtocol.OPENAI_COMPATIBLE,
                base_url="https://api.deepseek.com",
                api_key="",
                model="deepseek-flash",
            ),
        },
    )
    std = build_provider(cfg)
    pro = build_provider(cfg, use_pro=True)
    assert std.model_name == "deepseek-flash"
    assert pro.model_name == "deepseek-flash"
    await std.close()
    await pro.close()
    with pytest.raises(ProviderConfigError):
        build_provider(cfg, provider_name="empty")


async def test_openai_compat_thinking_mode_and_reasoning_effort() -> None:
    seen_bodies: list[dict[str, object]] = []

    def _handler(request: httpx.Request) -> httpx.Response:
        seen_bodies.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "model": "deepseek-flash",
                "choices": [{"message": {"role": "assistant", "content": "ok"}}],
            },
        )

    client = httpx.AsyncClient(transport=httpx.MockTransport(_handler))
    provider = OpenAiCompatProvider(
        base_url="https://api.deepseek.com",
        api_key="sk-test",
        model="deepseek-flash",
        reasoning_effort="medium",
        client=client,
    )
    msg = (ChatMsg(role=MessageRole.USER, content="solve"),)
    await provider.generate(ChatRequest(messages=msg, thinking=False, temperature=0.3))
    await provider.generate(ChatRequest(messages=msg, thinking=True, max_tokens=8192))
    await provider.generate(
        ChatRequest(messages=msg, thinking=True, reasoning_effort="high", max_tokens=8192)
    )
    await provider.generate(ChatRequest(messages=msg, temperature=0.4))
    await client.aclose()

    # 1. Fast / structured mode: thinking disabled + temperature present
    assert seen_bodies[0]["thinking"] == {"type": "disabled"}
    assert seen_bodies[0]["temperature"] == 0.3
    assert "reasoning_effort" not in seen_bodies[0]

    # 2. Heavy thinking mode: thinking enabled + provider default reasoning_effort + NO temperature
    assert seen_bodies[1]["thinking"] == {"type": "enabled"}
    assert seen_bodies[1]["reasoning_effort"] == "medium"
    assert seen_bodies[1]["max_tokens"] == 8192
    assert "temperature" not in seen_bodies[1]

    # 3. Per-request reasoning_effort override
    assert seen_bodies[2]["thinking"] == {"type": "enabled"}
    assert seen_bodies[2]["reasoning_effort"] == "high"
    assert "temperature" not in seen_bodies[2]

    # 4. Unspecified thinking preserves default behavior with temperature
    assert "thinking" not in seen_bodies[3]
    assert seen_bodies[3]["temperature"] == 0.4


@pytest.mark.parametrize("status_code", [400, 422])
async def test_openai_compat_logs_sanitized_truncated_error_snippet(
    status_code: int,
    caplog: pytest.LogCaptureFixture,
) -> None:
    secret_msg = (
        "Invalid field\nBearer secret.token.123 sk-live-secret9999 " + ("x" * 500) + " tail-marker"
    )

    def _handler(_req: httpx.Request) -> httpx.Response:
        return httpx.Response(status_code, json={"error": {"message": secret_msg}})

    client = httpx.AsyncClient(transport=httpx.MockTransport(_handler))
    provider = OpenAiCompatProvider(
        base_url="https://api.deepseek.com",
        api_key="sk-test",
        model="deepseek-flash",
        client=client,
        retry_base_delay=0.001,
    )
    req = ChatRequest(messages=(ChatMsg(role=MessageRole.USER, content="hi"),))
    with caplog.at_level(logging.WARNING, logger="app.providers.openai_compat"):
        with pytest.raises(ProviderError) as gen_err:
            await provider.generate(req)
        with pytest.raises(ProviderError) as stream_err:
            _ = [c async for c in provider.stream(req)]
    await client.aclose()

    # Raised exceptions must NEVER leak upstream body text to callers/gRPC clients.
    assert "Invalid field" not in str(gen_err.value)
    assert "Invalid field" not in str(stream_err.value)
    assert "secret" not in str(gen_err.value)
    assert "secret" not in str(stream_err.value)

    # Both generate() and stream() logged a sanitized, <= 300 char error_snippet.
    warn_recs = [r for r in caplog.records if getattr(r, "error_snippet", None)]
    assert len(warn_recs) == 2
    for rec in warn_recs:
        snippet = str(getattr(rec, "error_snippet", ""))
        assert len(snippet) <= 300
        assert "\n" not in snippet
        assert "Bearer secret.token.123" not in snippet
        assert "sk-live-secret9999" not in snippet
        assert "[REDACTED]" in snippet
        assert "Invalid field" in snippet
        assert "tail-marker" not in snippet
