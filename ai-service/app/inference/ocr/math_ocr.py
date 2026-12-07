from __future__ import annotations

import asyncio
import importlib.util
import json
import logging
import math
import re
import threading
import time
from collections.abc import Callable, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from ..errors import InferenceError, InvalidInferenceInputError
from ..schemas import OcrLine, OcrPoint, OcrPolygon, OcrRequest, OcrResponse
from .rapidocr import RapidOcrAdapter

logger = logging.getLogger(__name__)

_DEFAULT_MAX_IMAGE_SIDE = 1600
_MFD_CONF_THRESHOLD = 0.25
_MFD_IOU_THRESHOLD = 0.45
_MFR_MAX_NEW_TOKENS = 160
_MASK_BORDER_PX = 2
_CROP_PADDING_PX = 3
_SIMPLE_PLAIN_TOKEN_RE = re.compile(r"^[A-Za-z0-9.,:;=+\-()（）\s]{1,12}$")
_LATEX_COMMAND_RE = re.compile(r"\\|[\\^_{}]")


@dataclass(frozen=True, slots=True)
class FormulaBox:
    x1: float
    y1: float
    x2: float
    y2: float
    kind: str  # "embedding" | "isolated"
    confidence: float


@dataclass(frozen=True, slots=True)
class FormulaRegion:
    box: FormulaBox
    latex: str
    confidence: float


@dataclass(frozen=True, slots=True)
class _LayoutSpan:
    x1: float
    y1: float
    x2: float
    y2: float
    text: str
    confidence: float
    kind: str  # "text" | "embedding" | "isolated"

    @property
    def width(self) -> float:
        return max(1.0, self.x2 - self.x1)

    @property
    def height(self) -> float:
        return max(1.0, self.y2 - self.y1)

    @property
    def y_center(self) -> float:
        return (self.y1 + self.y2) * 0.5


