"""Stateless assistant feature workflows: report, recommendations, quick-reader, cleanup."""

from __future__ import annotations

import json

from pydantic import BaseModel, ConfigDict, Field

from app.assistant.models import (
    CorrectionItem,
    CorrectionSource,
    CorrectTextIn,
    CorrectTextOut,
    InterpretReportIn,
    QuickReaderIn,
    RecommendIn,
    RecommendItem,
    RecommendOut,
)
from app.config.models import LlmBudgetConfig
from app.harness.context import (
    ContextAssembler,
    ExecutionCtx,
    FeatureCtx,
    HarnessCtx,
    SystemCtx,
    TaskGoal,
    WorkflowStage,
)
from app.harness.events import EventBus, EventKind, HarnessEvent
from app.harness.json_output import generate_structured
from app.providers.types import ChatMsg, ChatProvider, ChatRequest, MessageRole, TokenUsage

_BASE_RULES = "You are Cognora (知间). Output factual, helpful Chinese study guidance."


class _RecommendEnvelope(BaseModel):
    model_config = ConfigDict(extra="forbid")
    items: list[RecommendItem] = Field(min_length=1, max_length=5)


class _CorrectionEnvelope(BaseModel):
    model_config = ConfigDict(extra="forbid")
    corrected_text: str = Field(min_length=1)
    corrections: list[CorrectionItem] = Field(default_factory=list)
    confidence: float = Field(default=0.9, ge=0.0, le=1.0)


async def stream_interpret_report(
    req: InterpretReportIn,
    provider: ChatProvider,
    bus: EventBus,
    *,
    budget: LlmBudgetConfig,
    user_id: str = "",
) -> None:
    """Stream weekly study report interpretation (zero tools)."""
    assembler = ContextAssembler(budget)
    ctx = HarnessCtx(
        execution=ExecutionCtx(request_id=req.request_id),
        system=SystemCtx(
            safety_rules=_BASE_RULES,
            output_protocol="Interpret the 7-day study metrics and provide 3 concrete next steps.",
        ),
        task=TaskGoal(objective="Interpret weekly study report JSON."),
        feature=FeatureCtx(feature_name="WEEKLY_REPORT", content=req.report_json),
        user_input="请解读这份近 7 天学习周报, 指出进步、薄弱点与下周可执行建议。",
    )
    await _stream_text_feature(
        request_id=req.request_id,
        field="interpretation",
        messages=assembler.assemble(ctx),
        provider=provider,
        bus=bus,
        max_tokens=budget.output_token_reserve,
        user_id=user_id,
        thinking=False,
    )


async def stream_quick_reader(
    req: QuickReaderIn,
    provider: ChatProvider,
    bus: EventBus,
    *,
    budget: LlmBudgetConfig,
    user_id: str = "",
) -> None:
    """Stateless quick-reader chat using client-supplied history_messages (zero tools)."""
    assembler = ContextAssembler(budget)
    excerpt = (
        f"material: {req.material_title}\n"
        f"action: {req.action}\n"
        f"context_before: {req.context_before}\n"
        f"selected_text: {req.selected_text}\n"
        f"context_after: {req.context_after}"
    )
    history = tuple(
        ChatMsg(
            role=MessageRole.ASSISTANT if m.role.lower() == "assistant" else MessageRole.USER,
            content=m.content,
        )
        for m in req.history_messages
    )
    prompt = req.question.strip() or f"请针对选中文本执行操作: {req.action}"
    ctx = HarnessCtx(
        execution=ExecutionCtx(request_id=req.request_id),
        system=SystemCtx(
            safety_rules=_BASE_RULES,
            output_protocol="Answer strictly grounded in the selected text and adjacent context.",
        ),
        task=TaskGoal(objective=f"Quick reader assistance ({req.action})."),
        feature=FeatureCtx(feature_name="QUICK_READER", content=excerpt),
        recent_messages=history,
        user_input=prompt,
    )
    await _stream_text_feature(
        request_id=req.request_id,
        field="reply",
        messages=assembler.assemble(ctx),
        provider=provider,
        bus=bus,
        max_tokens=budget.output_token_reserve,
        user_id=user_id,
        thinking=False,
    )


