from __future__ import annotations

import asyncio
import importlib.util
import math
import threading
import time
from collections.abc import Callable, Sequence
from typing import Any

from ..errors import (
    EngineUnavailableError,
    InferenceError,
    InferenceExecutionError,
    InvalidInferenceInputError,
)
from ..schemas import OcrLine, OcrPoint, OcrPolygon, OcrRequest, OcrResponse

_REQUIRED_DEPENDENCIES = ("rapidocr_onnxruntime", "cv2", "numpy")
_ENGINE_NAME = "rapidocr"
_MODEL_NAME = "PP-OCR ONNX"


class RapidOcrAdapter:
    """Lazy RapidOCR adapter with no model download or import-time heavy loading."""

    def __init__(
        self,
        *,
        device: str = "auto",
        engine_factory: Callable[[], Any] | None = None,
        image_decoder: Callable[[bytes], Any] | None = None,
    ) -> None:
        self._device = device
        self._engine_factory = engine_factory
        self._image_decoder = image_decoder
        self._engine: Any | None = None
        self._lock = threading.Lock()

    def available(self) -> bool:
        if self._engine_factory is not None:
            return True
        return not self._missing_dependencies()

    def missing_dependencies(self) -> tuple[str, ...]:
        return self._missing_dependencies()

    async def recognize(self, request: OcrRequest) -> OcrResponse:
        if not request.image_bytes:
            raise InvalidInferenceInputError("OCR image is empty")
        started = time.perf_counter()
        lines = await asyncio.to_thread(self._recognize_sync, request)
        inference_ms = _elapsed_ms(started)
        scores = [line.confidence for line in lines]
        confidence = sum(scores) / len(scores) if scores else 0.0
        return OcrResponse(
            request_id=request.request_id,
            engine=_ENGINE_NAME,
            model=_MODEL_NAME,
            device=self._device,
            text="\n".join(line.text for line in lines),
            confidence=confidence,
            min_confidence=min(scores, default=0.0),
            lines=tuple(lines),
            inference_ms=inference_ms,
        )

    def _recognize_sync(self, request: OcrRequest) -> list[OcrLine]:
        image = self._decode_image(request.image_bytes)
        with self._lock:
            engine = self._load_engine_locked()
            try:
                raw_result = engine(image)
            except Exception as exc:
                if isinstance(exc, InferenceError):
                    raise
                raise InferenceExecutionError("RapidOCR inference failed") from exc
        rows = _extract_rows(raw_result)
        return _rows_to_lines(rows)

    def _load_engine_locked(self) -> Any:
        if self._engine is not None:
            return self._engine
        if self._engine_factory is not None:
            self._engine = self._engine_factory()
            return self._engine

        missing = self._missing_dependencies()
        if missing:
            joined = ", ".join(missing)
            raise EngineUnavailableError(
                f"RapidOCR dependencies are missing: {joined}; install the optional OCR runtime"
            )

        from rapidocr_onnxruntime import RapidOCR

        use_dml = self._device.strip().lower() in {"dml", "directml"}
        try:
            self._engine = RapidOCR(
                det_use_dml=use_dml,
                cls_use_dml=use_dml,
                rec_use_dml=use_dml,
            )
        except Exception as exc:
            raise EngineUnavailableError("RapidOCR could not initialize its runtime") from exc
        return self._engine

    def _decode_image(self, image_bytes: bytes) -> Any:
        if self._image_decoder is not None:
            image = self._image_decoder(image_bytes)
            if image is None:
                raise InvalidInferenceInputError("unsupported or corrupted image")
            return image

        missing = self._missing_dependencies()
        if missing:
            joined = ", ".join(missing)
            raise EngineUnavailableError(
                f"RapidOCR dependencies are missing: {joined}; install the optional OCR runtime"
            )

        import cv2
        import numpy as np

        image = cv2.imdecode(np.frombuffer(image_bytes, dtype=np.uint8), cv2.IMREAD_COLOR)
        if image is None:
            raise InvalidInferenceInputError("unsupported or corrupted image")
        return image

    def _missing_dependencies(self) -> tuple[str, ...]:
        return tuple(
            dependency
            for dependency in _REQUIRED_DEPENDENCIES
            if importlib.util.find_spec(dependency) is None
        )


def _is_timing_payload(value: Any) -> bool:
    if value is None or isinstance(value, (int, float)):
        return True
    if isinstance(value, (list, tuple)):
        return all(isinstance(item, (int, float)) for item in value)
    return False


def _extract_rows(raw_result: Any) -> Sequence[Any]:
    if raw_result is None:
        return ()
    if (
        isinstance(raw_result, tuple)
        and len(raw_result) == 2
        and _is_timing_payload(raw_result[1])
    ):
        rows = raw_result[0]
    else:
        rows = raw_result
    if rows is None:
        return ()
    if isinstance(rows, (str, bytes)) or not isinstance(rows, Sequence):
        raise InferenceExecutionError("RapidOCR returned an invalid result shape")
    return rows


def _rows_to_lines(rows: Sequence[Any]) -> list[OcrLine]:
    lines: list[OcrLine] = []
    for row in rows:
        if not isinstance(row, Sequence) or isinstance(row, (str, bytes)) or len(row) < 3:
            raise InferenceExecutionError("RapidOCR returned a malformed text row")
        raw_box, raw_text, raw_score = row[0], row[1], row[2]
        text = str(raw_text)
        if not text.strip():
            continue
        try:
            score = float(raw_score)
        except (TypeError, ValueError) as exc:
            raise InferenceExecutionError("RapidOCR returned a non-numeric confidence") from exc
        if not math.isfinite(score) or score < 0.0 or score > 1.0:
            raise InferenceExecutionError("RapidOCR returned confidence outside [0, 1]")
        lines.append(
            OcrLine(
                text=text,
                confidence=score,
                box=_polygon_from_box(raw_box),
            )
        )
    return lines


def _polygon_from_box(raw_box: Any) -> OcrPolygon | None:
    if raw_box is None:
        return None
    if not isinstance(raw_box, Sequence) or isinstance(raw_box, (str, bytes)):
        raise InferenceExecutionError("RapidOCR returned a malformed bounding box")
    points: list[OcrPoint] = []
    for point in raw_box:
        if not isinstance(point, Sequence) or isinstance(point, (str, bytes)) or len(point) < 2:
            raise InferenceExecutionError("RapidOCR returned a malformed bounding box point")
        try:
            x = float(point[0])
            y = float(point[1])
        except (TypeError, ValueError) as exc:
            raise InferenceExecutionError("RapidOCR returned non-numeric box coordinates") from exc
        if not math.isfinite(x) or not math.isfinite(y):
            raise InferenceExecutionError("RapidOCR returned invalid box coordinates")
        points.append(OcrPoint(x=x, y=y))
    if len(points) < 3:
        raise InferenceExecutionError("RapidOCR returned too few box points")
    return OcrPolygon(points=tuple(points))


def _elapsed_ms(started: float) -> float:
    return round((time.perf_counter() - started) * 1000.0, 3)
