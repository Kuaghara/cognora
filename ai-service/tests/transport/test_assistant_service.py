from __future__ import annotations

import asyncio
import hashlib
import json
import threading
from datetime import UTC, datetime, timedelta

import pytest
from app.assistant import CheckpointEnvelope, PendingAction
from app.assistant.models import RunStatus
from app.async_runtime import AsyncStreamCancelledError
from app.harness.events import HarnessEvent
from app.transport.grpc.assistant_service import (
    _approval_checkpoint_matches,
    _checkpoint_history,
    _checkpoint_text,
    _consume_validated_async_stream,
)


def _args_hash(arguments: dict[str, object]) -> str:
    return hashlib.sha256(
        json.dumps(arguments, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()
    ).hexdigest()

def test_waiting_checkpoint_preserves_history_and_objective() -> None:
    checkpoint = CheckpointEnvelope(
        run_id="run-1",
        conversation_id="conv-1",
        status=RunStatus.WAITING_INPUT,
        state_version=2,
        lease_generation=1,
        stage="WAITING_INPUT",
        payload={
            "objective": "制定一周高数复习计划",
            "history": [
                {"role": "user", "content": "帮我制定计划"},
                {"role": "assistant", "content": "需要先确认目标"},
            ],
        },
        created_at=datetime.now(UTC),
    )

    assert _checkpoint_text(checkpoint, "objective") == "制定一周高数复习计划"
    assert _checkpoint_history(checkpoint) == (
        ("user", "帮我制定计划"),
        ("assistant", "需要先确认目标"),
    )


def test_approval_checkpoint_must_match_pending_arguments() -> None:
    arguments = {"goal": "完成高数复习", "durationMinutes": 90}
    args_hash = _args_hash(arguments)
    now = datetime.now(UTC)
    pending = PendingAction(
        run_id="run-1",
        sequence_no=3,
        tool_name="plan_generate",
        arguments=arguments,
        args_hash=args_hash,
        preview={"goal": "完成高数复习"},
        created_at=now,
        expires_at=now + timedelta(minutes=15),
    )
    checkpoint = CheckpointEnvelope(
        run_id="run-1",
        conversation_id="conv-1",
        status=RunStatus.WAITING_APPROVAL,
        state_version=3,
        lease_generation=1,
        stage="APPROVAL_DECIDED",
        payload={
            "toolName": "plan_generate",
            "arguments": arguments,
            "argumentsHash": args_hash,
            "sequenceNo": 3,
        },
        created_at=now,
    )

    assert _approval_checkpoint_matches(checkpoint, pending)
    changed = checkpoint.model_copy(
        update={"payload": {**checkpoint.payload, "argumentsHash": "0" * 64}}
    )
    assert not _approval_checkpoint_matches(changed, pending)

def test_validated_assistant_stream_synthesizes_eof_terminal() -> None:
    async def stream():
        yield HarnessEvent(
            event="delta",
            request_id="request-1",
            run_id="run-1",
            seq=1,
            field="content",
            delta="partial",
        )

    events = list(
        _consume_validated_async_stream(
            stream(),
            request_id="request-1",
            run_id="run-1",
            state_version=1,
        )
    )

    assert [event.event for event in events] == ["delta", "error"]
    assert events[-1].error_code == "STREAM_EOF"
    assert events[-1].seq == 2


def test_validated_assistant_stream_forwards_only_one_terminal() -> None:
    async def stream():
        yield HarnessEvent(
            event="done",
            request_id="request-1",
            run_id="run-1",
            seq=1,
        )
        yield HarnessEvent(
            event="error",
            request_id="request-1",
            run_id="run-1",
            seq=2,
            error_code="DUPLICATE",
        )

    events = list(
        _consume_validated_async_stream(
            stream(),
            request_id="request-1",
            run_id="run-1",
            state_version=1,
        )
    )

    assert [event.event for event in events] == ["done"]


def test_assistant_stream_cancellation_propagates_to_async_generator() -> None:
    cleaned_up = threading.Event()
    stop = threading.Event()

    async def stream():
        try:
            yield HarnessEvent(
                event="delta",
                request_id="request-1",
                run_id="run-1",
                seq=1,
                field="content",
                delta="partial",
            )
            await asyncio.Event().wait()
        finally:
            cleaned_up.set()

    iterator = _consume_validated_async_stream(
        stream(),
        request_id="request-1",
        run_id="run-1",
        state_version=1,
        should_stop=stop.is_set,
    )
    assert next(iterator).event == "delta"
    stop.set()

    with pytest.raises(AsyncStreamCancelledError):
        next(iterator)
    assert cleaned_up.wait(timeout=2)