async def run_generate_recommendations(
    req: RecommendIn,
    provider: ChatProvider,
    *,
    budget: LlmBudgetConfig,
    user_id: str = "",
) -> RecommendOut:
    """Generate 1..5 structured practice recommendations with JSON dual guarantee."""
    assembler = ContextAssembler(budget)
    tags_text = ", ".join(req.knowledge_tags)
    protocol = (
        'Return strictly valid JSON: {"items": [{"question": "...", "answer_text": "...", '
        '"knowledge_tags": ["..."], "reason": "...", "priority": 3}]}. '
        f"Produce at most {req.count} items."
    )
    ctx = HarnessCtx(
        execution=ExecutionCtx(request_id=req.request_id),
        system=SystemCtx(safety_rules=_BASE_RULES, output_protocol=protocol),
        task=TaskGoal(objective=f"Generate {req.count} practice questions for: {tags_text}."),
        user_input=f"请针对知识点 [{tags_text}] 生成 {req.count} 道高质量练习题, 输出 json。",
    )
    chat_req = ChatRequest(
        messages=assembler.assemble(ctx),
        max_tokens=budget.output_token_reserve,
        json_mode=True,
        user_id=user_id,
        thinking=False,
    )
    envelope, _ = await generate_structured(provider, chat_req, _RecommendEnvelope, max_retries=1)
    return RecommendOut(
        request_id=req.request_id,
        items=envelope.items[: req.count],
        source=req.source or "AI",
        model=provider.model_name,
    )


async def run_correct_text(
    req: CorrectTextIn,
    provider: ChatProvider,
    *,
    budget: LlmBudgetConfig,
    user_id: str = "",
) -> CorrectTextOut:
    """Clean up OCR text with dual-guarantee JSON output."""
    assembler = ContextAssembler(budget)
    protocol = (
        'Return strictly valid JSON: {"corrected_text": "...", '
        '"corrections": [{"from": "...", "to": "...", "type": "TYPO|PUNCTUATION|FORMAT"}], '
        '"confidence": 0.95}. Preserve mathematical meaning.'
    )
    ctx = HarnessCtx(
        execution=ExecutionCtx(request_id=req.request_id),
        system=SystemCtx(safety_rules=_BASE_RULES, output_protocol=protocol),
        task=TaskGoal(objective=f"Correct OCR errors in {req.text_kind.value} text."),
        user_input=f"请纠正以下 OCR 文本中的错别字、标点与格式问题, 输出 json:\n{req.raw_text}",
    )
    chat_req = ChatRequest(
        messages=assembler.assemble(ctx),
        max_tokens=min(budget.output_token_reserve, 2048),
        json_mode=True,
        user_id=user_id,
        thinking=False,
    )
    envelope, _ = await generate_structured(provider, chat_req, _CorrectionEnvelope, max_retries=1)
    needs_confirm = envelope.confidence < 0.90
    return CorrectTextOut(
        raw_text=req.raw_text,
        corrected_text=envelope.corrected_text,
        corrections=envelope.corrections,
        confidence=envelope.confidence,
        source=CorrectionSource.SERVER_HARNESS,
        needs_confirmation=needs_confirm,
    )


async def _stream_text_feature(
    *,
    request_id: str,
    field: str,
    messages: tuple[ChatMsg, ...],
    provider: ChatProvider,
    bus: EventBus,
    max_tokens: int,
    user_id: str,
    thinking: bool | None = None,
) -> None:
    await bus.emit(HarnessEvent(event=EventKind.START, request_id=request_id))
    await bus.emit(
        HarnessEvent(
            event=EventKind.STAGE,
            request_id=request_id,
            stage=WorkflowStage.AGENT_STEP.value,
        )
    )
    parts: list[str] = []
    usage = TokenUsage()
    req = ChatRequest(messages=messages, max_tokens=max_tokens, user_id=user_id, thinking=thinking)
    async for chunk in provider.stream(req):
        if chunk.delta:
            parts.append(chunk.delta)
            await bus.emit(
                HarnessEvent(
                    event=EventKind.DELTA,
                    request_id=request_id,
                    field=field,
                    delta=chunk.delta,
                )
            )
        if chunk.usage is not None:
            usage = usage.add(chunk.usage)
    final_payload = json.dumps(
        {field: "".join(parts), "model": provider.model_name}, ensure_ascii=False
    )
    await bus.emit(
        HarnessEvent(
            event=EventKind.FINAL,
            request_id=request_id,
            result_json=final_payload,
            input_tokens=usage.input_tokens,
            output_tokens=usage.output_tokens,
            cache_hit_tokens=usage.cache_hit_tokens,
        )
    )
    await bus.emit(HarnessEvent(event=EventKind.DONE, request_id=request_id))
