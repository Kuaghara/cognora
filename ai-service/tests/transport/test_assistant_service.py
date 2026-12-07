from __future__ import annotations

import asyncio
import hashlib
import json
import threading
from datetime import UTC, datetime, timedelta

import pytest
from app.assistant import CheckpointEnvelope, PendingAction
from app.assistant.models import RunStatus
from app.harness.events import HarnessEvent
from app.transport.grpc.assistant_service import (
    AssistantHarnessServicer,
    _approval_checkpoint_matches,
    _checkpoint_history,
    _checkpoint_text,
    _consume_validated_async_stream,
    _history_without_trailing_user_input,
)

from zhijian.v1 import assistant_harness_pb2, inference_pb2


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

    cancelled = next(iterator)
    assert cancelled.event == "cancelled"
    assert cancelled.error_code == ""
    assert cleaned_up.wait(timeout=2)


def test_resume_history_drops_only_matching_persisted_user_tail() -> None:
    history = (
        ("user", "原始任务"),
        ("assistant", "请补充考试日期"),
        ("user", "2026-12-20"),
    )

    assert _history_without_trailing_user_input(history, "2026-12-20") == (
        ("user", "原始任务"),
        ("assistant", "请补充考试日期"),
    )
    assert _history_without_trailing_user_input(history, "另一个答案") == history


def test_assistant_chat_disconnect_emits_cancelled_terminal() -> None:
    servicer = _CancelledChatServicer()
    request = assistant_harness_pb2.ChatRequest(
        request_id="request-chat-cancel",
        conversation_id="conv-chat-cancel",
        content="继续",
        expected_state_version=1,
        lease=inference_pb2.RunLease(
            run_id="run-chat-cancel",
            lease_id="lease-chat-cancel",
            lease_generation=1,
            user_id="user-1",
            space_id="space-1",
            conversation_id="conv-chat-cancel",
        ),
    )
    context = servicer.core._context
    iterator = servicer.Chat(request, context)
    first = next(iterator)
    assert first.event == "delta"
    context._active = False
    second = next(iterator)
    assert second.event == "cancelled"
    with pytest.raises(StopIteration):
        next(iterator)
    assert servicer.core.cancelled is True


def test_assistant_chat_without_terminal_emits_eof_error() -> None:
    servicer = _EOFThenDoneChatServicer()
    request = assistant_harness_pb2.ChatRequest(
        request_id="request-chat-eof",
        conversation_id="conv-chat-eof",
        content="继续",
        expected_state_version=1,
        lease=inference_pb2.RunLease(
            run_id="run-chat-eof",
            lease_id="lease-chat-eof",
            lease_generation=1,
            user_id="user-1",
            space_id="space-1",
            conversation_id="conv-chat-eof",
        ),
    )
    events = list(servicer.Chat(request, servicer._context))
    assert [event.event for event in events] == ["delta", "error"]
    assert events[-1].error_code == "STREAM_EOF"
    assert servicer.core.failed is True


class _AssistantTestContext:
    def __init__(self) -> None:
        self._active = True
        self._claims = {
            "uid": "user-1",
            "sid": "space-1",
            "cid": "conv-chat-cancel",
            "rid": "run-chat-cancel",
            "lid": "lease-chat-cancel",
            "gen": 1,
        }

    def is_active(self) -> bool:
        return self._active

    def invocation_metadata(self):
        return (("x-zhijian-internal-claims", json.dumps(self._claims)),)

    def abort(self, code, message) -> None:
        raise AssertionError(f"unexpected abort: {code} {message}")


class _CancelledFeatures:
    async def chat(self, **_kwargs):
        yield HarnessEvent(
            event="delta",
            request_id="request-chat-cancel",
            run_id="run-chat-cancel",
            seq=1,
            field="content",
            delta="半句",
        )
        await asyncio.Event().wait()


