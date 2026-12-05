"""Tool schemas, intent-based pruning, local-dict dedup, and dispatch."""

from __future__ import annotations

import json
import logging
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Literal, Protocol

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from app.assistant.models import TurnMode
from app.clients.business_tool import ALLOWED_REVERSE_TOOLS, ToolCallResult
from app.clients.errors import ToolClientError
from app.providers.types import ToolSpec
from app.util.ids import hash_json

_LOG = logging.getLogger(__name__)

CONTROL_TOOLS = frozenset({"request_input"})
APPROVAL_TOOLS = frozenset({"plan_generate", "plan_delete_preview"})

_TOOL_CFG = ConfigDict(populate_by_name=True, extra="forbid")


class RequestInputArgs(BaseModel):
    """Ask the user a follow-up question (pauses Run in WAITING_INPUT)."""

    model_config = _TOOL_CFG
    prompt: str = Field(min_length=1)
    reason: str = ""


class PlanQueryArgs(BaseModel):
    """Read-only query for user study plans."""

    model_config = _TOOL_CFG
    range: Literal["THIS_WEEK", "LAST_7_DAYS", "ALL"] = "THIS_WEEK"
    statuses: list[str] = Field(default_factory=list)
    limit: int = Field(default=20, ge=1, le=50)


class WrongbookQueryArgs(BaseModel):
    """Read-only query for wrongbook records."""

    model_config = _TOOL_CFG
    sort: Literal["RECENT", "PRIORITY"] = "PRIORITY"
    knowledge_tag: str | None = Field(default=None, alias="knowledgeTag")
    limit: int = Field(default=20, ge=1, le=50)


class ReportQueryArgs(BaseModel):
    """Read-only 7-day study report query."""

    model_config = _TOOL_CFG
    range: Literal["LAST_7_DAYS"] = "LAST_7_DAYS"
    knowledge_tag: str | None = Field(default=None, alias="knowledgeTag")


class PlanUpdateArgs(BaseModel):
    """Low-risk reversible AUTO update to an existing plan."""

    model_config = _TOOL_CFG
    plan_public_id: str = Field(alias="planPublicId", min_length=1)
    title: str | None = None
    end_date: str | None = Field(default=None, alias="endDate")
    status: str | None = None


class TargetDateArgs(BaseModel):
    """Low-risk reversible AUTO update to exam target date."""

    model_config = _TOOL_CFG
    exam_date: str | None = Field(default=None, alias="examDate")


class ReciteArticleArgs(BaseModel):
    """Low-risk reversible AUTO creation of a recite article."""

    model_config = _TOOL_CFG
    title: str = Field(min_length=1, max_length=120)
    content: str = Field(min_length=1)


class RecommendGenArgs(BaseModel):
    """Low-risk AUTO recommendation generation."""

    model_config = _TOOL_CFG
    knowledge_tags: list[str] = Field(alias="knowledgeTags", min_length=1, max_length=10)
    count: int = Field(default=3, ge=1, le=5)
    source: Literal["AI", "RULE"] = "AI"


class PlanGenerateArgs(BaseModel):
    """High-risk approval trigger that drafts a new study plan."""

    model_config = _TOOL_CFG
    goal: str = Field(min_length=1)
    date_range: int = Field(alias="dateRange", ge=1, le=30)
    task_count_per_day: int = Field(default=2, alias="taskCountPerDay", ge=1, le=8)
    duration_minutes: int = Field(default=30, alias="durationMinutes", ge=5, le=240)
    knowledge_tags: list[str] = Field(default_factory=list, alias="knowledgeTags")


class PlanDeleteArgs(BaseModel):
    """High-risk approval trigger that previews deleting a study plan."""

    model_config = _TOOL_CFG
    plan_public_id: str = Field(alias="planPublicId", min_length=1)


_TOOL_REGISTRY: dict[str, tuple[type[BaseModel], str]] = {
    "request_input": (RequestInputArgs, "Ask the user for missing details before continuing."),
    "plan_query": (PlanQueryArgs, "Query study plans in the active learning space."),
    "wrongbook_query": (WrongbookQueryArgs, "Query wrongbook items by recency or priority."),
    "report_query": (ReportQueryArgs, "Query the 7-day study report metrics."),
    "plan_update": (PlanUpdateArgs, "Update title, endDate, or status of an existing study plan."),
    "target_date_update": (TargetDateArgs, "Update or clear the exam target countdown date."),
    "recite_article_create": (ReciteArticleArgs, "Create a new recitation article."),
    "recommendation_generate": (
        RecommendGenArgs,
        "Generate 1 to 5 practice recommendations when explicitly requested.",
    ),
    "plan_generate": (
        PlanGenerateArgs,
        "Draft a study plan (<= 30 days) for explicit user approval.",
    ),
    "plan_delete_preview": (
        PlanDeleteArgs,
        "Preview deleting a study plan for explicit user approval.",
    ),
}

