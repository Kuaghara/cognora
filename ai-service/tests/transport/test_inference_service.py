from __future__ import annotations

import asyncio
import json
import threading
from collections.abc import Iterable
from datetime import UTC, datetime, timedelta

import grpc
import pytest
from app.config import load_settings
from app.inference import FakeAsrEngine, FakeOcrEngine
from app.inference.schemas import AsrSegment, OcrLine, OcrPoint, OcrPolygon
from app.redis_state import EphemeralStateNotFoundError, SessionScope
from app.transport.grpc.inference_service import (
    InferenceServiceDependencies,
    InferenceServiceServicer,
    PhotoSolveInput,
    RunLeaseInput,
    _require_lease_scope,
)

from zhijian.v1 import inference_pb2


class _AbortError(RuntimeError):
    def __init__(self, code: grpc.StatusCode, message: str) -> None:
        super().__init__(message)
        self.code = code


class _Context:
    def __init__(self, active: bool = True, claims: dict[str, object] | None = None) -> None:
        self._active = active
        self._claims = claims or {}

    def is_active(self) -> bool:
        return self._active

    def invocation_metadata(self):
        if not self._claims:
            return ()
        return (("x-zhijian-internal-claims", json.dumps(self._claims)),)

    def abort(self, code: grpc.StatusCode, message: str) -> None:
        raise _AbortError(code, message)


def _settings():
    return load_settings(profile="local", environ={}).ai_service


def _lease():
    return inference_pb2.RunLease(
        run_id="run-1",
        lease_id="lease-1",
        lease_generation=1,
        user_id="user-1",
        space_id="space-1",
    )


def _claims() -> dict[str, object]:
    return {
        "uid": "user-1",
        "sid": "space-1",
        "cid": "",
        "rid": "run-1",
        "lid": "lease-1",
        "gen": 1,
    }


def test_lease_scope_accepts_omitted_empty_conversation_claim() -> None:
    claims = _claims()
    claims.pop("cid")
    item = PhotoSolveInput(
        request_id="solve-1",
        problem_record_id="problem-1",
        judge_session_id="judge-1",
        client_ocr_text="求 x+1",
        lease=RunLeaseInput(
            run_id="run-1",
            lease_id="lease-1",
            lease_generation=1,
            user_id="user-1",
            space_id="space-1",
        ),
    )

    _require_lease_scope(_Context(claims=claims), item)


def test_recognize_and_transcribe_use_injected_engines() -> None:
    ocr = FakeOcrEngine(
        lines=(
            OcrLine(
                text="求 x+1",
                confidence=0.96,
                box=OcrPolygon(points=(OcrPoint(x=1, y=2), OcrPoint(x=3, y=2), OcrPoint(x=1, y=4))),
            ),
        )
    )
    asr = FakeAsrEngine(
        text="先天下之忧而忧",
        segments=(AsrSegment(text="先天下之忧而忧", confidence=0.93, start_ms=0, end_ms=1200),),
    )
    servicer = InferenceServiceServicer(
        InferenceServiceDependencies(settings=_settings(), ocr_engine=ocr, asr_engine=asr)
    )
    lease = _lease()
    context = _Context(claims=_claims())

    ocr_response = servicer.RecognizeOcr(
        inference_pb2.RecognizeOcrRequest(
            request_id="ocr-1",
            image_bytes=b"image",
            mime_type="image/png",
            lease=lease,
        ),
        context,
    )
    asr_response = servicer.TranscribeAsr(
        inference_pb2.TranscribeAsrRequest(
            request_id="asr-1",
            audio_bytes=b"audio",
            mime_type="audio/wav",
            lease=lease,
        ),
        context,
    )

    assert ocr_response.request_id == "ocr-1"
    assert ocr_response.text == "求 x+1"
    assert ocr_response.lines[0].box.points[0].x == 1
    assert asr_response.text == "先天下之忧而忧"
    assert asr_response.segments[0].confidence == pytest.approx(0.93)


