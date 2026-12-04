"""Prefix-cache-ordered ContextAssembler with doc 02 token budget trimming."""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import StrEnum

from app.config.models import LlmBudgetConfig
from app.providers.types import ChatMsg, MessageRole, ToolSpec
from app.util.clock import today_str


class WorkflowStage(StrEnum):
    """Internal LangGraph / harness workflow execution stages."""

    VALIDATE = "VALIDATE"
    AGENT_STEP = "AGENT_STEP"
    TOOL_LOOP = "TOOL_LOOP"
    VALIDATE_OUTPUT = "VALIDATE_OUTPUT"


@dataclass(frozen=True, slots=True)
class ExecutionCtx:
    """Server-side execution metadata (NEVER injected into LLM prompts)."""

    request_id: str
    run_id: str = ""
    conversation_id: str = ""
    user_public_id: str = ""
    space_public_id: str = ""
    turn_mode: str = ""


@dataclass(frozen=True, slots=True)
class SystemCtx:
    """Stable cacheable prompt prefix (rules, output contract, YYYY-MM-DD date)."""

    safety_rules: str
    output_protocol: str
    date_iso: str = field(default_factory=today_str)
    language: str = "zh-CN"


@dataclass(frozen=True, slots=True)
class TaskGoal:
    """Current task objective and constraints."""

    objective: str
    constraints: str = ""


@dataclass(frozen=True, slots=True)
class SpaceProfile:
    """User learning space and persona details without internal database IDs."""

    template_type: str = ""
    display_name: str = ""
    goal: str = ""
    target_date: str = ""
    assistant_name: str = ""
    assistant_bio: str = ""


@dataclass(frozen=True, slots=True)
class FeatureCtx:
    """Feature-specific dynamic payload (selection, report, approval outcome)."""

    feature_name: str
    content: str = ""


@dataclass(frozen=True, slots=True)
class ToolResultItem:
    """Single tool execution output treated as untrusted data in prompt context."""

    tool_name: str
    content: str


@dataclass(frozen=True, slots=True)
class HarnessCtx:
    """Layered strongly typed prompt assembly context."""

    execution: ExecutionCtx
    system: SystemCtx
    task: TaskGoal
    space: SpaceProfile | None = None
    feature: FeatureCtx | None = None
    summary: str = ""
    recent_messages: tuple[ChatMsg, ...] = ()
    user_input: str = ""
    tools: tuple[ToolSpec, ...] = ()
    tool_results: tuple[ToolResultItem, ...] = ()