_REPORT_ZH = ("周报", "学习报告", "报告", "学情", "统计", "进度", "汇总", "总结", "趋势")
_REPORT_EXTRA = ("最近一周", "report", "weekly", "stats")
_PLAN_VERBS_ZH = ("生成", "制定", "安排", "规划", "创建", "新建", "设计", "做一份", "排")
_PLAN_VERBS_EN = ("create", "generate", "make")

_INTENT_KEYWORDS: dict[str, tuple[str, ...]] = {
    "plan_query": ("计划", "安排", "任务", "plan", "schedule", "task"),
    "wrongbook_query": ("错题", "薄弱", "wrong", "mistake"),
    "report_query": (*_REPORT_ZH, *_REPORT_EXTRA),
    "plan_update": ("修改计划", "调整计划", "更新计划", "延期", "update plan", "reschedule"),
    "target_date_update": ("倒计时", "考试日期", "目标日期", "exam date", "target date"),
    "recite_article_create": ("背诵", "新建文章", "添加背诵", "recite", "memorize"),
    "recommendation_generate": ("推荐", "练习题", "出题", "recommend", "practice"),
    "plan_generate": ("制定计划", "生成计划", "新计划", "学习计划", "create plan", "study plan"),
    "plan_delete_preview": ("删除计划", "删掉计划", "取消计划", "delete plan", "remove plan"),
}

_INTENT_PAIRS: dict[str, tuple[tuple[str, ...], tuple[str, ...]]] = {
    "plan_generate": (("计划", "plan"), (*_PLAN_VERBS_ZH, *_PLAN_VERBS_EN)),
}


class BusinessToolCaller(Protocol):
    """Narrow async protocol satisfied by BusinessToolClient and fakes."""

    async def execute(
        self,
        *,
        request_id: str,
        run_id: str,
        tool_name: str,
        arguments_json: str,
        idempotency_key: str,
        arguments_hash: str,
    ) -> ToolCallResult:
        """Invoke a permitted reverse business tool."""
        ...


@dataclass(frozen=True, slots=True)
class ToolOutcome:
    """Result produced by ToolDispatcher for one model tool call."""

    tool_name: str
    result_json: str
    is_error: bool = False
    pause_kind: str = ""
    pause_payload_json: str = ""
    deduplicated: bool = False


def _matches_intent(name: str, text: str) -> bool:
    if any(kw in text for kw in _INTENT_KEYWORDS[name]):
        return True
    pair = _INTENT_PAIRS.get(name)
    if pair is None:
        return False
    nouns, verbs = pair
    return any(n in text for n in nouns) and any(v in text for v in verbs)


def _intent_text(
    mode: TurnMode,
    user_input: str,
    pending_prompt: str,
    recent_texts: Sequence[str],
) -> str:
    parts = [user_input]
    if mode is TurnMode.RESUME_INPUT:
        if pending_prompt:
            parts.append(pending_prompt)
        parts.extend(t for t in recent_texts if t)
    return "\n".join(parts).lower()


def select_tools(
    mode: TurnMode,
    user_input: str,
    *,
    allowed_tools: tuple[str, ...] | None = None,
    pending_prompt: str = "",
    recent_texts: Sequence[str] = (),
) -> tuple[ToolSpec, ...]:
    """Return intent-pruned ToolSpecs; APPROVAL_SUMMARY always receives zero tools."""
    if mode is TurnMode.APPROVAL_SUMMARY:
        return ()
    text = _intent_text(mode, user_input, pending_prompt, recent_texts)
    picked: list[str] = ["request_input"]
    for name in _INTENT_KEYWORDS:
        if _matches_intent(name, text):
            picked.append(name)
    if len(picked) == 1:
        picked.extend(["plan_query", "wrongbook_query", "report_query"])
    if allowed_tools is not None:
        allow_set = set(allowed_tools) | CONTROL_TOOLS | APPROVAL_TOOLS
        picked = [name for name in picked if name in allow_set]
    specs: list[ToolSpec] = []
    for name in picked:
        model_cls, desc = _TOOL_REGISTRY[name]
        specs.append(
            ToolSpec(
                name=name,
                description=desc,
                parameters=model_cls.model_json_schema(by_alias=True),
            )
        )
    return tuple(specs)


