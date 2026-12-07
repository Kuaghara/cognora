"""Anthropic Messages API adapter with graded retry and SSE streaming."""

from __future__ import annotations

import asyncio
import json
import logging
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
_ANTHROPIC_VERSION = "2023-06-01"


class AnthropicProvider:
    """Async Anthropic Messages API adapter."""

    def __init__(
        self,
        *,
        base_url: str,
        api_key: str,
        model: str,
        timeout_seconds: float = 60.0,
        client: httpx.AsyncClient | None = None,
        retry_base_delay: float = 0.5,
    ) -> None:
        if not api_key.strip():
            raise ProviderConfigError("anthropic api_key is not configured")
        self._base_url = base_url.rstrip("/")
        self._model = model
        self._retry_base = retry_base_delay
        self._owns_client = client is None
        self._client = client or httpx.AsyncClient(
            timeout=httpx.Timeout(timeout_seconds, connect=10.0),
            headers={
                "x-api-key": api_key,
                "anthropic-version": _ANTHROPIC_VERSION,
                "Content-Type": "application/json",
            },
        )

    @property
    def model_name(self) -> str:
        """Return configured default Claude model."""
        return self._model

    async def close(self) -> None:
        """Close owned AsyncClient."""
        if self._owns_client:
            await self._client.aclose()

    def _endpoint(self) -> str:
        if self._base_url.endswith("/v1"):
            return f"{self._base_url}/messages"
        return f"{self._base_url}/v1/messages"

    def _build_body(self, req: ChatRequest, *, stream: bool) -> dict[str, Any]:
        sys_parts: list[str] = []
        msgs: list[dict[str, Any]] = []
        for msg in req.messages:
            if msg.role is MessageRole.SYSTEM:
                sys_parts.append(msg.content)
            else:
                msgs.append(_to_anthropic_msg(msg))
        body: dict[str, Any] = {
            "model": req.model or self._model,
            "max_tokens": req.max_tokens,
            "temperature": req.temperature,
            "messages": msgs,
            "stream": stream,
        }
        if sys_parts:
            body["system"] = "\n\n".join(sys_parts)
        if req.user_id:
            body["metadata"] = {"user_id": hash_user_id(req.user_id)}
        if req.tools:
            body["tools"] = [
                {"name": t.name, "description": t.description, "input_schema": t.parameters}
                for t in req.tools
            ]
        return body

    async def generate(self, req: ChatRequest) -> ChatResponse:
        """Execute a non-streaming Anthropic Messages call with graded retries."""
        body = self._build_body(req, stream=False)
        for attempt in range(MAX_RETRIES + 1):
            try:
                resp = await self._client.post(self._endpoint(), json=body)
            except (httpx.TimeoutException, httpx.NetworkError) as exc:
                err = _net_err(exc)
                if attempt < MAX_RETRIES:
                    _LOG.warning("anthropic retry", exc_info=True, extra={"attempt": attempt + 1})
                    await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                    continue
                raise err from exc
            if resp.status_code >= 400:
                err = classify_http_error(resp.status_code)
                if err.retryable and attempt < MAX_RETRIES:
                    _LOG.warning("anthropic http retry", extra={"status": resp.status_code})
                    await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                    continue
                raise err
            return _parse_anthropic(resp.json(), req.model or self._model)
        raise ProviderUpstreamError("exhausted anthropic retries")

    async def stream(self, req: ChatRequest) -> AsyncIterator[ChatChunk]:
        """Stream Anthropic SSE events with keep-alive skipping and pre-chunk retry."""
        body = self._build_body(req, stream=True)
        for attempt in range(MAX_RETRIES + 1):
            emitted = False
            try:
                async with self._client.stream("POST", self._endpoint(), json=body) as resp:
                    if resp.status_code >= 400:
                        err = classify_http_error(resp.status_code)
                        if err.retryable and attempt < MAX_RETRIES:
                            _LOG.warning(
                                "anthropic stream retry", extra={"status": resp.status_code}
                            )
                            await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                            continue
                        raise err
                    async for chunk in _consume_anthropic(resp.aiter_lines()):
                        emitted = True
                        yield chunk
                    return
            except (httpx.TimeoutException, httpx.NetworkError) as exc:
                err = _net_err(exc)
                if not emitted and attempt < MAX_RETRIES:
                    _LOG.warning("anthropic stream retry", exc_info=True)
                    await asyncio.sleep(backoff_delay(attempt, self._retry_base))
                    continue
                raise err from exc


