"""Strongly typed Assistant Harness domain objects."""

from __future__ import annotations

from datetime import UTC, datetime
from enum import StrEnum
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator


class AssistantModel(BaseModel):
    model_config = ConfigDict(
        extra="forbid",
        frozen=True,
        str_strip_whitespace=True,
    )


class RunStatus(StrEnum):
    RUNNING = "RUNNING"
    WAITING_INPUT = "WAITING_INPUT"
    WAITING_APPROVAL = "WAITING_APPROVAL"
    INTERRUPTED = "INTERRUPTED"
    RECOVERING = "RECOVERING"
    COMPLETED = "COMPLETED"
    CANCELLED = "CANCELLED"
    FAILED = "FAILED"
    EXPIRED = "EXPIRED"


TERMINAL_RUN_STATUSES = frozenset(
    {
        RunStatus.COMPLETED,
        RunStatus.CANCELLED,
        RunStatus.FAILED,
        RunStatus.EXPIRED,
    }
)
WAITING_RUN_STATUSES = frozenset({RunStatus.WAITING_INPUT, RunStatus.WAITING_APPROVAL})


class WaitingKind(StrEnum):
    INPUT = "INPUT"
    APPROVAL = "APPROVAL"


class InputKind(StrEnum):
    MESSAGE = "MESSAGE"
    APPROVAL = "APPROVAL"


class ApprovalDecision(StrEnum):
    APPROVE = "APPROVE"
    REJECT = "REJECT"


class ConversationState(StrEnum):
    IDLE = "IDLE"
    RUNNING = "RUNNING"
    WAITING_INPUT = "WAITING_INPUT"
    WAITING_APPROVAL = "WAITING_APPROVAL"
    RECOVERABLE = "RECOVERABLE"
    RECOVERING = "RECOVERING"


class TurnAction(StrEnum):
    NEW_RUN = "NEW_RUN"
    RESUME_INPUT = "RESUME_INPUT"
    WAITING_APPROVAL = "WAITING_APPROVAL"
    RUNNING_CONFLICT = "RUNNING_CONFLICT"
    RECOVER_INTERRUPTED = "RECOVER_INTERRUPTED"
    WAITING_INPUT = "WAITING_INPUT"
    REPLAY = "REPLAY"


class ActorType(StrEnum):
    USER = "USER"
    MODEL = "MODEL"
    SYSTEM = "SYSTEM"
    SERVICE = "SERVICE"


class PendingActionStatus(StrEnum):
    PENDING = "PENDING"
    APPROVED = "APPROVED"
    REJECTED = "REJECTED"
    EXECUTING = "EXECUTING"
    CONSUMED = "CONSUMED"
    FAILED = "FAILED"
    EXPIRED = "EXPIRED"


class ToolRisk(StrEnum):
    READ_ONLY = "READ_ONLY"
    REVERSIBLE_WRITE = "REVERSIBLE_WRITE"
    DESTRUCTIVE_WRITE = "DESTRUCTIVE_WRITE"


class ToolExecutionPolicy(StrEnum):
    AUTO = "AUTO"
    REQUIRE_APPROVAL = "REQUIRE_APPROVAL"
    INTERNAL_ONLY = "INTERNAL_ONLY"


class IdempotencyPolicy(StrEnum):
    NONE = "NONE"
    ARGS_HASH = "ARGS_HASH"
    REQUEST_KEY = "REQUEST_KEY"


class ApprovalSubmission(AssistantModel):
    decision: ApprovalDecision
    sequence_no: int = Field(ge=1)


class RunRecord(AssistantModel):
    run_id: str = Field(min_length=1, max_length=128)
    conversation_id: str = Field(min_length=1, max_length=128)
    user_id: str = Field(min_length=1, max_length=128)
    space_id: str = Field(min_length=1, max_length=128)
    origin_request_id: str = Field(min_length=1, max_length=128)
    client_message_id: str | None = Field(default=None, max_length=128)
    last_request_id: str | None = Field(default=None, max_length=128)
    status: RunStatus
    state_version: int = Field(default=1, ge=1)
    lease_generation: int = Field(default=1, ge=1)
    lease_id: str | None = Field(default=None, max_length=128)
    waiting_kind: WaitingKind | None = None
    waiting_since: datetime | None = None
    waiting_deadline: datetime | None = None
    resume_count: int = Field(default=0, ge=0)
    terminal_code: str | None = Field(default=None, max_length=64)
    created_at: datetime = Field(default_factory=lambda: datetime.now(UTC))
    updated_at: datetime = Field(default_factory=lambda: datetime.now(UTC))
    finished_at: datetime | None = None

    @property
    def is_terminal(self) -> bool:
        return self.status in TERMINAL_RUN_STATUSES

    @model_validator(mode="after")
    def validate_waiting_contract(self) -> RunRecord:
        if self.status in WAITING_RUN_STATUSES:
            if self.waiting_kind is None or self.waiting_deadline is None:
                raise ValueError("waiting runs require waiting_kind and waiting_deadline")
        elif self.waiting_kind is not None or self.waiting_deadline is not None:
            raise ValueError("non-waiting runs cannot retain waiting metadata")
        return self