def test_missing_engine_and_provider_fail_closed() -> None:
    servicer = InferenceServiceServicer(InferenceServiceDependencies(settings=_settings()))
    lease = _lease()
    context = _Context(claims=_claims())
    with pytest.raises(_AbortError) as ocr_error:
        servicer.RecognizeOcr(
            inference_pb2.RecognizeOcrRequest(
                request_id="ocr-no-engine",
                image_bytes=b"image",
                mime_type="image/png",
                lease=lease,
            ),
            context,
        )
    assert ocr_error.value.code is grpc.StatusCode.UNAVAILABLE

    stream: Iterable[inference_pb2.FeatureEvent] = servicer.PhotoSolve(
        inference_pb2.PhotoSolveRequest(
            request_id="solve-no-provider",
            problem_record_id="problem-1",
            judge_session_id="JUDGE0000000000000000000001",
            client_ocr_text="求 x+1",
            lease=lease,
        ),
        context,
    )
    with pytest.raises(_AbortError) as provider_error:
        list(stream)
    assert provider_error.value.code is grpc.StatusCode.UNAVAILABLE


def test_transcribe_asr_stream_emits_partial_and_final_chunks() -> None:
    asr = FakeAsrEngine(
        text="先天下之忧而忧",
        segments=(
            AsrSegment(
                text="先天下之忧而忧",
                confidence=0.93,
                start_ms=0,
                end_ms=1200,
            ),
        ),
    )
    servicer = InferenceServiceServicer(
        InferenceServiceDependencies(settings=_settings(), asr_engine=asr)
    )
    context = _Context(claims=_claims())
    lease = _lease()
    requests = (
        inference_pb2.TranscribeAsrStreamRequest(
            request_id="asr-stream-1",
            start=inference_pb2.AsrStreamStart(
                mime_type="audio/wav",
                language="zh",
                lease=lease,
            ),
        ),
        inference_pb2.TranscribeAsrStreamRequest(audio_chunk=b"a" * 40_000),
        inference_pb2.TranscribeAsrStreamRequest(audio_chunk=b"b" * 1_000),
        inference_pb2.TranscribeAsrStreamRequest(finish=True),
    )

    events = list(servicer.TranscribeAsrStream(iter(requests), context))

    assert len(events) >= 2
    assert events[0].result.text == "先天下之忧而忧"
    assert events[0].result.is_final is False
    assert events[-1].result.is_final is True
    assert events[-1].result.text == "先天下之忧而忧"


class _ReferenceStore:
    def __init__(
        self,
        document: dict[str, object] | None = None,
        error: Exception | None = None,
    ) -> None:
        self.document = document
        self.error = error
        self.scope: SessionScope | None = None

    async def save(self, scope: SessionScope, document, *, ttl=None) -> None:
        self.scope = scope
        self.document = dict(document)

    async def require(self, scope: SessionScope) -> dict[str, object]:
        self.scope = scope
        if self.error is not None:
            raise self.error
        assert self.document is not None
        return self.document


def test_restore_photo_reference_writes_ttl_document_for_rule_source() -> None:
    store = _ReferenceStore()

    def clock() -> datetime:
        return datetime(2026, 11, 23, 0, 0, tzinfo=UTC)

    servicer = InferenceServiceServicer(
        InferenceServiceDependencies(
            settings=_settings(),
            reference_store=store,
            clock=clock,
        )
    )
    expires_at = int((clock() + timedelta(minutes=30)).timestamp())

    response = servicer.RestorePhotoReference(
        inference_pb2.RestorePhotoReferenceRequest(
            request_id="restore-1",
            problem_record_id="problem-1",
            judge_session_id="judge-1",
            question_text="1+1",
            answer="2",
            analysis="基础加法",
            knowledge_tags=["算术"],
            result_source="RULE",
            expires_at_unix=expires_at,
            lease=_lease(),
        ),
        _Context(claims=_claims()),
    )

    assert response.restored is True
    assert store.document == {
        "problem_record_id": "problem-1",
        "question_text": "1+1",
        "answer": "2",
        "analysis": "基础加法",
        "knowledge_tags": ["算术"],
    }
    assert store.scope == SessionScope(user_id="user-1", space_id="space-1", session_id="judge-1")