class MathOcrAdapter:
    """Mask-then-OCR adapter combining lightweight MFD + MFR ONNX with RapidOCR.

    Pipeline:
      1. Decode and cap image longest side (default 1600px) for fast CPU inference.
      2. Detect formula regions with MFD (YOLO ONNX). If none found, fast-path pure RapidOCR.
      3. Crop and recognize each formula box with MFR (VisionEncoderDecoder ONNX).
      4. Mask valid formula boxes on a copy of the image using the local outer-2px
         median background color, then run RapidOCR for clean text boxes.
      5. Cluster text + formula boxes into logical reading rows via vertical overlap
         and sort left-to-right to assemble clean mixed text + LaTeX.

    Falls back gracefully to pure RapidOcrAdapter whenever math models or optional
    dependencies are absent or fail at runtime.
    """

    def __init__(
        self,
        *,
        base_ocr: RapidOcrAdapter,
        model_dir: str | Path | None = None,
        max_image_side: int = _DEFAULT_MAX_IMAGE_SIDE,
        formula_detector: Callable[[Any], Sequence[FormulaBox]] | None = None,
        formula_recognizer: Callable[[Any, FormulaBox], tuple[str, float]] | None = None,
        image_decoder: Callable[[bytes], Any] | None = None,
        image_encoder: Callable[[Any], bytes] | None = None,
    ) -> None:
        self._base_ocr = base_ocr
        self._model_dir = Path(model_dir).expanduser() if model_dir else None
        self._max_image_side = max(320, max_image_side)
        self._custom_detector = formula_detector
        self._custom_recognizer = formula_recognizer
        self._image_decoder = image_decoder
        self._image_encoder = image_encoder
        self._onnx_detector: _OnnxFormulaDetector | None = None
        self._onnx_recognizer: _OnnxFormulaRecognizer | None = None
        self._lock = threading.Lock()

    def available(self) -> bool:
        return self._base_ocr.available()

    def math_available(self) -> bool:
        if self._custom_detector is not None and self._custom_recognizer is not None:
            return True
        if self._model_dir is None or not self._model_dir.is_dir():
            return False
        if self._missing_math_dependencies():
            return False
        return (
            _find_mfd_model(self._model_dir) is not None
            and _find_mfr_files(self._model_dir) is not None
        )

    async def recognize(self, request: OcrRequest) -> OcrResponse:
        if not request.image_bytes:
            raise InvalidInferenceInputError("OCR image is empty")
        if not self.math_available():
            return await self._base_ocr.recognize(request)

        started = time.perf_counter()
        try:
            image = await asyncio.to_thread(self._decode_and_resize, request.image_bytes)
            formula_boxes = await asyncio.to_thread(self._detect_formulas, image)
        except InferenceError:
            raise
        except Exception:
            logger.warning("math_ocr_detect_failed_fallback_to_rapidocr", exc_info=True)
            return await self._base_ocr.recognize(request)

        if not formula_boxes:
            resized_bytes = await asyncio.to_thread(self._encode_image, image)
            return await self._base_ocr.recognize(
                OcrRequest(
                    request_id=request.request_id,
                    image_bytes=resized_bytes,
                    mime_type="image/png",
                )
            )

        try:
            recognized = await asyncio.to_thread(self._recognize_formulas, image, formula_boxes)
        except Exception:
            logger.warning("math_ocr_mfr_failed_fallback_to_rapidocr", exc_info=True)
            return await self._base_ocr.recognize(request)

        if not recognized:
            resized_bytes = await asyncio.to_thread(self._encode_image, image)
            return await self._base_ocr.recognize(
                OcrRequest(
                    request_id=request.request_id,
                    image_bytes=resized_bytes,
                    mime_type="image/png",
                )
            )

        masked_image = await asyncio.to_thread(
            mask_formula_regions,
            image,
            [item.box for item in recognized],
        )
        masked_bytes = await asyncio.to_thread(self._encode_image, masked_image)
        text_result = await self._base_ocr.recognize(
            OcrRequest(
                request_id=request.request_id,
                image_bytes=masked_bytes,
                mime_type="image/png",
            )
        )

        merged_text, merged_lines = assemble_mixed_ocr_lines(text_result.lines, recognized)
        scores = [line.confidence for line in merged_lines]
        confidence = sum(scores) / len(scores) if scores else 0.0
        elapsed_ms = round((time.perf_counter() - started) * 1000.0, 3)
        return OcrResponse(
            request_id=request.request_id,
            engine="rapidocr+pix2text-onnx",
            model="PP-OCR + Pix2Text-MFR ONNX",
            device=text_result.device,
            text=merged_text,
            confidence=confidence,
            min_confidence=min(scores, default=0.0),
            lines=tuple(merged_lines),
            inference_ms=elapsed_ms,
        )

    def _decode_and_resize(self, image_bytes: bytes) -> Any:
        if self._image_decoder is not None:
            image = self._image_decoder(image_bytes)
            if image is None:
                raise InvalidInferenceInputError("unsupported or corrupted image")
            return image
        import cv2
        import numpy as np

        image = cv2.imdecode(np.frombuffer(image_bytes, dtype=np.uint8), cv2.IMREAD_COLOR)
        if image is None:
            raise InvalidInferenceInputError("unsupported or corrupted image")
        height, width = image.shape[:2]
        longest = max(height, width)
        if longest > self._max_image_side:
            scale = self._max_image_side / float(longest)
            new_w = max(1, int(round(width * scale)))
            new_h = max(1, int(round(height * scale)))
            image = cv2.resize(image, (new_w, new_h), interpolation=cv2.INTER_AREA)
        return image

    def _encode_image(self, image: Any) -> bytes:
        if self._image_encoder is not None:
            return self._image_encoder(image)
        import cv2

        ok, encoded = cv2.imencode(".png", image)
        if not ok:
            raise RuntimeError("failed to encode masked image")
        return encoded.tobytes()

    def _detect_formulas(self, image: Any) -> list[FormulaBox]:
        if self._custom_detector is not None:
            return list(self._custom_detector(image))
        with self._lock:
            detector = self._load_detector_locked()
            return detector.detect(image)

    def _recognize_formulas(
        self,
        image: Any,
        boxes: Sequence[FormulaBox],
    ) -> list[FormulaRegion]:
        results: list[FormulaRegion] = []
        for box in boxes:
            if self._custom_recognizer is not None:
                latex, score = self._custom_recognizer(image, box)
            else:
                with self._lock:
                    recognizer = self._load_recognizer_locked()
                    latex, score = recognizer.recognize(image, box)
            cleaned = sanitize_latex(latex)
            if not cleaned:
                continue
            results.append(
                FormulaRegion(
                    box=box,
                    latex=cleaned,
                    confidence=max(0.0, min(1.0, float(score))),
                )
            )
        return results

    def _load_detector_locked(self) -> _OnnxFormulaDetector:
        if self._onnx_detector is None:
            assert self._model_dir is not None
            model_path = _find_mfd_model(self._model_dir)
            if model_path is None:
                raise RuntimeError("MFD ONNX model file not found")
            self._onnx_detector = _OnnxFormulaDetector(model_path)
        return self._onnx_detector

    def _load_recognizer_locked(self) -> _OnnxFormulaRecognizer:
        if self._onnx_recognizer is None:
            assert self._model_dir is not None
            files = _find_mfr_files(self._model_dir)
            if files is None:
                raise RuntimeError("MFR ONNX model files not found")
            self._onnx_recognizer = _OnnxFormulaRecognizer(*files)
        return self._onnx_recognizer

    def _missing_math_dependencies(self) -> tuple[str, ...]:
        required = ("onnxruntime", "cv2", "numpy", "tokenizers")
        return tuple(dep for dep in required if importlib.util.find_spec(dep) is None)


