"""Pydantic-backed Tool Registry with permissions, risk, and idempotency policy."""

from __future__ import annotations

import hashlib
import json
import re
from datetime import UTC, datetime, timedelta
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError, model_validator

from app.assistant.errors import (
    ApprovalPreviewRequiredError,
    ToolArgumentsInvalidError,
    ToolNotExposedError,
    ToolNotFoundError,
    ToolPermissionDeniedError,
)
from app.assistant.models import (
    IdempotencyPolicy,
    PendingAction,
    ToolAccessGrant,
    ToolExecutionPolicy,
    ToolRisk,
)
from app.harness.context import ToolContext, ToolDefinitionContext

_TOOL_NAME = re.compile(r"^[a-z][a-z0-9_]{0,127}$")
_INTERNAL_ONLY_NAMES = frozenset({"plan_create", "plan_delete_confirm"})


class JsonModel(BaseModel):
    model_config = ConfigDict(
        extra="forbid",
        frozen=True,
        populate_by_name=True,
        str_strip_whitespace=True,
    )


class PlanQueryInput(JsonModel):
    range: Literal["THIS_WEEK", "LAST_7_DAYS", "ALL"] = "THIS_WEEK"
    statuses: list[Literal["PENDING", "DONE", "OVERDUE"]] = Field(
        default_factory=list,
        max_length=3,
    )
    limit: int = Field(default=20, ge=1, le=100)


class WrongBookQueryInput(JsonModel):
    sort: Literal["RECENT", "PRIORITY"] = "RECENT"
    knowledge_tag: str | None = Field(default=None, alias="knowledgeTag")
    limit: int = Field(default=5, ge=1, le=50)


class ReportQueryInput(JsonModel):
    range: Literal["LAST_7_DAYS"] = "LAST_7_DAYS"
    knowledge_tag: str | None = Field(default=None, alias="knowledgeTag")


class PlanGenerateInput(JsonModel):
    goal: str = Field(min_length=1, max_length=200)
    date_range: str = Field(
        min_length=21,
        max_length=21,
        pattern=r"^\d{4}-\d{2}-\d{2}/\d{4}-\d{2}-\d{2}$",
        alias="dateRange",
    )
    task_count_per_day: int = Field(default=3, ge=1, le=10, alias="taskCountPerDay")
    duration_minutes: int = Field(default=90, ge=15, le=480, alias="durationMinutes")
    preferred_time_slot: str | None = Field(
        default=None,
        max_length=64,
        alias="preferredTimeSlot",
    )
    knowledge_tags: list[str] = Field(
        default_factory=list,
        max_length=10,
        alias="knowledgeTags",
    )


class PlanTask(JsonModel):
    date: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}$")
    title: str = Field(min_length=1, max_length=200)
    duration_minutes: int = Field(ge=15, le=480, alias="durationMinutes")
    start_time: str | None = Field(
        default=None,
        pattern=r"^\d{2}:\d{2}$",
        alias="startTime",
    )
    end_time: str | None = Field(
        default=None,
        pattern=r"^\d{2}:\d{2}$",
        alias="endTime",
    )


class PlanDraft(JsonModel):
    title: str = Field(min_length=1, max_length=200)
    start_date: str = Field(alias="startDate")
    end_date: str = Field(alias="endDate")
    tasks: list[PlanTask] = Field(min_length=1, max_length=300)
    knowledge_tags: list[str] = Field(
        default_factory=list,
        max_length=10,
        alias="knowledgeTags",
    )


class PlanUpdateInput(JsonModel):
    plan_public_id: str = Field(min_length=1, max_length=128, alias="planPublicId")
    title: str | None = Field(default=None, min_length=1, max_length=200)
    end_date: str | None = Field(
        default=None,
        pattern=r"^\d{4}-\d{2}-\d{2}$",
        alias="endDate",
    )
    status: Literal["PENDING", "DONE", "OVERDUE"] | None = None

    @model_validator(mode="after")
    def require_change(self) -> PlanUpdateInput:
        if self.title is None and self.end_date is None and self.status is None:
            raise ValueError("at least one mutable field is required")
        return self