def test_get_photo_reference_returns_ttl_document() -> None:
    store = _ReferenceStore(
        {
            "problem_record_id": "problem-1",
            "question_text": "1+1",
            "answer": "2",
            "analysis": "基础加法",
            "knowledge_tags": ["算术"],
        }
    )
    servicer = InferenceServiceServicer(
        InferenceServiceDependencies(settings=_settings(), reference_store=store)
    )

    response = servicer.GetPhotoReference(
        inference_pb2.GetPhotoReferenceRequest(
            request_id="reference-1",
            problem_record_id="problem-1",
            judge_session_id="judge-1",
            lease=_lease(),
        ),
        _Context(claims=_claims()),
    )

    assert response.request_id == "reference-1"
    assert response.judge_session_id == "judge-1"
    assert response.question_text == "1+1"
    assert response.answer == "2"
    assert response.analysis == "基础加法"
    assert list(response.knowledge_tags) == ["算术"]
    assert response.result_source == "SERVER_AI"
    assert store.scope == SessionScope(user_id="user-1", space_id="space-1", session_id="judge-1")


def test_get_photo_reference_reports_expired_reference() -> None:
    store = _ReferenceStore(error=EphemeralStateNotFoundError("expired"))
    servicer = InferenceServiceServicer(
        InferenceServiceDependencies(settings=_settings(), reference_store=store)
    )

    with pytest.raises(_AbortError) as error:
        servicer.GetPhotoReference(
            inference_pb2.GetPhotoReferenceRequest(
                request_id="reference-expired",
                problem_record_id="problem-1",
                judge_session_id="judge-1",
                lease=_lease(),
            ),
            _Context(claims=_claims()),
        )

    assert error.value.code is grpc.StatusCode.NOT_FOUND
    assert "solve the question again" in str(error.value)


class _ToggleContext(_Context):
    def __init__(self) -> None:
        super().__init__(claims=_claims())
        self.active = True

    def is_active(self) -> bool:
        return self.active


def test_photo_stream_disconnect_cancels_upstream_generator() -> None:
    cleanup = threading.Event()

    async def stream_factory():
        try:
            yield inference_pb2.FeatureEvent(
                request_id="solve-stream-cancel",
                seq=1,
                event="progress",
                stage="ocr",
            )
            await asyncio.Event().wait()
        finally:
            cleanup.set()

    servicer = InferenceServiceServicer(InferenceServiceDependencies())
    context = _ToggleContext()
    stream = servicer._stream_events(
        context=context,
        request_id="solve-stream-cancel",
        stream_factory=stream_factory,
    )
    iterator = iter(stream)
    first = next(iterator)
    assert first.event == "progress"

    context.active = False
    with pytest.raises(StopIteration):
        next(iterator)
    assert cleanup.wait(timeout=2)


def test_feature_stream_synthesizes_error_on_unexpected_eof() -> None:
    async def stream_factory():
        yield inference_pb2.FeatureEvent(
            request_id="solve-eof",
            seq=1,
            event="progress",
            stage="ocr",
        )

    servicer = InferenceServiceServicer(InferenceServiceDependencies())
    events = list(
        servicer._stream_events(
            context=_Context(claims=_claims()),
            request_id="solve-eof",
            stream_factory=stream_factory,
        )
    )

    assert [event.event for event in events] == ["progress", "error"]
    assert events[-1].error_code == "STREAM_EOF"
    assert events[-1].seq == 2


def test_feature_stream_emits_only_one_terminal_event() -> None:
    async def stream_factory():
        yield inference_pb2.FeatureEvent(
            request_id="solve-double-terminal",
            seq=1,
            event="done",
            stage="done",
        )
        yield inference_pb2.FeatureEvent(
            request_id="solve-double-terminal",
            seq=2,
            event="error",
            error_code="DUPLICATE",
        )

    servicer = InferenceServiceServicer(InferenceServiceDependencies())
    events = list(
        servicer._stream_events(
            context=_Context(claims=_claims()),
            request_id="solve-double-terminal",
            stream_factory=stream_factory,
        )
    )

    assert [event.event for event in events] == ["done"]