def mask_formula_regions(image: Any, boxes: Sequence[FormulaBox]) -> Any:
    """Paint formula boxes with the median color of each box's outer 2px border."""
    import numpy as np

    masked = image.copy()
    height, width = masked.shape[:2]
    for box in boxes:
        x1 = max(0, min(width - 1, int(math.floor(box.x1))))
        y1 = max(0, min(height - 1, int(math.floor(box.y1))))
        x2 = max(x1 + 1, min(width, int(math.ceil(box.x2))))
        y2 = max(y1 + 1, min(height, int(math.ceil(box.y2))))

        bx1 = max(0, x1 - _MASK_BORDER_PX)
        by1 = max(0, y1 - _MASK_BORDER_PX)
        bx2 = min(width, x2 + _MASK_BORDER_PX)
        by2 = min(height, y2 + _MASK_BORDER_PX)

        border_pixels = []
        if by1 < y1:
            border_pixels.append(masked[by1:y1, bx1:bx2].reshape(-1, masked.shape[2]))
        if y2 < by2:
            border_pixels.append(masked[y2:by2, bx1:bx2].reshape(-1, masked.shape[2]))
        if bx1 < x1:
            border_pixels.append(masked[y1:y2, bx1:x1].reshape(-1, masked.shape[2]))
        if x2 < bx2:
            border_pixels.append(masked[y1:y2, x2:bx2].reshape(-1, masked.shape[2]))

        if border_pixels:
            ring = np.concatenate(border_pixels, axis=0)
            fill = np.median(ring, axis=0).astype(masked.dtype)
        else:
            fill = np.full((masked.shape[2],), 255, dtype=masked.dtype)
        masked[y1:y2, x1:x2] = fill
    return masked


