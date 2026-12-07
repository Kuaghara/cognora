"""Ordered Harness events with a hard single-terminal invariant."""

from __future__ import annotations

import asyncio
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

HarnessEventType = Literal[
    "start",
    "stage",
    "tool_call",
    "tool_result",
    "delta",
    "final",
    "done",
    "input_required",
    "error",
    "cancelled",
]
TERMINAL_EVENTS = frozenset({"done", "input_required", "error", "cancelled"})
EVENT_STREAM_CLOSED = object()


class DuplicateTerminalEventError(RuntimeError):
    """A producer attempted to emit after a terminal event or emit a second terminal."""


class HarnessEvent(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    event: HarnessEventType
    request_id: str
    run_id: str
    seq: int = Field(ge=1)
    stage: str = ""
    field: str = ""
    delta: str = ""
    error_code: str = ""
    error_message: str = ""
    result_json: str = ""
    resource_id: str = ""
    state_version: int = Field(default=1, ge=1)


class EventBus:
    """Queue events for streaming while enforcing exactly one terminal event."""

    def __init__(self, *, request_id: str, run_id: str, state_version: int = 1) -> None:
        self._request_id = request_id
        self._run_id = run_id
        self._state_version = state_version
        self._seq = 0
        self._terminal: HarnessEventType | None = None
        self._closed = False
        self._queue: asyncio.Queue[HarnessEvent | object] = asyncio.Queue()

    @property
    def queue(self) -> asyncio.Queue[HarnessEvent | object]:
        return self._queue

    @property
    def terminal_event(self) -> HarnessEventType | None:
        return self._terminal

    @property
    def terminal_emitted(self) -> bool:
        return self._terminal is not None

    def emit(
        self,
        event: HarnessEventType,
        *,
        stage: str = "",
        field: str = "",
        delta: str = "",
        error_code: str = "",
        error_message: str = "",
        result_json: str = "",
        resource_id: str = "",
    ) -> HarnessEvent:
        if self._closed:
            raise DuplicateTerminalEventError("event stream is already closed")
        if self._terminal is not None:
            raise DuplicateTerminalEventError("event emitted after a terminal event")
        self._seq += 1
        item = HarnessEvent(
            event=event,
            request_id=self._request_id,
            run_id=self._run_id,
            seq=self._seq,
            stage=stage,
            field=field,
            delta=delta,
            error_code=error_code,
            error_message=error_message,
            result_json=result_json,
            resource_id=resource_id,
            state_version=self._state_version,
        )
        if event in TERMINAL_EVENTS:
            self._terminal = event
        self._queue.put_nowait(item)
        return item

    def set_state_version(self, state_version: int) -> None:
        if state_version < 1:
            raise ValueError("state_version must be positive")
        self._state_version = state_version

    def close(self) -> None:
        if not self._closed:
            self._closed = True
            self._queue.put_nowait(EVENT_STREAM_CLOSED)
