from __future__ import annotations

import asyncio

import pytest
from app.inference import (
    AsrRequest,
    FakeAsrEngine,
    FakeOcrEngine,
    InferenceExecutionError,
    OcrRequest,
)


def test_fake_ocr_engine_returns_configured_result_and_records_request() -> None:
    engine = FakeOcrEngine(text="题目一", confidence=0.91)
    request = OcrRequest(request_id="ocr-1", image_bytes=b"image", mime_type="image/png")

    response = asyncio.run(engine.recognize(request))

    assert response.text == "题目一"
    assert response.confidence == 0.91
    assert response.empty is False
    assert engine.requests == [request]


def test_fake_asr_engine_returns_empty_and_raises_configured_error() -> None:
    empty_engine = FakeAsrEngine()
    request = AsrRequest(request_id="asr-1", audio_bytes=b"audio", mime_type="audio/wav")
    response = asyncio.run(empty_engine.transcribe(request))
    assert response.empty is True

    failing_engine = FakeAsrEngine(error=InferenceExecutionError("boom"))
    with pytest.raises(InferenceExecutionError, match="boom"):
        asyncio.run(failing_engine.transcribe(request))
