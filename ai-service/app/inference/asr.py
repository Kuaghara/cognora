"""Lazy FunASR SenseVoice adapter with PyTorch thread cap and post-lock deadline checks."""

from __future__ import annotations

import importlib.util
import io
import logging
import math
import re
import sys
import threading
import time
import wave
from collections.abc import Callable, Mapping, Sequence
from pathlib import Path
from typing import Any

from .errors import (
    EngineUnavailableError,
    InferenceError,
    InferenceExecutionError,
    InvalidInputError,
)
from .guards import measure_audio_seconds
from .models import (
    AsrConfig,
    AsrRequest,
    AsrResult,
    AsrSegment,
    InferenceLimits,
    TaskDeadline,
)

logger = logging.getLogger(__name__)

_REQUIRED_DEPS = ("funasr", "soundfile", "numpy")
_TARGET_SR = 16_000
_RICH_TAG_RE = re.compile(r"<\|[^|]+\|>")


class SenseVoiceAdapter:
    """Thread-safe lazy FunASR SenseVoice adapter; never auto-downloads weights."""

    def __init__(
        self,
        *,
        cfg: AsrConfig | None = None,
        limits: InferenceLimits | None = None,
        model_loader: Callable[[str], Any] | None = None,
    ) -> None:
        self._cfg = cfg or AsrConfig()
        self._limits = limits or InferenceLimits()
        self._threads = self._limits.operator_threads()
        self._model_loader = model_loader
        self._model: Any | None = None
        self._lock = threading.Lock()
        self._model_dir = _resolve_model_dir(self._cfg.model_path)
        self._missing_deps = () if model_loader is not None else self.missing_deps()

    @property
    def operator_threads(self) -> int:
        """Return configured PyTorch operator thread cap."""
        return self._threads

    def available(self) -> bool:
        """Return True when cached local model directory and runtime (or loader) are ready."""
        if self._model_dir is None:
            return False
        if self._model_loader is not None:
            return True
        return not self._missing_deps

    def missing_deps(self) -> tuple[str, ...]:
        """List optional ASR runtime packages missing from the environment."""
        return tuple(dep for dep in _REQUIRED_DEPS if importlib.util.find_spec(dep) is None)

    def transcribe(
        self,
        req: AsrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> AsrResult:
        """Run synchronous SenseVoice transcription in memory with post-lock deadline check."""
        if not req.audio_bytes:
            raise InvalidInputError("ASR audio is empty")
        if deadline is not None:
            deadline.check()
        started = time.perf_counter()
        model_dir = self._require_ready()
        dur_ms = round(measure_audio_seconds(req) * 1000.0, 3)
        waveform = _decode_audio(req)
        raw = self._run_locked(model_dir, waveform, req.language or self._cfg.language, deadline)
        text = _clean_rich_text(_extract_text(raw))
        segs = _extract_segments(raw, dur_ms)
        scores = [seg.confidence for seg in segs if seg.confidence is not None]
        avg_conf = sum(scores) / len(scores) if scores else None
        return AsrResult(
            request_id=req.request_id,
            engine=self._cfg.provider,
            model=model_dir.name,
            device=self._cfg.device,
            language=req.language or self._cfg.language,
            text=text,
            confidence=avg_conf,
            segments=tuple(segs),
            audio_duration_ms=dur_ms,
            inference_ms=round((time.perf_counter() - started) * 1000.0, 3),
        )

    def _require_ready(self) -> Path:
        if self._model_loader is None and self._missing_deps:
            raise EngineUnavailableError(
                f"FunASR dependencies missing: {', '.join(self._missing_deps)}"
            )
        if self._model_dir is None:
            raise EngineUnavailableError(
                "FunASR model directory is not provisioned locally; downloads are disabled"
            )
        return self._model_dir

    def _run_locked(
        self,
        model_dir: Path,
        waveform: Any,
        lang: str,
        deadline: TaskDeadline | None,
    ) -> Any:
        with self._lock:
            if deadline is not None:
                deadline.check()
            model = self._load_locked(model_dir)
            if deadline is not None:
                deadline.check()
            try:
                return model.generate(
                    input=waveform,
                    cache={},
                    language=lang,
                    use_itn=True,
                    batch_size_s=60,
                    merge_vad=True,
                    merge_length_s=15,
                )
            except InferenceError:
                raise
            except (RuntimeError, ValueError, TypeError, OSError) as exc:
                logger.warning("funasr_inference_failed", exc_info=True)
                raise InferenceExecutionError("FunASR inference failed") from exc

    def _load_locked(self, model_dir: Path) -> Any:
        if self._model is not None:
            return self._model
        if self._model_loader is not None:
            self._model = self._model_loader(str(model_dir))
            return self._model
        _apply_torch_threads(self._threads)
        from funasr import AutoModel

        try:
            self._model = AutoModel(
                model=str(model_dir),
                trust_remote_code=True,
                device=self._cfg.device,
                disable_update=True,
            )
        except (RuntimeError, ValueError, OSError) as exc:
            logger.warning("funasr_init_failed", exc_info=True)
            raise EngineUnavailableError("FunASR could not initialize its runtime") from exc
        return self._model


def _resolve_model_dir(raw_path: str | None) -> Path | None:
    raw = (raw_path or "").strip()
    if not raw:
        return None
    path = Path(raw).expanduser()
    return path.resolve() if path.is_dir() else None


def _apply_torch_threads(threads: int) -> None:
    if "torch" not in sys.modules and importlib.util.find_spec("torch") is None:
        return
    try:
        import torch

        torch.set_num_threads(max(1, threads))
    except (ImportError, RuntimeError, ValueError):
        logger.warning("torch_set_num_threads_failed", exc_info=True)


def _decode_audio(req: AsrRequest) -> Any:
    import numpy as np

    mime = req.mime_type.split(";", 1)[0].strip().lower()
    if mime == "audio/pcm":
        rate = req.sample_rate_hz or _TARGET_SR
        ch = req.channels or 1
        wav_bytes = _wrap_pcm_wav(req.audio_bytes, rate, ch)
        data, sr = _read_soundfile(wav_bytes)
    else:
        data, sr = _read_soundfile(req.audio_bytes)
    mono = data.mean(axis=1) if data.ndim > 1 else data
    arr = np.asarray(mono, dtype=np.float32)
    return _resample_linear(arr, sr, _TARGET_SR) if sr != _TARGET_SR else arr


def _read_soundfile(raw: bytes) -> tuple[Any, int]:
    try:
        import soundfile as sf

        data, sr = sf.read(io.BytesIO(raw), dtype="float32", always_2d=False)
    except (RuntimeError, ValueError, OSError) as exc:
        raise InvalidInputError("unsupported or corrupted audio") from exc
    return data, int(sr)


def _wrap_pcm_wav(pcm: bytes, rate: int, ch: int) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wav:
        wav.setnchannels(max(1, ch))
        wav.setsampwidth(2)
        wav.setframerate(max(8000, rate))
        wav.writeframes(pcm)
    return buf.getvalue()


def _resample_linear(arr: Any, src_sr: int, dst_sr: int) -> Any:
    import numpy as np

    if arr.size == 0 or src_sr <= 0:
        return arr
    new_len = max(1, round(arr.size * dst_sr / float(src_sr)))
    old_idx = np.linspace(0.0, float(arr.size - 1), num=arr.size, dtype=np.float32)
    new_idx = np.linspace(0.0, float(arr.size - 1), num=new_len, dtype=np.float32)
    return np.interp(new_idx, old_idx, arr).astype(np.float32)


def _extract_text(raw: Any) -> str:
    if not raw:
        return ""
    first = raw[0] if isinstance(raw, Sequence) and not isinstance(raw, str | bytes) else raw
    if isinstance(first, Mapping):
        return str(first.get("text", ""))
    return str(first)


def _clean_rich_text(text: str) -> str:
    if not text:
        return ""
    if "funasr" in sys.modules:
        try:
            from funasr.utils.postprocess_utils import rich_transcription_postprocess

            return str(rich_transcription_postprocess(text)).strip()
        except (ImportError, RuntimeError, ValueError):
            logger.warning("funasr_rich_postprocess_failed", exc_info=True)
    return _RICH_TAG_RE.sub("", text).strip()


def _extract_segments(raw: Any, dur_ms: float) -> list[AsrSegment]:
    if not raw or not isinstance(raw, Sequence) or isinstance(raw, str | bytes):
        return []
    first = raw[0]
    if not isinstance(first, Mapping):
        return []
    info = first.get("sentence_info")
    if not isinstance(info, Sequence) or isinstance(info, str | bytes):
        return []
    out: list[AsrSegment] = []
    for item in info:
        seg = _parse_segment(item, dur_ms)
        if seg is not None:
            out.append(seg)
    return out


def _parse_segment(item: Any, dur_ms: float) -> AsrSegment | None:
    if not isinstance(item, Mapping):
        raise InferenceExecutionError("FunASR returned a malformed sentence segment")
    text = str(item.get("text", ""))
    if not text.strip():
        return None
    try:
        start_ms = max(0, int(item.get("start", 0)))
        end_ms = max(start_ms + 1, int(item.get("end", dur_ms)))
        raw_conf = item.get("confidence")
        conf = None if raw_conf is None else float(raw_conf)
    except (TypeError, ValueError) as exc:
        raise InferenceExecutionError("FunASR returned invalid segment metadata") from exc
    if conf is not None and (not math.isfinite(conf) or conf < 0.0 or conf > 1.0):
        raise InferenceExecutionError("FunASR returned confidence outside [0, 1]")
    return AsrSegment(text=text, confidence=conf, start_ms=start_ms, end_ms=end_ms)
