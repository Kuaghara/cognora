"""Lazy Pix2Text ONNX MathOCR adapter with thread capping and RapidOCR fallback."""

from __future__ import annotations

import importlib.util
import logging
import threading
import time
from collections.abc import Callable, Sequence
from pathlib import Path
from typing import Any

from .errors import InferenceError, InvalidInputError
from .math_layout import (
    FormulaBox,
    FormulaRegion,
    assemble_mixed_lines,
    mask_formula_regions,
    sanitize_latex,
)
from .math_onnx import (
    OnnxFormulaDetector,
    OnnxFormulaRecognizer,
    find_mfd_model,
    find_mfr_files,
)
from .models import InferenceLimits, OcrConfig, OcrRequest, OcrResult, TaskDeadline
from .ocr import RapidOcrAdapter

logger = logging.getLogger(__name__)

_MATH_DEPS = ("onnxruntime", "cv2", "numpy", "tokenizers")


class MathOcrAdapter:
    """Mask-then-OCR adapter combining Pix2Text ONNX MFD/MFR with RapidOCR."""

    def __init__(
        self,
        *,
        base_ocr: RapidOcrAdapter,
        cfg: OcrConfig | None = None,
        limits: InferenceLimits | None = None,
        formula_detector: Callable[[Any], Sequence[FormulaBox]] | None = None,
        formula_recognizer: Callable[[Any, FormulaBox], tuple[str, float]] | None = None,
        image_decoder: Callable[[bytes], Any] | None = None,
        image_encoder: Callable[[Any], bytes] | None = None,
    ) -> None:
        self._base_ocr = base_ocr
        self._cfg = cfg or OcrConfig()
        self._limits = limits or InferenceLimits()
        self._threads = self._limits.operator_threads()
        raw_dir = (self._cfg.math_model_dir or "").strip()
        self._model_dir = Path(raw_dir).expanduser() if raw_dir else None
        self._custom_det = formula_detector
        self._custom_rec = formula_recognizer
        self._decoder = image_decoder
        self._encoder = image_encoder
        self._onnx_det: OnnxFormulaDetector | None = None
        self._onnx_rec: OnnxFormulaRecognizer | None = None
        self._lock = threading.Lock()

    def available(self) -> bool:
        """Return True when underlying base RapidOCR engine is available."""
        return self._base_ocr.available()

    def math_available(self) -> bool:
        """Return True when ONNX math weights and runtime deps are provisioned locally."""
        if self._custom_det is not None and self._custom_rec is not None:
            return True
        if self._model_dir is None or not self._model_dir.is_dir():
            return False
        if any(importlib.util.find_spec(dep) is None for dep in _MATH_DEPS):
            return False
        return (
            find_mfd_model(self._model_dir) is not None
            and find_mfr_files(self._model_dir) is not None
        )

    def recognize(
        self,
        req: OcrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> OcrResult:
        """Run MFD + MFR + masked RapidOCR in memory; fall back to base OCR on math errors."""
        if not req.image_bytes:
            raise InvalidInputError("OCR image is empty")
        if deadline is not None:
            deadline.check()
        if not self.math_available():
            return self._base_ocr.recognize(req, deadline=deadline)

        started = time.perf_counter()
        image = self._decode_image(req.image_bytes)
        boxes = self._try_detect(image, deadline)
        if not boxes:
            return self._base_ocr.recognize(req, deadline=deadline)

        regions = self._try_recognize(image, boxes, deadline)
        if not regions:
            return self._base_ocr.recognize(req, deadline=deadline)

        masked = mask_formula_regions(image, [item.box for item in regions])
        masked_req = OcrRequest(
            request_id=req.request_id,
            image_bytes=self._encode_image(masked),
            mime_type="image/png",
        )
        base_res = self._base_ocr.recognize(masked_req, deadline=deadline)
        text, lines = assemble_mixed_lines(base_res.lines, regions)
        scores = [line.confidence for line in lines]
        avg_conf = sum(scores) / len(scores) if scores else 0.0
        return OcrResult(
            request_id=req.request_id,
            engine="rapidocr+pix2text-onnx",
            model="PP-OCR + Pix2Text-MFR ONNX",
            device=base_res.device,
            text=text,
            confidence=avg_conf,
            min_confidence=min(scores, default=0.0),
            lines=tuple(lines),
            inference_ms=round((time.perf_counter() - started) * 1000.0, 3),
        )

    def _try_detect(self, image: Any, deadline: TaskDeadline | None) -> list[FormulaBox]:
        try:
            with self._lock:
                if deadline is not None:
                    deadline.check()
                if self._custom_det is not None:
                    return list(self._custom_det(image))
                det = self._load_det_locked()
                if deadline is not None:
                    deadline.check()
                return det.detect(image)
        except InferenceError:
            raise
        except (RuntimeError, ValueError, TypeError, OSError):
            logger.warning("math_ocr_detect_failed_fallback", exc_info=True)
            return []

    def _try_recognize(
        self,
        image: Any,
        boxes: Sequence[FormulaBox],
        deadline: TaskDeadline | None,
    ) -> list[FormulaRegion]:
        out: list[FormulaRegion] = []
        try:
            for box in boxes:
                latex, score = self._rec_box(image, box, deadline)
                clean = sanitize_latex(latex)
                if clean:
                    clamped = max(0.0, min(1.0, float(score)))
                    out.append(FormulaRegion(box=box, latex=clean, confidence=clamped))
        except InferenceError:
            raise
        except (RuntimeError, ValueError, TypeError, OSError):
            logger.warning("math_ocr_mfr_failed_fallback", exc_info=True)
            return []
        return out

    def _rec_box(
        self,
        image: Any,
        box: FormulaBox,
        deadline: TaskDeadline | None,
    ) -> tuple[str, float]:
        with self._lock:
            if deadline is not None:
                deadline.check()
            if self._custom_rec is not None:
                return self._custom_rec(image, box)
            rec = self._load_rec_locked()
            if deadline is not None:
                deadline.check()
            return rec.recognize(image, box)

    def _load_det_locked(self) -> OnnxFormulaDetector:
        if self._onnx_det is None:
            if self._model_dir is None:
                raise RuntimeError("math_model_dir is not configured")
            path = find_mfd_model(self._model_dir)
            if path is None:
                raise RuntimeError("MFD ONNX model file not found")
            self._onnx_det = OnnxFormulaDetector(path, self._threads)
        return self._onnx_det

    def _load_rec_locked(self) -> OnnxFormulaRecognizer:
        if self._onnx_rec is None:
            if self._model_dir is None:
                raise RuntimeError("math_model_dir is not configured")
            files = find_mfr_files(self._model_dir)
            if files is None:
                raise RuntimeError("MFR ONNX model files not found")
            self._onnx_rec = OnnxFormulaRecognizer(*files, threads=self._threads)
        return self._onnx_rec

    def _decode_image(self, data: bytes) -> Any:
        if self._decoder is not None:
            img = self._decoder(data)
            if img is None:
                raise InvalidInputError("unsupported or corrupted image")
            return img
        import cv2
        import numpy as np

        img = cv2.imdecode(np.frombuffer(data, dtype=np.uint8), cv2.IMREAD_COLOR)
        if img is None:
            raise InvalidInputError("unsupported or corrupted image")
        return img

    def _encode_image(self, image: Any) -> bytes:
        if self._encoder is not None:
            return self._encoder(image)
        import cv2

        ok, buf = cv2.imencode(".png", image)
        if not ok:
            raise RuntimeError("failed to encode masked image")
        return buf.tobytes()