class PlanDeletePreviewInput(JsonModel):
    plan_public_id: str = Field(min_length=1, max_length=128, alias="planPublicId")


class TargetDateUpdateInput(JsonModel):
    exam_date: str | None = Field(
        default=None,
        pattern=r"^\d{4}-\d{2}-\d{2}$",
        alias="examDate",
    )
    clear_target_date: bool = Field(default=False, alias="clearTargetDate")

    @model_validator(mode="after")
    def require_target_date_change(self) -> TargetDateUpdateInput:
        if self.exam_date is None and not self.clear_target_date:
            raise ValueError("examDate or clearTargetDate is required")
        if self.exam_date is not None and self.clear_target_date:
            raise ValueError("examDate and clearTargetDate cannot both be set")
        return self


class ReciteArticleCreateInput(JsonModel):
    title: str = Field(min_length=1, max_length=200)
    content: str = Field(min_length=1, max_length=100_000)


class RecommendationGenerateInput(JsonModel):
    knowledge_tags: list[str] = Field(
        min_length=1,
        max_length=10,
        alias="knowledgeTags",
    )
    count: int = Field(default=5, ge=1, le=5)
    source: Literal["AI", "RULE"] = "AI"


class RequestInputInput(JsonModel):
    prompt: str = Field(min_length=1, max_length=1000)
    reason: str | None = Field(default=None, max_length=500)


class PlanCreateInternalInput(JsonModel):
    draft: PlanDraft


class PlanDeleteConfirmInternalInput(JsonModel):
    plan_public_id: str = Field(min_length=1, max_length=128, alias="planPublicId")
    sequence_no: int = Field(ge=1, alias="sequenceNo")


class ToolDefinition(JsonModel):
    model_config = ConfigDict(
        arbitrary_types_allowed=True,
        extra="forbid",
        frozen=True,
        populate_by_name=True,
        str_strip_whitespace=True,
    )

    name: str = Field(pattern=_TOOL_NAME.pattern)
    description: str = Field(min_length=1, max_length=500)
    input_model: type[BaseModel]
    permissions: frozenset[str] = frozenset()
    risk: ToolRisk
    execution_policy: ToolExecutionPolicy
    idempotency: IdempotencyPolicy
    output_model: type[BaseModel] | None = None

    @property
    def exposed_to_model(self) -> bool:
        return (
            self.execution_policy is not ToolExecutionPolicy.INTERNAL_ONLY
            and self.name not in _INTERNAL_ONLY_NAMES
        )

    @property
    def requires_approval(self) -> bool:
        return self.execution_policy is ToolExecutionPolicy.REQUIRE_APPROVAL

    @model_validator(mode="after")
    def validate_internal_boundary(self) -> ToolDefinition:
        if self.name in _INTERNAL_ONLY_NAMES and self.exposed_to_model:
            raise ValueError("plan_create and plan_delete_confirm must remain internal")
        if self.execution_policy is ToolExecutionPolicy.INTERNAL_ONLY and self.name not in (
            _INTERNAL_ONLY_NAMES
        ):
            raise ValueError("only approval execution tools may be internal-only")
        return self


class ToolPreparation(JsonModel):
    status: Literal["EXECUTE", "AWAIT_APPROVAL"]
    tool_name: str
    validated_arguments: dict[str, Any]
    args_hash: str = Field(min_length=64, max_length=64)
    idempotency_key: str | None = None
    pending_action: PendingAction | None = None
    state_version: int | None = Field(default=None, ge=1)


