"""Lazy RapidOCR engine adapter with ONNX thread capping and post-lock deadline checks."""

from __future__ import annotations

import importlib.util
import logging
import math
import threading
import time
from collections.abc import Callable, Sequence
from typing import Any

from .errors import (
    EngineUnavailableError,
    InferenceError,
    InferenceExecutionError,
    InvalidInputError,
)
from .models import (
    InferenceLimits,
    OcrConfig,
    OcrLine,
    OcrPoint,
    OcrPolygon,
    OcrRequest,
    OcrResult,
    TaskDeadline,
)

logger = logging.getLogger(__name__)

_REQUIRED_DEPS = ("rapidocr_onnxruntime", "cv2", "numpy")
_ENGINE_NAME = "rapidocr"
_MODEL_NAME = "PP-OCR ONNX"


class RapidOcrAdapter:
    """Thread-safe lazy RapidOCR adapter; never downloads weights or writes raw images."""

    def __init__(
        self,
        *,
        cfg: OcrConfig | None = None,
        limits: InferenceLimits | None = None,
        engine_factory: Callable[[], Any] | None = None,
        image_decoder: Callable[[bytes], Any] | None = None,
    ) -> None:
        self._cfg = cfg or OcrConfig()
        self._limits = limits or InferenceLimits()
        self._engine_factory = engine_factory
        self._image_decoder = image_decoder
        self._threads = self._limits.operator_threads()
        self._engine: Any | None = None
        self._lock = threading.Lock()

    @property
    def operator_threads(self) -> int:
        """Return configured ONNX intra-op thread cap."""
        return self._threads

    def available(self) -> bool:
        """Return True if RapidOCR runtime or custom factory is available."""
        if self._engine_factory is not None:
            return True
        return not self.missing_deps()

    def missing_deps(self) -> tuple[str, ...]:
        """List optional OCR runtime packages missing from the environment."""
        return tuple(dep for dep in _REQUIRED_DEPS if importlib.util.find_spec(dep) is None)

    def recognize(
        self,
        req: OcrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> OcrResult:
        """Run synchronous RapidOCR on in-memory image bytes with post-lock deadline guard."""
        if not req.image_bytes:
            raise InvalidInputError("OCR image is empty")
        if deadline is not None:
            deadline.check()
        started = time.perf_counter()
        image = self._decode_image(req.image_bytes)
        lines = self._infer_lines(image, deadline)
        scores = [line.confidence for line in lines]
        avg_conf = sum(scores) / len(scores) if scores else 0.0
        return OcrResult(
            request_id=req.request_id,
            engine=_ENGINE_NAME,
            model=_MODEL_NAME,
            device=self._cfg.device,
            text="\n".join(line.text for line in lines),
            confidence=avg_conf,
            min_confidence=min(scores, default=0.0),
            lines=tuple(lines),
            inference_ms=_elapsed_ms(started),
        )

    def _infer_lines(self, image: Any, deadline: TaskDeadline | None) -> list[OcrLine]:
        with self._lock:
            if deadline is not None:
                deadline.check()
            engine = self._load_locked()
            if deadline is not None:
                deadline.check()
            raw = self._call_engine(engine, image)
        return _rows_to_lines(_extract_rows(raw))

    def _call_engine(self, engine: Any, image: Any) -> Any:
        try:
            return engine(image)
        except InferenceError:
            raise
        except (RuntimeError, ValueError, TypeError, OSError) as exc:
            logger.warning("rapidocr_inference_failed", exc_info=True)
            raise InferenceExecutionError("RapidOCR inference failed") from exc

    def _load_locked(self) -> Any:
        if self._engine is not None:
            return self._engine
        if self._engine_factory is not None:
            self._engine = self._engine_factory()
            return self._engine
        missing = self.missing_deps()
        if missing:
            raise EngineUnavailableError(f"RapidOCR dependencies missing: {', '.join(missing)}")
        from rapidocr_onnxruntime import RapidOCR

        use_dml = self._cfg.device.strip().lower() in {"dml", "directml"}
        try:
            self._engine = RapidOCR(
                intra_op_num_threads=self._threads,
                inter_op_num_threads=1,
                det_use_dml=use_dml,
                cls_use_dml=use_dml,
                rec_use_dml=use_dml,
            )
        except (RuntimeError, ValueError, OSError) as exc:
            logger.warning("rapidocr_init_failed", exc_info=True)
            raise EngineUnavailableError("RapidOCR could not initialize its runtime") from exc
        return self._engine

    def _decode_image(self, data: bytes) -> Any:
        if self._image_decoder is not None:
            img = self._image_decoder(data)
            if img is None:
                raise InvalidInputError("unsupported or corrupted image")
            return img
        missing = self.missing_deps()
        if missing:
            raise EngineUnavailableError(f"RapidOCR dependencies missing: {', '.join(missing)}")
        import cv2
        import numpy as np

        img = cv2.imdecode(np.frombuffer(data, dtype=np.uint8), cv2.IMREAD_COLOR)
        if img is None:
            raise InvalidInputError("unsupported or corrupted image")
        return img


def _is_timing(val: Any) -> bool:
    if val is None or isinstance(val, int | float):
        return True
    if isinstance(val, list | tuple):
        return all(isinstance(item, int | float) for item in val)
    return False


def _extract_rows(raw: Any) -> Sequence[Any]:
    if raw is None:
        return ()
    rows = raw[0] if isinstance(raw, tuple) and len(raw) == 2 and _is_timing(raw[1]) else raw
    if rows is None:
        return ()
    if isinstance(rows, str | bytes) or not isinstance(rows, Sequence):
        raise InferenceExecutionError("RapidOCR returned an invalid result shape")
    return rows


def _rows_to_lines(rows: Sequence[Any]) -> list[OcrLine]:
    lines: list[OcrLine] = []
    for row in rows:
        if not isinstance(row, Sequence) or isinstance(row, str | bytes) or len(row) < 3:
            raise InferenceExecutionError("RapidOCR returned a malformed text row")
        text = str(row[1])
        if not text.strip():
            continue
        score = _parse_score(row[2])
        lines.append(OcrLine(text=text, confidence=score, box=_parse_polygon(row[0])))
    return lines


def _parse_score(raw: Any) -> float:
    try:
        score = float(raw)
    except (TypeError, ValueError) as exc:
        raise InferenceExecutionError("RapidOCR returned a non-numeric confidence") from exc
    if not math.isfinite(score) or score < 0.0 or score > 1.0:
        raise InferenceExecutionError("RapidOCR returned confidence outside [0, 1]")
    return score


def _parse_polygon(raw_box: Any) -> OcrPolygon | None:
    if raw_box is None:
        return None
    if not isinstance(raw_box, Sequence) or isinstance(raw_box, str | bytes):
        raise InferenceExecutionError("RapidOCR returned a malformed bounding box")
    pts: list[OcrPoint] = []
    for pt in raw_box:
        if not isinstance(pt, Sequence) or isinstance(pt, str | bytes) or len(pt) < 2:
            raise InferenceExecutionError("RapidOCR returned a malformed box point")
        pts.append(_parse_point(pt[0], pt[1]))
    if len(pts) < 3:
        raise InferenceExecutionError("RapidOCR returned too few box points")
    return OcrPolygon(points=tuple(pts))


def _parse_point(raw_x: Any, raw_y: Any) -> OcrPoint:
    try:
        x_val = float(raw_x)
        y_val = float(raw_y)
    except (TypeError, ValueError) as exc:
        raise InferenceExecutionError("RapidOCR returned non-numeric box coordinates") from exc
    if not math.isfinite(x_val) or not math.isfinite(y_val):
        raise InferenceExecutionError("RapidOCR returned invalid box coordinates")
    return OcrPoint(x=x_val, y=y_val)


def _elapsed_ms(started: float) -> float:
    return round((time.perf_counter() - started) * 1000.0, 3)
