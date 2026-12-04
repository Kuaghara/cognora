"""OpenAI-compatible LLM adapter supporting DeepSeek V4 and OpenAI APIs."""

from __future__ import annotations

import asyncio
import json
import logging
import re
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.providers.errors import ProviderConfigError, ProviderError, ProviderUpstreamError
from app.providers.retry import MAX_RETRIES, backoff_delay, classify_http_error, iter_sse_data
from app.providers.types import (
    ChatChunk,
    ChatMsg,
    ChatRequest,
    ChatResponse,
    MessageRole,
    TokenUsage,
    ToolCall,
)
from app.util.ids import hash_user_id

_LOG = logging.getLogger(__name__)
_MAX_ERR_BODY = 4096
_MAX_ERR_SNIPPET = 300
_WS_RE = re.compile(r"\s+")
_SECRET_RE = re.compile(
    r"(?i)(?:bearer\s+[a-z0-9._-]+|sk-[a-z0-9_-]{6,}|eyJ[a-z0-9_-]+\.[a-z0-9_-]+\.[a-z0-9_-]+)"
)


class OpenAiCompatProvider:
    """Async OpenAI-compatible adapter with DeepSeek V4 cache and reasoning support."""

    def __init__(
        self,
        *,
        base_url: str,
        api_key: str,
        model: str,
        timeout_seconds: float = 60.0,
        client: httpx.AsyncClient | None = None,
        retry_base_delay: float = 0.5,
        reasoning_effort: str | None = None,
    ) -> None:
        if not api_key.strip():
            raise ProviderConfigError("provider api_key is not configured")
        self._base_url = base_url.rstrip("/")
        self._model = model
        self._reasoning_effort = reasoning_effort
        self._retry_base = retry_base_delay
        self._owns_client = client is None
        self._client = client or httpx.AsyncClient(
            timeout=httpx.Timeout(timeout_seconds, connect=10.0),
            headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
        )

    @property
    def model_name(self) -> str:
        """Return the configured default model name."""
        return self._model

    async def close(self) -> None:
        """Close the owned AsyncClient."""
        if self._owns_client:
            await self._client.aclose()

    def _endpoint(self) -> str:
        if self._base_url.endswith("/v1"):
            return f"{self._base_url}/chat/completions"
        return f"{self._base_url}/v1/chat/completions"

    def _build_body(self, req: ChatRequest, *, stream: bool) -> dict[str, Any]:
        body: dict[str, Any] = {
            "model": req.model or self._model,
            "messages": [_serialize_msg(m) for m in req.messages],
            "max_tokens": req.max_tokens,
            "stream": stream,
        }
        if req.thinking is True:
            body["thinking"] = {"type": "enabled"}
            body["reasoning_effort"] = req.reasoning_effort or self._reasoning_effort or "medium"
        elif req.thinking is False:
            body["thinking"] = {"type": "disabled"}
            body["temperature"] = req.temperature
        else:
            body["temperature"] = req.temperature
        if stream:
            body["stream_options"] = {"include_usage": True}
        if req.json_mode:
            body["response_format"] = {"type": "json_object"}
        if req.user_id:
            body["user"] = hash_user_id(req.user_id)
        if req.tools:
            body["tools"] = [
                {
                    "type": "function",
                    "function": {
                        "name": t.name,
                        "description": t.description,
                        "parameters": t.parameters,
                    },
                }
                for t in req.tools
            ]
        return body

    async def generate(self, req: ChatRequest) -> ChatResponse:
        """Send a non-streaming chat completion with graded status retries."""
        body = self._build_body(req, stream=False)
        for attempt in range(MAX_RETRIES + 1):
            try:
                resp = await self._client.post(self._endpoint(), json=body)
            except (httpx.TimeoutException, httpx.NetworkError) as exc:
                err = _network_err(exc)
                if attempt < MAX_RETRIES:
                    _LOG.warning("llm request retry", exc_info=True, extra={"attempt": attempt + 1})
                    await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                    continue
                raise err from exc
            if resp.status_code >= 400:
                snippet = _extract_error_snippet(resp.content)
                err = classify_http_error(resp.status_code)
                if err.retryable and attempt < MAX_RETRIES:
                    _LOG.warning(
                        "llm http retry",
                        extra={
                            "status": resp.status_code,
                            "attempt": attempt + 1,
                            "error_snippet": snippet,
                        },
                    )
                    await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                    continue
                _LOG.warning(
                    "llm http error",
                    extra={"status": resp.status_code, "error_snippet": snippet},
                )
                raise err
            return _parse_response(resp.json(), req.model or self._model)
        raise ProviderUpstreamError("exhausted llm retry attempts")

    async def stream(self, req: ChatRequest) -> AsyncIterator[ChatChunk]:
        """Stream SSE completion chunks with keep-alive skipping and pre-chunk retry."""
        body = self._build_body(req, stream=True)
        for attempt in range(MAX_RETRIES + 1):
            emitted = False
            try:
                async with self._client.stream("POST", self._endpoint(), json=body) as resp:
                    if resp.status_code >= 400:
                        snippet = await _read_stream_err(resp)
                        err = classify_http_error(resp.status_code)
                        if err.retryable and attempt < MAX_RETRIES:
                            _LOG.warning(
                                "llm stream http retry",
                                extra={
                                    "status": resp.status_code,
                                    "attempt": attempt + 1,
                                    "error_snippet": snippet,
                                },
                            )
                            await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                            continue
                        _LOG.warning(
                            "llm stream http error",
                            extra={"status": resp.status_code, "error_snippet": snippet},
                        )
                        raise err
                    async for chunk in _consume_stream(resp.aiter_lines()):
                        emitted = True
                        yield chunk
                    return
            except (httpx.TimeoutException, httpx.NetworkError) as exc:
                err = _network_err(exc)
                if not emitted and attempt < MAX_RETRIES:
                    _LOG.warning("llm stream retry", exc_info=True, extra={"attempt": attempt + 1})
                    await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                    continue
                raise err from exc


