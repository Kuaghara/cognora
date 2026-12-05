"""Unit tests for stateless PhotoSolve, PhotoJudge, and ReciteReview workflows."""

from __future__ import annotations

import asyncio
import json
from collections.abc import AsyncIterator, Sequence
from datetime import UTC, datetime

import pytest
from app.inference import (
    FeatureEventKind,
    InferenceExecutor,
    InferenceWorkflows,
    LlmChunk,
    LlmMessage,
    PhotoJudgeRequest,
    PhotoJudgeResult,
    PhotoSolveRequest,
    PhotoSolveResult,
    ReciteReviewRequest,
    ReciteReviewResult,
)
from pydantic import ValidationError

from tests.inference.conftest import FakeLlmClient, FakeOcrEngine, make_png_bytes


def _fixed_clock() -> datetime:
    return datetime(2026, 12, 4, 12, 0, 0, tzinfo=UTC)


async def test_photo_solve_streams_ocr_to_llm_and_retries_invalid_json_once() -> None:
    ocr = FakeOcrEngine(text="Solve: 2x + 4 = 10")
    llm = FakeLlmClient(
        [
            ["not json at all"],  # attempt 0 fails -> auto retry once
            [
                '```json\n{"answer": "x = 3", "analysis": "2x = 6 so x = 3.", ',
                '"knowledgeTags": ["linear_equation"]}\n```',
            ],
        ]
    )
    executor = InferenceExecutor()
    workflows = InferenceWorkflows(
        executor=executor,
        ocr_engine=ocr,
        llm_client=llm,
        ref_ttl_s=1800,
        clock=_fixed_clock,
    )
    req = PhotoSolveRequest(
        request_id="solve-1",
        problem_record_id="prob-1",
        judge_session_id="judge-1",
        image_bytes=make_png_bytes(120, 80),
        mime_type="image/png",
    )
    try:
        events = [ev async for ev in workflows.photo_solve(req, user_id="usr_solve")]
        kinds = [ev.event for ev in events]
        assert kinds[0] is FeatureEventKind.META
        assert kinds[1] is FeatureEventKind.PROGRESS
        assert events[1].stage == "ocr"
        assert events[2].stage == "solve"
        assert FeatureEventKind.DELTA in kinds
        assert kinds[-2] is FeatureEventKind.FINAL
        assert kinds[-1] is FeatureEventKind.DONE

        # Retry happened once with validation feedback appended and thinking=True preserved.
        assert len(llm.calls) == 2
        assert llm.thinking_flags == [True, True]
        assert llm.user_ids == ["usr_solve", "usr_solve"]
        assert "failed validation" in llm.calls[1][0][-1].content

        parsed = PhotoSolveResult.model_validate_json(events[-2].result_json)
        assert parsed.question_text == "Solve: 2x + 4 = 10"
        assert parsed.answer == "x = 3"
        assert parsed.judge_session_id == "judge-1"
        assert parsed.expires_at == "2026-12-04T12:30:00Z"
        assert parsed.result_source == "SERVER_AI"
        assert parsed.knowledge_tags == ("linear_equation",)
    finally:
        await executor.aclose()


async def test_photo_solve_handles_empty_ocr_and_masks_unexpected_error() -> None:
    empty_ocr = FakeOcrEngine(text="   ")
    llm = FakeLlmClient([RuntimeError("secret-db-dsn-must-not-leak")])
    executor = InferenceExecutor()
    try:
        wf_empty = InferenceWorkflows(executor=executor, ocr_engine=empty_ocr, llm_client=llm)
        req_img = PhotoSolveRequest(
            request_id="solve-empty",
            problem_record_id="p-1",
            judge_session_id="j-1",
            image_bytes=make_png_bytes(64, 64),
            mime_type="image/png",
        )
        ev_empty = [ev async for ev in wf_empty.photo_solve(req_img)]
        assert ev_empty[-1].event is FeatureEventKind.ERROR
        assert ev_empty[-1].error_code == "OCR_EMPTY"

        wf_err = InferenceWorkflows(executor=executor, llm_client=llm)
        req_txt = PhotoSolveRequest(
            request_id="solve-err",
            problem_record_id="p-2",
            judge_session_id="j-2",
            client_ocr_text="1 + 1 = ?",
        )
        ev_err = [ev async for ev in wf_err.photo_solve(req_txt)]
        assert ev_err[-1].event is FeatureEventKind.ERROR
        assert ev_err[-1].error_message == "internal service error"
        assert "secret-db-dsn" not in ev_err[-1].error_message
    finally:
        await executor.aclose()


