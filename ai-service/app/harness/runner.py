"""Async streaming runner with deadline, cancellation, and one terminal event."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from contextlib import suppress
from typing import Literal, Protocol

from pydantic import BaseModel, ConfigDict, Field, model_validator

from app.harness.context import ContextAssemblyInput
from app.harness.errors import HarnessExecutionError
from app.harness.events import EVENT_STREAM_CLOSED, EventBus, HarnessEvent
from app.providers.errors import ProviderConfigurationError


class HarnessRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, arbitrary_types_allowed=True)

    request_id: str = Field(min_length=1)
    run_id: str = Field(min_length=1)
    state_version: int = Field(default=1, ge=1)
    context: ContextAssemblyInput
    output_schema: type[BaseModel] | None = None
    response_format: Literal["text", "json"] = "text"

    @model_validator(mode="after")
    def validate_output_contract(self) -> HarnessRequest:
        if self.output_schema is not None and self.response_format != "json":
            raise ValueError("output_schema requires response_format='json'")
        return self


class HarnessWorkflow(Protocol):
    async def execute(self, request: HarnessRequest, events: EventBus) -> BaseModel:
        """Execute one bounded workflow and emit stage/delta events."""
        ...


class HarnessRunner:
    def __init__(self, workflow: HarnessWorkflow, *, timeout_seconds: float) -> None:
        if timeout_seconds <= 0:
            raise ValueError("timeout_seconds must be greater than zero")
        self._workflow = workflow
        self._timeout_seconds = timeout_seconds

    async def stream(self, request: HarnessRequest) -> AsyncIterator[HarnessEvent]:
        events = EventBus(
            request_id=request.request_id,
            run_id=request.run_id,
            state_version=request.state_version,
        )
        events.emit("start", stage="start")
        worker = asyncio.create_task(self._execute(request, events))
        try:
            async with asyncio.timeout(self._timeout_seconds):
                while True:
                    item = await events.queue.get()
                    if item is EVENT_STREAM_CLOSED:
                        return
                    assert isinstance(item, HarnessEvent)
                    yield item
        except TimeoutError:
            await _cancel_worker(worker)
            async for pending in _drain(events):
                yield pending
            if not events.terminal_emitted:
                terminal = events.emit(
                    "error",
                    error_code="MODEL_TIMEOUT",
                    error_message="model execution exceeded the configured deadline",
                )
                events.close()
                yield terminal
        except asyncio.CancelledError:
            await _cancel_worker(worker)
            if not events.terminal_emitted:
                terminal = events.emit(
                    "cancelled",
                    error_code="CANCELLED",
                    error_message="model execution was cancelled",
                )
                events.close()
                yield terminal
            return
        finally:
            if not worker.done():
                await _cancel_worker(worker)

    async def _execute(self, request: HarnessRequest, events: EventBus) -> None:
        try:
            result = await self._workflow.execute(request, events)
        except ProviderConfigurationError as exc:
            if events.terminal_emitted:
                events.close()
                return
            events.emit(
                "error",
                error_code=exc.code,
                error_message=exc.public_message,
            )
        except HarnessExecutionError as exc:
            if events.terminal_emitted:
                events.close()
                return
            events.emit(
                "error",
                error_code=exc.code,
                error_message=exc.public_message,
            )
        except Exception:
            if events.terminal_emitted:
                events.close()
                return
            events.emit(
                "error",
                error_code="MODEL_CALL_FAILED",
                error_message="model execution failed",
            )
        else:
            if events.terminal_emitted:
                events.close()
                return
            events.emit(
                "final",
                field="result",
                result_json=result.model_dump_json(by_alias=True),
            )
            events.emit("done", stage="done")
        events.close()


async def _cancel_worker(worker: asyncio.Task[None]) -> None:
    if worker.done():
        with suppress(asyncio.CancelledError, Exception):
            await worker
        return
    worker.cancel()
    with suppress(asyncio.CancelledError, Exception):
        await worker


async def _drain(events: EventBus) -> AsyncIterator[HarnessEvent]:
    while True:
        try:
            item = events.queue.get_nowait()
        except asyncio.QueueEmpty:
            return
        if item is EVENT_STREAM_CLOSED:
            return
        assert isinstance(item, HarnessEvent)
        yield item
