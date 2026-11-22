"""Deterministic chat-model doubles used by Harness tests and local wiring."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator, Sequence
from dataclasses import dataclass, field
from typing import Any


class FakeModelError(RuntimeError):
    """A deliberate model failure used to exercise error paths."""


@dataclass(frozen=True, slots=True)
class FakeChatChunk:
    content: str


@dataclass(slots=True)
class FakeChatModel:
    chunks: Sequence[str]
    delay_seconds: float = 0
    fail_after_chunks: int | None = None
    seen_messages: list[Sequence[Any]] = field(default_factory=list)

    async def astream(self, messages: Sequence[Any], **_: Any) -> AsyncIterator[FakeChatChunk]:
        self.seen_messages.append(messages)
        for index, content in enumerate(self.chunks):
            if self.delay_seconds > 0:
                await asyncio.sleep(self.delay_seconds)
            if self.fail_after_chunks is not None and index >= self.fail_after_chunks:
                raise FakeModelError("fake model stream failed")
            yield FakeChatChunk(content=content)

    async def ainvoke(self, messages: Sequence[Any], **kwargs: Any) -> FakeChatChunk:
        return FakeChatChunk(
            content="".join([chunk.content async for chunk in self.astream(messages, **kwargs)])
        )


@dataclass(frozen=True, slots=True)
class FakeChatModelProvider:
    model: FakeChatModel

    def create(self, provider_name: str | None = None) -> FakeChatModel:
        return self.model