class ConversationRecord(AssistantModel):
    conversation_id: str = Field(min_length=1, max_length=128)
    user_id: str = Field(min_length=1, max_length=128)
    space_id: str = Field(min_length=1, max_length=128)
    title: str | None = Field(default=None, max_length=255)
    source_quick_session_id: str | None = Field(default=None, max_length=128)
    lifecycle_status: Literal["ACTIVE", "DELETED"] = "ACTIVE"
    active_run_id: str | None = Field(default=None, max_length=128)
    active_run_status: RunStatus | None = None
    last_run_id: str | None = Field(default=None, max_length=128)
    last_message_at: datetime | None = None
    last_summarized_message_id: str | None = Field(default=None, max_length=128)
    summary_version: int = Field(default=0, ge=0)
    summary_updated_at: datetime | None = None
    created_at: datetime = Field(default_factory=lambda: datetime.now(UTC))
    updated_at: datetime = Field(default_factory=lambda: datetime.now(UTC))

    def state_for(self, active_run: RunRecord | None) -> ConversationState:
        if self.active_run_id is None:
            return ConversationState.IDLE
        if active_run is not None:
            return conversation_state_for(active_run.status)
        if self.active_run_status is not None:
            return conversation_state_for(self.active_run_status)
        return ConversationState.IDLE


def conversation_state_for(status: RunStatus) -> ConversationState:
    return {
        RunStatus.RUNNING: ConversationState.RUNNING,
        RunStatus.WAITING_INPUT: ConversationState.WAITING_INPUT,
        RunStatus.WAITING_APPROVAL: ConversationState.WAITING_APPROVAL,
        RunStatus.INTERRUPTED: ConversationState.RECOVERABLE,
        RunStatus.RECOVERING: ConversationState.RECOVERING,
        RunStatus.COMPLETED: ConversationState.IDLE,
        RunStatus.CANCELLED: ConversationState.IDLE,
        RunStatus.FAILED: ConversationState.IDLE,
        RunStatus.EXPIRED: ConversationState.IDLE,
    }[status]


class AssistantMemoryRecord(AssistantModel):
    memory_id: str = Field(min_length=1, max_length=64)
    user_id: str = Field(min_length=1, max_length=128)
    space_id: str = Field(min_length=1, max_length=128)
    source_conversation_id: str | None = Field(default=None, max_length=128)
    memory_type: str = Field(min_length=1, max_length=64)
    content_json: dict[str, Any]
    updated_at: datetime = Field(default_factory=lambda: datetime.now(UTC))


class MessageRecord(AssistantModel):
    message_id: str = Field(min_length=1, max_length=128)
    conversation_id: str = Field(min_length=1, max_length=128)
    user_id: str = Field(min_length=1, max_length=128)
    role: Literal["user", "assistant", "system"]
    content: str = Field(min_length=1, max_length=1_000_000)
    run_id: str | None = Field(default=None, max_length=128)
    created_at: datetime = Field(default_factory=lambda: datetime.now(UTC))


class RunTransition(AssistantModel):
    transition_id: str = Field(min_length=1, max_length=128)
    run_id: str = Field(min_length=1, max_length=128)
    from_status: RunStatus | None
    to_status: RunStatus
    event_type: str = Field(min_length=1, max_length=64)
    actor_type: ActorType
    actor_id: str | None = Field(default=None, max_length=128)
    lease_generation: int = Field(ge=1)
    reason_code: str | None = Field(default=None, max_length=64)
    created_at: datetime


class RunTurnRecord(AssistantModel):
    run_turn_id: str = Field(min_length=1, max_length=64)
    run_id: str = Field(min_length=1, max_length=64)
    request_id: str = Field(min_length=1, max_length=128)
    client_message_id: str | None = Field(default=None, max_length=128)
    input_kind: str = Field(min_length=1, max_length=32)
    lease_generation: int = Field(ge=1)
    state_version_before: int = Field(ge=0)
    state_version_after: int | None = Field(default=None, ge=0)
    status: str = Field(min_length=1, max_length=32)
    started_at: datetime
    finished_at: datetime | None = None