async def test_photo_judge_uses_passed_reference_fields_without_redis() -> None:
    ocr = FakeOcrEngine(text="x = 4")
    llm = FakeLlmClient(
        [
            [
                json.dumps(
                    {
                        "isCorrect": False,
                        "score": 40,
                        "errorType": "CALCULATION",
                        "explanation": "Arithmetic slip in last division step.",
                        "analysis": "2x = 6 gives x = 3, not 4.",
                        "knowledgeTags": [],
                    }
                )
            ]
        ]
    )
    executor = InferenceExecutor()
    workflows = InferenceWorkflows(executor=executor, ocr_engine=ocr, llm_client=llm)
    req = PhotoJudgeRequest(
        request_id="judge-1",
        problem_record_id="prob-1",
        judge_session_id="sess-1",
        question_text="2x + 4 = 10",
        reference_answer="x = 3",
        reference_analysis="Subtract 4 then divide by 2.",
        reference_knowledge_tags=("linear_equation",),
        image_bytes=make_png_bytes(100, 60),
        mime_type="image/png",
    )
    try:
        events = [ev async for ev in workflows.photo_judge(req)]
        assert events[-2].event is FeatureEventKind.FINAL
        assert events[-1].event is FeatureEventKind.DONE

        # Reference fields from Go request were forwarded into the LLM prompt with thinking=True.
        assert llm.thinking_flags == [True]
        prompt_text = "\n".join(msg.content for msg in llm.calls[0][0])
        assert "2x + 4 = 10" in prompt_text
        assert "x = 3" in prompt_text
        assert "Subtract 4 then divide by 2." in prompt_text
        assert "x = 4" in prompt_text

        result = PhotoJudgeResult.model_validate_json(events[-2].result_json)
        assert result.is_correct is False
        assert result.score == 40.0
        assert result.error_type == "CALCULATION"
        assert result.knowledge_tags == ("linear_equation",)  # fallback from passed ref tags
        assert result.result_source == "SERVER_AI"
    finally:
        await executor.aclose()


def test_photo_judge_request_requires_reference_fields() -> None:
    with pytest.raises(ValidationError):
        PhotoJudgeRequest(
            request_id="j-bad",
            problem_record_id="p-1",
            judge_session_id="s-1",
            question_text="",
            reference_answer="",
            client_ocr_text="x = 3",
        )


async def test_recite_review_gates_semantic_llm_to_85_to_95_band() -> None:
    llm = FakeLlmClient(
        [
            [
                json.dumps(
                    {
                        "suggestion": "Close homophone on line 2; re-check '疑是地上霜'.",
                        "suggestionSource": "HYBRID",
                        "missingWords": [],
                        "wrongWords": ["地"],
                        "lowConfidenceWords": ["霜"],
                    }
                )
            ]
        ]
    )
    executor = InferenceExecutor()
    workflows = InferenceWorkflows(executor=executor, llm_client=llm)
    comp = json.dumps({"missingWords": ["疑"], "wrongWords": ["地"], "lowConfidenceWords": ["霜"]})
    try:
        # 1. In-band (85 <= score < 95) -> invokes LLM semantic review.
        in_band = ReciteReviewRequest(
            request_id="rec-89",
            recite_record_id="r-1",
            target_text="床前明月光\uff0c疑是地上霜。",
            asr_text="床前明月光\uff0c一是地上霜。",
            asr_confidence=0.88,
            deterministic_score=89.0,
            comparison_json=comp,
        )
        ev_in = [ev async for ev in workflows.recite_review(in_band, user_id="usr_recite")]
        assert len(llm.calls) == 1
        assert llm.thinking_flags == [False]
        assert llm.user_ids == ["usr_recite"]
        assert ev_in[-2].event is FeatureEventKind.FINAL
        assert ev_in[-1].event is FeatureEventKind.DONE
        res_in = ReciteReviewResult.model_validate_json(ev_in[-2].result_json)
        assert res_in.suggestion_source == "HYBRID"
        assert "地上霜" in res_in.suggestion
        assert res_in.missing_words == ("疑",)  # backfilled from comparison_json
        assert res_in.wrong_words == ("地",)

        # 2. Below 85 -> deterministic RULE without calling LLM.
        low_req = ReciteReviewRequest(
            request_id="rec-70",
            recite_record_id="r-2",
            target_text="床前明月光",
            asr_text="床前",
            asr_confidence=0.8,
            deterministic_score=70.0,
            comparison_json=comp,
        )
        ev_low = [ev async for ev in workflows.recite_review(low_req)]
        assert len(llm.calls) == 1  # unchanged!
        res_low = ReciteReviewResult.model_validate_json(ev_low[-2].result_json)
        assert res_low.suggestion_source == "RULE"
        assert res_low.missing_words == ("疑",)

        # 3. >= 95 -> deterministic RULE without calling LLM.
        high_req = ReciteReviewRequest(
            request_id="rec-96",
            recite_record_id="r-3",
            target_text="床前明月光",
            asr_text="床前明月光",
            asr_confidence=0.98,
            deterministic_score=96.0,
        )
        ev_high = [ev async for ev in workflows.recite_review(high_req)]
        assert len(llm.calls) == 1  # unchanged!
        res_high = ReciteReviewResult.model_validate_json(ev_high[-2].result_json)
        assert res_high.suggestion_source == "RULE"
    finally:
        await executor.aclose()


