from __future__ import annotations

import importlib.util
import tempfile
import threading
import time
from pathlib import Path
from typing import Any

from .settings import ASR_DEVICE, ASR_LANGUAGE, ASR_MODEL_DIR, ASR_MODEL_ID, OCR_USE_DML


class EngineUnavailableError(RuntimeError):
    pass


def _timing(started: float) -> float:
    return round((time.perf_counter() - started) * 1000, 1)


class OcrEngine:
    """Lazy RapidOCR wrapper for the OCR POC."""

    def __init__(self) -> None:
        self._engine: Any | None = None
        self._lock = threading.Lock()

    def available(self) -> bool:
        return importlib.util.find_spec("rapidocr_onnxruntime") is not None

    def loaded(self) -> bool:
        return self._engine is not None

    def _load(self) -> Any:
        if self._engine is None:
            if not self.available():
                raise EngineUnavailableError(
                    "rapidocr_onnxruntime is not installed; install requirements-ocr.txt"
                )
            from rapidocr_onnxruntime import RapidOCR

            self._engine = RapidOCR(
                det_use_dml=OCR_USE_DML,
                cls_use_dml=OCR_USE_DML,
                rec_use_dml=OCR_USE_DML,
            )
        return self._engine

    def recognize(self, image_bytes: bytes) -> dict[str, Any]:
        import cv2
        import numpy as np

        if not image_bytes:
            raise ValueError("image is empty")
        image = cv2.imdecode(np.frombuffer(image_bytes, dtype=np.uint8), cv2.IMREAD_COLOR)
        if image is None:
            raise ValueError("unsupported or corrupted image")

        with self._lock:
            cold_start = self._engine is None
            load_started = time.perf_counter()
            engine = self._load()
            load_ms = _timing(load_started)
            inference_started = time.perf_counter()
            result, engine_elapse = engine(image)
            inference_ms = _timing(inference_started)

        lines: list[dict[str, Any]] = []
        if result:
            for row in result:
                box, text, score = row[0], row[1], float(row[2])
                x = min(point[0] for point in box)
                y = min(point[1] for point in box)
                lines.append(
                    {
                        "text": text,
                        "score": round(score, 4),
                        "box": [[round(float(px), 1), round(float(py), 1)] for px, py in box],
                        "sortKey": [round(float(y), 1), round(float(x), 1)],
                    }
                )
        scores = [line["score"] for line in lines]
        return {
            "engine": "rapidocr_onnxruntime",
            "directMlRequested": OCR_USE_DML,
            "coldStart": cold_start,
            "loadMs": load_ms,
            "inferenceMs": inference_ms,
            "engineElapse": engine_elapse,
            "elapsedMs": round(load_ms + inference_ms, 1),
            "lineCount": len(lines),
            "averageScore": round(sum(scores) / len(scores), 4) if scores else 0.0,
            "minimumScore": round(min(scores), 4) if scores else 0.0,
            "text": "\n".join(line["text"] for line in lines),
            "lines": lines,
        }


class AsrEngine:
    """Lazy FunASR wrapper. SenseVoiceSmall is the default model."""

    def __init__(self) -> None:
        self._model: Any | None = None
        self._lock = threading.Lock()

    def available(self) -> bool:
        return importlib.util.find_spec("funasr") is not None

    def loaded(self) -> bool:
        return self._model is not None

    def _resolve_model_ref(self) -> str:
        if ASR_MODEL_DIR:
            return ASR_MODEL_DIR
        direct = Path(ASR_MODEL_ID)
        if direct.exists():
            return str(direct)
        # FunASR 1.4 expects a registered class name after AutoModel resolution.
        # Downloading first and passing the snapshot path avoids that registration mismatch.
        from modelscope import snapshot_download

        return snapshot_download(ASR_MODEL_ID)

    def _load(self) -> Any:
        if self._model is None:
            if not self.available():
                raise EngineUnavailableError(
                    "funasr is not installed; install requirements-asr.txt"
                )
            from funasr import AutoModel

            self._model = AutoModel(
                model=self._resolve_model_ref(),
                trust_remote_code=True,
                device=ASR_DEVICE,
                disable_update=True,
            )
        return self._model

    def transcribe(self, audio_bytes: bytes, suffix: str = ".wav") -> dict[str, Any]:
        if not audio_bytes:
            raise ValueError("audio is empty")
        import soundfile as sf

        safe_suffix = suffix if suffix.lower() in {".wav", ".mp3", ".flac", ".m4a"} else ".wav"
        with tempfile.NamedTemporaryFile(suffix=safe_suffix, delete=False) as temp:
            temp.write(audio_bytes)
            temp_path = Path(temp.name)
        try:
            info = sf.info(str(temp_path))
            duration_s = float(info.frames) / float(info.samplerate or 1)
            with self._lock:
                cold_start = self._model is None
                load_started = time.perf_counter()
                model = self._load()
                load_ms = _timing(load_started)
                inference_started = time.perf_counter()
                result = model.generate(
                    input=str(temp_path),
                    cache={},
                    language=ASR_LANGUAGE,
                    use_itn=True,
                    batch_size_s=60,
                    merge_vad=True,
                    merge_length_s=15,
                )
                inference_ms = _timing(inference_started)

            raw_text = ""
            if result:
                raw_text = str(result[0].get("text", ""))
            text = _postprocess_rich_text(raw_text)
            return {
                "engine": "funasr",
                "model": "SenseVoiceSmall",
                "device": ASR_DEVICE,
                "coldStart": cold_start,
                "loadMs": load_ms,
                "inferenceMs": inference_ms,
                "elapsedMs": round(load_ms + inference_ms, 1),
                "durationSeconds": round(duration_s, 3),
                "realTimeFactor": round(inference_ms / max(duration_s * 1000, 1), 3),
                "text": text,
                "rawText": raw_text,
            }
        finally:
            temp_path.unlink(missing_ok=True)


def _postprocess_rich_text(text: str) -> str:
    try:
        from funasr.utils.postprocess_utils import rich_transcription_postprocess

        return rich_transcription_postprocess(text)
    except Exception:
        return text


ocr_engine = OcrEngine()
asr_engine = AsrEngine()