def _network_err(exc: httpx.HTTPError) -> ProviderError:
    is_timeout = isinstance(exc, httpx.TimeoutException)
    return ProviderUpstreamError(
        "upstream llm request timed out" if is_timeout else "upstream llm network error",
        code="5021" if is_timeout else "5023",
        retryable=True,
    )


async def _read_stream_err(resp: httpx.Response) -> str:
    try:
        raw = await resp.aread()
    except httpx.HTTPError:
        return ""
    return _extract_error_snippet(raw)


def _extract_error_snippet(raw: bytes) -> str:
    if not raw:
        return ""
    text = raw[:_MAX_ERR_BODY].decode("utf-8", errors="replace").strip()
    if not text:
        return ""
    candidate = text
    try:
        parsed = json.loads(text)
    except json.JSONDecodeError:
        parsed = None
    if isinstance(parsed, dict):
        err_obj = parsed.get("error")
        if isinstance(err_obj, dict) and err_obj.get("message"):
            candidate = str(err_obj["message"])
        elif isinstance(err_obj, str) and err_obj.strip():
            candidate = err_obj
        elif parsed.get("message"):
            candidate = str(parsed["message"])
    cleaned = _SECRET_RE.sub("[REDACTED]", _WS_RE.sub(" ", candidate)).strip()
    return cleaned[:_MAX_ERR_SNIPPET]


def _serialize_msg(msg: ChatMsg) -> dict[str, Any]:
    out: dict[str, Any] = {"role": msg.role.value, "content": msg.content}
    if msg.role is MessageRole.ASSISTANT and msg.reasoning_content is not None:
        out["reasoning_content"] = msg.reasoning_content
    if msg.role is MessageRole.ASSISTANT and msg.tool_calls:
        out["tool_calls"] = [
            {
                "id": tc.call_id,
                "type": "function",
                "function": {"name": tc.name, "arguments": tc.arguments_json},
            }
            for tc in msg.tool_calls
        ]
    if msg.role is MessageRole.TOOL and msg.tool_call_id:
        out["tool_call_id"] = msg.tool_call_id
    return out


