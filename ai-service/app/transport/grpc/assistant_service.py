"""AssistantHarnessService gRPC adapter."""

from __future__ import annotations

import asyncio
import json
import logging
import queue
import threading
import time
from collections.abc import AsyncIterator, Callable, Iterator
from contextlib import suppress
from dataclasses import asdict
from datetime import UTC
from typing import Any

import grpc
from pydantic import ValidationError

from app.assistant import (
    ApprovalDecision,
    ApprovalSubmission,
    AssistantHarnessCore,
    ConversationState,
    InputKind,
    MessageRecord,
    PendingActionStatus,
    ResolveTurnCommand,
    RunStatus,
    TurnAction,
    WaitingKind,
)
from app.assistant.errors import AssistantDomainError
from app.assistant.runtime import AssistantFeatureRunner
from app.async_runtime import run_async
from app.auth.internal_token import verified_internal_claims
from app.harness.events import HarnessEvent as DomainHarnessEvent
from app.redis_state import QuickReaderSessionStore, SessionScope
from zhijian.v1 import assistant_harness_pb2, assistant_harness_pb2_grpc

logger = logging.getLogger(__name__)

_ACTIONS = {
    TurnAction.NEW_RUN: assistant_harness_pb2.TURN_ACTION_NEW_RUN,
    TurnAction.RESUME_INPUT: assistant_harness_pb2.TURN_ACTION_RESUME_INPUT,
    TurnAction.WAITING_APPROVAL: assistant_harness_pb2.TURN_ACTION_WAITING_APPROVAL,
    TurnAction.RUNNING_CONFLICT: assistant_harness_pb2.TURN_ACTION_RUNNING_CONFLICT,
    TurnAction.RECOVER_INTERRUPTED: assistant_harness_pb2.TURN_ACTION_RECOVER_INTERRUPTED,
    TurnAction.WAITING_INPUT: assistant_harness_pb2.TURN_ACTION_WAITING_INPUT,
    TurnAction.REPLAY: assistant_harness_pb2.TURN_ACTION_REPLAY,
}
_STATES = {
    ConversationState.IDLE: assistant_harness_pb2.CONVERSATION_STATE_IDLE,
    ConversationState.RUNNING: assistant_harness_pb2.CONVERSATION_STATE_RUNNING,
    ConversationState.WAITING_INPUT: assistant_harness_pb2.CONVERSATION_STATE_WAITING_INPUT,
    ConversationState.WAITING_APPROVAL: assistant_harness_pb2.CONVERSATION_STATE_WAITING_APPROVAL,
    ConversationState.RECOVERABLE: assistant_harness_pb2.CONVERSATION_STATE_RECOVERABLE,
    ConversationState.RECOVERING: assistant_harness_pb2.CONVERSATION_STATE_RECOVERING,
}
_STATUSES = {
    RunStatus.RUNNING: assistant_harness_pb2.RUN_STATUS_RUNNING,
    RunStatus.WAITING_INPUT: assistant_harness_pb2.RUN_STATUS_WAITING_INPUT,
    RunStatus.WAITING_APPROVAL: assistant_harness_pb2.RUN_STATUS_WAITING_APPROVAL,
    RunStatus.INTERRUPTED: assistant_harness_pb2.RUN_STATUS_INTERRUPTED,
    RunStatus.RECOVERING: assistant_harness_pb2.RUN_STATUS_RECOVERING,
    RunStatus.COMPLETED: assistant_harness_pb2.RUN_STATUS_COMPLETED,
    RunStatus.CANCELLED: assistant_harness_pb2.RUN_STATUS_CANCELLED,
    RunStatus.FAILED: assistant_harness_pb2.RUN_STATUS_FAILED,
    RunStatus.EXPIRED: assistant_harness_pb2.RUN_STATUS_EXPIRED,
}
_WAITING = {
    WaitingKind.INPUT: assistant_harness_pb2.WAITING_KIND_INPUT,
    WaitingKind.APPROVAL: assistant_harness_pb2.WAITING_KIND_APPROVAL,
}
_DECISIONS = {
    assistant_harness_pb2.RESUME_DECISION_APPROVED: "APPROVED",
    assistant_harness_pb2.RESUME_DECISION_REJECTED: "REJECTED",
    assistant_harness_pb2.RESUME_DECISION_RECOVERY: "RECOVERY",
}

_TEXT_KINDS = {
    assistant_harness_pb2.TEXT_KIND_QUESTION: "QUESTION",
    assistant_harness_pb2.TEXT_KIND_ANSWER: "ANSWER",
    assistant_harness_pb2.TEXT_KIND_NOTE: "NOTE",
}