def sanitize_latex(raw: str) -> str:
    """Normalize recognized LaTeX and reject decoder repetition hallucinations."""
    text = raw.strip()
    if not text:
        return ""
    text = text.strip("$").strip()
    text = text.replace("~", " ")
    text = re.sub(r"\s+", " ", text)
    text = re.sub(r"\\[,;:!]\s*", "", text)
    text = re.sub(r"\\([A-Za-z]+)\s+\{", r"\\\1{", text)
    text = re.sub(r"\}\s+\{", "}{", text)
    text = re.sub(r"\{\s+", "{", text)
    text = re.sub(r"\s+\}", "}", text)
    # Unwrap pure font-style wrappers like "\mathbf{c}" -> "c" so plain letters stay clean.
    while True:
        unwrapped = re.sub(
            r"^\\(?:mathbf|mathrm|mathit|text|boldsymbol|rm|bf)\{([^{}]+)\}$",
            r"\1",
            text,
        )
        if unwrapped == text:
            break
        text = unwrapped.strip()
    text = text.strip()
    if not text or len(text) > 512:
        return ""
    tokens = text.split(" ")
    if len(tokens) >= 16:
        # Guard against autoregressive repetition loops like "\frac \frac \frac ..."
        for window in (1, 2, 3, 4):
            repeats = 1
            for idx in range(window, len(tokens), window):
                if tokens[idx : idx + window] == tokens[idx - window : idx]:
                    repeats += 1
                    if repeats >= 5:
                        return ""
                else:
                    repeats = 1
    return text


def format_formula_span(latex: str, kind: str) -> str:
    """Wrap genuine math expressions in LaTeX delimiters while keeping plain tokens clean."""
    if _SIMPLE_PLAIN_TOKEN_RE.match(latex) and not _LATEX_COMMAND_RE.search(latex):
        return latex
    if kind == "isolated":
        return f"$${latex}$$"
    return f"${latex}$"


def assemble_mixed_ocr_lines(
    text_lines: Sequence[OcrLine],
    formulas: Sequence[FormulaRegion],
) -> tuple[str, list[OcrLine]]:
    """Merge text and formula spans into reading-order rows using vertical overlap."""
    spans: list[_LayoutSpan] = []
    for line in text_lines:
        if not line.text.strip():
            continue
        x1, y1, x2, y2 = _bbox_from_polygon(line.box)
        spans.append(
            _LayoutSpan(
                x1=x1,
                y1=y1,
                x2=x2,
                y2=y2,
                text=line.text.strip(),
                confidence=line.confidence,
                kind="text",
            )
        )
    for region in formulas:
        formatted = format_formula_span(region.latex, region.box.kind)
        spans.append(
            _LayoutSpan(
                x1=region.box.x1,
                y1=region.box.y1,
                x2=region.box.x2,
                y2=region.box.y2,
                text=formatted,
                confidence=region.confidence,
                kind=region.box.kind,
            )
        )

    if not spans:
        return "", []

    # Sort primarily by vertical center so tall fractions cluster cleanly with short labels.
    spans.sort(key=lambda item: (item.y_center, item.x1))

    rows: list[list[_LayoutSpan]] = []
    for span in spans:
        if span.kind == "isolated":
            rows.append([span])
            continue
        matched_row: list[_LayoutSpan] | None = None
        best_overlap = 0.0
        for row in rows:
            if any(member.kind == "isolated" for member in row):
                continue
            score = _row_vertical_affinity(row, span)
            if score > best_overlap:
                best_overlap = score
                matched_row = row
        if matched_row is not None:
            matched_row.append(span)
        else:
            rows.append([span])

    rows.sort(key=lambda row: sum(item.y_center for item in row) / len(row))

    merged_lines: list[OcrLine] = []
    for row in rows:
        row.sort(key=lambda item: item.x1)
        joined = _join_row_spans(row)
        avg_conf = sum(item.confidence for item in row) / len(row)
        rx1 = min(item.x1 for item in row)
        ry1 = min(item.y1 for item in row)
        rx2 = max(item.x2 for item in row)
        ry2 = max(item.y2 for item in row)
        merged_lines.append(
            OcrLine(
                text=joined,
                confidence=max(0.0, min(1.0, avg_conf)),
                box=OcrPolygon(
                    points=(
                        OcrPoint(x=rx1, y=ry1),
                        OcrPoint(x=rx2, y=ry1),
                        OcrPoint(x=rx2, y=ry2),
                        OcrPoint(x=rx1, y=ry2),
                    )
                ),
            )
        )
    full_text = "\n".join(line.text for line in merged_lines)
    return full_text, merged_lines


