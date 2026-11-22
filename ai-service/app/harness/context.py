"""Strongly typed context assembly with hard input bounds."""

from __future__ import annotations

import hashlib
import json
import math
from datetime import date, datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from app.config.models import LlmBudgetSettings
from app.harness.errors import ContextBudgetExceeded


class StrictContextModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, str_strip_whitespace=True)


class ExecutionContext(StrictContextModel):
    user_id: str = Field(min_length=1)
    space_id: str = Field(min_length=1)
    conversation_id: str = Field(min_length=1)
    run_id: str = Field(min_length=1)
    request_id: str = Field(min_length=1)
    lease_id: str | None = None
    lease_generation: int = Field(default=1, ge=1)
    state_version: int = Field(default=1, ge=1)
    waiting_kind: str | None = None
    expires_at: datetime | None = None


class TaskGoal(StrictContextModel):
    objective: str = Field(min_length=1)
    success_criteria: tuple[str, ...] = ()
    constraints: tuple[str, ...] = ()
    expected_output: str | None = None


class SystemContext(StrictContextModel):
    rules: str = Field(min_length=1)
    output_protocol: str = Field(min_length=1)
    language: str = "zh-CN"
    current_time: datetime


class UserProfile(StrictContextModel):
    display_name: str | None = None
    learning_stage: str | None = None


class SpaceProfile(StrictContextModel):
    template: str | None = None
    goal: str | None = None
    target_date: date | None = None
    enabled_features: tuple[str, ...] = ()
    assistant_persona: str | None = None


class FeatureContext(StrictContextModel):
    feature: str = Field(min_length=1)
    intent: str | None = None
    selected_text: str | None = None
    attachment_refs: tuple[str, ...] = ()
    constraints: tuple[str, ...] = ()


class ConversationMessage(StrictContextModel):
    role: Literal["system", "user", "assistant"]
    content: str = Field(min_length=1)


class ConversationContext(StrictContextModel):
    summary: str | None = None
    messages: tuple[ConversationMessage, ...] = ()


class ToolDefinitionContext(StrictContextModel):
    name: str = Field(min_length=1)
    description: str = ""
    json_schema: str | None = None


class ToolContext(StrictContextModel):
    definitions: tuple[ToolDefinitionContext, ...] = ()
    permission_summary: tuple[str, ...] = ()


class ToolResultContext(StrictContextModel):
    tool_name: str = Field(min_length=1)
    content: str = Field(min_length=1)
    is_error: bool = False


class ContextBudget(StrictContextModel):
    context_window_tokens: int = Field(gt=0)
    input_token_budget: int = Field(gt=0)
    output_token_reserve: int = Field(gt=0)
    safety_headroom: int = Field(gt=0)
    tool_result_single_max_tokens: int = Field(gt=0)
    tool_results_total_max_tokens: int = Field(gt=0)
    recent_messages_max_tokens: int = Field(gt=0)
    summary_max_tokens: int = Field(gt=0)
    system_rules_tokens: int = Field(gt=0)
    task_tokens: int = Field(gt=0)

    @classmethod
    def from_settings(cls, settings: LlmBudgetSettings) -> ContextBudget:
        return cls(
            context_window_tokens=settings.context_window_tokens,
            input_token_budget=settings.input_token_budget,
            output_token_reserve=settings.output_token_reserve,
            safety_headroom=settings.safety_headroom,
            tool_result_single_max_tokens=settings.tool_result_single_max_tokens,
            tool_results_total_max_tokens=settings.tool_results_total_max_tokens,
            recent_messages_max_tokens=settings.recent_messages_max_tokens,
            summary_max_tokens=settings.summary_max_tokens,
            system_rules_tokens=settings.system_rules_tokens,
            task_tokens=settings.task_tokens,
        )


class ContextMeta(StrictContextModel):
    estimated_tokens: int = Field(ge=0)
    dropped_message_count: int = Field(ge=0)
    dropped_tool_result_count: int = Field(ge=0)
    sources: tuple[str, ...] = ()
    context_hash: str = Field(min_length=64, max_length=64)


