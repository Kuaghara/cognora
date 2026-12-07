"""Bounded async EventBus with backpressure and safe cancellation teardown."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from contextlib import suppress
from dataclasses import dataclass, replace
from enum import StrEnum

DEFAULT_BUS_SIZE = 256


class EventKind(StrEnum):
    """Standard Cognora HarnessEvent names."""

    START = "start"
    STAGE = "stage"
    TOOL_CALL = "tool_call"
    TOOL_RESULT = "tool_result"
    DELTA = "delta"
    INPUT_REQUIRED = "input_required"
    FINAL = "final"
    DONE = "done"
    ERROR = "error"
    CANCELLED = "cancelled"


@dataclass(frozen=True, slots=True)
class HarnessEvent:
    """Strongly typed internal event mirroring cognora.v1.HarnessEvent."""

    event: EventKind
    request_id: str = ""
    run_id: str = ""
    stage: str = ""
    field: str = ""
    delta: str = ""
    seq: int = 0
    error_code: str = ""
    error_message: str = ""
    result_json: str = ""
    resource_id: str = ""
    state_version: int = 0
    input_tokens: int = 0
    output_tokens: int = 0
    cache_hit_tokens: int = 0


class EventBus:
    """Bounded asyncio.Queue event stream with producer-first close semantics."""

    def __init__(self, maxsize: int = DEFAULT_BUS_SIZE) -> None:
        if maxsize <= 0:
            raise ValueError("EventBus maxsize must be positive")
        self._queue: asyncio.Queue[HarnessEvent | None] = asyncio.Queue(maxsize=maxsize)
        self._closed = False
        self._seq = 0

    @property
    def maxsize(self) -> int:
        """Return configured bounded queue capacity."""
        return self._queue.maxsize

    @property
    def closed(self) -> bool:
        """Return True after close/finish/abort has completed."""
        return self._closed

    async def emit(self, event: HarnessEvent) -> None:
        """Await backpressure and enqueue one sequenced event."""
        if self._closed:
            return
        self._seq += 1
        stamped = replace(event, seq=self._seq) if event.seq == 0 else event
        await self._queue.put(stamped)

    async def finish(self) -> None:
        """Signal normal stream completion after all emitted events are drained."""
        if self._closed:
            return
        self._closed = True
        await self._queue.put(None)

    async def close(self, producer: asyncio.Task[object] | None = None) -> None:
        """Mark closed, cancel producer, drain queue, and emit end sentinel."""
        self._closed = True
        try:
            if producer is not None and not producer.done():
                cur = asyncio.current_task()
                cancels = cur.cancelling() if cur is not None else 0
                producer.cancel()
                self._drain_queue()
                try:
                    await producer
                except asyncio.CancelledError:
                    if (cur is not None and cur.cancelling() > cancels) or not producer.done():
                        raise
        finally:
            self._drain_queue()
            with suppress(asyncio.QueueFull):
                self._queue.put_nowait(None)

    def _drain_queue(self) -> None:
        while not self._queue.empty():
            with suppress(asyncio.QueueEmpty):
                self._queue.get_nowait()

    async def __aiter__(self) -> AsyncIterator[HarnessEvent]:
        """Yield queued events until closing sentinel arrives."""
        while True:
            item = await self._queue.get()
            if item is None:
                break
            yield item