class ToolDispatcher:
    """Validate, locally deduplicate, and dispatch assistant tool invocations."""

    def __init__(self, caller: BusinessToolCaller | None = None) -> None:
        self._caller = caller
        self._cache: dict[tuple[str, str], ToolOutcome] = {}

    async def dispatch(
        self,
        *,
        request_id: str,
        run_id: str,
        tool_name: str,
        arguments_json: str,
        allowed_tools: tuple[str, ...] | None = None,
    ) -> ToolOutcome:
        """Validate args, check local Run dedup cache, and execute or emit pause."""
        if tool_name not in _TOOL_REGISTRY:
            return _err_outcome(tool_name, "4030", f"tool '{tool_name}' is not registered")
        if (
            allowed_tools is not None
            and tool_name in ALLOWED_REVERSE_TOOLS
            and tool_name not in allowed_tools
        ):
            return _err_outcome(tool_name, "4030", f"tool '{tool_name}' is not permitted")
        validated, err = _validate_args(tool_name, arguments_json)
        if err is not None or validated is None:
            return _err_outcome(tool_name, "4000", err or "invalid tool arguments")
        norm_dict = validated.model_dump(by_alias=True, exclude_none=True)
        args_hash = hash_json(norm_dict)
        cache_key = (tool_name, args_hash)
        cached = self._cache.get(cache_key)
        if cached is not None:
            return ToolOutcome(
                tool_name=cached.tool_name,
                result_json=cached.result_json,
                is_error=cached.is_error,
                pause_kind=cached.pause_kind,
                pause_payload_json=cached.pause_payload_json,
                deduplicated=True,
            )
        outcome = await self._execute_validated(
            request_id=request_id,
            run_id=run_id,
            tool_name=tool_name,
            norm_dict=norm_dict,
            args_hash=args_hash,
        )
        if not outcome.is_error:
            self._cache[cache_key] = outcome
        return outcome

    async def _execute_validated(
        self,
        *,
        request_id: str,
        run_id: str,
        tool_name: str,
        norm_dict: dict[str, object],
        args_hash: str,
    ) -> ToolOutcome:
        if tool_name == "request_input":
            payload = json.dumps(
                {"kind": "INPUT", "prompt": norm_dict["prompt"], "reason": norm_dict.get("reason")},
                ensure_ascii=False,
            )
            return ToolOutcome(
                tool_name=tool_name,
                result_json=payload,
                pause_kind="INPUT",
                pause_payload_json=payload,
            )
        if tool_name in APPROVAL_TOOLS:
            payload = json.dumps(
                {
                    "kind": "APPROVAL",
                    "approvalRequired": True,
                    "toolName": tool_name,
                    "payloadHash": args_hash,
                    "arguments": norm_dict,
                },
                ensure_ascii=False,
            )
            return ToolOutcome(
                tool_name=tool_name,
                result_json=payload,
                pause_kind="APPROVAL",
                pause_payload_json=payload,
            )
        return await self._call_remote(
            request_id=request_id,
            run_id=run_id,
            tool_name=tool_name,
            norm_dict=norm_dict,
            args_hash=args_hash,
        )

    async def _call_remote(
        self,
        *,
        request_id: str,
        run_id: str,
        tool_name: str,
        norm_dict: dict[str, object],
        args_hash: str,
    ) -> ToolOutcome:
        if self._caller is None:
            return _err_outcome(tool_name, "5023", "business tool client is not configured")
        try:
            res = await self._caller.execute(
                request_id=request_id,
                run_id=run_id,
                tool_name=tool_name,
                arguments_json=json.dumps(norm_dict, ensure_ascii=False),
                idempotency_key=f"{run_id}:{tool_name}:{args_hash[:12]}",
                arguments_hash=args_hash,
            )
        except ToolClientError as exc:
            _LOG.warning("reverse tool call failed", exc_info=True, extra={"tool_name": tool_name})
            return _err_outcome(tool_name, exc.code, "business tool call failed")
        if res.is_error:
            return _err_outcome(
                tool_name, res.error_code or "4000", res.error_message or "rejected"
            )
        return ToolOutcome(tool_name=tool_name, result_json=res.result_json or "{}")


def _validate_args(tool_name: str, raw_json: str) -> tuple[BaseModel | None, str | None]:
    model_cls = _TOOL_REGISTRY[tool_name][0]
    try:
        parsed = json.loads(raw_json or "{}")
    except json.JSONDecodeError:
        return None, "arguments must be valid JSON object"
    if not isinstance(parsed, dict):
        return None, "arguments must be a JSON object"
    try:
        return model_cls.model_validate(parsed), None
    except ValidationError as exc:
        issues = [
            f"{'.'.join(str(p) for p in item['loc'])}: {item['msg']}" for item in exc.errors()[:4]
        ]
        return None, "invalid arguments: " + "; ".join(issues)


def _err_outcome(tool_name: str, code: str, message: str) -> ToolOutcome:
    payload = json.dumps({"isError": True, "code": code, "message": message}, ensure_ascii=False)
    return ToolOutcome(tool_name=tool_name, result_json=payload, is_error=True)