_CORRECTION_TYPES = {
    "TYPO": assistant_harness_pb2.CORRECTION_TYPE_TYPO,
    "PUNCTUATION": assistant_harness_pb2.CORRECTION_TYPE_PUNCTUATION,
    "FORMAT": assistant_harness_pb2.CORRECTION_TYPE_FORMAT,
}
_STREAM_END = object()


class AssistantHarnessServicer(assistant_harness_pb2_grpc.AssistantHarnessServiceServicer):
    """Expose lifecycle and provider-backed Harness workflows."""

    def __init__(
        self,
        core: AssistantHarnessCore,
        features: AssistantFeatureRunner | None = None,
        quick_reader_sessions: QuickReaderSessionStore | None = None,
    ) -> None:
        if core is None:
            raise ValueError("assistant core is required")
        self._core = core
        self._features = features
        self._quick_reader_sessions = quick_reader_sessions

    def PingAssistantHarness(self, request, context):  # noqa: N802
        request_id = request.request_id.strip() or _metadata_value(
            context, "x-request-id", "assistant"
        )
        return assistant_harness_pb2.PingAssistantHarnessResponse(
            request_id=request_id,
            service="ai-service",
            status="ok",
        )

    def ResolveTurn(self, request, context):  # noqa: N802
        valid_approval = {
            assistant_harness_pb2.RESUME_DECISION_APPROVED,
            assistant_harness_pb2.RESUME_DECISION_REJECTED,
        }
        if (
            request.input_kind == assistant_harness_pb2.INPUT_KIND_APPROVAL
            and request.decision not in valid_approval
        ):
            context.abort(
                grpc.StatusCode.INVALID_ARGUMENT,
                "approval decision must be APPROVED or REJECTED",
            )
        try:
            command = ResolveTurnCommand(
                request_id=request.request_id.strip(),
                conversation_id=request.conversation_id,
                client_message_id=request.client_message_id or None,
                user_id=request.lease.user_id,
                space_id=request.lease.space_id,
                input_kind=InputKind.MESSAGE
                if request.input_kind == assistant_harness_pb2.INPUT_KIND_MESSAGE
                else InputKind.APPROVAL,
                proposed_run_id=request.proposed_run_id or None,
                run_id=request.run_id or None,
                sequence_no=request.sequence_no or None,
                approval=(
                    ApprovalSubmission(
                        decision=(
                            ApprovalDecision.REJECT
                            if request.decision == assistant_harness_pb2.RESUME_DECISION_REJECTED
                            else ApprovalDecision.APPROVE
                        ),
                        sequence_no=request.sequence_no,
                    )
                    if request.input_kind == assistant_harness_pb2.INPUT_KIND_APPROVAL
                    and request.sequence_no
                    else None
                ),
            )
            plan = _run(self._core.resolve_turn(command))
            return assistant_harness_pb2.ResolveTurnResponse(
                action=_ACTIONS.get(plan.action, 0),
                run_id=plan.run_id or "",
                state_version=plan.state_version,
                lease_generation=plan.lease_generation,
                conversation_state=_STATES.get(plan.conversation_state, 0),
                run_status=_STATUSES.get(plan.run_status, 0),
                waiting_kind=_WAITING.get(plan.waiting_kind, 0),
                prompt=plan.prompt or "",
                preview_json=json.dumps(plan.preview or {}, ensure_ascii=False),
                expires_at=plan.expires_at.isoformat() if plan.expires_at else "",
                lease_id=plan.lease_id or "",
                sequence_no=plan.sequence_no or 0,
                pending_tool_name=plan.pending_tool_name or "",
                pending_args_hash=plan.pending_args_hash or "",
                replay_content=plan.replay_content or "",
            )
        except ValidationError as exc:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, f"invalid resolve-turn request: {exc}")
        except AssistantDomainError as exc:
            context.abort(grpc.StatusCode.FAILED_PRECONDITION, str(exc))
        except Exception as exc:
            logger.exception(
                "assistant_resolve_turn_failed request_id=%s conversation_id=%s",
                request.request_id,
                request.conversation_id,
            )
            context.abort(grpc.StatusCode.INTERNAL, f"assistant resolve-turn failed: {exc}")

    def CreateConversation(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
        _require_requested_space(context, request.space_id, lease.space_id)
        try:
            conversation = _run(
                self._core.create_conversation(
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    title=request.title,
                )
            )
            return _conversation_to_proto(conversation)
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"create conversation failed: {exc}")

    def ListConversations(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
        _require_requested_space(context, request.space_id, lease.space_id)
        try:
            items, next_cursor = _run(
                self._core.list_conversations(
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    limit=request.limit or 20,
                    cursor=request.cursor or None,
                )
            )
            return assistant_harness_pb2.ConversationPage(
                items=[_conversation_to_proto(item) for item in items],
                next_cursor=next_cursor or "",
                has_next=next_cursor is not None,
            )
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"list conversations failed: {exc}")

    def GetConversation(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
        try:
            conversation = _run(
                self._core.get_conversation_record(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                )
            )
            return _conversation_to_proto(conversation)
        except AssistantDomainError as exc:
            context.abort(grpc.StatusCode.NOT_FOUND, str(exc))
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"get conversation failed: {exc}")

    def GetMessages(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
        try:
            items, next_cursor = _run(
                self._core.list_messages(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    limit=request.limit or 20,
                    before=request.before or None,
                )
            )
            return assistant_harness_pb2.ConversationMessagePage(
                items=[_message_to_proto(item) for item in items],
                next_cursor=next_cursor or "",
                has_next=next_cursor is not None,
            )
        except AssistantDomainError as exc:
            context.abort(grpc.StatusCode.NOT_FOUND, str(exc))
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"get messages failed: {exc}")

    def RenameConversation(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
        try:
            conversation = _run(
                self._core.rename_conversation(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    title=request.title,
                )
            )
            return _conversation_to_proto(conversation)
        except AssistantDomainError as exc:
            context.abort(grpc.StatusCode.NOT_FOUND, str(exc))
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"rename conversation failed: {exc}")

    def DeleteConversation(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
        try:
            deleted = _run(
                self._core.delete_conversation(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                )
            )
            return assistant_harness_pb2.DeleteConversationResponse(deleted=deleted)
        except AssistantDomainError as exc:
            context.abort(grpc.StatusCode.NOT_FOUND, str(exc))
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"delete conversation failed: {exc}")

    def Chat(self, request, context):  # noqa: N802
        features = self._require_features(context)
        if features is None:
            return
        if not request.content.strip():
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "content is required")
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        paused = False
        try:
            existing_messages, _ = _run(
                self._core.list_messages(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    limit=20,
                )
            )
            history = tuple(
                (message.role, message.content) for message in reversed(existing_messages)
            )
            _run(
                self._core.append_message(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    role="user",
                    content=request.content,
                    run_id=lease.run_id,
                )
            )
            events = features.chat(
                request_id=request.request_id,
                run_id=lease.run_id,
                state_version=max(1, request.expected_state_version),
                conversation_id=request.conversation_id,
                user_id=lease.user_id,
                space_id=lease.space_id,
                lease_id=lease.lease_id,
                lease_generation=lease.lease_generation,
                expires_at_unix=lease.expires_at_unix,
                content=request.content,
                space_display_name=request.space_context.display_name,
                space_template=request.space_context.template_type,
                assistant_name=request.space_context.assistant_name,
                assistant_bio=request.space_context.assistant_bio,
                target_date=request.space_context.target_date,
                allowed_tools=tuple(lease.allowed_tools),
                history=history,
            )
            assistant_text = ""
            paused_prompt = ""
            stream_failed = False
            final_event = None
            done_event = None
            error_event = None
            input_required_event = None
            last_seq = 0
            for event in _consume_async_stream(
                events,
                should_stop=lambda: not context.is_active(),
            ):
                last_seq = event.seq
                if not context.is_active():
                    raise RuntimeError("client disconnected during assistant chat")
                if event.event == "delta" and event.field == "content":
                    assistant_text += event.delta
                if event.event == "final" and event.result_json:
                    assistant_text = _final_content(event.result_json, assistant_text)
                if event.event == "input_required":
                    paused = True
                    paused_prompt = _input_required_prompt(event.result_json)
                    input_required_event = event
                if event.event in {"error", "cancelled"}:
                    stream_failed = True
                    error_event = event
                if event.event == "final":
                    final_event = event
                    continue
                if event.event == "done":
                    done_event = event
                    continue
                if event.event == "input_required":
                    continue
                if event.event not in {"error", "cancelled"}:
                    yield event
            if not paused and not stream_failed:
                recovered_pause = _run(
                    _pending_approval_event(
                        self._core,
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        request_id=request.request_id,
                        next_seq=last_seq + 1,
                    )
                )
                if recovered_pause is not None:
                    paused = True
                    input_required_event = recovered_pause
            if assistant_text.strip() and not paused and not stream_failed:
                _run(
                    self._core.append_message(
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        role="assistant",
                        content=assistant_text,
                        run_id=lease.run_id,
                    )
                )
                conversation = _run(
                    self._core.get_conversation_record(
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                    )
                )
                if not conversation.title:
                    fallback_title = request.content.strip()[:20]
                    if fallback_title:
                        _run(
                            self._core.rename_conversation(
                                conversation_id=request.conversation_id,
                                user_id=lease.user_id,
                                space_id=lease.space_id,
                                title=fallback_title,
                            )
                        )
            if paused:
                if paused_prompt:
                    _run(
                        self._core.append_message(
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            role="assistant",
                            content=paused_prompt,
                            run_id=lease.run_id,
                        )
                    )
                if input_required_event is not None:
                    yield input_required_event
                return
            if not paused:
                transition = self._core.complete if not stream_failed else self._core.fail
                _run(
                    transition(
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        expected_state_version=max(1, request.expected_state_version),
                        expected_lease_generation=lease.lease_generation,
                    )
                )
            if final_event is not None:
                yield final_event
            if stream_failed and error_event is not None:
                yield error_event
            elif done_event is not None:
                yield done_event
        except Exception as exc:
            if not paused:
                _fail_active_run(
                    self._core,
                    run_id=lease.run_id,
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    expected_state_version=max(1, request.expected_state_version),
                    expected_lease_generation=lease.lease_generation,
                )
            context.abort(grpc.StatusCode.INTERNAL, f"assistant chat failed: {exc}")

    def ResumeRun(self, request, context):  # noqa: N802
        features = self._require_features(context)
        if features is None:
            return
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        if request.run_id and request.run_id != lease.run_id:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "run_id does not match the lease")
        decision = _DECISIONS.get(request.decision, "")
        if request.decision not in _DECISIONS and not request.content.strip():
            context.abort(
                grpc.StatusCode.INVALID_ARGUMENT,
                "resume requires content or a supported decision",
            )
        paused = False
        effective_state_version = max(1, request.expected_state_version)
        try:
            existing_messages, _ = _run(
                self._core.list_messages(
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    limit=20,
                )
            )
            history = tuple(
                (message.role, message.content) for message in reversed(existing_messages)
            )
            if request.content.strip():
                _run(
                    self._core.append_message(
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        role="user",
                        content=request.content,
                        run_id=lease.run_id,
                    )
                )
            resume_content = request.content
            resume_tools = tuple(lease.allowed_tools)
            if request.decision in {
                assistant_harness_pb2.RESUME_DECISION_APPROVED,
                assistant_harness_pb2.RESUME_DECISION_REJECTED,
            }:
                resumed = _run(
                    self._core.resume_approval(
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        expected_state_version=effective_state_version,
                        expected_lease_generation=lease.lease_generation,
                        lease_id=lease.lease_id,
                    )
                )
                effective_state_version = resumed.state_version
                pending = _run(self._core.latest_pending_action(lease.run_id))
                if pending is not None:
                    if pending.status.value == "APPROVED":
                        tool_result = _run(
                            features.execute_approved_tool(
                                request_id=f"{request.request_id}:approved",
                                tool_name=pending.tool_name,
                                arguments=pending.arguments,
                                lease=lease,
                                approval_sequence=pending.sequence_no,
                                approval_preview=pending.preview,
                                idempotency_key=pending.idempotency_key or "",
                            )
                        )
                        resume_content = (
                            f"用户已批准执行工具 {pending.tool_name}。"
                            f"执行结果：{tool_result}。请基于结果继续回复。"
                        )
                    elif pending.status.value == "REJECTED":
                        resume_content = (
                            f"用户拒绝执行工具 {pending.tool_name}。"
                            "不要再次调用该工具，请解释未执行并给出替代建议。"
                        )
                resume_tools = ()
            elif request.decision == assistant_harness_pb2.RESUME_DECISION_RECOVERY:
                recovered = _run(
                    self._core.mark_recovered(
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        expected_state_version=effective_state_version,
                        expected_lease_generation=lease.lease_generation,
                        lease_id=lease.lease_id,
                    )
                )
                effective_state_version = recovered.state_version
            events = features.resume(
                request_id=request.request_id,
                run_id=lease.run_id,
                state_version=effective_state_version,
                conversation_id=request.conversation_id,
                user_id=lease.user_id,
                space_id=lease.space_id,
                lease_id=lease.lease_id,
                lease_generation=lease.lease_generation,
                expires_at_unix=lease.expires_at_unix,
                content=resume_content,
                decision=decision,
                allowed_tools=resume_tools,
                history=history,
            )
            assistant_text = ""
            paused_prompt = ""
            stream_failed = False
            final_event = None
            done_event = None
            error_event = None
            input_required_event = None
            last_seq = 0
            for event in _consume_async_stream(
                events,
                should_stop=lambda: not context.is_active(),
            ):
                last_seq = event.seq
                if not context.is_active():
                    raise RuntimeError("client disconnected during assistant resume")
                if event.event == "delta" and event.field == "content":
                    assistant_text += event.delta
                if event.event == "final" and event.result_json:
                    assistant_text = _final_content(event.result_json, assistant_text)
                if event.event == "input_required":
                    paused = True
                    paused_prompt = _input_required_prompt(event.result_json)
                    input_required_event = event
                if event.event in {"error", "cancelled"}:
                    stream_failed = True
                    error_event = event
                if event.event == "final":
                    final_event = event
                    continue
                if event.event == "done":
                    done_event = event
                    continue
                if event.event == "input_required":
                    continue
                if event.event not in {"error", "cancelled"}:
                    yield event
            if not paused and not stream_failed:
                recovered_pause = _run(
                    _pending_approval_event(
                        self._core,
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        request_id=request.request_id,
                        next_seq=last_seq + 1,
                    )
                )
                if recovered_pause is not None:
                    paused = True
                    input_required_event = recovered_pause
            if assistant_text.strip() and not paused and not stream_failed:
                _run(
                    self._core.append_message(
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        role="assistant",
                        content=assistant_text,
                        run_id=lease.run_id,
                    )
                )
            if paused:
                if paused_prompt:
                    _run(
                        self._core.append_message(
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            role="assistant",
                            content=paused_prompt,
                            run_id=lease.run_id,
                        )
                    )
                if input_required_event is not None:
                    yield input_required_event
                return
            if not paused:
                transition = self._core.complete if not stream_failed else self._core.fail
                _run(
                    transition(
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        expected_state_version=effective_state_version,
                        expected_lease_generation=lease.lease_generation,
                    )
                )
            if final_event is not None:
                yield final_event
            if stream_failed and error_event is not None:
                yield error_event
            elif done_event is not None:
                yield done_event
        except Exception as exc:
            if not paused:
                _fail_active_run(
                    self._core,
                    run_id=lease.run_id,
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    expected_state_version=effective_state_version,
                    expected_lease_generation=lease.lease_generation,
                )
            context.abort(grpc.StatusCode.INTERNAL, f"assistant resume failed: {exc}")

    def InterpretReport(self, request, context):  # noqa: N802
        features = self._require_features(context)
        if features is None:
            return
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        try:
            events = features.interpret_report(
                request_id=request.request_id,
                run_id=f"report_{request.request_id}",
                state_version=1,
                user_id=lease.user_id,
                space_id=lease.space_id,
                lease_id=lease.lease_id,
                lease_generation=lease.lease_generation,
                expires_at_unix=lease.expires_at_unix,
                report_json=request.report_json,
            )
            yield from _consume_async_stream(
                events,
                should_stop=lambda: not context.is_active(),
            )
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"report interpretation failed: {exc}")

    def GenerateRecommendations(self, request, context):  # noqa: N802
        features = self._require_features(context)
        if features is None:
            return assistant_harness_pb2.GenerateRecommendationsResponse()
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        if not 1 <= request.count <= 5:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "count must be between 1 and 5")
        if not request.knowledge_tags:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "knowledge_tags is required")
        try:
            result = _run(
                features.generate_recommendations(
                    request_id=request.request_id,
                    run_id=f"recommend_{request.request_id}",
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    lease_id=lease.lease_id,
                    lease_generation=lease.lease_generation,
                    expires_at_unix=lease.expires_at_unix,
                    knowledge_tags=list(request.knowledge_tags),
                    count=request.count,
                    source=request.source or "AI",
                )
            )
            return assistant_harness_pb2.GenerateRecommendationsResponse(
                request_id=request.request_id,
                items=[
                    assistant_harness_pb2.RecommendationDraft(
                        question=item.question,
                        answer_text=item.answer_text,
                        knowledge_tags=item.knowledge_tags,
                        reason=item.reason,
                        priority=item.priority,
                    )
                    for item in result.items
                ],
                source=request.source or "AI",
                model="configured",
            )
        except Exception as exc:
            context.abort(
                grpc.StatusCode.UNAVAILABLE,
                f"recommendation generation failed: {exc}",
            )

    def QuickReaderChat(self, request, context):  # noqa: N802
        features = self._require_features(context)
        if features is None:
            return
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        if not request.selected_text.strip() or not request.question.strip():
            context.abort(
                grpc.StatusCode.INVALID_ARGUMENT,
                "selected_text and question are required",
            )
        session_id = request.quick_session_id.strip() or f"quick_{request.request_id}"
        history: list[tuple[str, str]] = []
        scope = SessionScope(
            user_id=lease.user_id,
            space_id=lease.space_id,
            session_id=session_id,
        )
        if self._quick_reader_sessions is not None:
            try:
                document = _run(self._quick_reader_sessions.load(scope))
                if document is not None:
                    raw_messages = document.get("messages", [])
                    if isinstance(raw_messages, list):
                        for item in raw_messages[-20:]:
                            if not isinstance(item, dict):
                                continue
                            role = str(item.get("role") or "")
                            content = str(item.get("content") or "")
                            if role in {"user", "assistant"} and content.strip():
                                history.append((role, content))
            except Exception:
                logger.warning("quick_reader_checkpoint_load_failed", exc_info=True)
        try:
            events = features.quick_reader(
                request_id=request.request_id,
                run_id=f"quick_reader_{request.request_id}",
                state_version=1,
                user_id=lease.user_id,
                space_id=lease.space_id,
                lease_id=lease.lease_id,
                lease_generation=lease.lease_generation,
                expires_at_unix=lease.expires_at_unix,
                material_title=request.material_title,
                selected_text=request.selected_text,
                context_before=request.context_before,
                context_after=request.context_after,
                question=request.question,
                action=request.action,
                history=tuple(history),
            )
            answer = ""
            failed = False
            final_event = None
            done_event = None
            error_event = None
            for event in _consume_async_stream(
                events,
                should_stop=lambda: not context.is_active(),
            ):
                if event.event == "delta" and event.field == "content":
                    answer += event.delta
                if event.event in {"error", "cancelled"}:
                    failed = True
                    error_event = event
                    continue
                if event.event == "start":
                    event = event.model_copy(update={"resource_id": session_id})
                elif event.event == "final":
                    event = event.model_copy(update={"resource_id": session_id})
                    final_event = event
                    continue
                elif event.event == "done":
                    done_event = event
                    continue
                yield event
            if failed:
                if error_event is not None:
                    yield error_event
                return
            if not failed and answer.strip() and self._quick_reader_sessions is not None:
                history.extend(
                    (
                        ("user", request.question),
                        ("assistant", answer),
                    )
                )
                try:
                    _run(
                        self._quick_reader_sessions.save(
                            scope,
                            {
                                "materialId": request.material_id,
                                "materialTitle": request.material_title,
                                "selectedText": request.selected_text,
                                "messages": [
                                    {"role": role, "content": content}
                                    for role, content in history[-20:]
                                ],
                            },
                        )
                    )
                except Exception:
                    context.abort(
                        grpc.StatusCode.UNAVAILABLE,
                        "quick reader session could not be persisted",
                    )
            if final_event is not None:
                try:
                    payload = json.loads(final_event.result_json or "{}")
                except json.JSONDecodeError:
                    payload = {}
                if isinstance(payload, dict):
                    payload["quickSessionId"] = session_id
                    final_event = final_event.model_copy(
                        update={"result_json": json.dumps(payload, ensure_ascii=False)}
                    )
                yield final_event
            if done_event is not None:
                yield done_event
        except Exception as exc:
            context.abort(grpc.StatusCode.INTERNAL, f"quick reader chat failed: {exc}")

    def SaveQuickReaderConversation(self, request, context):  # noqa: N802
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        quick_session_id = request.quick_session_id.strip()
        if not quick_session_id:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "quick_session_id is required")
        if request.space_id.strip() and request.space_id.strip() != lease.space_id:
            context.abort(grpc.StatusCode.PERMISSION_DENIED, "space_id does not match the lease")

        assert self._core is not None
        existing = _run(
            self._core.get_conversation_by_quick_session(
                user_id=lease.user_id,
                space_id=lease.space_id,
                quick_session_id=quick_session_id,
            )
        )
        if existing is not None:
            return _conversation_to_proto(existing)

        if self._quick_reader_sessions is None:
            context.abort(grpc.StatusCode.NOT_FOUND, "quick reader session is unavailable")
        scope = SessionScope(
            user_id=lease.user_id,
            space_id=lease.space_id,
            session_id=quick_session_id,
        )
        document = _run(self._quick_reader_sessions.load(scope))
        if document is None:
            context.abort(grpc.StatusCode.NOT_FOUND, "quick reader session is absent or expired")

        material_title = str(document.get("materialTitle") or "").strip()
        title = request.title.strip() or material_title or "资料阅读对话"
        messages: list[tuple[str, str]] = []
        raw_messages = document.get("messages", [])
        if isinstance(raw_messages, list):
            for item in raw_messages[-20:]:
                if not isinstance(item, dict):
                    continue
                role = str(item.get("role") or "")
                content = str(item.get("content") or "")
                if role in {"user", "assistant"} and content.strip():
                    messages.append((role, content))
        try:
            conversation = _run(
                self._core.save_quick_reader_conversation(
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    quick_session_id=quick_session_id,
                    title=title,
                    messages=tuple(messages),
                )
            )
            return _conversation_to_proto(conversation)
        except Exception as exc:
            existing = _run(
                self._core.get_conversation_by_quick_session(
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    quick_session_id=quick_session_id,
                )
            )
            if existing is not None:
                return _conversation_to_proto(existing)
            context.abort(
                grpc.StatusCode.INTERNAL,
                f"save quick reader conversation failed: {exc}",
            )

    def CorrectText(self, request, context):  # noqa: N802
        features = self._require_features(context)
        if features is None:
            return assistant_harness_pb2.CorrectTextResponse()
        lease = request.lease
        if not _valid_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a complete RunLease is required")
        _require_lease_claims(context, lease)
        raw_text = request.raw_text.strip()
        if not raw_text:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "raw_text is required")
        text_kind = _TEXT_KINDS.get(request.text_kind)
        if text_kind is None:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "text_kind is required")
        try:
            corrected = _run(
                features.correct_text(
                    request_id=request.request_id,
                    run_id=f"correct_text_{request.request_id}",
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    lease_id=lease.lease_id,
                    lease_generation=lease.lease_generation,
                    expires_at_unix=lease.expires_at_unix,
                    raw_text=raw_text,
                    source_record_id=request.source_record_id,
                    text_kind=text_kind,
                )
            )
            return assistant_harness_pb2.CorrectTextResponse(
                raw_text=raw_text,
                corrected_text=corrected.corrected_text,
                corrections=[
                    assistant_harness_pb2.TextCorrection(
                        from_text=item.from_text,
                        to_text=item.to_text,
                        type=_CORRECTION_TYPES[item.type],
                    )
                    for item in corrected.corrections
                ],
                confidence=corrected.confidence,
                source=assistant_harness_pb2.CORRECTION_SOURCE_SERVER_HARNESS,
                needs_confirmation=corrected.needs_confirmation,
            )
        except Exception as exc:
            context.abort(grpc.StatusCode.UNAVAILABLE, f"text correction failed: {exc}")

    def _require_features(self, context) -> AssistantFeatureRunner | None:
        if self._features is None:
            context.abort(grpc.StatusCode.UNAVAILABLE, "assistant model runtime is unavailable")
            return None
        return self._features