class ToolRegistry:
    def __init__(self, definitions: tuple[ToolDefinition, ...]) -> None:
        registry: dict[str, ToolDefinition] = {}
        for definition in definitions:
            if definition.name in registry:
                raise ValueError(f"duplicate tool definition: {definition.name}")
            registry[definition.name] = definition
        self._definitions = registry

    def get(self, name: str) -> ToolDefinition:
        definition = self._definitions.get(name)
        if definition is None:
            raise ToolNotFoundError(f"tool {name!r} is not registered")
        return definition

    def model_definitions(self) -> tuple[ToolDefinition, ...]:
        return tuple(
            definition for definition in self._definitions.values() if definition.exposed_to_model
        )

    def model_tool_names(self) -> tuple[str, ...]:
        return tuple(definition.name for definition in self.model_definitions())

    def to_tool_context(self) -> ToolContext:
        return ToolContext(
            definitions=tuple(
                ToolDefinitionContext(
                    name=definition.name,
                    description=definition.description,
                    json_schema=json.dumps(
                        definition.input_model.model_json_schema(),
                        ensure_ascii=False,
                        sort_keys=True,
                        separators=(",", ":"),
                    ),
                )
                for definition in self.model_definitions()
            ),
            permission_summary=tuple(
                sorted(
                    {
                        permission
                        for definition in self.model_definitions()
                        for permission in definition.permissions
                    }
                )
            ),
        )

    def prepare(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        *,
        access: ToolAccessGrant,
        run_id: str,
        sequence_no: int | None = None,
        approval_preview: dict[str, Any] | None = None,
        approval_ttl: timedelta = timedelta(minutes=15),
        idempotency_request_key: str | None = None,
        now: datetime | None = None,
    ) -> ToolPreparation:
        definition = self.get(tool_name)
        if not definition.exposed_to_model:
            raise ToolNotExposedError(f"tool {tool_name!r} is internal-only")
        if tool_name not in access.allowed_tools:
            raise ToolPermissionDeniedError(f"tool {tool_name!r} is not allowed by the lease")
        missing = definition.permissions - access.permissions
        if missing:
            raise ToolPermissionDeniedError(
                f"tool {tool_name!r} requires permissions: {', '.join(sorted(missing))}"
            )
        if approval_ttl <= timedelta(0):
            raise ToolArgumentsInvalidError("approval_ttl must be positive")

        validated = self._validate_arguments(definition, arguments)
        args_hash = compute_args_hash(validated)
        idempotency_key = _idempotency_key(
            definition,
            run_id=run_id,
            args_hash=args_hash,
            request_key=idempotency_request_key,
        )
        if not definition.requires_approval:
            return ToolPreparation(
                status="EXECUTE",
                tool_name=tool_name,
                validated_arguments=validated,
                args_hash=args_hash,
                idempotency_key=idempotency_key,
            )

        if sequence_no is None or sequence_no < 1:
            raise ToolArgumentsInvalidError("approval tools require a positive sequence_no")
        if approval_preview is None:
            raise ApprovalPreviewRequiredError("approval tools require a safe preview")
        timestamp = now or datetime.now(UTC)
        pending_action = PendingAction(
            run_id=run_id,
            sequence_no=sequence_no,
            tool_name=tool_name,
            arguments=validated,
            args_hash=args_hash,
            preview=approval_preview,
            idempotency_key=idempotency_key,
            created_at=timestamp,
            expires_at=timestamp + approval_ttl,
        )
        return ToolPreparation(
            status="AWAIT_APPROVAL",
            tool_name=tool_name,
            validated_arguments=validated,
            args_hash=args_hash,
            idempotency_key=idempotency_key,
            pending_action=pending_action,
        )

    @staticmethod
    def model_result(preparation: ToolPreparation) -> dict[str, Any]:
        if preparation.status == "AWAIT_APPROVAL":
            action = preparation.pending_action
            if action is None:
                raise RuntimeError("approval preparation is missing its pending action")
            return {
                "approvalRequired": True,
                "preview": action.preview,
                "expiresAt": action.expires_at.isoformat(),
                "sequenceNo": action.sequence_no,
            }
        return {
            "approvalRequired": False,
            "argumentsHash": preparation.args_hash,
        }

    @staticmethod
    def _validate_arguments(
        definition: ToolDefinition,
        arguments: dict[str, Any],
    ) -> dict[str, Any]:
        try:
            model = definition.input_model.model_validate(arguments)
        except ValidationError as exc:
            raise ToolArgumentsInvalidError(
                f"arguments for tool {definition.name!r} are invalid"
            ) from exc
        return model.model_dump(mode="json", by_alias=True, exclude_none=True)