def _row_vertical_affinity(row: Sequence[_LayoutSpan], candidate: _LayoutSpan) -> float:
    row_y1 = min(item.y1 for item in row)
    row_y2 = max(item.y2 for item in row)
    row_h = max(1.0, row_y2 - row_y1)
    overlap = max(0.0, min(row_y2, candidate.y2) - max(row_y1, candidate.y1))
    min_h = min(row_h, candidate.height)
    ratio = overlap / min_h
    if ratio >= 0.45:
        return ratio
    # Allow a short label ("B.") whose vertical center falls inside a taller fraction box.
    if row_y1 <= candidate.y_center <= row_y2 and overlap > 0:
        return max(ratio, 0.45)
    row_center = (row_y1 + row_y2) * 0.5
    if candidate.y1 <= row_center <= candidate.y2 and overlap > 0:
        return max(ratio, 0.45)
    return 0.0


def _join_row_spans(row: Sequence[_LayoutSpan]) -> str:
    if not row:
        return ""
    parts: list[str] = [row[0].text]
    for prev, curr in zip(row, row[1:], strict=False):
        gap = curr.x1 - prev.x2
        avg_h = (prev.height + curr.height) * 0.5
        need_space = (
            gap > avg_h * 0.45
            or prev.kind != curr.kind
            or (_ends_ascii(prev.text) and _starts_ascii(curr.text))
        )
        if need_space:
            parts.append(" ")
        parts.append(curr.text)
    return "".join(parts).strip()


def _ends_ascii(text: str) -> bool:
    return bool(text) and text[-1].isascii() and not text[-1].isspace()


def _starts_ascii(text: str) -> bool:
    return bool(text) and text[0].isascii() and not text[0].isspace()


def _bbox_from_polygon(polygon: OcrPolygon | None) -> tuple[float, float, float, float]:
    if polygon is None or not polygon.points:
        return (0.0, 0.0, 1.0, 1.0)
    xs = [pt.x for pt in polygon.points]
    ys = [pt.y for pt in polygon.points]
    return (min(xs), min(ys), max(xs), max(ys))


def _find_mfd_model(model_dir: Path) -> Path | None:
    candidates = [
        model_dir / "mfd" / "pix2text-mfd-1.5.onnx",
        model_dir / "mfd" / "mfd-v20240618.onnx",
        model_dir / "pix2text-mfd-1.5.onnx",
    ]
    for path in candidates:
        if path.is_file():
            return path
    mfd_dir = model_dir / "mfd"
    if mfd_dir.is_dir():
        for path in sorted(mfd_dir.glob("*.onnx")):
            return path
    return None


def _find_mfr_files(model_dir: Path) -> tuple[Path, Path, Path, Path | None] | None:
    mfr_dir = model_dir / "mfr" if (model_dir / "mfr").is_dir() else model_dir
    encoder = mfr_dir / "encoder_model.onnx"
    decoder = mfr_dir / "decoder_model.onnx"
    tokenizer = mfr_dir / "tokenizer.json"
    if not (encoder.is_file() and decoder.is_file() and tokenizer.is_file()):
        return None
    config = mfr_dir / "config.json"
    return (encoder, decoder, tokenizer, config if config.is_file() else None)