def _run(coroutine):
    return run_async(coroutine)


def _consume_async_stream(
    events: AsyncIterator[DomainHarnessEvent],
    *,
    should_stop: Callable[[], bool] | None = None,
) -> Iterator[assistant_harness_pb2.HarnessEvent]:
    items: queue.Queue[Any] = queue.Queue()
    stop_event = threading.Event()

    def consume() -> None:
        try:
            run_async(_collect_stream(events, items, stop_event))
        except Exception as exc:
            items.put(exc)
        finally:
            items.put(_STREAM_END)

    worker = threading.Thread(target=consume, name="assistant-grpc-stream", daemon=True)
    worker.start()
    while True:
        try:
            item = items.get(timeout=0.1)
        except queue.Empty:
            if should_stop is not None and should_stop():
                stop_event.set()
            continue
        if item is _STREAM_END:
            return
        if isinstance(item, Exception):
            raise item
        yield _to_proto_event(item)


async def _collect_stream(
    events: AsyncIterator[DomainHarnessEvent],
    items: queue.Queue[Any],
    stop_event: threading.Event,
) -> None:
    async def collect() -> None:
        async for event in events:
            items.put(event)

    task = asyncio.create_task(collect())
    try:
        while not task.done():
            if stop_event.is_set():
                task.cancel()
                with suppress(asyncio.CancelledError):
                    await task
                return
            await asyncio.sleep(0.05)
        await task
    finally:
        if not task.done():
            task.cancel()


