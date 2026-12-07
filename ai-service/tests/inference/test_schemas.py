from __future__ import annotations

import pytest
from app.inference import (
    AsrChunkResult,
    AsrRequest,
    AsrResponse,
    AsrSegment,
    AudioChunk,
    OcrLine,
    OcrPoint,
    OcrPolygon,
    OcrRequest,
    OcrResponse,
)
from pydantic import ValidationError


def test_ocr_schema_normalizes_mime_and_serializes_regions() -> None:
    request = OcrRequest(
        request_id=" req-1 ",
        image_bytes=b"image",
        mime_type=" Image/JPG ",
    )
    polygon = OcrPolygon(
        points=(
            OcrPoint(x=1, y=2),
            OcrPoint(x=11, y=2),
            OcrPoint(x=11, y=9),
            OcrPoint(x=1, y=9),
        )
    )
    line = OcrLine(text="第一行", confidence=0.93, box=polygon)
    response = OcrResponse(
        request_id=request.request_id,
        engine="fake-ocr",
        text=line.text,
        confidence=line.confidence,
        min_confidence=line.confidence,
        lines=(line,),
    )

    assert request.request_id == "req-1"
    assert request.mime_type == "image/jpeg"
    assert response.empty is False
    assert response.model_dump()["empty"] is False
    assert response.lines[0].box is not None
    assert len(response.lines[0].box.points) == 4


def test_ocr_schema_supports_empty_result() -> None:
    response = OcrResponse(
        request_id="req-empty",
        engine="fake-ocr",
        text="",
        confidence=0.0,
        min_confidence=0.0,
    )

    assert response.empty is True
    assert response.model_dump()["empty"] is True


@pytest.mark.parametrize(
    "payload",
    [
        {"request_id": "r", "image_bytes": b"", "mime_type": "image/png"},
        {"request_id": "r", "image_bytes": b"image", "mime_type": "text/plain"},
        {"request_id": "", "image_bytes": b"image", "mime_type": "image/png"},
        {"request_id": None, "image_bytes": b"image", "mime_type": "image/png"},
    ],
)
def test_ocr_request_rejects_empty_or_unsupported_input(payload: dict[str, object]) -> None:
    with pytest.raises(ValidationError):
        OcrRequest.model_validate(payload)


def test_ocr_line_rejects_invalid_confidence_and_short_polygon() -> None:
    with pytest.raises(ValidationError):
        OcrLine(text="bad", confidence=1.01)
    with pytest.raises(ValidationError):
        OcrPolygon(points=(OcrPoint(x=0, y=0), OcrPoint(x=1, y=1)))


def test_asr_schema_supports_segments_and_audio_chunks() -> None:
    request = AsrRequest(
        request_id=" asr-1 ",
        audio_bytes=b"audio",
        mime_type="Audio/X-WAV",
        language="zh",
        sample_rate_hz=16000,
        channels=1,
    )
    segment = AsrSegment(text="你好", confidence=0.88, start_ms=0, end_ms=500)
    chunk = AsrChunkResult(
        sequence=0,
        text="你好",
        confidence=0.88,
        start_ms=0,
        end_ms=500,
        is_final=True,
    )
    audio_chunk = AudioChunk(
        request_id="asr-1",
        sequence=0,
        data=b"audio",
        start_ms=0,
        end_ms=500,
        is_final=True,
    )
    response = AsrResponse(
        request_id="asr-1",
        engine="fake-asr",
        language="zh",
        text="你好",
        confidence=0.88,
        segments=(segment,),
        chunk_results=(chunk,),
        audio_duration_ms=500,
    )

    assert request.request_id == "asr-1"
    assert request.mime_type == "audio/wav"
    assert audio_chunk.is_final is True
    assert response.empty is False
    assert response.model_dump()["empty"] is False


def test_asr_schema_supports_empty_result_and_rejects_bad_ranges() -> None:
    response = AsrResponse(request_id="empty", engine="fake-asr", text="")
    assert response.empty is True

    with pytest.raises(ValidationError):
        AsrSegment(text="bad", start_ms=10, end_ms=10)
    with pytest.raises(ValidationError):
        AudioChunk(request_id="r", sequence=0, data=b"a", start_ms=20, end_ms=10)
    with pytest.raises(ValidationError):
        AsrChunkResult(sequence=0, text="bad", start_ms=20, end_ms=10)
