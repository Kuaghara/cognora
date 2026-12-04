"""ONNX Runtime formula detector (MFD) and recognizer (MFR) helpers for MathOCR."""

from __future__ import annotations

import json
import logging
import math
from pathlib import Path
from typing import Any

from .math_layout import FormulaBox, nms_boxes

logger = logging.getLogger(__name__)

_MFD_CONF = 0.25
_MFD_IOU = 0.45
_MFR_MAX_TOKENS = 160
_CROP_PAD_PX = 3


def make_onnx_session(model_path: Path, threads: int) -> Any:
    """Create a CPU ONNX Runtime session with explicit operator thread caps."""
    import onnxruntime as ort

    opts = ort.SessionOptions()
    opts.intra_op_num_threads = max(1, threads)
    opts.inter_op_num_threads = 1
    return ort.InferenceSession(
        str(model_path),
        sess_options=opts,
        providers=["CPUExecutionProvider"],
    )


def find_mfd_model(model_dir: Path) -> Path | None:
    """Locate the Pix2Text MFD ONNX file inside model_dir."""
    for rel in ("mfd/pix2text-mfd-1.5.onnx", "mfd/mfd-v20240618.onnx", "pix2text-mfd-1.5.onnx"):
        cand = model_dir / rel
        if cand.is_file():
            return cand
    mfd_dir = model_dir / "mfd"
    if mfd_dir.is_dir():
        for path in sorted(mfd_dir.glob("*.onnx")):
            return path
    return None


def find_mfr_files(model_dir: Path) -> tuple[Path, Path, Path, Path | None] | None:
    """Locate encoder, decoder, tokenizer, and optional config files for Pix2Text MFR."""
    mfr_dir = model_dir / "mfr" if (model_dir / "mfr").is_dir() else model_dir
    enc = mfr_dir / "encoder_model.onnx"
    dec = mfr_dir / "decoder_model.onnx"
    tok = mfr_dir / "tokenizer.json"
    if not (enc.is_file() and dec.is_file() and tok.is_file()):
        return None
    cfg = mfr_dir / "config.json"
    return (enc, dec, tok, cfg if cfg.is_file() else None)


class OnnxFormulaDetector:
    """YOLO ONNX formula detector with bounded intra-op thread count."""

    def __init__(self, model_path: Path, threads: int) -> None:
        self._sess = make_onnx_session(model_path, threads)
        inp = self._sess.get_inputs()[0]
        self._in_name = inp.name
        shape = inp.shape
        self._img_h = int(shape[2]) if len(shape) >= 4 and isinstance(shape[2], int) else 768
        self._img_w = int(shape[3]) if len(shape) >= 4 and isinstance(shape[3], int) else 768

    def detect(self, image: Any) -> list[FormulaBox]:
        """Detect formula bounding boxes in a BGR image array."""
        import cv2
        import numpy as np

        orig_h, orig_w = image.shape[:2]
        scale = min(self._img_w / float(orig_w), self._img_h / float(orig_h))
        new_w, new_h = max(1, round(orig_w * scale)), max(1, round(orig_h * scale))
        resized = cv2.resize(image, (new_w, new_h), interpolation=cv2.INTER_LINEAR)
        pad_x, pad_y = (self._img_w - new_w) // 2, (self._img_h - new_h) // 2
        canvas = np.full((self._img_h, self._img_w, 3), 114, dtype=np.uint8)
        canvas[pad_y : pad_y + new_h, pad_x : pad_x + new_w] = resized
        rgb = cv2.cvtColor(canvas, cv2.COLOR_BGR2RGB).astype(np.float32) / 255.0
        blob = np.transpose(rgb, (2, 0, 1))[None, ...]
        preds = np.asarray(self._sess.run(None, {self._in_name: blob})[0])
        if preds.ndim == 3:
            preds = preds[0]
        if preds.shape[0] < preds.shape[1] and preds.shape[0] <= 32:
            preds = preds.T
        boxes = _decode_yolo(preds, scale, (pad_x, pad_y), (orig_w, orig_h))
        return nms_boxes(boxes, _MFD_IOU)


def _decode_yolo(
    preds: Any,
    scale: float,
    pad: tuple[int, int],
    dims: tuple[int, int],
) -> list[FormulaBox]:
    import numpy as np

    pad_x, pad_y = pad
    orig_w, orig_h = dims
    out: list[FormulaBox] = []
    for row in preds:
        if row.shape[0] < 5:
            continue
        cx, cy, bw, bh = float(row[0]), float(row[1]), float(row[2]), float(row[3])
        scores = row[4:]
        cls_id = int(np.argmax(scores))
        conf = float(scores[cls_id])
        if conf < _MFD_CONF:
            continue
        x1 = max(0.0, min(float(orig_w), (cx - bw * 0.5 - pad_x) / scale))
        y1 = max(0.0, min(float(orig_h), (cy - bh * 0.5 - pad_y) / scale))
        x2 = max(0.0, min(float(orig_w), (cx + bw * 0.5 - pad_x) / scale))
        y2 = max(0.0, min(float(orig_h), (cy + bh * 0.5 - pad_y) / scale))
        if x2 - x1 >= 4.0 and y2 - y1 >= 4.0:
            kind = "isolated" if cls_id == 1 else "embedding"
            out.append(FormulaBox(x1=x1, y1=y1, x2=x2, y2=y2, kind=kind, confidence=conf))
    return out


