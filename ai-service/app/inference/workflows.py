"""Stateless PhotoSolve, PhotoJudge, ReciteReview, OCR, and ASR workflow orchestration."""

from __future__ import annotations

import asyncio
import logging
from collections.abc import AsyncIterator, Callable
from datetime import datetime, timedelta
from typing import TypeVar

from pydantic import BaseModel, ValidationError

from .errors import EngineUnavailableError, InferenceError, InferenceExecutionError
from .executor import InferenceExecutor
from .models import (
    AsrChunk,
    AsrEngine,
    AsrRequest,
    AsrResult,
    AsrStreamMeta,
    FeatureEvent,
    FeatureEventKind,
    LlmClient,
    LlmMessage,
    OcrEngine,
    OcrRequest,
    OcrResult,
    PhotoJudgeRequest,
    PhotoJudgeResult,
    PhotoSolveRequest,
    PhotoSolveResult,
    ReciteReviewRequest,
    ReciteReviewResult,
)
from .workflow_helpers import (
    ALLOWED_SOURCES,
    RECITE_MAX_SCORE,
    RECITE_MIN_SCORE,
    SERVER_AI,
    JudgeLlmOut,
    ReciteLlmOut,
    SolveLlmOut,
    err_evt,
    extract_json_object,
    final_evt,
    fmt_utc,
    judge_messages,
    make_evt,
    parse_comp_words,
    recite_messages,
    retry_prompt,
    rule_recite_result,
    solve_messages,
    utc_now,
)

logger = logging.getLogger(__name__)
_ModelT = TypeVar("_ModelT", bound=BaseModel)