def _to_proto_event(event: DomainHarnessEvent) -> assistant_harness_pb2.HarnessEvent:
    return assistant_harness_pb2.HarnessEvent(
        event=event.event,
        request_id=event.request_id,
        run_id=event.run_id,
        stage=event.stage,
        field=event.field,
        delta=event.delta,
        seq=event.seq,
        error_code=event.error_code,
        error_message=event.error_message,
        result_json=event.result_json,
        resource_id=event.resource_id,
        state_version=event.state_version,
    )


def _input_required_prompt(result_json: str) -> str:
    try:
        payload = json.loads(result_json or "{}")
    except json.JSONDecodeError:
        return ""
    if not isinstance(payload, dict) or payload.get("kind") != "INPUT":
        return ""
    return str(payload.get("prompt") or "").strip()


def _fail_active_run(
    core: AssistantHarnessCore,
    *,
    run_id: str,
    conversation_id: str,
    user_id: str,
    space_id: str,
    expected_state_version: int,
    expected_lease_generation: int,
) -> None:
    try:
        _run(
            core.fail(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
                expected_state_version=expected_state_version,
                expected_lease_generation=expected_lease_generation,
            )
        )
    except Exception:
        logger.warning("assistant_run_failure_transition_failed", exc_info=True)


def _valid_lease(lease) -> bool:
    return bool(
        lease
        and lease.run_id.strip()
        and lease.lease_id.strip()
        and lease.lease_generation > 0
        and lease.user_id.strip()
        and lease.space_id.strip()
        and (lease.expires_at_unix <= 0 or lease.expires_at_unix > int(time.time()))
    )


