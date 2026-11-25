from __future__ import annotations

import asyncio
import importlib.util
from typing import Any

import pytest
from app.inference import (
    EngineUnavailableError,
    InferenceExecutionError,
    InvalidInferenceInputError,
    OcrRequest,
    RapidOcrAdapter,
)


def _request() -> OcrRequest:
    return OcrRequest(request_id="ocr", image_bytes=b"fake-image", mime_type="image/png")


def _engine(rows: Any) -> RapidOcrAdapter:
    return RapidOcrAdapter(
        engine_factory=lambda: lambda _image: rows,
        image_decoder=lambda _bytes: object(),
    )


def test_rapidocr_reports_missing_optional_dependencies(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(importlib.util, "find_spec", lambda _name: None)
    adapter = RapidOcrAdapter()

    assert adapter.available() is False
    assert set(adapter.missing_dependencies()) == {"rapidocr_onnxruntime", "cv2", "numpy"}
    with pytest.raises(EngineUnavailableError, match="dependencies are missing"):
        asyncio.run(adapter.recognize(_request()))


def test_rapidocr_maps_rows_and_boxes() -> None:
    rows = (
        [
            [[1, 2], [11, 2], [11, 9], [1, 9]],
            "第一行",
            0.93,
        ],
    )

    response = asyncio.run(_engine(rows).recognize(_request()))

    assert response.text == "第一行"
    assert response.confidence == 0.93
    assert response.lines[0].box is not None
    assert response.lines[0].box.points[2].x == 11
    assert response.empty is False


def test_rapidocr_returns_empty_result_for_no_rows() -> None:
    response = asyncio.run(_engine(None).recognize(_request()))

    assert response.empty is True
    assert response.confidence == 0.0


def test_rapidocr_maps_malformed_result_to_execution_error() -> None:
    with pytest.raises(InferenceExecutionError, match="malformed"):
        asyncio.run(_engine((["not-a-row"],)).recognize(_request()))


def test_rapidocr_handles_tuple_with_stage_timing_list() -> None:
    raw = (
        [
            [[[1, 2], [11, 2], [11, 9], [1, 9]], "测试题目", 0.96],
        ],
        [0.21, 0.01, 0.34],
    )

    response = asyncio.run(_engine(raw).recognize(_request()))

    assert response.text == "测试题目"
    assert response.confidence == 0.96


def test_rapidocr_maps_corrupt_image_to_input_error() -> None:
    adapter = RapidOcrAdapter(
        engine_factory=lambda: lambda _image: (),
        image_decoder=lambda _bytes: None,
    )

    with pytest.raises(InvalidInferenceInputError, match="corrupted"):
        asyncio.run(adapter.recognize(_request()))