class InferenceWorkflows:
    """Stateless orchestrator for OCR, ASR, PhotoSolve, PhotoJudge, and ReciteReview."""

    def __init__(
        self,
        *,
        executor: InferenceExecutor,
        ocr_engine: OcrEngine | None = None,
        asr_engine: AsrEngine | None = None,
        llm_client: LlmClient | None = None,
        ref_ttl_s: int = 1800,
        clock: Callable[[], datetime] = utc_now,
        use_pro: bool = False,
    ) -> None:
        self._executor = executor
        self._ocr_engine = ocr_engine
        self._asr_engine = asr_engine
        self._llm = llm_client
        self._ref_ttl_s = max(60, ref_ttl_s)
        self._clock = clock
        self._use_pro = use_pro

    async def recognize_ocr(
        self,
        req: OcrRequest,
        *,
        timeout_s: float | None = None,
    ) -> OcrResult:
        """Run OCR through the bounded InferenceExecutor."""
        engine = self._require_ocr()
        return await self._executor.recognize(engine, req, timeout_s=timeout_s)

    async def transcribe_asr(
        self,
        req: AsrRequest,
        *,
        timeout_s: float | None = None,
    ) -> AsrResult:
        """Run unary ASR through the bounded InferenceExecutor."""
        engine = self._require_asr()
        return await self._executor.transcribe(engine, req, timeout_s=timeout_s)

    async def transcribe_asr_stream(
        self,
        meta: AsrStreamMeta,
        chunks: AsyncIterator[bytes],
        *,
        timeout_s: float | None = None,
    ) -> AsyncIterator[AsrChunk]:
        """Run streaming ASR accumulation with 10 MB / 120s guards."""
        engine = self._require_asr()
        async for item in self._executor.transcribe_stream(
            engine,
            meta,
            chunks,
            timeout_s=timeout_s,
        ):
            yield item

    async def photo_solve(
        self,
        req: PhotoSolveRequest,
        *,
        timeout_s: float | None = None,
        user_id: str = "",
    ) -> AsyncIterator[FeatureEvent]:
        """Run stateless OCR -> LLM streaming solve without persisting raw photos."""
        llm = self._require_llm()
        if req.image_bytes:
            self._require_ocr()
        seq = 1
        yield make_evt(req.request_id, seq, FeatureEventKind.META, stage="received")
        seq += 1
        yield make_evt(req.request_id, seq, FeatureEventKind.PROGRESS, stage="ocr")
        try:
            q_text = await self._resolve_text(
                req.request_id, req.image_bytes, req.mime_type, req.client_ocr_text, timeout_s
            )
            if not q_text:
                yield err_evt(req.request_id, seq + 1, "OCR_EMPTY", "ocr produced no text")
                return
            seq += 1
            yield make_evt(req.request_id, seq, FeatureEventKind.PROGRESS, stage="solve")
            async for ev, parsed in self._stream_schema(
                llm,
                solve_messages(q_text),
                SolveLlmOut,
                req.request_id,
                seq,
                self._use_pro,
                thinking=True,
                user_id=user_id,
            ):
                if ev is not None:
                    seq = ev.seq
                    yield ev
                elif parsed is not None:
                    res = self._build_solve_res(req, q_text, parsed)
                    yield final_evt(req.request_id, seq + 1, res.model_dump_json(by_alias=True))
                    yield make_evt(req.request_id, seq + 2, FeatureEventKind.DONE, stage="done")
                    return
        except asyncio.CancelledError:
            raise
        except InferenceError as exc:
            yield err_evt(req.request_id, seq + 1, exc.code.value, exc.public_message)
        except Exception:
            logger.exception("photo_solve_unexpected_error")
            yield err_evt(req.request_id, seq + 1, "INTERNAL", "internal service error")

    async def photo_judge(
        self,
        req: PhotoJudgeRequest,
        *,
        timeout_s: float | None = None,
        user_id: str = "",
    ) -> AsyncIterator[FeatureEvent]:
        """Compare handwritten answer against Go-supplied reference solution (zero Redis)."""
        llm = self._require_llm()
        if req.image_bytes:
            self._require_ocr()
        seq = 1
        yield make_evt(req.request_id, seq, FeatureEventKind.META, stage="received")
        seq += 1
        yield make_evt(req.request_id, seq, FeatureEventKind.PROGRESS, stage="ocr")
        try:
            ans_text = await self._resolve_text(
                req.request_id, req.image_bytes, req.mime_type, req.client_ocr_text, timeout_s
            )
            if not ans_text:
                yield err_evt(req.request_id, seq + 1, "OCR_EMPTY", "ocr produced no answer text")
                return
            seq += 1
            yield make_evt(req.request_id, seq, FeatureEventKind.PROGRESS, stage="judge")
            async for ev, parsed in self._stream_schema(
                llm,
                judge_messages(req, ans_text),
                JudgeLlmOut,
                req.request_id,
                seq,
                False,
                thinking=True,
                user_id=user_id,
            ):
                if ev is not None:
                    seq = ev.seq
                    yield ev
                elif parsed is not None:
                    res = _build_judge_res(req, parsed)
                    yield final_evt(req.request_id, seq + 1, res.model_dump_json(by_alias=True))
                    yield make_evt(req.request_id, seq + 2, FeatureEventKind.DONE, stage="done")
                    return
        except asyncio.CancelledError:
            raise
        except InferenceError as exc:
            yield err_evt(req.request_id, seq + 1, exc.code.value, exc.public_message)
        except Exception:
            logger.exception("photo_judge_unexpected_error")
            yield err_evt(req.request_id, seq + 1, "INTERNAL", "internal service error")

    async def recite_review(
        self,
        req: ReciteReviewRequest,
        *,
        timeout_s: float | None = None,
        user_id: str = "",
    ) -> AsyncIterator[FeatureEvent]:
        """Run semantic review for 85 <= accuracy < 95 without altering deterministic_score."""
        _ = timeout_s
        in_band = RECITE_MIN_SCORE <= req.deterministic_score < RECITE_MAX_SCORE
        llm = self._require_llm() if in_band else None
        seq = 1
        yield make_evt(req.request_id, seq, FeatureEventKind.META, stage="received")
        seq += 1
        yield make_evt(req.request_id, seq, FeatureEventKind.PROGRESS, stage="review")
        if not in_band or llm is None:
            res = rule_recite_result(req)
            yield final_evt(req.request_id, seq + 1, res.model_dump_json(by_alias=True))
            yield make_evt(req.request_id, seq + 2, FeatureEventKind.DONE, stage="done")
            return
        try:
            async for ev, parsed in self._stream_schema(
                llm,
                recite_messages(req),
                ReciteLlmOut,
                req.request_id,
                seq,
                False,
                thinking=False,
                user_id=user_id,
            ):
                if ev is not None:
                    seq = ev.seq
                    yield ev
                elif parsed is not None:
                    res = _build_recite_res(req, parsed)
                    yield final_evt(req.request_id, seq + 1, res.model_dump_json(by_alias=True))
                    yield make_evt(req.request_id, seq + 2, FeatureEventKind.DONE, stage="done")
                    return
        except asyncio.CancelledError:
            raise
        except InferenceError as exc:
            yield err_evt(req.request_id, seq + 1, exc.code.value, exc.public_message)
        except Exception:
            logger.exception("recite_review_unexpected_error")
            yield err_evt(req.request_id, seq + 1, "INTERNAL", "internal service error")

    def _build_solve_res(
        self,
        req: PhotoSolveRequest,
        q_text: str,
        parsed: SolveLlmOut,
    ) -> PhotoSolveResult:
        exp = fmt_utc(self._clock() + timedelta(seconds=self._ref_ttl_s))
        return PhotoSolveResult(
            question_text=q_text,
            answer=parsed.answer,
            analysis=parsed.analysis,
            knowledge_tags=parsed.knowledge_tags,
            judge_session_id=req.judge_session_id,
            expires_at=exp,
            result_source=SERVER_AI,
        )

    async def _resolve_text(
        self,
        req_id: str,
        image_bytes: bytes,
        mime_type: str,
        client_text: str,
        timeout_s: float | None,
    ) -> str:
        if not image_bytes:
            return client_text.strip()
        engine = self._require_ocr()
        ocr = await self._executor.recognize(
            engine,
            OcrRequest(request_id=req_id, image_bytes=image_bytes, mime_type=mime_type),
            timeout_s=timeout_s,
        )
        return ocr.text.strip()

    async def _stream_schema(
        self,
        llm: LlmClient,
        messages: list[LlmMessage],
        schema: type[_ModelT],
        req_id: str,
        start_seq: int,
        use_pro: bool,
        *,
        thinking: bool | None = None,
        user_id: str = "",
    ) -> AsyncIterator[tuple[FeatureEvent | None, _ModelT | None]]:
        cur_msgs = list(messages)
        seq = start_seq
        for attempt in range(2):
            parts: list[str] = []
            async for chunk in llm.stream_json(
                cur_msgs,
                req_id=req_id,
                user_id=user_id,
                use_pro=use_pro,
                thinking=thinking,
            ):
                if chunk.delta:
                    parts.append(chunk.delta)
                    seq += 1
                    yield (
                        make_evt(
                            req_id,
                            seq,
                            FeatureEventKind.DELTA,
                            field=chunk.field,
                            delta=chunk.delta,
                        ),
                        None,
                    )
            raw = "".join(parts)
            try:
                parsed = schema.model_validate_json(extract_json_object(raw))
            except (ValueError, ValidationError) as exc:
                if attempt == 1:
                    logger.warning("inference_json_validation_failed", exc_info=True)
                    raise InferenceExecutionError("AI output failed schema validation") from exc
                logger.warning("inference_json_retry_once", exc_info=True)
                cur_msgs.append(LlmMessage(role="assistant", content=raw))
                cur_msgs.append(LlmMessage(role="user", content=retry_prompt(exc)))
            else:
                yield (None, parsed)
                return

    def _require_ocr(self) -> OcrEngine:
        if self._ocr_engine is None or not self._ocr_engine.available():
            raise EngineUnavailableError("OCR engine is unavailable")
        return self._ocr_engine

    def _require_asr(self) -> AsrEngine:
        if self._asr_engine is None or not self._asr_engine.available():
            raise EngineUnavailableError("ASR engine is unavailable")
        return self._asr_engine

    def _require_llm(self) -> LlmClient:
        if self._llm is None:
            raise EngineUnavailableError("LLM client is not configured")
        return self._llm


def _build_judge_res(req: PhotoJudgeRequest, parsed: JudgeLlmOut) -> PhotoJudgeResult:
    tags = parsed.knowledge_tags or req.reference_knowledge_tags
    return PhotoJudgeResult(
        is_correct=parsed.is_correct,
        score=parsed.score,
        error_type=parsed.error_type,
        explanation=parsed.explanation,
        analysis=parsed.analysis,
        knowledge_tags=tags,
        result_source=SERVER_AI,
    )


def _build_recite_res(req: ReciteReviewRequest, parsed: ReciteLlmOut) -> ReciteReviewResult:
    base_missing, base_wrong, base_low = parse_comp_words(req.comparison_json)
    src = parsed.suggestion_source.strip().upper()
    safe_src = src if src in ALLOWED_SOURCES else SERVER_AI
    return ReciteReviewResult(
        suggestion=parsed.suggestion,
        suggestion_source=safe_src,
        missing_words=parsed.missing_words or base_missing,
        wrong_words=parsed.wrong_words or base_wrong,
        low_confidence_words=parsed.low_confidence_words or base_low,
    )