def _require_lease_claims(context, lease) -> None:
    verified = verified_internal_claims(context)
    if verified is None:
        context.abort(grpc.StatusCode.UNAUTHENTICATED, "verified internal claims are unavailable")
    claims = verified if isinstance(verified, dict) else asdict(verified)
    expected = {
        "uid": lease.user_id,
        "sid": lease.space_id,
        "cid": lease.conversation_id,
        "rid": lease.run_id,
        "lid": lease.lease_id,
        "gen": lease.lease_generation,
    }
    mismatch_keys = sorted(key for key, value in expected.items() if claims.get(key) != value)
    if mismatch_keys:
        context.abort(
            grpc.StatusCode.PERMISSION_DENIED,
            "run lease does not match delegated claims: " + ",".join(mismatch_keys),
        )


def _require_identity_claims(context, lease) -> None:
    verified = verified_internal_claims(context)
    if verified is None:
        context.abort(
            grpc.StatusCode.UNAUTHENTICATED,
            "verified internal claims are unavailable",
        )
    claims = verified if isinstance(verified, dict) else asdict(verified)
    mismatch_keys = [
        key
        for key, value in (("uid", lease.user_id), ("sid", lease.space_id))
        if claims.get(key) != value
    ]
    if mismatch_keys:
        context.abort(
            grpc.StatusCode.PERMISSION_DENIED,
            "identity lease does not match delegated claims: "
            + ",".join(mismatch_keys)
            + "; claim_keys="
            + ",".join(sorted(claims)),
        )