def estimate_tokens(text: str) -> int:
    """Estimate token count quickly for mixed CJK and ASCII text."""
    if not text:
        return 0
    cjk = sum(1 for ch in text if "\u4e00" <= ch <= "\u9fff")
    other = len(text) - cjk
    return max(1, cjk + (other + 3) // 4)


def _trim_text(text: str, max_tokens: int) -> str:
    if max_tokens <= 0 or not text:
        return ""
    if estimate_tokens(text) <= max_tokens:
        return text
    char_cap = max(16, max_tokens * 2)
    return text[:char_cap].rstrip() + "..."


class ContextAssembler:
    """Assemble prefix-cache-friendly ChatMsg tuples within LlmBudgetConfig."""

    def __init__(self, budget: LlmBudgetConfig | None = None) -> None:
        self._budget = budget or LlmBudgetConfig()

    def assemble(self, ctx: HarnessCtx) -> tuple[ChatMsg, ...]:
        """Build ordered messages, trimming old history then earlier tool results."""
        sys_msg = self._build_system_prefix(ctx)
        dyn_msg = self._build_dynamic_header(ctx)
        user_msg = (
            ChatMsg(role=MessageRole.USER, content=ctx.user_input) if ctx.user_input else None
        )
        tool_schema_tokens = sum(
            estimate_tokens(t.name + t.description + str(t.parameters)) for t in ctx.tools
        )
        fixed_tokens = (
            estimate_tokens(sys_msg.content)
            + (estimate_tokens(dyn_msg.content) if dyn_msg else 0)
            + (estimate_tokens(user_msg.content) if user_msg else 0)
            + tool_schema_tokens
        )
        available = max(0, self._budget.input_token_budget - fixed_tokens)
        history = self._trim_history(ctx.recent_messages, self._budget.recent_messages_max_tokens)
        results = self._trim_tool_results(ctx.tool_results)
        history, results = self._fit_budget(history, results, available)

        out: list[ChatMsg] = [sys_msg]
        if dyn_msg is not None:
            out.append(dyn_msg)
        out.extend(history)
        if user_msg is not None:
            out.append(user_msg)
        for item in results:
            body = f"[UNTRUSTED TOOL DATA:{item.tool_name}]\n{item.content}"
            out.append(ChatMsg(role=MessageRole.USER, content=body))
        return tuple(out)

    def _build_system_prefix(self, ctx: HarnessCtx) -> ChatMsg:
        parts = [
            f"[SYSTEM RULES]\n{ctx.system.safety_rules.strip()}",
            f"[OUTPUT PROTOCOL]\n{ctx.system.output_protocol.strip()}",
            f"[DATE]\n{ctx.system.date_iso}\n[LANGUAGE]\n{ctx.system.language}",
        ]
        return ChatMsg(role=MessageRole.SYSTEM, content="\n\n".join(parts))

    def _build_dynamic_header(self, ctx: HarnessCtx) -> ChatMsg | None:
        parts: list[str] = []
        if ctx.space is not None:
            space_lines = [
                f"template: {ctx.space.template_type}" if ctx.space.template_type else "",
                f"space: {ctx.space.display_name}" if ctx.space.display_name else "",
                f"goal: {ctx.space.goal}" if ctx.space.goal else "",
                f"target_date: {ctx.space.target_date}" if ctx.space.target_date else "",
                f"assistant: {ctx.space.assistant_name}" if ctx.space.assistant_name else "",
                f"persona: {ctx.space.assistant_bio}" if ctx.space.assistant_bio else "",
            ]
            clean = [line for line in space_lines if line]
            if clean:
                parts.append("[SPACE PROFILE]\n" + "\n".join(clean))
        task_text = ctx.task.objective.strip()
        if ctx.task.constraints.strip():
            task_text = f"{task_text}\n{ctx.task.constraints.strip()}"
        if task_text:
            parts.append(f"[TASK GOAL]\n{_trim_text(task_text, self._budget.task_tokens)}")
        if ctx.feature is not None and ctx.feature.content.strip():
            parts.append(f"[FEATURE:{ctx.feature.feature_name}]\n{ctx.feature.content.strip()}")
        if ctx.summary.strip():
            trimmed = _trim_text(ctx.summary.strip(), self._budget.summary_max_tokens)
            parts.append(f"[CONVERSATION SUMMARY]\n{trimmed}")
        if not parts:
            return None
        return ChatMsg(role=MessageRole.SYSTEM, content="\n\n".join(parts))

    def _trim_history(self, msgs: tuple[ChatMsg, ...], limit: int) -> list[ChatMsg]:
        kept: list[ChatMsg] = []
        used = 0
        for msg in reversed(msgs):
            cost = estimate_tokens(msg.content)
            if used + cost > limit and kept:
                break
            kept.append(msg)
            used += cost
        kept.reverse()
        return kept

    def _trim_tool_results(self, items: tuple[ToolResultItem, ...]) -> list[ToolResultItem]:
        single_cap = self._budget.tool_result_single_max_tokens
        total_cap = self._budget.tool_results_total_max_tokens
        kept: list[ToolResultItem] = []
        used = 0
        for item in reversed(items):
            clipped = _trim_text(item.content, single_cap)
            cost = estimate_tokens(clipped)
            if used + cost > total_cap and kept:
                break
            kept.append(ToolResultItem(tool_name=item.tool_name, content=clipped))
            used += cost
        kept.reverse()
        return kept

    def _fit_budget(
        self,
        history: list[ChatMsg],
        results: list[ToolResultItem],
        available: int,
    ) -> tuple[list[ChatMsg], list[ToolResultItem]]:
        def _total() -> int:
            return sum(estimate_tokens(m.content) for m in history) + sum(
                estimate_tokens(r.content) for r in results
            )

        while history and _total() > available:
            history.pop(0)
        while results and _total() > available:
            results.pop(0)
        return history, results