class _OnnxFormulaDetector:
    """Lightweight YOLO ONNX formula detector (MFD)."""

    def __init__(self, model_path: Path) -> None:
        import onnxruntime as ort

        self._session = ort.InferenceSession(
            str(model_path),
            providers=["CPUExecutionProvider"],
        )
        inp = self._session.get_inputs()[0]
        self._input_name = inp.name
        shape = inp.shape
        self._img_h = int(shape[2]) if len(shape) >= 4 and isinstance(shape[2], int) else 768
        self._img_w = int(shape[3]) if len(shape) >= 4 and isinstance(shape[3], int) else 768

    def detect(self, image: Any) -> list[FormulaBox]:
        import cv2
        import numpy as np

        orig_h, orig_w = image.shape[:2]
        scale = min(self._img_w / float(orig_w), self._img_h / float(orig_h))
        new_w = max(1, int(round(orig_w * scale)))
        new_h = max(1, int(round(orig_h * scale)))
        resized = cv2.resize(image, (new_w, new_h), interpolation=cv2.INTER_LINEAR)

        pad_x = (self._img_w - new_w) // 2
        pad_y = (self._img_h - new_h) // 2
        canvas = np.full((self._img_h, self._img_w, 3), 114, dtype=np.uint8)
        canvas[pad_y : pad_y + new_h, pad_x : pad_x + new_w] = resized

        rgb = cv2.cvtColor(canvas, cv2.COLOR_BGR2RGB).astype(np.float32) / 255.0
        blob = np.transpose(rgb, (2, 0, 1))[None, ...]
        outputs = self._session.run(None, {self._input_name: blob})
        preds = np.asarray(outputs[0])
        if preds.ndim == 3:
            preds = preds[0]
        # YOLOv8/v11 exports (4 + nc, N); transpose to (N, 4 + nc).
        if preds.shape[0] < preds.shape[1] and preds.shape[0] <= 32:
            preds = preds.T

        raw_boxes: list[FormulaBox] = []
        for row in preds:
            if row.shape[0] < 5:
                continue
            cx, cy, w, h = float(row[0]), float(row[1]), float(row[2]), float(row[3])
            class_scores = row[4:]
            cls_id = int(np.argmax(class_scores))
            conf = float(class_scores[cls_id])
            if conf < _MFD_CONF_THRESHOLD:
                continue
            x1 = (cx - w * 0.5 - pad_x) / scale
            y1 = (cy - h * 0.5 - pad_y) / scale
            x2 = (cx + w * 0.5 - pad_x) / scale
            y2 = (cy + h * 0.5 - pad_y) / scale
            x1 = max(0.0, min(float(orig_w), x1))
            y1 = max(0.0, min(float(orig_h), y1))
            x2 = max(0.0, min(float(orig_w), x2))
            y2 = max(0.0, min(float(orig_h), y2))
            if x2 - x1 < 4.0 or y2 - y1 < 4.0:
                continue
            kind = "isolated" if cls_id == 1 else "embedding"
            raw_boxes.append(FormulaBox(x1=x1, y1=y1, x2=x2, y2=y2, kind=kind, confidence=conf))

        return _nms_formula_boxes(raw_boxes, _MFD_IOU_THRESHOLD)