def _valid_identity_lease(lease) -> bool:
    return bool(lease and lease.user_id.strip() and lease.space_id.strip())


def _require_requested_space(context, requested: str, lease_space_id: str) -> None:
    value = requested.strip()
    if value and value != lease_space_id:
        context.abort(
            grpc.StatusCode.PERMISSION_DENIED,
            "requested space does not match the lease",
        )


async def _pending_approval_event(
    core: AssistantHarnessCore,
    *,
    run_id: str,
    conversation_id: str,
    user_id: str,
    space_id: str,
    request_id: str,
    next_seq: int,
):
    run = await core.get_run(
        run_id,
        conversation_id=conversation_id,
        user_id=user_id,
        space_id=space_id,
    )
    if run is None or run.status is not RunStatus.WAITING_APPROVAL:
        return None
    pending = await core.latest_pending_action(run_id)
    if pending is None or pending.status is not PendingActionStatus.PENDING:
        return None
    payload = {
        "kind": "APPROVAL",
        "toolName": pending.tool_name,
        "preview": pending.preview,
        "sequenceNo": pending.sequence_no,
        "expiresAt": pending.expires_at.isoformat(),
    }
    return assistant_harness_pb2.HarnessEvent(
        event="input_required",
        request_id=request_id,
        run_id=run_id,
        seq=max(1, next_seq),
        stage="approval",
        result_json=json.dumps(payload, ensure_ascii=False),
        state_version=run.state_version,
    )