class ResolveTurnCommand(AssistantModel):
    request_id: str = Field(min_length=1, max_length=128)
    conversation_id: str = Field(min_length=1, max_length=128)
    user_id: str = Field(min_length=1, max_length=128)
    space_id: str = Field(min_length=1, max_length=128)
    input_kind: InputKind = InputKind.MESSAGE
    proposed_run_id: str | None = Field(default=None, min_length=1, max_length=128)
    client_message_id: str | None = Field(default=None, min_length=1, max_length=128)
    run_id: str | None = Field(default=None, min_length=1, max_length=128)
    sequence_no: int | None = Field(default=None, ge=1)
    approval: ApprovalSubmission | None = None

    @model_validator(mode="after")
    def validate_approval_input(self) -> ResolveTurnCommand:
        if self.input_kind is InputKind.APPROVAL:
            if self.run_id is None or self.approval is None:
                raise ValueError("approval input requires run_id and approval")
            if self.sequence_no is not None and self.sequence_no != self.approval.sequence_no:
                raise ValueError("sequence_no must match approval.sequence_no")
        elif self.approval is not None or self.sequence_no is not None:
            raise ValueError("approval payload is only valid for APPROVAL input")
        return self


class TurnPlan(AssistantModel):
    action: TurnAction
    run_id: str | None = Field(default=None, max_length=128)
    state_version: int = Field(default=0, ge=0)
    lease_generation: int = Field(default=0, ge=0)
    lease_id: str | None = Field(default=None, max_length=128)
    conversation_state: ConversationState
    run_status: RunStatus | None = None
    waiting_kind: WaitingKind | None = None
    prompt: str | None = None
    preview: dict[str, Any] | None = None
    expires_at: datetime | None = None
    approval_decision: ApprovalDecision | None = None
    sequence_no: int | None = Field(default=None, ge=1)
    pending_tool_name: str | None = Field(default=None, max_length=128)
    pending_args_hash: str | None = Field(default=None, min_length=64, max_length=64)
    replay_content: str | None = Field(default=None, max_length=1_000_000)


class PendingAction(AssistantModel):
    run_id: str = Field(min_length=1, max_length=128)
    sequence_no: int = Field(ge=1)
    tool_name: str = Field(min_length=1, max_length=128)
    arguments: dict[str, Any]
    args_hash: str = Field(min_length=64, max_length=64)
    preview: dict[str, Any]
    status: PendingActionStatus = PendingActionStatus.PENDING
    idempotency_key: str | None = Field(default=None, max_length=256)
    created_at: datetime
    expires_at: datetime
    decided_at: datetime | None = None


class ToolAccessGrant(AssistantModel):
    allowed_tools: frozenset[str]
    permissions: frozenset[str]


class ToolRunRequest(AssistantModel):
    request_id: str = Field(min_length=1, max_length=128)
    run_id: str = Field(min_length=1, max_length=128)
    conversation_id: str = Field(min_length=1, max_length=128)
    user_id: str = Field(min_length=1, max_length=128)
    space_id: str = Field(min_length=1, max_length=128)
    expected_state_version: int = Field(ge=1)
    lease_id: str = Field(min_length=1, max_length=128)
    lease_generation: int = Field(ge=1)
    access: ToolAccessGrant
    tool_name: str = Field(min_length=1, max_length=128)
    arguments: dict[str, Any]
    sequence_no: int | None = Field(default=None, ge=1)
    approval_preview: dict[str, Any] | None = None
    approval_ttl_seconds: int = Field(default=900, ge=1, le=3600)
    idempotency_request_key: str | None = Field(default=None, max_length=256)


class ToolInvocationRecord(AssistantModel):
    invocation_id: str = Field(min_length=1, max_length=64)
    run_id: str = Field(min_length=1, max_length=64)
    tool_name: str = Field(min_length=1, max_length=128)
    status: Literal["RUNNING", "SUCCEEDED", "FAILED"]
    arguments: dict[str, Any]
    args_hash: str = Field(min_length=64, max_length=64)
    result_json: Any | None = None
    lease_id: str | None = Field(default=None, max_length=64)
    lease_generation: int = Field(ge=0)
    duration_ms: int | None = Field(default=None, ge=0)
    idempotency_key: str | None = Field(default=None, max_length=128)
    created_at: datetime


ToolPreparationStatus = Literal["EXECUTE", "AWAIT_APPROVAL"]