def _extract_usage(data: Any) -> TokenUsage:
    if not isinstance(data, dict):
        return TokenUsage()
    prompt_tokens = int(data.get("prompt_tokens") or 0)
    output_tokens = int(data.get("completion_tokens") or 0)
    details = data.get("prompt_tokens_details")
    cached = details.get("cached_tokens", 0) if isinstance(details, dict) else 0
    hit = int(data.get("prompt_cache_hit_tokens") or cached or 0)
    miss = int(data.get("prompt_cache_miss_tokens") or max(prompt_tokens - hit, 0))
    usage = TokenUsage(
        input_tokens=prompt_tokens,
        output_tokens=output_tokens,
        cache_hit_tokens=hit,
        cache_miss_tokens=miss,
    )
    if prompt_tokens or output_tokens:
        _LOG.info(
            "llm usage recorded",
            extra={
                "input_tokens": usage.input_tokens,
                "output_tokens": usage.output_tokens,
                "prompt_cache_hit_tokens": usage.cache_hit_tokens,
                "prompt_cache_miss_tokens": usage.cache_miss_tokens,
            },
        )
    return usage


def _parse_response(data: dict[str, Any], default_model: str) -> ChatResponse:
    choices = data.get("choices") or []
    first = choices[0] if choices else {}
    msg = first.get("message") if isinstance(first, dict) else {}
    msg = msg if isinstance(msg, dict) else {}
    raw_calls = msg.get("tool_calls") or []
    calls = tuple(
        ToolCall(
            call_id=str(item.get("id", "")),
            name=str((item.get("function") or {}).get("name", "")),
            arguments_json=str((item.get("function") or {}).get("arguments", "{}")),
        )
        for item in raw_calls
        if isinstance(item, dict)
    )
    return ChatResponse(
        content=str(msg.get("content") or ""),
        model=str(data.get("model") or default_model),
        tool_calls=calls,
        reasoning_content=msg.get("reasoning_content"),
        usage=_extract_usage(data.get("usage")),
        finish_reason=str(first.get("finish_reason") or "stop"),
    )


async def _consume_stream(lines: AsyncIterator[str]) -> AsyncIterator[ChatChunk]:
    pending: dict[int, list[str]] = {}
    async for payload in iter_sse_data(lines):
        if payload == "[DONE]":
            break
        try:
            event = json.loads(payload)
        except json.JSONDecodeError:
            _LOG.warning("skipping malformed sse json chunk", exc_info=True)
            continue
        usage = _extract_usage(event.get("usage")) if event.get("usage") else None
        choices = event.get("choices") or []
        first = choices[0] if choices else {}
        delta = first.get("delta") if isinstance(first, dict) else {}
        delta = delta if isinstance(delta, dict) else {}
        _accumulate_tool_deltas(delta.get("tool_calls"), pending)
        finish = first.get("finish_reason") if isinstance(first, dict) else None
        ready_calls = _flush_tools(pending) if finish == "tool_calls" else ()
        text = str(delta.get("content") or "")
        reason = str(delta.get("reasoning_content") or "")
        if text or reason or ready_calls or usage or finish:
            yield ChatChunk(
                delta=text,
                reasoning_delta=reason,
                tool_calls=ready_calls,
                usage=usage,
                finish_reason=str(finish) if finish else None,
            )
    if pending:
        yield ChatChunk(tool_calls=_flush_tools(pending), finish_reason="tool_calls")


def _accumulate_tool_deltas(raw_calls: Any, pending: dict[int, list[str]]) -> None:
    if not isinstance(raw_calls, list):
        return
    for item in raw_calls:
        if not isinstance(item, dict):
            continue
        idx = int(item.get("index") or 0)
        slot = pending.setdefault(idx, ["", "", ""])
        if item.get("id"):
            slot[0] = str(item["id"])
        fn = item.get("function")
        if isinstance(fn, dict):
            if fn.get("name"):
                slot[1] += str(fn["name"])
            if fn.get("arguments"):
                slot[2] += str(fn["arguments"])


def _flush_tools(pending: dict[int, list[str]]) -> tuple[ToolCall, ...]:
    calls = tuple(
        ToolCall(call_id=slot[0], name=slot[1], arguments_json=slot[2] or "{}")
        for _, slot in sorted(pending.items())
        if slot[1]
    )
    pending.clear()
    return calls