class OnnxFormulaRecognizer:
    """Pix2Text VisionEncoderDecoder ONNX formula recognizer with bounded threads."""

    def __init__(
        self,
        enc_path: Path,
        dec_path: Path,
        tok_path: Path,
        cfg_path: Path | None,
        *,
        threads: int,
    ) -> None:
        from tokenizers import Tokenizer

        self._enc = make_onnx_session(enc_path, threads)
        self._dec = make_onnx_session(dec_path, threads)
        self._tok = Tokenizer.from_file(str(tok_path))
        inp = self._enc.get_inputs()[0]
        self._enc_in = inp.name
        shape = inp.shape
        self._img_h = int(shape[2]) if len(shape) >= 4 and isinstance(shape[2], int) else 384
        self._img_w = int(shape[3]) if len(shape) >= 4 and isinstance(shape[3], int) else 384
        self._dec_ins = {item.name for item in self._dec.get_inputs()}
        self._bos, self._eos = _load_tok_ids(cfg_path)

    def recognize(self, image: Any, box: FormulaBox) -> tuple[str, float]:
        """Crop one formula box and autoregressively decode LaTeX tokens."""
        import numpy as np

        pixels = _prep_crop(image, box, self._img_w, self._img_h)
        if pixels is None:
            return "", 0.0
        hidden = self._enc.run(None, {self._enc_in: pixels})[0]
        gen = [self._bos]
        probs: list[float] = []
        for _ in range(_MFR_MAX_TOKENS):
            feeds: dict[str, Any] = {
                "input_ids": np.array([gen], dtype=np.int64),
                "encoder_hidden_states": hidden,
            }
            if "attention_mask" in self._dec_ins:
                feeds["attention_mask"] = np.ones((1, len(gen)), dtype=np.int64)
            next_logits = self._dec.run(None, feeds)[0][0, -1]
            next_id = int(np.argmax(next_logits))
            if next_id == self._eos:
                break
            shifted = next_logits - float(np.max(next_logits))
            exp_vals = np.exp(shifted)
            probs.append(float(exp_vals[next_id] / np.sum(exp_vals)))
            gen.append(next_id)
        decoded = self._tok.decode(gen, skip_special_tokens=True)
        conf = sum(probs) / len(probs) if probs else box.confidence
        return decoded, conf


def _load_tok_ids(cfg_path: Path | None) -> tuple[int, int]:
    bos, eos = 0, 2
    if cfg_path is None:
        return bos, eos
    try:
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
        dec_cfg = cfg.get("decoder", {}) if isinstance(cfg, dict) else {}
        bos = int(cfg.get("decoder_start_token_id") or dec_cfg.get("bos_token_id") or bos)
        eos = int(cfg.get("eos_token_id") or dec_cfg.get("eos_token_id") or eos)
    except (OSError, ValueError, TypeError):
        logger.warning("mfr_config_parse_failed_using_defaults", exc_info=True)
    return bos, eos


def _prep_crop(image: Any, box: FormulaBox, img_w: int, img_h: int) -> Any | None:
    import cv2
    import numpy as np

    orig_h, orig_w = image.shape[:2]
    x1 = max(0, math.floor(box.x1) - _CROP_PAD_PX)
    y1 = max(0, math.floor(box.y1) - _CROP_PAD_PX)
    x2 = min(orig_w, math.ceil(box.x2) + _CROP_PAD_PX)
    y2 = min(orig_h, math.ceil(box.y2) + _CROP_PAD_PX)
    crop = image[y1:y2, x1:x2]
    if crop.size == 0:
        return None
    ch, cw = crop.shape[:2]
    scale = min(img_w / float(cw), img_h / float(ch))
    rw, rh = max(1, round(cw * scale)), max(1, round(ch * scale))
    resized = cv2.resize(crop, (rw, rh), interpolation=cv2.INTER_CUBIC)
    canvas = np.full((img_h, img_w, 3), 255, dtype=np.uint8)
    off_y, off_x = (img_h - rh) // 2, (img_w - rw) // 2
    canvas[off_y : off_y + rh, off_x : off_x + rw] = resized
    rgb = (cv2.cvtColor(canvas, cv2.COLOR_BGR2RGB).astype(np.float32) / 255.0 - 0.5) / 0.5
    return np.transpose(rgb, (2, 0, 1))[None, ...]
