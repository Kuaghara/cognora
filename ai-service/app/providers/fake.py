"""Deterministic fake ChatProvider for tests and explicit fake mode only."""

from __future__ import annotations

from collections.abc import AsyncIterator, Callable

from app.providers.types import ChatChunk, ChatRequest, ChatResponse, TokenUsage


class FakeChatProvider:
    """Scripted ChatProvider implementation for unit tests and local fake mode."""

    def __init__(
        self,
        *,
        responses: list[ChatResponse | Exception] | None = None,
        stream_scripts: list[list[ChatChunk]] | None = None,
        handler: Callable[[ChatRequest], ChatResponse] | None = None,
        model: str = "fake-deepseek-flash",
    ) -> None:
        self._responses = list(responses or [])
        self._streams = list(stream_scripts or [])
        self._handler = handler
        self._model = model
        self.requests: list[ChatRequest] = []
        self.closed = False

    @property
    def model_name(self) -> str:
        """Return fake model identifier."""
        return self._model

    async def generate(self, req: ChatRequest) -> ChatResponse:
        """Return the next scripted ChatResponse or raise scripted exception."""
        self.requests.append(req)
        if self._handler is not None:
            return self._handler(req)
        if self._responses:
            nxt = self._responses.pop(0)
            if isinstance(nxt, Exception):
                raise nxt
            return nxt
        return ChatResponse(
            content='{"ok": true}',
            model=req.model or self._model,
            usage=TokenUsage(input_tokens=16, output_tokens=8, cache_hit_tokens=8),
        )

    async def stream(self, req: ChatRequest) -> AsyncIterator[ChatChunk]:
        """Yield scripted ChatChunks or synthesize chunks from generate()."""
        if self._streams:
            self.requests.append(req)
            for chunk in self._streams.pop(0):
                yield chunk
            return
        resp = await self.generate(req)
        if resp.reasoning_content:
            yield ChatChunk(reasoning_delta=resp.reasoning_content)
        if resp.content:
            yield ChatChunk(delta=resp.content)
        yield ChatChunk(
            tool_calls=resp.tool_calls,
            usage=resp.usage,
            finish_reason=resp.finish_reason,
        )

    async def close(self) -> None:
        """Mark provider as closed."""
        self.closed = True
