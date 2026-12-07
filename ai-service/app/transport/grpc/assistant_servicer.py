"""Async gRPC servicer for AssistantHarnessService (strict 3-step template)."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from typing import Any

import grpc
from cognora.v1 import assistant_harness_pb2, assistant_harness_pb2_grpc

from app.assistant.models import (
    ApprovalDecision,
    ApprovalOutcomeIn,
    ChatTurnMsg,
    CorrectionSource,
    CorrectionType,
    CorrectTextIn,
    ExecuteTurnIn,
    InterpretReportIn,
    QuickReaderIn,
    RecommendIn,
    SpaceInput,
    TextKind,
    TurnMode,
)
from app.assistant.service import AssistantService
from app.auth.token import get_verified_claims
from app.harness.events import HarnessEvent
from app.transport.grpc.errors import _abort_grpc

_LOG = logging.getLogger(__name__)

_TURN_MODE_MAP = {
    assistant_harness_pb2.TURN_MODE_NEW_MESSAGE: TurnMode.NEW_MESSAGE,
    assistant_harness_pb2.TURN_MODE_RESUME_INPUT: TurnMode.RESUME_INPUT,
    assistant_harness_pb2.TURN_MODE_APPROVAL_SUMMARY: TurnMode.APPROVAL_SUMMARY,
}
_DECISION_MAP = {
    assistant_harness_pb2.APPROVAL_DECISION_APPROVED: ApprovalDecision.APPROVED,
    assistant_harness_pb2.APPROVAL_DECISION_REJECTED: ApprovalDecision.REJECTED,
}
_TEXT_KIND_MAP = {
    assistant_harness_pb2.TEXT_KIND_QUESTION: TextKind.QUESTION,
    assistant_harness_pb2.TEXT_KIND_ANSWER: TextKind.ANSWER,
    assistant_harness_pb2.TEXT_KIND_NOTE: TextKind.NOTE,
}
_CORRECTION_TYPE_OUT = {
    CorrectionType.TYPO: assistant_harness_pb2.CORRECTION_TYPE_TYPO,
    CorrectionType.PUNCTUATION: assistant_harness_pb2.CORRECTION_TYPE_PUNCTUATION,
    CorrectionType.FORMAT: assistant_harness_pb2.CORRECTION_TYPE_FORMAT,
}
_CORRECTION_SRC_OUT = {
    CorrectionSource.SERVER_HARNESS: assistant_harness_pb2.CORRECTION_SOURCE_SERVER_HARNESS,
}


class AssistantServicer(assistant_harness_pb2_grpc.AssistantHarnessServiceServicer):
    """Thin async gRPC adapter delegating all orchestration to AssistantService."""

    def __init__(self, service: AssistantService) -> None:
        self._service = service

    async def PingAssistantHarness(
        self,
        request: assistant_harness_pb2.PingAssistantHarnessRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> assistant_harness_pb2.PingAssistantHarnessResponse:
        """Lightweight liveness probe for AssistantHarnessService."""
        _ = context
        return assistant_harness_pb2.PingAssistantHarnessResponse(
            request_id=request.request_id,
            service="cognora-ai-service",
            status="OK",
        )

    async def ExecuteTurn(
        self,
        request: assistant_harness_pb2.ExecuteTurnRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[assistant_harness_pb2.HarnessEvent]:
        """Stream stateless ExecuteTurn events across all 3 TurnModes."""
        try:
            cmd = _to_execute_turn(request)
            claims = get_verified_claims()
            async for evt in self._service.execute_turn(
                cmd,
                user_id=claims.uid or "" if claims else "",
                allowed_tools=claims.allowed_tools if claims else None,
            ):
                yield _to_proto_event(evt)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def InterpretReport(
        self,
        request: assistant_harness_pb2.InterpretReportRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[assistant_harness_pb2.HarnessEvent]:
        """Stream 7-day study report interpretation."""
        try:
            cmd = InterpretReportIn(request_id=request.request_id, report_json=request.report_json)
            claims = get_verified_claims()
            async for evt in self._service.interpret_report(
                cmd, user_id=claims.uid or "" if claims else ""
            ):
                yield _to_proto_event(evt)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def GenerateRecommendations(
        self,
        request: assistant_harness_pb2.GenerateRecommendationsRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> assistant_harness_pb2.GenerateRecommendationsResponse:
        """Generate structured practice question drafts."""
        try:
            cmd = RecommendIn(
                request_id=request.request_id,
                knowledge_tags=list(request.knowledge_tags),
                count=request.count or 3,
                source=request.source or "AI",
            )
            claims = get_verified_claims()
            out = await self._service.generate_recommendations(
                cmd, user_id=claims.uid or "" if claims else ""
            )
            return assistant_harness_pb2.GenerateRecommendationsResponse(
                request_id=out.request_id,
                items=[
                    assistant_harness_pb2.RecommendationDraft(
                        question=it.question,
                        answer_text=it.answer_text,
                        knowledge_tags=it.knowledge_tags,
                        reason=it.reason,
                        priority=it.priority,
                    )
                    for it in out.items
                ],
                source=out.source,
                model=out.model,
            )
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def QuickReaderChat(
        self,
        request: assistant_harness_pb2.QuickReaderChatRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[assistant_harness_pb2.HarnessEvent]:
        """Stream stateless quick-reader chat with client-passed history_messages."""
        try:
            cmd = QuickReaderIn(
                request_id=request.request_id,
                material_id=request.material_id,
                material_title=request.material_title,
                selected_text=request.selected_text,
                context_before=request.context_before,
                context_after=request.context_after,
                action=request.action or "EXPLAIN",
                question=request.question,
                history_messages=[
                    ChatTurnMsg(role=m.role, content=m.content) for m in request.history_messages
                ],
            )
            claims = get_verified_claims()
            async for evt in self._service.quick_reader_chat(
                cmd, user_id=claims.uid or "" if claims else ""
            ):
                yield _to_proto_event(evt)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def CorrectText(
        self,
        request: assistant_harness_pb2.CorrectTextRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> assistant_harness_pb2.CorrectTextResponse:
        """Clean up OCR text into structured correction suggestions."""
        try:
            cmd = CorrectTextIn(
                request_id=request.request_id,
                raw_text=request.raw_text,
                source_record_id=request.source_record_id,
                text_kind=_TEXT_KIND_MAP.get(request.text_kind, TextKind.QUESTION),
            )
            claims = get_verified_claims()
            out = await self._service.correct_text(cmd, user_id=claims.uid or "" if claims else "")
            return assistant_harness_pb2.CorrectTextResponse(
                raw_text=out.raw_text,
                corrected_text=out.corrected_text,
                corrections=[
                    assistant_harness_pb2.TextCorrection(
                        **{
                            "from": c.source_text,
                            "to": c.target_text,
                            "type": _CORRECTION_TYPE_OUT[c.type],
                        }
                    )
                    for c in out.corrections
                ],
                confidence=out.confidence,
                source=_CORRECTION_SRC_OUT[out.source],
                needs_confirmation=out.needs_confirmation,
            )
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)


def _to_execute_turn(req: assistant_harness_pb2.ExecuteTurnRequest) -> ExecuteTurnIn:
    mode = _TURN_MODE_MAP.get(req.turn_mode)
    if mode is None:
        raise ValueError("turn_mode is required")
    space = None
    if req.HasField("space_context"):
        sc = req.space_context
        space = SpaceInput(
            public_id=sc.public_id,
            template_type=sc.template_type,
            display_name=sc.display_name,
            assistant_name=sc.assistant_name,
            assistant_bio=sc.assistant_bio,
            target_date=sc.target_date,
            goal=sc.goal,
        )
    outcome = None
    if req.HasField("approval_outcome"):
        ao = req.approval_outcome
        decision = _DECISION_MAP.get(ao.decision)
        if decision is None:
            raise ValueError("approval_outcome.decision is required")
        outcome = ApprovalOutcomeIn(
            sequence_no=ao.sequence_no,
            tool_name=ao.tool_name,
            decision=decision,
            result_json=ao.result_json,
            preview_json=ao.preview_json,
        )
    return ExecuteTurnIn(
        request_id=req.request_id,
        conversation_id=req.conversation_id,
        run_id=req.run_id,
        turn_mode=mode,
        space_context=space,
        summary=req.summary,
        recent_messages=[ChatTurnMsg(role=m.role, content=m.content) for m in req.recent_messages],
        user_input=req.user_input,
        pending_input_prompt=req.pending_input_prompt,
        approval_outcome=outcome,
    )


def _to_proto_event(evt: HarnessEvent) -> assistant_harness_pb2.HarnessEvent:
    return assistant_harness_pb2.HarnessEvent(
        event=evt.event.value,
        request_id=evt.request_id,
        run_id=evt.run_id,
        stage=evt.stage,
        field=evt.field,
        delta=evt.delta,
        seq=evt.seq,
        error_code=evt.error_code,
        error_message=evt.error_message,
        result_json=evt.result_json,
        resource_id=evt.resource_id,
        state_version=evt.state_version,
        input_tokens=evt.input_tokens,
        output_tokens=evt.output_tokens,
        cache_hit_tokens=evt.cache_hit_tokens,
    )