def _net_err(exc: httpx.HTTPError) -> ProviderError:
    is_timeout = isinstance(exc, httpx.TimeoutException)
    return ProviderUpstreamError(
        "anthropic request timed out" if is_timeout else "anthropic network error",
        code="5021" if is_timeout else "5023",
        retryable=True,
    )


def _to_anthropic_msg(msg: ChatMsg) -> dict[str, Any]:
    if msg.role is MessageRole.TOOL:
        return {
            "role": "user",
            "content": [
                {
                    "type": "tool_result",
                    "tool_use_id": msg.tool_call_id or "",
                    "content": msg.content,
                }
            ],
        }
    if msg.role is MessageRole.ASSISTANT and msg.tool_calls:
        blocks: list[dict[str, Any]] = []
        if msg.content:
            blocks.append({"type": "text", "text": msg.content})
        for tc in msg.tool_calls:
            try:
                parsed = json.loads(tc.arguments_json or "{}")
            except json.JSONDecodeError:
                parsed = {}
            blocks.append({"type": "tool_use", "id": tc.call_id, "name": tc.name, "input": parsed})
        return {"role": "assistant", "content": blocks}
    return {"role": msg.role.value, "content": msg.content}


def _anthropic_usage(raw: Any) -> TokenUsage:
    if not isinstance(raw, dict):
        return TokenUsage()
    in_tok = int(raw.get("input_tokens") or 0)
    out_tok = int(raw.get("output_tokens") or 0)
    hit = int(raw.get("cache_read_input_tokens") or 0)
    return TokenUsage(
        input_tokens=in_tok,
        output_tokens=out_tok,
        cache_hit_tokens=hit,
        cache_miss_tokens=max(in_tok - hit, 0),
    )


def _parse_anthropic(data: dict[str, Any], default_model: str) -> ChatResponse:
    texts: list[str] = []
    calls: list[ToolCall] = []
    for block in data.get("content") or []:
        if not isinstance(block, dict):
            continue
        if block.get("type") == "text":
            texts.append(str(block.get("text") or ""))
        elif block.get("type") == "tool_use":
            calls.append(
                ToolCall(
                    call_id=str(block.get("id") or ""),
                    name=str(block.get("name") or ""),
                    arguments_json=json.dumps(block.get("input") or {}, ensure_ascii=False),
                )
            )
    return ChatResponse(
        content="".join(texts),
        model=str(data.get("model") or default_model),
        tool_calls=tuple(calls),
        usage=_anthropic_usage(data.get("usage")),
        finish_reason=str(data.get("stop_reason") or "end_turn"),
    )


async def _consume_anthropic(lines: AsyncIterator[str]) -> AsyncIterator[ChatChunk]:
    usage = TokenUsage()
    pending_tool: list[str] | None = None
    async for payload in iter_sse_data(lines):
        try:
            evt = json.loads(payload)
        except json.JSONDecodeError:
            _LOG.warning("skipping malformed anthropic sse chunk", exc_info=True)
            continue
        kind = evt.get("type")
        if kind == "message_start":
            usage = _anthropic_usage((evt.get("message") or {}).get("usage"))
        elif kind == "content_block_start":
            blk = evt.get("content_block") or {}
            if blk.get("type") == "tool_use":
                pending_tool = [str(blk.get("id") or ""), str(blk.get("name") or ""), ""]
        elif kind == "content_block_delta":
            delta = evt.get("delta") or {}
            if delta.get("type") == "text_delta":
                yield ChatChunk(delta=str(delta.get("text") or ""))
            elif delta.get("type") == "input_json_delta" and pending_tool is not None:
                pending_tool[2] += str(delta.get("partial_json") or "")
        elif kind == "content_block_stop" and pending_tool is not None:
            tc = ToolCall(pending_tool[0], pending_tool[1], pending_tool[2] or "{}")
            pending_tool = None
            yield ChatChunk(tool_calls=(tc,))
        elif kind == "message_delta":
            out_tok = int((evt.get("usage") or {}).get("output_tokens") or 0)
            usage = TokenUsage(
                input_tokens=usage.input_tokens,
                output_tokens=out_tok or usage.output_tokens,
                cache_hit_tokens=usage.cache_hit_tokens,
                cache_miss_tokens=usage.cache_miss_tokens,
            )
            reason = str((evt.get("delta") or {}).get("stop_reason") or "stop")
            yield ChatChunk(usage=usage, finish_reason=reason)