def _conversation_to_proto(
    conversation,
) -> assistant_harness_pb2.Conversation:
    state = conversation.state_for(None)
    return assistant_harness_pb2.Conversation(
        id=conversation.conversation_id,
        space_id=conversation.space_id,
        title=conversation.title or "",
        state=_STATES.get(state, 0),
        active_run_id=conversation.active_run_id or "",
        last_run_id=conversation.last_run_id or "",
        last_message_at=_timestamp(conversation.last_message_at),
        created_at=_timestamp(conversation.created_at),
        updated_at=_timestamp(conversation.updated_at),
    )


def _message_to_proto(message: MessageRecord) -> assistant_harness_pb2.ConversationMessage:
    return assistant_harness_pb2.ConversationMessage(
        id=message.message_id,
        conversation_id=message.conversation_id,
        role=message.role,
        content=message.content,
        run_id=message.run_id or "",
        created_at=_timestamp(message.created_at),
    )


def _timestamp(value) -> str:
    """Render model timestamps as canonical UTC strings ending in Z."""
    if value is None:
        return ""
    value = value.replace(tzinfo=UTC) if value.tzinfo is None else value.astimezone(UTC)
    return value.isoformat().replace("+00:00", "Z")


def _final_content(result_json: str, fallback: str) -> str:
    try:
        value = json.loads(result_json)
    except json.JSONDecodeError:
        return fallback
    if isinstance(value, dict):
        content = value.get("content")
        if isinstance(content, str) and content.strip():
            return content
    return fallback


def _metadata_value(context, key: str, default: str) -> str:
    metadata = dict(context.invocation_metadata())
    return metadata.get(key) or default