async def test_photo_solve_fails_after_second_invalid_json_and_recite_normalizes_source() -> None:
    bad_llm = FakeLlmClient([["bad1"], ["bad2"]])
    executor = InferenceExecutor()
    try:
        wf_bad = InferenceWorkflows(executor=executor, llm_client=bad_llm)
        req_bad = PhotoSolveRequest(
            request_id="solve-bad-json",
            problem_record_id="p-9",
            judge_session_id="j-9",
            client_ocr_text="1 + 1 = ?",
        )
        ev_bad = [ev async for ev in wf_bad.photo_solve(req_bad)]
        assert len(bad_llm.calls) == 2
        assert ev_bad[-1].event is FeatureEventKind.ERROR
        assert ev_bad[-1].error_code == "INTERNAL"

        norm_llm = FakeLlmClient(
            [[json.dumps({"suggestion": "Practice line 2.", "suggestionSource": "UNTRUSTED"})]]
        )
        wf_norm = InferenceWorkflows(executor=executor, llm_client=norm_llm)
        req_rec = ReciteReviewRequest(
            request_id="rec-norm",
            recite_record_id="r-9",
            target_text="abc",
            asr_text="abd",
            asr_confidence=0.9,
            deterministic_score=85.0,
        )
        ev_norm = [ev async for ev in wf_norm.recite_review(req_rec)]
        res = ReciteReviewResult.model_validate_json(ev_norm[-2].result_json)
        assert res.suggestion_source == "SERVER_AI"
    finally:
        await executor.aclose()


async def test_workflow_propagates_cancellation_without_yielding_error() -> None:
    class _CancellingLlm:
        async def stream_json(
            self,
            messages: Sequence[LlmMessage],
            *,
            req_id: str,
            user_id: str = "",
            use_pro: bool = False,
            thinking: bool | None = None,
            image_bytes: bytes | None = None,
            mime_type: str = "",
        ) -> AsyncIterator[LlmChunk]:
            _ = (messages, req_id, user_id, use_pro, thinking, image_bytes, mime_type)
            yield LlmChunk(delta="{")
            raise asyncio.CancelledError

    executor = InferenceExecutor()
    workflows = InferenceWorkflows(executor=executor, llm_client=_CancellingLlm())
    req = PhotoSolveRequest(
        request_id="cancel-1",
        problem_record_id="p-1",
        judge_session_id="j-1",
        client_ocr_text="2 + 2 = ?",
    )
    seen: list[FeatureEventKind] = []
    try:
        with pytest.raises(asyncio.CancelledError):
            async for ev in workflows.photo_solve(req):
                seen.append(ev.event)
        assert FeatureEventKind.ERROR not in seen
        assert FeatureEventKind.DONE not in seen
    finally:
        await executor.aclose()
