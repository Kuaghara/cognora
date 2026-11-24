"""Pure Assistant Harness orchestration over injected persistence and checkpoint stores."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator, Callable
from contextlib import asynccontextmanager
from datetime import UTC, datetime, timedelta
from typing import Any
from uuid import uuid4

from pydantic import ValidationError

from app.assistant.checkpoint import CheckpointEnvelope, CheckpointStore
from app.assistant.errors import (
    CheckpointCorruptError,
    CheckpointError,
    CheckpointStateMismatchError,
    ConversationNotFoundError,
    InvalidTurnInputError,
    LeaseGenerationConflictError,
    PendingActionExpiredError,
    PendingActionNotFoundError,
    PendingActionStateError,
    RunExpiredError,
    RunNotFoundError,
    StateVersionConflictError,
)
from app.assistant.fakes import InMemoryAssistantRepository
from app.assistant.models import (
    TERMINAL_RUN_STATUSES,
    ActorType,
    ApprovalDecision,
    ConversationRecord,
    ConversationState,
    InputKind,
    MessageRecord,
    PendingAction,
    PendingActionStatus,
    ResolveTurnCommand,
    RunRecord,
    RunStatus,
    RunTransition,
    RunTurnRecord,
    ToolInvocationRecord,
    ToolRunRequest,
    TurnAction,
    TurnPlan,
    WaitingKind,
    conversation_state_for,
)
from app.assistant.repository import AssistantRepository
from app.assistant.state_machine import RunStateMachine, StateTransitionResult
from app.assistant.summary import ConversationContextView, ConversationSummaryService
from app.assistant.tools import ToolPreparation, ToolRegistry, default_tool_registry
from app.redis_state import ConversationLockStore, RedisStateError, RunScope

logger = logging.getLogger(__name__)


def _utc_now() -> datetime:
    return datetime.now(UTC)


def _new_run_id() -> str:
    return f"run_{uuid4().hex}"


def _new_conversation_id() -> str:
    return f"conv_{uuid4().hex}"


def _new_message_id() -> str:
    return f"msg_{uuid4().hex}"


def _new_lease_id() -> str:
    return f"lease_{uuid4().hex}"


def _new_tool_invocation_id() -> str:
    return f"tool_{uuid4().hex}"


class AssistantHarnessCore:
    """Run lifecycle, ResolveTurn, approval, and checkpoint-safe tool preparation."""

    def __init__(
        self,
        repository: AssistantRepository | None = None,
        *,
        checkpoints: CheckpointStore,
        tools: ToolRegistry | None = None,
        state_machine: RunStateMachine | None = None,
        conversation_locks: ConversationLockStore | None = None,
        summaries: ConversationSummaryService | None = None,
        clock: Callable[[], datetime] = _utc_now,
        run_id_factory: Callable[[], str] = _new_run_id,
    ) -> None:
        self._repository = repository or InMemoryAssistantRepository()
        self._checkpoints = checkpoints
        self._tools = tools or default_tool_registry()
        self._state_machine = state_machine or RunStateMachine()
        self._conversation_locks = conversation_locks
        self._summaries = summaries
        self._lock_owner_id = f"assistant-{uuid4().hex[:16]}"
        self._clock = clock
        self._run_id_factory = run_id_factory

    @property
    def tools(self) -> ToolRegistry:
        return self._tools

    async def recover_stale_runs(
        self,
        *,
        now: datetime | None = None,
        limit: int = 1000,
    ) -> int:
        """Fence Runs left active by a previous process.

        A RUNNING Run with a durable checkpoint becomes INTERRUPTED so the user
        can resume. Runs without a checkpoint and half-finished RECOVERING Runs
        are failed explicitly instead of leaving the conversation permanently
        busy.
        """

        recovered = 0
        timestamp = now or self._clock()
        runs = await self._repository.list_runs_by_status(
            (RunStatus.RUNNING.value, RunStatus.RECOVERING.value),
            limit=limit,
        )
        for run in runs:
            try:
                async with self._conversation_lock(run.conversation_id):
                    current = await self._repository.get_run(
                        run.run_id,
                        conversation_id=run.conversation_id,
                        user_id=run.user_id,
                        space_id=run.space_id,
                    )
                    if current is None or current.status not in {
                        RunStatus.RUNNING,
                        RunStatus.RECOVERING,
                    }:
                        continue
                    checkpoint = await self._repository.get_run_checkpoint(current.run_id)
                    target = (
                        RunStatus.INTERRUPTED
                        if current.status is RunStatus.RUNNING and checkpoint is not None
                        else RunStatus.FAILED
                    )
                    result = self._state_machine.transition(
                        current,
                        target,
                        expected_state_version=current.state_version,
                        expected_lease_generation=current.lease_generation,
                        event_type="SERVICE_RESTART_RECOVERY",
                        actor_type=ActorType.SYSTEM,
                        reason_code="PROCESS_RESTART",
                        now=timestamp,
                        terminal_code=("PROCESS_RESTART" if target is RunStatus.FAILED else None),
                    )
                    await self._commit_transition(
                        result,
                        expected=current,
                        terminal=target is RunStatus.FAILED,
                    )
                    recovered += 1
            except Exception:
                logger.warning(
                    "assistant_stale_run_recovery_failed run_id=%s",
                    run.run_id,
                    exc_info=True,
                )
        return recovered

    async def create_conversation(
        self,
        *,
        user_id: str,
        space_id: str,
        title: str | None = None,
        source_quick_session_id: str | None = None,
    ) -> ConversationRecord:
        now = self._clock()
        conversation = ConversationRecord(
            conversation_id=_new_conversation_id(),
            user_id=user_id,
            space_id=space_id,
            title=title.strip() if title and title.strip() else None,
            source_quick_session_id=(
                source_quick_session_id.strip()
                if source_quick_session_id and source_quick_session_id.strip()
                else None
            ),
            created_at=now,
            updated_at=now,
        )
        await self._repository.create_conversation(conversation)
        return conversation

    async def list_conversations(
        self,
        *,
        user_id: str,
        space_id: str,
        limit: int = 20,
        cursor: str | None = None,
    ) -> tuple[list[ConversationRecord], str | None]:
        if limit < 1 or limit > 100:
            raise InvalidTurnInputError("conversation page limit must be between 1 and 100")
        return await self._repository.list_conversations(
            user_id,
            space_id,
            limit=limit,
            cursor=cursor,
        )

    async def get_conversation_record(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> ConversationRecord:
        conversation = await self._repository.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        return conversation

    async def load_chat_context(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
        fallback_history: tuple[tuple[str, str], ...] = (),
    ) -> ConversationContextView:
        if self._summaries is None:
            return ConversationContextView(summary=None, messages=fallback_history)
        return await self._summaries.load_context(
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
            fallback_history=fallback_history,
        )

    async def get_conversation_by_quick_session(
        self,
        *,
        user_id: str,
        space_id: str,
        quick_session_id: str,
    ) -> ConversationRecord | None:
        return await self._repository.get_conversation_by_quick_session(
            user_id,
            space_id,
            quick_session_id,
        )

    async def save_quick_reader_conversation(
        self,
        *,
        user_id: str,
        space_id: str,
        quick_session_id: str,
        title: str | None,
        messages: tuple[tuple[str, str], ...],
    ) -> ConversationRecord:
        existing = await self._repository.get_conversation_by_quick_session(
            user_id,
            space_id,
            quick_session_id,
        )
        if existing is not None:
            return existing
        now = self._clock()
        conversation = ConversationRecord(
            conversation_id=_new_conversation_id(),
            user_id=user_id,
            space_id=space_id,
            title=title.strip() if title and title.strip() else None,
            source_quick_session_id=quick_session_id,
            created_at=now,
            updated_at=now,
        )
        records: list[MessageRecord] = []
        for index, (role, content) in enumerate(messages[-20:]):
            normalized = content.strip()
            if role not in {"user", "assistant"} or not normalized:
                continue
            records.append(
                MessageRecord(
                    message_id=_new_message_id(),
                    conversation_id=conversation.conversation_id,
                    user_id=user_id,
                    role=role,
                    content=normalized,
                    run_id=None,
                    created_at=now + timedelta(microseconds=index),
                )
            )
        try:
            await self._repository.create_conversation_with_messages(
                conversation,
                tuple(records),
            )
        except ValueError:
            existing = await self._repository.get_conversation_by_quick_session(
                user_id,
                space_id,
                quick_session_id,
            )
            if existing is None:
                raise
            return existing
        if records:
            conversation = conversation.model_copy(
                update={"last_message_at": records[-1].created_at}
            )
        return conversation

    async def rename_conversation(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
        title: str,
    ) -> ConversationRecord:
        title = title.strip()
        if not title or len(title) > 255:
            raise InvalidTurnInputError("conversation title must contain 1 to 255 characters")
        conversation = await self._repository.rename_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
            title=title,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        return conversation

    async def delete_conversation(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> bool:
        deleted = await self._repository.delete_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if not deleted:
            raise ConversationNotFoundError("conversation was not found")
        return True

    async def list_messages(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
        limit: int = 20,
        before: str | None = None,
    ) -> tuple[list[MessageRecord], str | None]:
        if limit < 1 or limit > 100:
            raise InvalidTurnInputError("message page limit must be between 1 and 100")
        return await self._repository.list_messages(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
            limit=limit,
            before=before,
        )

    async def append_message(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
        role: str,
        content: str,
        run_id: str | None,
    ) -> MessageRecord:
        if role not in {"user", "assistant", "system"}:
            raise InvalidTurnInputError("message role is invalid")
        content = content.strip()
        if not content:
            raise InvalidTurnInputError("message content is required")
        conversation = await self._repository.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        message = MessageRecord(
            message_id=_new_message_id(),
            conversation_id=conversation_id,
            user_id=user_id,
            role=role,
            content=content,
            run_id=run_id,
            created_at=self._clock(),
        )
        await self._repository.append_message(message)
        return message

    async def latest_pending_action(self, run_id: str) -> PendingAction | None:
        return await self._repository.get_latest_pending_action(run_id)

    async def continuation_prompt(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> str:
        run = await self.get_run(
            run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if run is None:
            return ""
        checkpoint = await self._load_checkpoint(run)
        return str(checkpoint.payload.get("prompt") or "").strip()

    async def get_run(
        self,
        run_id: str,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> RunRecord | None:
        return await self._repository.get_run(
            run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
        )

    async def resolve_turn(self, command: ResolveTurnCommand) -> TurnPlan:
        now = self._clock()
        async with self._conversation_lock(command.conversation_id):
            conversation = await self._require_conversation(command)
            duplicate = await self._duplicate_message_plan(command)
            if duplicate is not None:
                return duplicate
            run: RunRecord | None = None
            if conversation.active_run_id is not None:
                run = await self._repository.get_run(
                    conversation.active_run_id,
                    conversation_id=command.conversation_id,
                    user_id=command.user_id,
                    space_id=command.space_id,
                )
                if run is None:
                    await self._repository.clear_active_run(
                        conversation.conversation_id,
                        run_id=conversation.active_run_id,
                        expected_active_run_id=conversation.active_run_id,
                    )
                    conversation = await self._require_conversation(command)
                elif run.status in TERMINAL_RUN_STATUSES:
                    await self._repository.clear_active_run(
                        conversation.conversation_id,
                        run_id=run.run_id,
                        expected_active_run_id=run.run_id,
                    )
                    conversation = await self._require_conversation(command)
                    run = None
                elif (
                    run.status in {RunStatus.WAITING_INPUT, RunStatus.WAITING_APPROVAL}
                    and run.waiting_deadline is not None
                    and run.waiting_deadline <= now
                ):
                    await self._expire_locked(run, now=now)
                    if command.input_kind is InputKind.APPROVAL:
                        raise RunExpiredError(f"run {run.run_id} has expired")
                    conversation = await self._require_conversation(command)
                    run = None

            if run is None:
                if command.input_kind is InputKind.APPROVAL:
                    raise InvalidTurnInputError("there is no active Run to approve")
                return await self._create_run_locked(command, now=now)

            if run.status in {RunStatus.RUNNING, RunStatus.RECOVERING}:
                return TurnPlan(
                    action=TurnAction.RUNNING_CONFLICT,
                    run_id=run.run_id,
                    state_version=run.state_version,
                    lease_generation=run.lease_generation,
                    lease_id=run.lease_id,
                    conversation_state=conversation_state_for(run.status),
                    run_status=run.status,
                    waiting_kind=run.waiting_kind,
                )

            if run.status is RunStatus.WAITING_INPUT:
                if command.input_kind is not InputKind.MESSAGE:
                    raise InvalidTurnInputError("WAITING_INPUT requires a message")
                await self._require_checkpoint(run, expected_status=RunStatus.WAITING_INPUT)
                result = self._state_machine.transition(
                    run,
                    RunStatus.RUNNING,
                    expected_state_version=run.state_version,
                    expected_lease_generation=run.lease_generation,
                    event_type="RESUME_INPUT",
                    actor_type=ActorType.USER,
                    actor_id=command.user_id,
                    reason_code="USER_INPUT",
                    now=now,
                    rotate_lease_generation=True,
                    lease_id=_new_lease_id(),
                )
                await self._commit_transition(result, expected=run, terminal=False)
                await self._record_run_turn(
                    command,
                    result.run,
                    state_version_before=run.state_version,
                )
                return TurnPlan(
                    action=TurnAction.RESUME_INPUT,
                    run_id=result.run.run_id,
                    state_version=result.run.state_version,
                    lease_generation=result.run.lease_generation,
                    lease_id=result.run.lease_id,
                    conversation_state=ConversationState.RUNNING,
                    run_status=result.run.status,
                    waiting_kind=None,
                )
            if run.status is RunStatus.WAITING_APPROVAL:
                pending = await self._pending_action_for(run, command.sequence_no)
                if command.input_kind is InputKind.MESSAGE:
                    if pending.status is PendingActionStatus.EXPIRED:
                        raise PendingActionExpiredError("pending approval has expired")
                    return TurnPlan(
                        action=TurnAction.WAITING_APPROVAL,
                        run_id=run.run_id,
                        state_version=run.state_version,
                        lease_generation=run.lease_generation,
                        lease_id=run.lease_id,
                        conversation_state=ConversationState.WAITING_APPROVAL,
                        run_status=run.status,
                        waiting_kind=WaitingKind.APPROVAL,
                        prompt="该操作需要用户明确确认",
                        preview=pending.preview,
                        expires_at=pending.expires_at,
                        sequence_no=pending.sequence_no,
                        pending_tool_name=pending.tool_name,
                        pending_args_hash=pending.args_hash,
                    )
                if command.run_id != run.run_id:
                    raise InvalidTurnInputError("approval run_id does not match the active Run")
                if command.approval is None:
                    raise InvalidTurnInputError("structured approval payload is required")
                if command.approval.sequence_no != pending.sequence_no:
                    raise PendingActionNotFoundError("pending approval sequence was not found")
                if pending.status is not PendingActionStatus.PENDING:
                    raise PendingActionStateError("pending approval has already been decided")
                if pending.expires_at <= now:
                    expired = pending.model_copy(
                        update={"status": PendingActionStatus.EXPIRED, "decided_at": now}
                    )
                    await self._repository.save_pending_action(
                        expired,
                        expected_status=PendingActionStatus.PENDING,
                    )
                    raise PendingActionExpiredError("pending approval has expired")
                waiting_checkpoint = await self._require_checkpoint(
                    run,
                    expected_status=RunStatus.WAITING_APPROVAL,
                )
                lease = self._state_machine.rotate_lease(
                    run,
                    expected_state_version=run.state_version,
                    expected_lease_generation=run.lease_generation,
                    lease_id=_new_lease_id(),
                    event_type="APPROVAL_DECISION_ACCEPTED",
                    actor_type=ActorType.USER,
                    actor_id=command.user_id,
                    reason_code=command.approval.decision.value,
                    now=now,
                )
                checkpoint_payload = dict(waiting_checkpoint.payload)
                checkpoint_payload.update(
                    {
                        "approvalDecision": command.approval.decision.value,
                        "approvalDecidedAt": now.isoformat(),
                    }
                )
                checkpoint = self._new_checkpoint(
                    lease.run,
                    stage="APPROVAL_DECIDED",
                    payload=checkpoint_payload,
                )
                await self._commit_transition(
                    lease,
                    expected=run,
                    terminal=False,
                    checkpoint=checkpoint,
                )
                await self._cache_checkpoint(lease.run, checkpoint)
                decided_status = (
                    PendingActionStatus.APPROVED
                    if command.approval.decision is ApprovalDecision.APPROVE
                    else PendingActionStatus.REJECTED
                )
                decided = pending.model_copy(update={"status": decided_status, "decided_at": now})
                await self._repository.save_pending_action(
                    decided,
                    expected_status=PendingActionStatus.PENDING,
                )
                await self._record_run_turn(
                    command,
                    lease.run,
                    state_version_before=run.state_version,
                )
                return TurnPlan(
                    action=TurnAction.WAITING_APPROVAL,
                    run_id=lease.run.run_id,
                    state_version=lease.run.state_version,
                    lease_generation=lease.run.lease_generation,
                    lease_id=lease.run.lease_id,
                    conversation_state=ConversationState.WAITING_APPROVAL,
                    run_status=lease.run.status,
                    waiting_kind=WaitingKind.APPROVAL,
                    prompt="审批决定已记录",
                    preview=pending.preview,
                    expires_at=pending.expires_at,
                    approval_decision=command.approval.decision,
                    sequence_no=pending.sequence_no,
                    pending_tool_name=pending.tool_name,
                    pending_args_hash=pending.args_hash,
                )

            if run.status is RunStatus.INTERRUPTED:
                if command.input_kind is not InputKind.MESSAGE:
                    raise InvalidTurnInputError("interrupted Run requires a user message")
                await self._require_checkpoint(run, expected_status=None)
                result = self._state_machine.transition(
                    run,
                    RunStatus.RECOVERING,
                    expected_state_version=run.state_version,
                    expected_lease_generation=run.lease_generation,
                    event_type="RESUME_RECOVERY",
                    actor_type=ActorType.USER,
                    actor_id=command.user_id,
                    reason_code="INTERRUPTED_RECOVERY",
                    now=now,
                    rotate_lease_generation=True,
                    lease_id=_new_lease_id(),
                )
                await self._commit_transition(result, expected=run, terminal=False)
                await self._record_run_turn(
                    command,
                    result.run,
                    state_version_before=run.state_version,
                )
                return TurnPlan(
                    action=TurnAction.RECOVER_INTERRUPTED,
                    run_id=result.run.run_id,
                    state_version=result.run.state_version,
                    lease_generation=result.run.lease_generation,
                    lease_id=result.run.lease_id,
                    conversation_state=ConversationState.RECOVERING,
                    run_status=result.run.status,
                    waiting_kind=None,
                )

            raise InvalidTurnInputError(f"unsupported active Run status: {run.status}")

    async def pause_for_input(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        prompt: str,
        payload: dict[str, object] | None = None,
        timeout_seconds: int = 900,
    ) -> RunRecord:
        if timeout_seconds <= 0:
            raise ValueError("timeout_seconds must be positive")
        now = self._clock()
        async with self._conversation_lock(conversation_id):
            run = await self._require_active_run(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            self._assert_run_fencing(run, expected_state_version, expected_lease_generation)
            if run.status is not RunStatus.RUNNING:
                raise InvalidTurnInputError("only RUNNING Runs can pause for input")
            result = self._state_machine.transition(
                run,
                RunStatus.WAITING_INPUT,
                expected_state_version=expected_state_version,
                expected_lease_generation=expected_lease_generation,
                event_type="WAITING_INPUT",
                actor_type=ActorType.MODEL,
                reason_code="MISSING_INPUT",
                now=now,
                waiting_kind=WaitingKind.INPUT,
                waiting_deadline=now + timedelta(seconds=timeout_seconds),
            )
            checkpoint_payload = dict(payload or {})
            checkpoint_payload["prompt"] = prompt
            checkpoint_payload.setdefault(
                "nextStep",
                {
                    "event": "input_required",
                    "stage": "input",
                    "prompt": prompt,
                    "reason": checkpoint_payload.get("reason"),
                },
            )
            checkpoint = self._new_checkpoint(
                result.run, stage="WAITING_INPUT", payload=checkpoint_payload
            )
            await self._commit_transition(
                result,
                expected=run,
                terminal=False,
                checkpoint=checkpoint,
            )
            await self._cache_checkpoint(result.run, checkpoint)
            return result.run

    async def prepare_tool_call(self, request: ToolRunRequest) -> ToolPreparation:
        now = self._clock()
        async with self._conversation_lock(request.conversation_id):
            run = await self._require_active_run(
                run_id=request.run_id,
                conversation_id=request.conversation_id,
                user_id=request.user_id,
                space_id=request.space_id,
            )
            if run.status is not RunStatus.RUNNING:
                raise InvalidTurnInputError("tools can execute only while the Run is RUNNING")
            self._assert_run_fencing(
                run,
                request.expected_state_version,
                request.lease_generation,
            )
            if run.lease_id is not None and run.lease_id != request.lease_id:
                raise LeaseGenerationConflictError(request.lease_generation, run.lease_generation)
            preparation = self._tools.prepare(
                request.tool_name,
                request.arguments,
                access=request.access,
                run_id=run.run_id,
                sequence_no=request.sequence_no,
                approval_preview=request.approval_preview,
                approval_ttl=timedelta(seconds=request.approval_ttl_seconds),
                idempotency_request_key=request.idempotency_request_key,
                now=now,
            )
            if preparation.status == "EXECUTE":
                return preparation
            pending = preparation.pending_action
            if pending is None:
                raise PendingActionStateError("approval tool did not produce a pending action")
            result = self._state_machine.transition(
                run,
                RunStatus.WAITING_APPROVAL,
                expected_state_version=run.state_version,
                expected_lease_generation=run.lease_generation,
                event_type="TOOL_APPROVAL_REQUIRED",
                actor_type=ActorType.MODEL,
                reason_code=request.tool_name,
                now=now,
                waiting_kind=WaitingKind.APPROVAL,
                waiting_deadline=pending.expires_at,
            )
            checkpoint = self._new_checkpoint(
                result.run,
                stage="WAITING_APPROVAL",
                payload={
                    "toolName": preparation.tool_name,
                    "arguments": preparation.validated_arguments,
                    "argumentsHash": preparation.args_hash,
                    "idempotencyKey": preparation.idempotency_key,
                    "preview": pending.preview,
                    "sequenceNo": pending.sequence_no,
                    "resumeStateVersion": run.state_version,
                    "resumeLeaseGeneration": run.lease_generation,
                    "nextStep": {
                        "event": "await_approval",
                        "toolName": preparation.tool_name,
                        "sequenceNo": pending.sequence_no,
                    },
                },
            )
            await self._repository.save_pending_action(pending)
            await self._commit_transition(
                result,
                expected=run,
                terminal=False,
                checkpoint=checkpoint,
            )
            await self._cache_checkpoint(result.run, checkpoint)
            return preparation.model_copy(update={"state_version": result.run.state_version})

    async def begin_tool_invocation(
        self,
        *,
        run_id: str,
        tool_name: str,
        arguments: dict[str, Any],
        args_hash: str,
        idempotency_key: str | None,
        lease_id: str | None,
        lease_generation: int,
    ) -> ToolInvocationRecord:
        invocation = ToolInvocationRecord(
            invocation_id=_new_tool_invocation_id(),
            run_id=run_id,
            tool_name=tool_name,
            status="RUNNING",
            arguments=arguments,
            args_hash=args_hash,
            lease_id=lease_id,
            lease_generation=lease_generation,
            idempotency_key=idempotency_key,
            created_at=self._clock(),
        )
        await self._repository.create_tool_invocation(invocation)
        return invocation

    async def complete_tool_invocation(
        self,
        invocation_id: str,
        *,
        status: str,
        result_json: Any,
        duration_ms: int,
    ) -> None:
        await self._repository.complete_tool_invocation(
            invocation_id,
            status=status,
            result_json=result_json,
            duration_ms=duration_ms,
            finished_at=self._clock(),
        )

    async def resume_approval(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        lease_id: str,
    ) -> RunRecord:
        now = self._clock()
        async with self._conversation_lock(conversation_id):
            run = await self._require_active_run(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            if run.status is not RunStatus.WAITING_APPROVAL:
                raise InvalidTurnInputError("Run is not waiting for approval")
            self._assert_run_fencing(run, expected_state_version, expected_lease_generation)
            pending = await self._pending_action_for(run, None)
            if pending.status not in {
                PendingActionStatus.APPROVED,
                PendingActionStatus.REJECTED,
            }:
                raise PendingActionStateError("approval has not been decided")
            await self._require_checkpoint(run, expected_status=RunStatus.WAITING_APPROVAL)
            result = self._state_machine.transition(
                run,
                RunStatus.RUNNING,
                expected_state_version=expected_state_version,
                expected_lease_generation=expected_lease_generation,
                event_type="RESUME_APPROVAL",
                actor_type=ActorType.USER,
                actor_id=user_id,
                reason_code=pending.status.value,
                now=now,
                lease_id=lease_id,
            )
            await self._commit_transition(result, expected=run, terminal=False)
            return result.run

    async def mark_recovered(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        lease_id: str,
    ) -> RunRecord:
        now = self._clock()
        async with self._conversation_lock(conversation_id):
            run = await self._require_active_run(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            if run.status is not RunStatus.RECOVERING:
                raise InvalidTurnInputError("Run is not recovering")
            result = self._state_machine.transition(
                run,
                RunStatus.RUNNING,
                expected_state_version=expected_state_version,
                expected_lease_generation=expected_lease_generation,
                event_type="RECOVERY_COMPLETED",
                actor_type=ActorType.SYSTEM,
                reason_code="CHECKPOINT_VALIDATED",
                now=now,
                lease_id=lease_id,
            )
            await self._commit_transition(result, expected=run, terminal=False)
            return result.run

    async def interrupt(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        reason_code: str = "STREAM_INTERRUPTED",
    ) -> RunRecord:
        return await self._simple_transition(
            target=RunStatus.INTERRUPTED,
            event_type="RUN_INTERRUPTED",
            run_id=run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
            expected_state_version=expected_state_version,
            expected_lease_generation=expected_lease_generation,
            reason_code=reason_code,
        )

    async def complete(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        reason_code: str = "COMPLETED",
    ) -> RunRecord:
        return await self._simple_transition(
            target=RunStatus.COMPLETED,
            event_type="RUN_COMPLETED",
            run_id=run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
            expected_state_version=expected_state_version,
            expected_lease_generation=expected_lease_generation,
            reason_code=reason_code,
            terminal_code=reason_code,
        )

    async def fail(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        code: str = "RUN_FAILED",
    ) -> RunRecord:
        return await self._simple_transition(
            target=RunStatus.FAILED,
            event_type="RUN_FAILED",
            run_id=run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
            expected_state_version=expected_state_version,
            expected_lease_generation=expected_lease_generation,
            reason_code=code,
            terminal_code=code,
        )

    async def cancel(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        reason_code: str = "USER_CANCELLED",
    ) -> RunRecord:
        return await self._simple_transition(
            target=RunStatus.CANCELLED,
            event_type="RUN_CANCELLED",
            run_id=run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
            expected_state_version=expected_state_version,
            expected_lease_generation=expected_lease_generation,
            reason_code=reason_code,
            terminal_code=reason_code,
        )

    async def expire_waiting(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
    ) -> RunRecord:
        now = self._clock()
        async with self._conversation_lock(conversation_id):
            run = await self._require_active_run(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            self._assert_run_fencing(run, expected_state_version, expected_lease_generation)
            result = await self._expire_locked(run, now=now)
            return result.run

    async def _simple_transition(
        self,
        *,
        target: RunStatus,
        event_type: str,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
        expected_state_version: int,
        expected_lease_generation: int,
        reason_code: str,
        terminal_code: str | None = None,
    ) -> RunRecord:
        now = self._clock()
        async with self._conversation_lock(conversation_id):
            run = await self._require_active_run(
                run_id=run_id,
                conversation_id=conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            result = self._state_machine.transition(
                run,
                target,
                expected_state_version=expected_state_version,
                expected_lease_generation=expected_lease_generation,
                event_type=event_type,
                actor_type=ActorType.SYSTEM,
                reason_code=reason_code,
                now=now,
                terminal_code=terminal_code,
            )
            await self._commit_transition(
                result,
                expected=run,
                terminal=target in TERMINAL_RUN_STATUSES,
            )
            if target in {
                RunStatus.INTERRUPTED,
                RunStatus.COMPLETED,
                RunStatus.CANCELLED,
                RunStatus.FAILED,
                RunStatus.EXPIRED,
            }:
                await self._finish_latest_run_turn(
                    run.run_id,
                    status=target.value,
                    state_version_after=result.run.state_version,
                    finished_at=now,
                )
            return result.run

    async def _record_run_turn(
        self,
        command: ResolveTurnCommand,
        run: RunRecord,
        *,
        state_version_before: int,
    ) -> None:
        await self._repository.create_run_turn(
            RunTurnRecord(
                run_turn_id=f"turn_{uuid4().hex}",
                run_id=run.run_id,
                request_id=command.request_id,
                client_message_id=command.client_message_id,
                input_kind=command.input_kind.value,
                lease_generation=run.lease_generation,
                state_version_before=state_version_before,
                state_version_after=run.state_version,
                status=RunStatus.RUNNING.value,
                started_at=self._clock(),
            )
        )

    async def _finish_latest_run_turn(
        self,
        run_id: str,
        *,
        status: str,
        state_version_after: int,
        finished_at: datetime,
    ) -> None:
        await self._repository.complete_latest_run_turn(
            run_id,
            status=status,
            state_version_after=state_version_after,
            finished_at=finished_at,
        )

    async def _create_run_locked(
        self,
        command: ResolveTurnCommand,
        *,
        now: datetime,
    ) -> TurnPlan:
        run_id = command.proposed_run_id or self._run_id_factory()
        run = RunRecord(
            run_id=run_id,
            conversation_id=command.conversation_id,
            user_id=command.user_id,
            space_id=command.space_id,
            origin_request_id=command.request_id,
            client_message_id=command.client_message_id,
            last_request_id=command.request_id,
            status=RunStatus.RUNNING,
            state_version=1,
            lease_generation=1,
            lease_id=_new_lease_id(),
            created_at=now,
            updated_at=now,
        )
        await self._repository.create_run(run)
        await self._repository.set_active_run(
            command.conversation_id,
            run.run_id,
            expected_active_run_id=None,
        )
        await self._repository.append_transition(
            RunTransition(
                transition_id=f"tr_{uuid4().hex}",
                run_id=run.run_id,
                from_status=None,
                to_status=RunStatus.RUNNING,
                event_type="RUN_CREATED",
                actor_type=ActorType.USER,
                actor_id=command.user_id,
                lease_generation=1,
                reason_code="NEW_TURN",
                created_at=now,
            )
        )
        await self._record_run_turn(
            command,
            run,
            state_version_before=0,
        )
        return TurnPlan(
            action=TurnAction.NEW_RUN,
            run_id=run.run_id,
            state_version=run.state_version,
            lease_generation=run.lease_generation,
            lease_id=run.lease_id,
            conversation_state=ConversationState.RUNNING,
            run_status=run.status,
        )

    async def _expire_locked(self, run: RunRecord, *, now: datetime) -> StateTransitionResult:
        if run.status not in {RunStatus.WAITING_INPUT, RunStatus.WAITING_APPROVAL}:
            raise InvalidTurnInputError("only waiting Runs can expire")
        if run.waiting_deadline is not None and run.waiting_deadline <= now:
            result = self._state_machine.expire(
                run,
                expected_state_version=run.state_version,
                expected_lease_generation=run.lease_generation,
                now=now,
            )
        else:
            result = self._state_machine.transition(
                run,
                RunStatus.EXPIRED,
                expected_state_version=run.state_version,
                expected_lease_generation=run.lease_generation,
                event_type="PENDING_ACTION_EXPIRED",
                actor_type=ActorType.SYSTEM,
                reason_code="PENDING_ACTION_EXPIRED",
                now=now,
                terminal_code="PENDING_ACTION_EXPIRED",
            )
        pending = await self._repository.get_latest_pending_action(run.run_id)
        if pending is not None and pending.status in {
            PendingActionStatus.PENDING,
            PendingActionStatus.APPROVED,
            PendingActionStatus.REJECTED,
        }:
            expired = pending.model_copy(
                update={"status": PendingActionStatus.EXPIRED, "decided_at": now}
            )
            await self._repository.save_pending_action(
                expired,
                expected_status=pending.status,
            )
        await self._commit_transition(result, expected=run, terminal=True)
        await self._finish_latest_run_turn(
            run.run_id,
            status=RunStatus.EXPIRED.value,
            state_version_after=result.run.state_version,
            finished_at=now,
        )
        return result

    async def _commit_transition(
        self,
        result: StateTransitionResult,
        *,
        expected: RunRecord,
        terminal: bool,
        checkpoint: CheckpointEnvelope | None = None,
    ) -> None:
        await self._repository.commit_run_transition(
            result.run,
            result.transition,
            expected_state_version=expected.state_version,
            expected_lease_generation=expected.lease_generation,
            terminal=terminal,
            checkpoint_json=(
                checkpoint.model_dump(mode="json") if checkpoint is not None else None
            ),
        )

    def _new_checkpoint(
        self,
        run: RunRecord,
        *,
        stage: str,
        payload: dict[str, object],
    ) -> CheckpointEnvelope:
        return CheckpointEnvelope(
            run_id=run.run_id,
            conversation_id=run.conversation_id,
            status=run.status,
            state_version=run.state_version,
            lease_generation=run.lease_generation,
            stage=stage,
            payload=payload,
            created_at=self._clock(),
        )

    async def _cache_checkpoint(
        self,
        run: RunRecord,
        checkpoint: CheckpointEnvelope,
    ) -> None:
        try:
            await self._checkpoints.save(self._scope(run), checkpoint)
        except CheckpointError:
            logger.warning(
                "assistant_checkpoint_cache_write_failed run_id=%s",
                checkpoint.run_id,
                exc_info=True,
            )

    async def load_checkpoint_for_run(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> CheckpointEnvelope:
        """Load the durable checkpoint for a Run after its waiting state has resumed."""

        run = await self.get_run(
            run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if run is None:
            raise RunNotFoundError(f"run {run_id} was not found")
        return await self._load_checkpoint(run)

    async def _load_checkpoint(self, run: RunRecord) -> CheckpointEnvelope:
        durable = await self._repository.get_run_checkpoint(run.run_id)
        checkpoint: CheckpointEnvelope | None = None
        if durable is not None:
            try:
                checkpoint = CheckpointEnvelope.model_validate(durable)
            except (ValidationError, ValueError, TypeError) as exc:
                raise CheckpointCorruptError("durable checkpoint schema is invalid") from exc
        if checkpoint is None:
            checkpoint = await self._checkpoints.load_required(self._scope(run))
        return checkpoint

    async def _require_checkpoint(
        self,
        run: RunRecord,
        *,
        expected_status: RunStatus | None,
    ) -> CheckpointEnvelope:
        checkpoint = await self._load_checkpoint(run)
        if expected_status is not None and (
            checkpoint.status is not expected_status
            or checkpoint.state_version != run.state_version
            or checkpoint.lease_generation != run.lease_generation
        ):
            raise CheckpointStateMismatchError("checkpoint does not match the Run waiting state")
        return checkpoint

    async def _pending_action_for(
        self,
        run: RunRecord,
        sequence_no: int | None,
    ) -> PendingAction:
        pending = (
            await self._repository.get_pending_action(run.run_id, sequence_no)
            if sequence_no is not None
            else await self._repository.get_latest_pending_action(run.run_id)
        )
        if pending is None:
            raise PendingActionNotFoundError("pending approval was not found")
        return pending

    async def _duplicate_message_plan(
        self,
        command: ResolveTurnCommand,
    ) -> TurnPlan | None:
        if command.input_kind is not InputKind.MESSAGE or not command.client_message_id:
            return None
        run = await self._repository.get_run_by_client_message(
            command.conversation_id,
            user_id=command.user_id,
            space_id=command.space_id,
            client_message_id=command.client_message_id,
        )
        if run is None or run.status is RunStatus.INTERRUPTED:
            return None
        if run.status in {RunStatus.RUNNING, RunStatus.RECOVERING}:
            return TurnPlan(
                action=TurnAction.RUNNING_CONFLICT,
                run_id=run.run_id,
                state_version=run.state_version,
                lease_generation=run.lease_generation,
                lease_id=run.lease_id,
                conversation_state=conversation_state_for(run.status),
                run_status=run.status,
            )
        messages, _ = await self._repository.list_messages(
            command.conversation_id,
            user_id=command.user_id,
            space_id=command.space_id,
            limit=20,
        )
        assistant_content = next(
            (
                message.content
                for message in messages
                if message.run_id == run.run_id and message.role == "assistant"
            ),
            "",
        )
        if run.status is RunStatus.WAITING_INPUT:
            return TurnPlan(
                action=TurnAction.WAITING_INPUT,
                run_id=run.run_id,
                state_version=run.state_version,
                lease_generation=run.lease_generation,
                lease_id=run.lease_id,
                conversation_state=ConversationState.WAITING_INPUT,
                run_status=run.status,
                waiting_kind=WaitingKind.INPUT,
                prompt=assistant_content or "请继续补充当前问题所需的信息",
            )
        if run.status is RunStatus.WAITING_APPROVAL:
            pending = await self._repository.get_latest_pending_action(run.run_id)
            if pending is None:
                return None
            return TurnPlan(
                action=TurnAction.WAITING_APPROVAL,
                run_id=run.run_id,
                state_version=run.state_version,
                lease_generation=run.lease_generation,
                lease_id=run.lease_id,
                conversation_state=ConversationState.WAITING_APPROVAL,
                run_status=run.status,
                waiting_kind=WaitingKind.APPROVAL,
                prompt="该操作需要用户明确确认",
                preview=pending.preview,
                expires_at=pending.expires_at,
                sequence_no=pending.sequence_no,
                pending_tool_name=pending.tool_name,
                pending_args_hash=pending.args_hash,
            )
        return TurnPlan(
            action=TurnAction.REPLAY,
            run_id=run.run_id,
            state_version=run.state_version,
            lease_generation=run.lease_generation,
            lease_id=run.lease_id,
            conversation_state=ConversationState.IDLE,
            run_status=run.status,
            replay_content=assistant_content or "该消息已处理，请勿重复提交。",
        )

    async def _require_conversation(self, command: ResolveTurnCommand) -> ConversationRecord:
        conversation = await self._repository.get_conversation(
            command.conversation_id,
            user_id=command.user_id,
            space_id=command.space_id,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        return conversation

    async def _require_active_run(
        self,
        *,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> RunRecord:
        conversation = await self._repository.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        if conversation.active_run_id != run_id:
            raise RunNotFoundError("Run is not active in the conversation")
        run = await self._repository.get_run(
            run_id,
            conversation_id=conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if run is None:
            raise RunNotFoundError("Run was not found")
        return run

    @staticmethod
    def _assert_run_fencing(
        run: RunRecord,
        expected_state_version: int,
        expected_lease_generation: int,
    ) -> None:
        if run.state_version != expected_state_version:
            raise StateVersionConflictError(expected_state_version, run.state_version)
        if run.lease_generation != expected_lease_generation:
            raise LeaseGenerationConflictError(
                expected_lease_generation,
                run.lease_generation,
            )

    @asynccontextmanager
    async def _conversation_lock(self, conversation_id: str) -> AsyncIterator[None]:
        lock = None
        if self._conversation_locks is not None:
            try:
                lock = await self._conversation_locks.acquire(
                    conversation_id,
                    owner_id=self._lock_owner_id,
                )
            except RedisStateError:
                logger.warning("assistant_conversation_lock_unavailable", exc_info=True)
        try:
            async with self._repository.conversation_lock(conversation_id):
                yield
        finally:
            if lock is not None and self._conversation_locks is not None:
                try:
                    await self._conversation_locks.release(lock)
                except RedisStateError:
                    logger.warning("assistant_conversation_lock_release_failed", exc_info=True)

    @staticmethod
    def _scope(run: RunRecord) -> RunScope:
        return RunScope(
            user_id=run.user_id,
            space_id=run.space_id,
            conversation_id=run.conversation_id,
            run_id=run.run_id,
        )
