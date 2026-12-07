from __future__ import annotations

import asyncio
from contextlib import suppress

from app.harness.events import EventBus, HarnessEvent, HarnessEventType
from app.harness.runner import HarnessRequest, HarnessRunner
from app.harness.schema import TextOutput

from .helpers import harness_request


class SuccessWorkflow:
    async def execute(self, request: HarnessRequest, events: EventBus) -> TextOutput:
        events.emit("stage", stage="model")
        events.emit("delta", field="content", delta="answer")
        return TextOutput(content="answer")


class FailingWorkflow:
    async def execute(self, request: HarnessRequest, events: EventBus) -> TextOutput:
        events.emit("stage", stage="model")
        raise RuntimeError("boom")


class SlowWorkflow:
    def __init__(self) -> None:
        self.started = asyncio.Event()

    async def execute(self, request: HarnessRequest, events: EventBus) -> TextOutput:
        events.emit("stage", stage="model")
        self.started.set()
        await asyncio.sleep(60)
        return TextOutput(content="late")


async def _collect(runner: HarnessRunner, request: HarnessRequest) -> list[HarnessEvent]:
    return [event async for event in runner.stream(request)]


def _types(events: list[HarnessEvent]) -> list[HarnessEventType]:
    return [event.event for event in events]


def test_success_stream_has_one_terminal_event() -> None:
    runner = HarnessRunner(SuccessWorkflow(), timeout_seconds=1)
    events = asyncio.run(_collect(runner, harness_request()))

    assert _types(events) == ["start", "stage", "delta", "final", "done"]
    assert [event.seq for event in events] == list(range(1, 6))
    assert sum(event.event in {"done", "error", "cancelled"} for event in events) == 1


def test_failure_maps_to_one_error_terminal() -> None:
    runner = HarnessRunner(FailingWorkflow(), timeout_seconds=1)
    events = asyncio.run(_collect(runner, harness_request()))

    assert _types(events) == ["start", "stage", "error"]
    assert events[-1].error_code == "MODEL_CALL_FAILED"
    assert sum(event.event in {"done", "error", "cancelled"} for event in events) == 1


def test_timeout_cancels_worker_and_emits_one_error() -> None:
    runner = HarnessRunner(SlowWorkflow(), timeout_seconds=0.02)
    events = asyncio.run(_collect(runner, harness_request()))

    assert events[0].event == "start"
    assert events[-1].event == "error"
    assert events[-1].error_code == "MODEL_TIMEOUT"
    assert sum(event.event in {"done", "error", "cancelled"} for event in events) == 1


def test_consumer_cancellation_emits_cancelled_terminal() -> None:
    async def scenario() -> list[HarnessEvent]:
        workflow = SlowWorkflow()
        runner = HarnessRunner(workflow, timeout_seconds=5)
        seen: list[HarnessEvent] = []

        async def consume() -> None:
            async for event in runner.stream(harness_request()):
                seen.append(event)

        task = asyncio.create_task(consume())
        await asyncio.wait_for(workflow.started.wait(), timeout=1)
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task
        return seen

    events = asyncio.run(scenario())

    assert events[-1].event == "cancelled"
    assert sum(event.event in {"done", "error", "cancelled"} for event in events) == 1
