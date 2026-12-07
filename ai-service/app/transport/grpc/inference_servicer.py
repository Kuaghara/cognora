"""Async gRPC servicer for InferenceService (strict 3-step template)."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from typing import Any

import grpc
from cognora.v1 import inference_pb2, inference_pb2_grpc

from app.auth.token import get_verified_claims
from app.inference import (
    AsrChunk,
    AsrRequest,
    AsrResult,
    AsrStreamMeta,
    FeatureEvent,
    InferenceWorkflows,
    OcrRequest,
    OcrResult,
    PhotoJudgeRequest,
    PhotoSolveRequest,
    ReciteReviewRequest,
)
from app.transport.grpc.errors import _abort_grpc

_LOG = logging.getLogger(__name__)


class InferenceServicer(inference_pb2_grpc.InferenceServiceServicer):
    """Thin async gRPC adapter delegating inference RPCs to InferenceWorkflows."""

    def __init__(self, workflows: InferenceWorkflows) -> None:
        self._workflows = workflows

    async def PingInference(
        self,
        request: inference_pb2.PingInferenceRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> inference_pb2.PingInferenceResponse:
        """Lightweight liveness probe for InferenceService."""
        _ = context
        return inference_pb2.PingInferenceResponse(
            request_id=request.request_id,
            service="cognora-ai-service",
            status="OK",
        )

    async def RecognizeOcr(
        self,
        request: inference_pb2.RecognizeOcrRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> inference_pb2.RecognizeOcrResponse:
        """Recognize text/formulas from an in-memory image."""
        try:
            cmd = OcrRequest(
                request_id=request.request_id,
                image_bytes=bytes(request.image_bytes),
                mime_type=request.mime_type or "image/jpeg",
            )
            res = await self._workflows.recognize_ocr(cmd, timeout_s=_timeout(context))
            return _to_ocr_resp(res)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def TranscribeAsr(
        self,
        request: inference_pb2.TranscribeAsrRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> inference_pb2.TranscribeAsrResponse:
        """Transcribe an in-memory audio clip."""
        try:
            cmd = AsrRequest(
                request_id=request.request_id,
                audio_bytes=bytes(request.audio_bytes),
                mime_type=request.mime_type or "audio/wav",
                language=request.language or "auto",
                sample_rate_hz=request.sample_rate_hz
                if request.HasField("sample_rate_hz")
                else None,
                channels=request.channels if request.HasField("channels") else None,
            )
            res = await self._workflows.transcribe_asr(cmd, timeout_s=_timeout(context))
            return _to_asr_resp(res)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def TranscribeAsrStream(
        self,
        request_iterator: AsyncIterator[inference_pb2.TranscribeAsrStreamRequest],
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[inference_pb2.TranscribeAsrStreamResponse]:
        """Bi-directional streaming ASR over chunked audio frames."""
        try:
            meta = await _read_asr_meta(request_iterator)
            async for chunk in self._workflows.transcribe_asr_stream(
                meta,
                _iter_audio_bytes(request_iterator),
                timeout_s=_timeout(context),
            ):
                yield inference_pb2.TranscribeAsrStreamResponse(result=_to_asr_chunk(chunk))
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def PhotoSolve(
        self,
        request: inference_pb2.PhotoSolveRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        """Stream stateless OCR -> LLM problem solve events."""
        try:
            cmd = PhotoSolveRequest(
                request_id=request.request_id,
                problem_record_id=request.problem_record_id,
                judge_session_id=request.judge_session_id,
                image_bytes=bytes(request.image_bytes),
                mime_type=request.mime_type,
                client_ocr_text=request.client_ocr_text,
            )
            async for evt in self._workflows.photo_solve(
                cmd, timeout_s=_timeout(context), user_id=_actor_uid()
            ):
                yield _to_feature_evt(evt)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def PhotoJudge(
        self,
        request: inference_pb2.PhotoJudgeRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        """Stream stateless photo grading using Go-provided reference fields."""
        try:
            cmd = PhotoJudgeRequest(
                request_id=request.request_id,
                problem_record_id=request.problem_record_id,
                judge_session_id=request.judge_session_id,
                question_text=request.question_text,
                reference_answer=request.reference_answer,
                reference_analysis=request.reference_analysis,
                reference_knowledge_tags=tuple(request.reference_knowledge_tags),
                image_bytes=bytes(request.image_bytes),
                mime_type=request.mime_type,
                client_ocr_text=request.client_ocr_text,
            )
            async for evt in self._workflows.photo_judge(
                cmd, timeout_s=_timeout(context), user_id=_actor_uid()
            ):
                yield _to_feature_evt(evt)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)

    async def ReciteReview(
        self,
        request: inference_pb2.ReciteReviewRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        """Stream stateless semantic review for borderline recitation accuracy."""
        try:
            cmd = ReciteReviewRequest(
                request_id=request.request_id,
                recite_record_id=request.recite_record_id,
                target_text=request.target_text,
                asr_text=request.asr_text,
                asr_confidence=request.asr_confidence,
                deterministic_score=request.deterministic_score,
                comparison_json=request.comparison_json or "{}",
            )
            async for evt in self._workflows.recite_review(
                cmd, timeout_s=_timeout(context), user_id=_actor_uid()
            ):
                yield _to_feature_evt(evt)
        except Exception as exc:  # noqa: BLE001
            await _abort_grpc(context, exc, _LOG)


def _actor_uid() -> str:
    claims = get_verified_claims()
    return claims.uid or "" if claims else ""


def _timeout(context: grpc.aio.ServicerContext[Any, Any]) -> float | None:
    rem = context.time_remaining()
    if rem is None or rem > 3600:
        return None
    return max(0.0, float(rem))


async def _read_asr_meta(
    iterator: AsyncIterator[inference_pb2.TranscribeAsrStreamRequest],
) -> AsrStreamMeta:
    try:
        first = await anext(iterator)
    except StopAsyncIteration as exc:
        raise ValueError("TranscribeAsrStream must open with a start message") from exc
    if first.WhichOneof("payload") != "start":
        raise ValueError("TranscribeAsrStream must open with a start message")
    st = first.start
    return AsrStreamMeta(
        request_id=first.request_id,
        mime_type=st.mime_type or "audio/wav",
        language=st.language or "auto",
        sample_rate_hz=st.sample_rate_hz if st.HasField("sample_rate_hz") else None,
        channels=st.channels if st.HasField("channels") else None,
    )


async def _iter_audio_bytes(
    iterator: AsyncIterator[inference_pb2.TranscribeAsrStreamRequest],
) -> AsyncIterator[bytes]:
    async for msg in iterator:
        kind = msg.WhichOneof("payload")
        if kind == "audio_chunk" and msg.audio_chunk:
            yield bytes(msg.audio_chunk)
        elif kind == "finish" and msg.finish:
            break


def _to_ocr_resp(res: OcrResult) -> inference_pb2.RecognizeOcrResponse:
    lines = [
        inference_pb2.OcrLine(
            text=ln.text,
            confidence=ln.confidence,
            box=inference_pb2.OcrPolygon(
                points=[inference_pb2.OcrPoint(x=pt.x, y=pt.y) for pt in ln.box.points]
            )
            if ln.box is not None
            else None,
        )
        for ln in res.lines
    ]
    return inference_pb2.RecognizeOcrResponse(
        request_id=res.request_id,
        engine=res.engine,
        model=res.model,
        device=res.device,
        text=res.text,
        confidence=res.confidence,
        min_confidence=res.min_confidence,
        lines=lines,
        inference_ms=res.inference_ms,
    )


def _to_asr_chunk(chunk: AsrChunk) -> inference_pb2.AsrChunk:
    return inference_pb2.AsrChunk(
        sequence=chunk.sequence,
        text=chunk.text,
        confidence=chunk.confidence,
        start_ms=chunk.start_ms,
        end_ms=chunk.end_ms,
        is_final=chunk.is_final,
    )


def _to_asr_resp(res: AsrResult) -> inference_pb2.TranscribeAsrResponse:
    return inference_pb2.TranscribeAsrResponse(
        request_id=res.request_id,
        engine=res.engine,
        model=res.model,
        device=res.device,
        language=res.language,
        text=res.text,
        confidence=res.confidence,
        segments=[
            inference_pb2.AsrSegment(
                text=seg.text,
                confidence=seg.confidence,
                start_ms=seg.start_ms,
                end_ms=seg.end_ms,
            )
            for seg in res.segments
        ],
        chunk_results=[_to_asr_chunk(c) for c in res.chunk_results],
        audio_duration_ms=res.audio_duration_ms,
        inference_ms=res.inference_ms,
    )


def _to_feature_evt(evt: FeatureEvent) -> inference_pb2.FeatureEvent:
    return inference_pb2.FeatureEvent(
        event=evt.event.value,
        request_id=evt.request_id,
        seq=evt.seq,
        stage=evt.stage,
        field=evt.field,
        delta=evt.delta,
        result_json=evt.result_json,
        error_code=evt.error_code,
        error_message=evt.error_message,
    )