class _EOFThenDoneChatServicer:
    def __init__(self) -> None:
        self.core = _EOFThenDoneCore()
        self._features = _EOFThenDoneFeatures()
        self._servicer = AssistantHarnessServicer(self.core, self._features)
        self._context = _AssistantTestContext()
        self._context._claims.update(
            {
                "cid": "conv-chat-eof",
                "rid": "run-chat-eof",
                "lid": "lease-chat-eof",
            }
        )

    def Chat(self, request, context):
        return self._servicer.Chat(request, context)


class _EOFThenDoneFeatures:
    async def chat(self, **_kwargs):
        yield HarnessEvent(
            event="delta",
            request_id="request-chat-eof",
            run_id="run-chat-eof",
            seq=1,
            field="content",
            delta="半句",
        )


class _CancelledChatServicer:
    def __init__(self) -> None:
        self.core = _CancelledCore()
        self._features = _CancelledFeatures()
        self._servicer = AssistantHarnessServicer(self.core, self._features)

    def Chat(self, request, context):
        return self._servicer.Chat(request, context)


class _CancelledCore:
    def __init__(self) -> None:
        self.cancelled = False
        self._context = _AssistantTestContext()

    async def list_messages(self, **_kwargs):
        return [], None

    async def append_message(self, **_kwargs):
        return None

    async def cancel(self, **_kwargs):
        self.cancelled = True

    async def complete(self, **_kwargs):
        raise AssertionError("cancelled Chat must not complete the Run")

    async def fail(self, **_kwargs):
        raise AssertionError("cancelled Chat must not fail the Run")

    async def get_run(self, **_kwargs):
        return None

    async def latest_pending_action(self, _run_id):
        return None


class _EOFThenDoneCore(_CancelledCore):
    def __init__(self) -> None:
        super().__init__()
        self.failed = False

    async def fail(self, **_kwargs):
        self.failed = True


def test_get_conversation_includes_pending_approval_metadata() -> None:
    from app.assistant.models import ConversationRecord, RunRecord, WaitingKind

    now = datetime.now(UTC)
    expires = now + timedelta(minutes=15)

    class _PendingApprovalCore(_CancelledCore):
        async def get_conversation_record(self, **_kwargs):
            return ConversationRecord(
                conversation_id="conv-approval",
                user_id="usr_1",
                space_id="spc_1",
                title="计划确认",
                active_run_id="run-4",
                created_at=now,
                updated_at=now,
            )

        async def get_run(self, _run_id, **_kwargs):
            return RunRecord(
                run_id="run-4",
                conversation_id="conv-approval",
                user_id="usr_1",
                space_id="spc_1",
                origin_request_id="req-origin",
                status=RunStatus.WAITING_APPROVAL,
                waiting_kind=WaitingKind.APPROVAL,
                waiting_deadline=expires,
                state_version=4,
                lease_generation=1,
                created_at=now,
                updated_at=now,
            )

        async def latest_pending_action(self, _run_id):
            return PendingAction(
                run_id="run-4",
                sequence_no=4,
                tool_name="plan_generate",
                arguments={"goal": "冲刺"},
                args_hash=_args_hash({"goal": "冲刺"}),
                preview={"goal": "冲刺"},
                created_at=now,
                expires_at=expires,
            )

    servicer = AssistantHarnessServicer(_PendingApprovalCore())
    ctx = _AssistantTestContext()
    ctx._claims.update({"uid": "usr_1", "sid": "spc_1"})
    response = servicer.GetConversation(
        assistant_harness_pb2.GetConversationRequest(
            request_id="req-get-conv",
            conversation_id="conv-approval",
            lease=inference_pb2.RunLease(user_id="usr_1", space_id="spc_1"),
        ),
        ctx,
    )

    assert response.id == "conv-approval"
    assert response.pending_approval.run_id == "run-4"
    assert response.pending_approval.sequence_no == 4
    assert response.pending_approval.tool_name == "plan_generate"
    assert "学习计划" in response.pending_approval.prompt
    assert list(response.pending_approval.actions) == ["APPROVE", "REJECT"]
    assert json.loads(response.pending_approval.preview_json) == {"goal": "冲刺"}
