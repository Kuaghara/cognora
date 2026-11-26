"""AssistantHarnessService gRPC adapter."""

from __future__ import annotations

import hashlib
import json
import logging
import time
from collections.abc import AsyncIterator, Callable, Iterator
from dataclasses import asdict
from datetime import UTC

import grpc
from pydantic import ValidationError

from app.assistant import (
    ApprovalDecision,
    ApprovalSubmission,
    AssistantHarnessCore,
    CheckpointEnvelope,
    ConversationState,
    InputKind,
    MessageRecord,
    PendingActionStatus,
    ResolveTurnCommand,
    RunStatus,
    TurnAction,
    WaitingKind,
)
from app.assistant.errors import AssistantDomainError, CheckpointError
from app.assistant.runtime import AssistantFeatureRunner
from app.async_runtime import AsyncStreamBridge, AsyncStreamCancelledError, run_async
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
_ASSISTANT_TERMINAL_EVENTS = frozenset({"done", "input_required", "error", "cancelled"})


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
        lease = request.lease
        if not _valid_identity_lease(lease):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "a valid identity lease is required")
        _require_identity_claims(context, lease)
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
            pending_approval = None
            pending_input_prompt = ""
            pending_input_expires_at = ""
            if conversation.active_run_id:
                active_run = _run(
                    self._core.get_run(
                        conversation.active_run_id,
                        conversation_id=conversation.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                    )
                )
                if active_run is not None:
                    if active_run.status is RunStatus.WAITING_APPROVAL:
                        pending = _run(self._core.latest_pending_action(active_run.run_id))
                        if pending is not None:
                            pending_approval = assistant_harness_pb2.PendingApproval(
                                run_id=active_run.run_id,
                                sequence_no=pending.sequence_no,
                                tool_name=pending.tool_name,
                                prompt=_approval_prompt_for_tool(pending.tool_name),
                                preview_json=json.dumps(
                                    pending.preview, ensure_ascii=False
                                ),
                                expires_at=_timestamp(pending.expires_at),
                                actions=["APPROVE", "REJECT"],
                            )
                    elif active_run.status is RunStatus.WAITING_INPUT:
                        try:
                            pending_input_prompt = _run(
                                self._core.continuation_prompt(
                                    run_id=active_run.run_id,
                                    conversation_id=conversation.conversation_id,
                                    user_id=lease.user_id,
                                    space_id=lease.space_id,
                                )
                            )
                        except Exception:
                            pending_input_prompt = ""
                        pending_input_expires_at = _timestamp(active_run.waiting_deadline)
            return _conversation_to_proto(
                conversation,
                pending_approval=pending_approval,
                pending_input_prompt=pending_input_prompt,
                pending_input_expires_at=pending_input_expires_at,
            )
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
        user_message_persisted = False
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
            user_message_persisted = True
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
            source_terminal = None
            protocol_error = None
            last_seq = 0
            try:
                for event in _consume_async_stream(
                    events,
                    should_stop=lambda: not context.is_active(),
                ):
                    last_seq = event.seq
                    if event.event in _ASSISTANT_TERMINAL_EVENTS:
                        if source_terminal is not None:
                            protocol_error = _stream_terminal_error_event(
                                request_id=request.request_id,
                                run_id=lease.run_id,
                                seq=last_seq + 1,
                                state_version=max(1, request.expected_state_version),
                                code="STREAM_PROTOCOL_ERROR",
                                message="assistant stream emitted more than one terminal event",
                            )
                            break
                        source_terminal = event.event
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
            except AsyncStreamCancelledError:
                _cancel_active_run(
                    self._core,
                    run_id=lease.run_id,
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    expected_state_version=max(1, request.expected_state_version),
                    expected_lease_generation=lease.lease_generation,
                )
                yield _to_proto_event(
                    _stream_cancelled_event(
                        request_id=request.request_id,
                        run_id=lease.run_id,
                        seq=last_seq + 1,
                        state_version=max(1, request.expected_state_version),
                    )
                )
                return
            if protocol_error is None and source_terminal is None:
                protocol_error = _stream_terminal_error_event(
                    request_id=request.request_id,
                    run_id=lease.run_id,
                    seq=last_seq + 1,
                    state_version=max(1, request.expected_state_version),
                    code="STREAM_EOF",
                    message="assistant stream ended without a terminal event",
                )
            if (
                protocol_error is None
                and source_terminal == "done"
                and final_event is None
            ):
                protocol_error = _stream_terminal_error_event(
                    request_id=request.request_id,
                    run_id=lease.run_id,
                    seq=last_seq + 1,
                    state_version=max(1, request.expected_state_version),
                    code="STREAM_PROTOCOL_ERROR",
                    message="assistant done event was emitted before a final result",
                )
            if protocol_error is not None:
                stream_failed = True
                error_event = protocol_error
                done_event = None
                paused = False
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
                if stream_failed and error_event is not None:
                    if error_event.event == "cancelled":
                        _cancel_active_run(
                            self._core,
                            run_id=lease.run_id,
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            expected_state_version=max(1, request.expected_state_version),
                            expected_lease_generation=lease.lease_generation,
                        )
                    else:
                        _fail_active_run(
                            self._core,
                            run_id=lease.run_id,
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            expected_state_version=max(1, request.expected_state_version),
                            expected_lease_generation=lease.lease_generation,
                        )
                else:
                    _run(
                        self._core.complete(
                            run_id=lease.run_id,
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            expected_state_version=max(1, request.expected_state_version),
                            expected_lease_generation=lease.lease_generation,
                        )
                    )
            if not stream_failed and final_event is not None:
                yield final_event
            if stream_failed and error_event is not None:
                yield error_event
            elif done_event is not None:
                yield done_event
        except grpc.RpcError:
            raise
        except Exception as exc:
            if user_message_persisted and not paused:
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
        prompt_continuation = _run(
            self._core.continuation_prompt(
                run_id=lease.run_id,
                conversation_id=request.conversation_id,
                user_id=lease.user_id,
                space_id=lease.space_id,
            )
        )
        decision = _DECISIONS.get(request.decision, "")
        if request.decision not in _DECISIONS and not request.content.strip():
            context.abort(
                grpc.StatusCode.INVALID_ARGUMENT,
                "resume requires content or a supported decision",
            )
        paused = False
        user_message_persisted = False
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
            try:
                checkpoint = _run(
                    self._core.load_checkpoint_for_run(
                        run_id=lease.run_id,
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                    )
                )
            except (AssistantDomainError, CheckpointError) as exc:
                context.abort(
                    grpc.StatusCode.FAILED_PRECONDITION,
                    f"resume checkpoint is unavailable: {exc}",
                )
            checkpoint_stage = checkpoint.stage if checkpoint is not None else ""
            expected_stages = (
                {"WAITING_APPROVAL", "APPROVAL_DECIDED"}
                if request.decision
                in {
                    assistant_harness_pb2.RESUME_DECISION_APPROVED,
                    assistant_harness_pb2.RESUME_DECISION_REJECTED,
                }
                else {"WAITING_INPUT"}
                if not request.decision
                else set()
            )
            if checkpoint is None or (
                expected_stages and checkpoint_stage not in expected_stages
            ):
                context.abort(
                    grpc.StatusCode.FAILED_PRECONDITION,
                    "resume checkpoint does not match the waiting state",
                )
            checkpoint_history = _checkpoint_history(checkpoint)
            if checkpoint_history:
                history = checkpoint_history
            checkpoint_objective = _checkpoint_text(checkpoint, "objective")
            current_input = request.content.strip()
            if current_input:
                _run(
                    self._core.append_message(
                        conversation_id=request.conversation_id,
                        user_id=lease.user_id,
                        space_id=lease.space_id,
                        role="user",
                        content=current_input,
                        run_id=lease.run_id,
                    )
                )
                user_message_persisted = True
                history = _history_without_trailing_user_input(history, current_input)
            resume_content = current_input
            if checkpoint_stage == "WAITING_INPUT":
                continuation_parts = [
                    f"原始任务：{checkpoint_objective}" if checkpoint_objective else "",
                    f"暂停时向用户提出的问题：{prompt_continuation}" if prompt_continuation else "",
                    f"用户补充：{current_input}",
                ]
                resume_content = "\n".join(part for part in continuation_parts if part)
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
                    if not _approval_checkpoint_matches(checkpoint, pending):
                        context.abort(
                            grpc.StatusCode.FAILED_PRECONDITION,
                            "approval checkpoint does not match the pending action",
                        )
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
                resume_input=current_input,
            )
            assistant_text = ""
            paused_prompt = ""
            stream_failed = False
            final_event = None
            done_event = None
            error_event = None
            input_required_event = None
            source_terminal = None
            protocol_error = None
            last_seq = 0
            try:
                for event in _consume_async_stream(
                    events,
                    should_stop=lambda: not context.is_active(),
                ):
                    last_seq = event.seq
                    if event.event in _ASSISTANT_TERMINAL_EVENTS:
                        if source_terminal is not None:
                            protocol_error = _stream_terminal_error_event(
                                request_id=request.request_id,
                                run_id=lease.run_id,
                                seq=last_seq + 1,
                                state_version=effective_state_version,
                                code="STREAM_PROTOCOL_ERROR",
                                message="assistant stream emitted more than one terminal event",
                            )
                            break
                        source_terminal = event.event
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
            except AsyncStreamCancelledError:
                _cancel_active_run(
                    self._core,
                    run_id=lease.run_id,
                    conversation_id=request.conversation_id,
                    user_id=lease.user_id,
                    space_id=lease.space_id,
                    expected_state_version=effective_state_version,
                    expected_lease_generation=lease.lease_generation,
                )
                yield _to_proto_event(
                    _stream_cancelled_event(
                        request_id=request.request_id,
                        run_id=lease.run_id,
                        seq=last_seq + 1,
                        state_version=effective_state_version,
                    )
                )
                return
            if protocol_error is None and source_terminal is None:
                protocol_error = _stream_terminal_error_event(
                    request_id=request.request_id,
                    run_id=lease.run_id,
                    seq=last_seq + 1,
                    state_version=effective_state_version,
                    code="STREAM_EOF",
                    message="assistant stream ended without a terminal event",
                )
            if (
                protocol_error is None
                and source_terminal == "done"
                and final_event is None
            ):
                protocol_error = _stream_terminal_error_event(
                    request_id=request.request_id,
                    run_id=lease.run_id,
                    seq=last_seq + 1,
                    state_version=effective_state_version,
                    code="STREAM_PROTOCOL_ERROR",
                    message="assistant done event was emitted before a final result",
                )
            if protocol_error is not None:
                stream_failed = True
                error_event = protocol_error
                done_event = None
                paused = False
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
                if stream_failed and error_event is not None:
                    if error_event.event == "cancelled":
                        _cancel_active_run(
                            self._core,
                            run_id=lease.run_id,
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            expected_state_version=effective_state_version,
                            expected_lease_generation=lease.lease_generation,
                        )
                    else:
                        _fail_active_run(
                            self._core,
                            run_id=lease.run_id,
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            expected_state_version=effective_state_version,
                            expected_lease_generation=lease.lease_generation,
                        )
                else:
                    _run(
                        self._core.complete(
                            run_id=lease.run_id,
                            conversation_id=request.conversation_id,
                            user_id=lease.user_id,
                            space_id=lease.space_id,
                            expected_state_version=effective_state_version,
                            expected_lease_generation=lease.lease_generation,
                        )
                    )
            if not stream_failed and final_event is not None:
                yield final_event
            if stream_failed and error_event is not None:
                yield error_event
            elif done_event is not None:
                yield done_event
        except grpc.RpcError:
            raise
        except Exception as exc:
            if user_message_persisted and not paused:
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
            yield from _consume_validated_async_stream(
                events,
                request_id=request.request_id,
                run_id=f"report_{request.request_id}",
                state_version=1,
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
            for event in _consume_validated_async_stream(
                events,
                request_id=request.request_id,
                run_id=f"quick_reader_{request.request_id}",
                state_version=1,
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
                    excerpt = request.selected_text.strip()
                    if len(excerpt) > 120:
                        excerpt = excerpt[:120] + "…"
                    payload["citations"] = [
                        {
                            "materialId": request.material_id,
                            "materialTitle": request.material_title,
                            "anchor": getattr(request, "anchor", ""),
                            "excerpt": excerpt,
                        }
                    ]
                    payload["actions"] = ["SAVE_CONVERSATION", "CREATE_RECITATION"]
                    final_event = final_event.model_copy(
                        update={"result_json": json.dumps(payload, ensure_ascii=False)}
                    )
                yield final_event
            if done_event is not None:
                yield done_event
        except grpc.RpcError:
            raise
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
    bridge = AsyncStreamBridge(
        lambda: events,
        thread_name="assistant-grpc-stream",
    )
    for event in bridge.iter_until(should_stop):
        yield _to_proto_event(event)


def _consume_validated_async_stream(
    events: AsyncIterator[DomainHarnessEvent],
    *,
    request_id: str,
    run_id: str,
    state_version: int,
    should_stop: Callable[[], bool] | None = None,
) -> Iterator[assistant_harness_pb2.HarnessEvent]:
    """Forward one terminal event or synthesize an explicit EOF failure."""

    terminal: str | None = None
    last_seq = 0
    try:
        for event in _consume_async_stream(events, should_stop=should_stop):
            if terminal is not None:
                raise RuntimeError("assistant stream emitted a second terminal event")
            last_seq = max(last_seq, event.seq)
            yield event
            if event.event in _ASSISTANT_TERMINAL_EVENTS:
                terminal = event.event
                return
    except AsyncStreamCancelledError:
        if terminal is None:
            yield _to_proto_event(
                _stream_cancelled_event(
                    request_id=request_id,
                    run_id=run_id,
                    seq=last_seq + 1,
                    state_version=state_version,
                )
            )
        return
    if terminal is None:
        yield _to_proto_event(
            _stream_terminal_error_event(
                request_id=request_id,
                run_id=run_id,
                seq=last_seq + 1,
                state_version=state_version,
                code="STREAM_EOF",
                message="assistant stream ended without a terminal event",
            )
        )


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


def _checkpoint_history(
    checkpoint: CheckpointEnvelope | None,
) -> tuple[tuple[str, str], ...]:
    if checkpoint is None:
        return ()
    raw = checkpoint.payload.get("history")
    if not isinstance(raw, list):
        return ()
    history: list[tuple[str, str]] = []
    for item in raw[-20:]:
        if not isinstance(item, dict):
            continue
        role = str(item.get("role") or "")
        content = str(item.get("content") or "")
        if role in {"user", "assistant", "system"} and content.strip():
            history.append((role, content))
    return tuple(history)


def _checkpoint_text(
    checkpoint: CheckpointEnvelope | None,
    key: str,
) -> str:
    if checkpoint is None:
        return ""
    return str(checkpoint.payload.get(key) or "").strip()


def _approval_checkpoint_matches(checkpoint: CheckpointEnvelope, pending) -> bool:
    payload = checkpoint.payload
    if str(payload.get("toolName") or "") != pending.tool_name:
        return False
    if int(payload.get("sequenceNo") or 0) != pending.sequence_no:
        return False
    stored_hash = str(payload.get("argumentsHash") or "")
    if stored_hash and stored_hash != pending.args_hash:
        return False
    if "arguments" in payload and payload.get("arguments") != pending.arguments:
        return False
    calculated_hash = hashlib.sha256(
        json.dumps(
            pending.arguments,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
    ).hexdigest()
    return calculated_hash == pending.args_hash


def _stream_cancelled_event(
    *,
    request_id: str,
    run_id: str,
    seq: int,
    state_version: int,
) -> DomainHarnessEvent:
    return DomainHarnessEvent(
        event="cancelled",
        request_id=request_id,
        run_id=run_id,
        seq=max(1, seq),
        state_version=max(1, state_version),
    )


def _history_without_trailing_user_input(
    history: tuple[tuple[str, str], ...],
    content: str,
) -> tuple[tuple[str, str], ...]:
    """Keep the just-persisted resume input out of the model context.

    The grpc adapter persists the new user message before invoking the resume
    stream. The message is then supplied exactly once as ``resume_content``.
    A summary/context loader may still return that freshly persisted tail from
    the database, so strip only the matching trailing user message here.
    """

    expected = content.strip()
    if not expected:
        return history
    items = list(history)
    while items and not items[-1][1].strip():
        items.pop()
    if items and items[-1][0] == "user" and items[-1][1].strip() == expected:
        items.pop()
    return tuple(items)


def _stream_terminal_error_event(
    *,
    request_id: str,
    run_id: str,
    seq: int,
    state_version: int,
    code: str,
    message: str,
) -> DomainHarnessEvent:
    return DomainHarnessEvent(
        event="error",
        request_id=request_id,
        run_id=run_id,
        seq=max(1, seq),
        error_code=code,
        error_message=message,
        state_version=max(1, state_version),
    )


def _cancel_active_run(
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
            core.cancel(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
                expected_state_version=expected_state_version,
                expected_lease_generation=expected_lease_generation,
            )
        )
    except Exception:
        logger.warning("assistant_run_cancel_transition_failed", exc_info=True)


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


def _approval_prompt_for_tool(tool_name: str) -> str:
    prompts = {
        "plan_generate": "请确认是否按预览创建学习计划。",
        "plan_delete_preview": "请确认是否删除该学习计划。",
    }
    return prompts.get(tool_name, f"请确认是否继续执行 {tool_name} 操作。")


def _conversation_to_proto(
    conversation,
    *,
    pending_approval: assistant_harness_pb2.PendingApproval | None = None,
    pending_input_prompt: str = "",
    pending_input_expires_at: str = "",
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
        pending_approval=pending_approval,
        pending_input_prompt=pending_input_prompt or "",
        pending_input_expires_at=pending_input_expires_at or "",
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