class _OnnxFormulaRecognizer:
    """Lightweight Pix2Text VisionEncoderDecoder ONNX formula recognizer (MFR)."""

    def __init__(
        self,
        encoder_path: Path,
        decoder_path: Path,
        tokenizer_path: Path,
        config_path: Path | None,
    ) -> None:
        import onnxruntime as ort
        from tokenizers import Tokenizer

        self._encoder = ort.InferenceSession(
            str(encoder_path),
            providers=["CPUExecutionProvider"],
        )
        self._decoder = ort.InferenceSession(
            str(decoder_path),
            providers=["CPUExecutionProvider"],
        )
        self._tokenizer = Tokenizer.from_file(str(tokenizer_path))

        self._encoder_input_name = self._encoder.get_inputs()[0].name
        enc_shape = self._encoder.get_inputs()[0].shape
        self._img_h = (
            int(enc_shape[2]) if len(enc_shape) >= 4 and isinstance(enc_shape[2], int) else 384
        )
        self._img_w = (
            int(enc_shape[3]) if len(enc_shape) >= 4 and isinstance(enc_shape[3], int) else 384
        )
        self._decoder_input_names = {inp.name for inp in self._decoder.get_inputs()}

        self._bos_token_id = 0
        self._eos_token_id = 2
        if config_path is not None:
            try:
                cfg = json.loads(config_path.read_text(encoding="utf-8"))
                decoder_cfg = cfg.get("decoder", {}) if isinstance(cfg, dict) else {}
                self._bos_token_id = int(
                    cfg.get("decoder_start_token_id")
                    or decoder_cfg.get("bos_token_id")
                    or self._bos_token_id
                )
                self._eos_token_id = int(
                    cfg.get("eos_token_id")
                    or decoder_cfg.get("eos_token_id")
                    or self._eos_token_id
                )
            except Exception:
                logger.warning("mfr_config_parse_failed_using_defaults", exc_info=True)

    def recognize(self, image: Any, box: FormulaBox) -> tuple[str, float]:
        import cv2
        import numpy as np

        orig_h, orig_w = image.shape[:2]
        x1 = max(0, int(math.floor(box.x1)) - _CROP_PADDING_PX)
        y1 = max(0, int(math.floor(box.y1)) - _CROP_PADDING_PX)
        x2 = min(orig_w, int(math.ceil(box.x2)) + _CROP_PADDING_PX)
        y2 = min(orig_h, int(math.ceil(box.y2)) + _CROP_PADDING_PX)
        crop = image[y1:y2, x1:x2]
        if crop.size == 0:
            return "", 0.0

        # Preserve aspect ratio onto a white canvas matching encoder resolution.
        ch, cw = crop.shape[:2]
        scale = min(self._img_w / float(cw), self._img_h / float(ch))
        rw = max(1, int(round(cw * scale)))
        rh = max(1, int(round(ch * scale)))
        resized = cv2.resize(crop, (rw, rh), interpolation=cv2.INTER_CUBIC)
        canvas = np.full((self._img_h, self._img_w, 3), 255, dtype=np.uint8)
        off_y = (self._img_h - rh) // 2
        off_x = (self._img_w - rw) // 2
        canvas[off_y : off_y + rh, off_x : off_x + rw] = resized

        rgb = cv2.cvtColor(canvas, cv2.COLOR_BGR2RGB).astype(np.float32) / 255.0
        rgb = (rgb - 0.5) / 0.5
        pixel_values = np.transpose(rgb, (2, 0, 1))[None, ...]

        encoder_hidden = self._encoder.run(None, {self._encoder_input_name: pixel_values})[0]

        generated = [self._bos_token_id]
        token_probs: list[float] = []
        for _ in range(_MFR_MAX_NEW_TOKENS):
            feeds: dict[str, Any] = {
                "input_ids": np.array([generated], dtype=np.int64),
                "encoder_hidden_states": encoder_hidden,
            }
            if "attention_mask" in self._decoder_input_names:
                feeds["attention_mask"] = np.ones((1, len(generated)), dtype=np.int64)
            logits = self._decoder.run(None, feeds)[0]
            next_logits = logits[0, -1]
            next_id = int(np.argmax(next_logits))
            if next_id == self._eos_token_id:
                break
            shifted = next_logits - float(np.max(next_logits))
            exp_vals = np.exp(shifted)
            prob = float(exp_vals[next_id] / np.sum(exp_vals))
            token_probs.append(prob)
            generated.append(next_id)

        decoded = self._tokenizer.decode(generated, skip_special_tokens=True)
        confidence = sum(token_probs) / len(token_probs) if token_probs else box.confidence
        return decoded, confidence


def _nms_formula_boxes(boxes: list[FormulaBox], iou_threshold: float) -> list[FormulaBox]:
    if len(boxes) <= 1:
        return boxes
    ordered = sorted(boxes, key=lambda b: b.confidence, reverse=True)
    kept: list[FormulaBox] = []
    for candidate in ordered:
        if all(_box_iou(candidate, existing) < iou_threshold for existing in kept):
            kept.append(candidate)
    return kept


def _box_iou(a: FormulaBox, b: FormulaBox) -> float:
    ix1 = max(a.x1, b.x1)
    iy1 = max(a.y1, b.y1)
    ix2 = min(a.x2, b.x2)
    iy2 = min(a.y2, b.y2)
    iw = max(0.0, ix2 - ix1)
    ih = max(0.0, iy2 - iy1)
    inter = iw * ih
    if inter <= 0.0:
        return 0.0
    area_a = max(0.0, (a.x2 - a.x1) * (a.y2 - a.y1))
    area_b = max(0.0, (b.x2 - b.x1) * (b.y2 - b.y1))
    union = area_a + area_b - inter
    return inter / union if union > 0.0 else 0.0