def compute_args_hash(arguments: dict[str, Any]) -> str:
    canonical = json.dumps(
        arguments,
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
        allow_nan=False,
    )
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def _idempotency_key(
    definition: ToolDefinition,
    *,
    run_id: str,
    args_hash: str,
    request_key: str | None,
) -> str | None:
    if definition.idempotency is IdempotencyPolicy.NONE:
        return None
    if definition.idempotency is IdempotencyPolicy.ARGS_HASH:
        return f"{run_id}:{definition.name}:{args_hash}"
    if not request_key:
        raise ToolArgumentsInvalidError(
            f"tool {definition.name!r} requires an idempotency request key"
        )
    return f"{run_id}:{definition.name}:{request_key}"


def default_tool_registry() -> ToolRegistry:
    plan_read = frozenset({"plan:read"})
    plan_write = frozenset({"plan:write"})
    return ToolRegistry(
        (
            ToolDefinition(
                name="request_input",
                description="Pause and ask the user for information required to continue.",
                input_model=RequestInputInput,
                risk=ToolRisk.READ_ONLY,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.NONE,
            ),
            ToolDefinition(
                name="plan_query",
                description="Read the current space's study plans.",
                input_model=PlanQueryInput,
                permissions=plan_read,
                risk=ToolRisk.READ_ONLY,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.NONE,
            ),
            ToolDefinition(
                name="wrongbook_query",
                description="Read wrong-book entries for the current space.",
                input_model=WrongBookQueryInput,
                permissions=frozenset({"wrongbook:read"}),
                risk=ToolRisk.READ_ONLY,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.NONE,
            ),
            ToolDefinition(
                name="report_query",
                description="Read the user's recent study report.",
                input_model=ReportQueryInput,
                permissions=frozenset({"report:read"}),
                risk=ToolRisk.READ_ONLY,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.NONE,
            ),
            ToolDefinition(
                name="plan_generate",
                description="Generate a plan draft and freeze it for explicit approval.",
                input_model=PlanGenerateInput,
                permissions=plan_write,
                risk=ToolRisk.REVERSIBLE_WRITE,
                execution_policy=ToolExecutionPolicy.REQUIRE_APPROVAL,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="plan_update",
                description="Update mutable fields of an existing plan.",
                input_model=PlanUpdateInput,
                permissions=plan_write,
                risk=ToolRisk.REVERSIBLE_WRITE,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="plan_delete_preview",
                description="Preview deletion of a plan without deleting it.",
                input_model=PlanDeletePreviewInput,
                permissions=frozenset({"plan:delete"}),
                risk=ToolRisk.DESTRUCTIVE_WRITE,
                execution_policy=ToolExecutionPolicy.REQUIRE_APPROVAL,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="target_date_update",
                description="Update the current space's target exam date.",
                input_model=TargetDateUpdateInput,
                permissions=frozenset({"space:write"}),
                risk=ToolRisk.REVERSIBLE_WRITE,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="recite_article_create",
                description="Create a recitation article in the current space.",
                input_model=ReciteArticleCreateInput,
                permissions=frozenset({"recite:write"}),
                risk=ToolRisk.REVERSIBLE_WRITE,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="recommendation_generate",
                description="Generate and save at most five practice recommendations.",
                input_model=RecommendationGenerateInput,
                permissions=frozenset({"recommendation:write"}),
                risk=ToolRisk.REVERSIBLE_WRITE,
                execution_policy=ToolExecutionPolicy.AUTO,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="plan_create",
                description="Internal frozen-plan execution capability.",
                input_model=PlanCreateInternalInput,
                permissions=frozenset({"plan:write", "plan:approve"}),
                risk=ToolRisk.REVERSIBLE_WRITE,
                execution_policy=ToolExecutionPolicy.INTERNAL_ONLY,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
            ToolDefinition(
                name="plan_delete_confirm",
                description="Internal frozen plan-deletion execution capability.",
                input_model=PlanDeleteConfirmInternalInput,
                permissions=frozenset({"plan:delete", "plan:approve"}),
                risk=ToolRisk.DESTRUCTIVE_WRITE,
                execution_policy=ToolExecutionPolicy.INTERNAL_ONLY,
                idempotency=IdempotencyPolicy.ARGS_HASH,
            ),
        )
    )