class ContextAssemblyInput(StrictContextModel):
    execution: ExecutionContext
    task: TaskGoal
    system: SystemContext
    user: UserProfile
    space: SpaceProfile | None = None
    feature: FeatureContext
    conversation: ConversationContext | None = None
    tool_results: tuple[ToolResultContext, ...] = ()
    tools: ToolContext = Field(default_factory=ToolContext)
    budget: ContextBudget


class HarnessContext(StrictContextModel):
    execution: ExecutionContext
    task: TaskGoal
    system: SystemContext
    user: UserProfile
    space: SpaceProfile | None
    feature: FeatureContext
    conversation: ConversationContext | None
    tool_results: tuple[ToolResultContext, ...]
    tools: ToolContext
    budget: ContextBudget
    meta: ContextMeta


class ContextAssembler:
    """Apply quotas before a prompt is built; no unbounded history is accepted."""

    def assemble(self, source: ContextAssemblyInput) -> HarnessContext:
        budget = source.budget
        if estimate_tokens(source.system.rules) > budget.system_rules_tokens:
            raise ContextBudgetExceeded("system rules exceed their token quota")
        if estimate_tokens(source.task.model_dump_json()) > budget.task_tokens:
            raise ContextBudgetExceeded("current task exceeds its token quota")

        conversation = source.conversation
        dropped_messages = 0
        if conversation is not None:
            summary = conversation.summary
            if summary is not None:
                summary = truncate_to_tokens(summary, budget.summary_max_tokens)
            kept: list[ConversationMessage] = []
            used = 0
            for message in reversed(conversation.messages):
                cost = estimate_tokens(message.content)
                if used + cost > budget.recent_messages_max_tokens:
                    dropped_messages += 1
                    continue
                kept.append(message)
                used += cost
            dropped_messages += max(0, len(conversation.messages) - len(kept) - dropped_messages)
            conversation = ConversationContext(
                summary=summary,
                messages=tuple(reversed(kept)),
            )

        kept_results: list[ToolResultContext] = []
        tool_used = 0
        dropped_results = 0
        for result in source.tool_results:
            content = truncate_to_tokens(result.content, budget.tool_result_single_max_tokens)
            cost = estimate_tokens(content)
            if tool_used + cost > budget.tool_results_total_max_tokens:
                dropped_results += 1
                continue
            kept_results.append(result.model_copy(update={"content": content}))
            tool_used += cost

        candidate = HarnessContext(
            execution=source.execution,
            task=source.task,
            system=source.system,
            user=source.user,
            space=source.space,
            feature=source.feature,
            conversation=conversation,
            tool_results=tuple(kept_results),
            tools=source.tools,
            budget=budget,
            meta=ContextMeta(
                estimated_tokens=0,
                dropped_message_count=dropped_messages,
                dropped_tool_result_count=dropped_results,
                sources=("system_rules", "task", "user_space", "feature", "conversation", "tools"),
                context_hash="0" * 64,
            ),
        )
        estimated = estimate_context_tokens(candidate)
        if estimated > budget.input_token_budget:
            raise ContextBudgetExceeded(
                f"assembled context uses {estimated} tokens, exceeding {budget.input_token_budget}"
            )
        context_hash = hashlib.sha256(_hash_payload(candidate).encode("utf-8")).hexdigest()
        return candidate.model_copy(
            update={
                "meta": candidate.meta.model_copy(
                    update={"estimated_tokens": estimated, "context_hash": context_hash}
                )
            }
        )


def estimate_tokens(text: str) -> int:
    """Conservative provider-neutral estimate for quota checks."""

    if not text:
        return 0
    return max(1, math.ceil(len(text) / 3))


def truncate_to_tokens(text: str, max_tokens: int) -> str:
    max_chars = max(1, max_tokens * 3)
    if len(text) <= max_chars:
        return text
    marker = "\n...[truncated]"
    return text[: max(1, max_chars - len(marker))] + marker


def estimate_context_tokens(context: HarnessContext) -> int:
    payload = context.model_dump(
        mode="json",
        exclude={"execution", "budget", "meta"},
    )
    return estimate_tokens(json.dumps(payload, ensure_ascii=False, separators=(",", ":")))


def _hash_payload(context: HarnessContext) -> str:
    return json.dumps(
        context.model_dump(
            mode="json",
            exclude={"execution", "meta"},
        ),
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
    )
