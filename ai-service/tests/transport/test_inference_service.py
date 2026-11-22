from __future__ import annotations

import json
from collections.abc import Iterable

import grpc
import pytest
from app.config import load_settings
from app.inference import FakeAsrEngine, FakeOcrEngine
from app.inference.schemas import AsrSegment, OcrLine, OcrPoint, OcrPolygon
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
