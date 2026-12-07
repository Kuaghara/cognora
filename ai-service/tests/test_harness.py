"""Tests for EventBus(256), HarnessRunner cancellation, ContextAssembler, and JSON retry."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncGenerator
from contextlib import aclosing
from typing import cast

import pytest
from app.config.models import LlmBudgetConfig
from app.harness import (
    ContextAssembler,
    EventBus,
    EventKind,
    ExecutionCtx,
    HarnessCtx,
    HarnessEvent,
    HarnessRunner,
    SchemaOutputError,
    SpaceProfile,
    SystemCtx,
    TaskGoal,
    ToolResultItem,
    extract_json_text,
    generate_structured,
)
from app.providers.fake import FakeChatProvider
from app.providers.types import ChatMsg, ChatRequest, ChatResponse, MessageRole
from pydantic import BaseModel, ConfigDict, Field


class _SampleOut(BaseModel):
    model_config = ConfigDict(extra="forbid")
    title: str = Field(min_length=1)
    score: int = Field(ge=0, le=100)


async def test_event_bus_backpressure_and_producer_first_close() -> None:
    bus = EventBus(maxsize=2)
    emitted = 0

    async def _producer() -> None:
        nonlocal emitted
        for idx in range(5):
            await bus.emit(HarnessEvent(event=EventKind.DELTA, delta=str(idx)))
            emitted += 1

    task = asyncio.create_task(_producer())
    await asyncio.sleep(0.02)
    assert emitted == 2  # blocked on full bounded queue

    await bus.close(task)
    assert task.done()
    assert bus.closed


async def test_harness_runner_full_queue_cancel_and_close_no_deadlock() -> None:
    runner = HarnessRunner(event_bus_max_size=2)
    blocked = asyncio.Event()

    async def _fast_producer(bus: EventBus) -> None:
        for idx in range(10):
            if idx == 2:
                blocked.set()
            await bus.emit(HarnessEvent(event=EventKind.DELTA, request_id="r-full", delta=str(idx)))

    # 1. Consumer-side cancellation while EventBus(maxsize=2) is completely full
    async def _consume_and_stall() -> None:
        stream = cast(
            AsyncGenerator[HarnessEvent, None],
            runner.run(_fast_producer, request_id="r-full", run_id="run-full"),
        )
        async with aclosing(stream):
            async for evt in stream:
                assert evt.delta == "0"
                await blocked.wait()
                await asyncio.sleep(10)

    consumer = asyncio.create_task(_consume_and_stall())
    await asyncio.wait_for(blocked.wait(), timeout=1.0)
    await asyncio.sleep(0.02)
    consumer.cancel()
    with pytest.raises(asyncio.CancelledError):
        await asyncio.wait_for(consumer, timeout=1.0)

    # 2. Explicit aclose() while EventBus(maxsize=2) is completely full
    blocked.clear()

    async def _open_and_close() -> None:
        stream2 = cast(
            AsyncGenerator[HarnessEvent, None],
            runner.run(_fast_producer, request_id="r-full-2", run_id="run-full-2"),
        )
        async with aclosing(stream2):
            first2 = await anext(stream2)
            assert first2.delta == "0"
            await asyncio.wait_for(blocked.wait(), timeout=1.0)
            await asyncio.sleep(0.02)

    await asyncio.wait_for(_open_and_close(), timeout=1.0)

    # 3. Outer CancelledError inside EventBus.close() is not swallowed
    bus = EventBus(maxsize=2)
    cleaning = asyncio.Event()
    release = asyncio.Event()

    async def _slow_cleanup_producer() -> None:
        try:
            await asyncio.sleep(10)
        except asyncio.CancelledError:
            cleaning.set()
            await release.wait()
            raise

    prod = asyncio.create_task(_slow_cleanup_producer())
    await asyncio.sleep(0.01)
    closer = asyncio.create_task(bus.close(prod))
    await asyncio.wait_for(cleaning.wait(), timeout=1.0)
    closer.cancel()
    with pytest.raises(asyncio.CancelledError):
        await asyncio.wait_for(closer, timeout=1.0)
    release.set()
    with pytest.raises(asyncio.CancelledError):
        await asyncio.wait_for(prod, timeout=1.0)


async def test_harness_runner_propagates_cancel_and_masks_unexpected_error() -> None:
    runner = HarnessRunner(event_bus_max_size=16)
    producer_cancelled = False

    async def _slow_producer(bus: EventBus) -> None:
        nonlocal producer_cancelled
        try:
            await bus.emit(HarnessEvent(event=EventKind.START, request_id="r1"))
            await asyncio.sleep(10)
        except asyncio.CancelledError:
            producer_cancelled = True
            raise

    stream = runner.run(_slow_producer, request_id="r1", run_id="run1")
    first = await anext(stream)
    assert first.event is EventKind.START

    async def _consume_and_cancel() -> list[HarnessEvent]:
        got: list[HarnessEvent] = []
        async for evt in stream:
            got.append(evt)
        return got

    consumer = asyncio.create_task(_consume_and_cancel())
    await asyncio.sleep(0.01)
    consumer.cancel()
    with pytest.raises(asyncio.CancelledError):
        await consumer
    assert producer_cancelled

    async def _crashing_producer(_bus: EventBus) -> None:
        raise RuntimeError("sensitive sql stack trace")

    events = [e async for e in runner.run(_crashing_producer, request_id="r2")]
    assert len(events) == 1
    assert events[0].event is EventKind.ERROR
    assert events[0].error_code == "5000"
    assert events[0].error_message == "internal service error"
    assert "sensitive" not in events[0].error_message


def test_context_assembler_prefix_order_privacy_and_trimming() -> None:
    budget = LlmBudgetConfig(
        input_token_budget=520,
        recent_messages_max_tokens=300,
        tool_result_single_max_tokens=150,
        tool_results_total_max_tokens=260,
    )
    assembler = ContextAssembler(budget)
    ctx = HarnessCtx(
        execution=ExecutionCtx(
            request_id="secret-req-999",
            run_id="secret-run-888",
            user_public_id="secret-uid-777",
            space_public_id="secret-sid-666",
        ),
        system=SystemCtx(
            safety_rules="RULE_PREFIX",
            output_protocol="PROTO_PREFIX",
            date_iso="2026-12-04",
        ),
        task=TaskGoal(objective="HELP_STUDENT"),
        space=SpaceProfile(template_type="KAOYAN", display_name="考研数学"),
        recent_messages=(
            ChatMsg(role=MessageRole.USER, content="OLD_MSG " + ("a" * 1600)),
            ChatMsg(role=MessageRole.ASSISTANT, content="RECENT_MSG"),
        ),
        user_input="CURRENT_Q",
        tool_results=(ToolResultItem(tool_name="plan_query", content="TOOL_DATA"),),
    )
    msgs = assembler.assemble(ctx)
    joined = "\n".join(m.content for m in msgs)
    assert msgs[0].role is MessageRole.SYSTEM
    assert msgs[0].content.index("RULE_PREFIX") < msgs[0].content.index("PROTO_PREFIX")
    assert msgs[0].content.index("PROTO_PREFIX") < msgs[0].content.index("2026-12-04")
    assert "secret-req-999" not in joined
    assert "secret-uid-777" not in joined
    assert "OLD_MSG" not in joined
    assert "RECENT_MSG" in joined
    assert "CURRENT_Q" in joined


async def test_json_extraction_and_single_validation_retry() -> None:
    assert extract_json_text('  ```json\n{"a": 1}\n```  ') == '{"a": 1}'
    assert extract_json_text('Here you go: {"a": 1, "b": "{x}"} done') == '{"a": 1, "b": "{x}"}'
    with pytest.raises(SchemaOutputError):
        extract_json_text("   \n\t  ")

    fake = FakeChatProvider(
        responses=[
            ChatResponse(content='{"title": "", "score": 999}', model="fake"),
            ChatResponse(content='```json\n{"title": "Math", "score": 95}\n```', model="fake"),
        ]
    )
    req = ChatRequest(messages=(ChatMsg(role=MessageRole.USER, content="return json"),))
    out, _ = await generate_structured(fake, req, _SampleOut, max_retries=1)
    assert out.title == "Math"
    assert out.score == 95
    assert len(fake.requests) == 2
    assert all(r.json_mode for r in fake.requests)
    assert "failed validation" in fake.requests[1].messages[-1].content
