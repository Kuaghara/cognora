from __future__ import annotations

import asyncio
import importlib.util
import io
import math
import tempfile
import threading
import time
import wave
from collections.abc import Callable, Mapping, Sequence
from pathlib import Path
from typing import Any

from ..errors import (
    EngineUnavailableError,
    InferenceError,
    InferenceExecutionError,
    InvalidInferenceInputError,
)
from ..schemas import AsrRequest, AsrResponse, AsrSegment

_REQUIRED_DEPENDENCIES = ("funasr", "soundfile")
_SENSEVOICE_MODEL_ID = "iic/SenseVoiceSmall"
_PARAFORMER_MODEL_ID = "iic/speech_paraformer-large_asr_nat-zh-cn-16k-common-vocab8404-pytorch"
_MIME_SUFFIX = {
    "audio/wav": ".wav",
    "audio/pcm": ".wav",
    "audio/mpeg": ".mp3",
    "audio/flac": ".flac",
    "audio/mp4": ".m4a",
    "audio/ogg": ".ogg",
    "audio/aac": ".aac",
}


class FunAsrAdapter:
    """Lazy FunASR adapter. Model provisioning is explicit; downloads are disabled."""

    provider = "funasr"

    def __init__(
        self,
        *,
        model_id: str,
        model_path: str | Path | None = None,
        device: str = "cpu",
        language: str = "auto",
        model_loader: Callable[[str], Any] | None = None,
    ) -> None:
        self.model_id = model_id
        self._model_path = Path(model_path).expanduser() if model_path is not None else None
        self._device = device
        self._language = language
        self._model_loader = model_loader
        self._model: Any | None = None
        self._lock = threading.Lock()

    def available(self) -> bool:
        if self._model_loader is not None:
            return self._local_model_path() is not None
        return not self._missing_dependencies() and self._local_model_path() is not None

    def missing_dependencies(self) -> tuple[str, ...]:
        return self._missing_dependencies()

    async def transcribe(self, request: AsrRequest) -> AsrResponse:
        if not request.audio_bytes:
            raise InvalidInferenceInputError("ASR audio is empty")
        started = time.perf_counter()
        text, segments, duration_ms = await asyncio.to_thread(self._transcribe_sync, request)
        inference_ms = _elapsed_ms(started)
        scores = [segment.confidence for segment in segments if segment.confidence is not None]
        confidence = sum(scores) / len(scores) if scores else None
        return AsrResponse(
            request_id=request.request_id,
            engine=self.provider,
            model=self.model_id,
            device=self._device,
            language=request.language,
            text=text,
            confidence=confidence,
            segments=tuple(segments),
            audio_duration_ms=duration_ms,
            inference_ms=inference_ms,
        )

    def _transcribe_sync(self, request: AsrRequest) -> tuple[str, list[AsrSegment], float]:
        if not request.audio_bytes:
            raise InvalidInferenceInputError("ASR audio is empty")

        model_path = self._local_model_path()
        if self._model_loader is None:
            missing = self._missing_dependencies()
            if missing:
                joined = ", ".join(missing)
                raise EngineUnavailableError(
                    f"FunASR dependencies are missing: {joined}; install the optional ASR runtime"
                )
        if model_path is None:
            raise EngineUnavailableError(
                "FunASR model is not provisioned locally; automatic downloads are disabled"
            )

        suffix = _MIME_SUFFIX.get(request.mime_type, ".wav")
        payload_bytes = (
            _wrap_pcm16_as_wav(
                request.audio_bytes,
                sample_rate_hz=request.sample_rate_hz or 16_000,
                channels=request.channels or 1,
            )
            if request.mime_type == "audio/pcm"
            else request.audio_bytes
        )
        with tempfile.NamedTemporaryFile(suffix=suffix, delete=False) as temp:
            temp.write(payload_bytes)
            temp_path = Path(temp.name)

        try:
            duration_ms = _audio_duration_ms(temp_path)
            with self._lock:
                model = self._load_model_locked(model_path)
                try:
                    raw_result = model.generate(
                        input=str(temp_path),
                        cache={},
                        **_generate_kwargs(self.provider, request.language),
                    )
                except Exception as exc:
                    if isinstance(exc, InferenceError):
                        raise
                    raise InferenceExecutionError("FunASR inference failed") from exc
            raw_text = _extract_text(raw_result)
            text = _postprocess_rich_text(raw_text)
            segments = _extract_segments(raw_result, duration_ms)
            return text, segments, duration_ms
        finally:
            temp_path.unlink(missing_ok=True)

    def _load_model_locked(self, model_path: Path) -> Any:
        if self._model is not None:
            return self._model
        if self._model_loader is not None:
            self._model = self._model_loader(str(model_path))
            return self._model

        missing = self._missing_dependencies()
        if missing:
            joined = ", ".join(missing)
            raise EngineUnavailableError(
                f"FunASR dependencies are missing: {joined}; install the optional ASR runtime"
            )

        from funasr import AutoModel

        try:
            self._model = AutoModel(
                model=str(model_path),
                trust_remote_code=True,
                device=self._device,
                disable_update=True,
            )
        except Exception as exc:
            raise EngineUnavailableError("FunASR could not initialize its runtime") from exc
        return self._model

    def _local_model_path(self) -> Path | None:
        candidate = self._model_path
        if candidate is None:
            configured_id = Path(self.model_id).expanduser()
            if configured_id.exists():
                candidate = configured_id
        if candidate is None:
            return None
        return candidate.resolve() if candidate.is_dir() else None

    def _missing_dependencies(self) -> tuple[str, ...]:
        return tuple(
            dependency
            for dependency in _REQUIRED_DEPENDENCIES
            if importlib.util.find_spec(dependency) is None
        )


class SenseVoiceAdapter(FunAsrAdapter):
    provider = "sensevoice"

    def __init__(
        self,
        *,
        model_id: str = _SENSEVOICE_MODEL_ID,
        model_path: str | Path | None = None,
        device: str = "cpu",
        language: str = "auto",
        model_loader: Callable[[str], Any] | None = None,
    ) -> None:
        super().__init__(
            model_id=model_id,
            model_path=model_path,
            device=device,
            language=language,
            model_loader=model_loader,
        )


class ParaformerAdapter(FunAsrAdapter):
    provider = "paraformer"

    def __init__(
        self,
        *,
        model_id: str = _PARAFORMER_MODEL_ID,
        model_path: str | Path | None = None,
        device: str = "cpu",
        language: str = "auto",
        model_loader: Callable[[str], Any] | None = None,
    ) -> None:
        super().__init__(
            model_id=model_id,
            model_path=model_path,
            device=device,
            language=language,
            model_loader=model_loader,
        )


def _generate_kwargs(provider: str, language: str) -> dict[str, Any]:
    common: dict[str, Any] = {
        "use_itn": True,
        "batch_size_s": 60,
        "merge_vad": True,
        "merge_length_s": 15,
    }
    if provider == "sensevoice":
        common["language"] = language
    return common


def _extract_text(raw_result: Any) -> str:
    if not raw_result:
        return ""
    first = raw_result[0] if isinstance(raw_result, Sequence) else raw_result
    if isinstance(first, Mapping):
        return str(first.get("text", ""))
    return str(first)


def _extract_segments(raw_result: Any, duration_ms: float) -> list[AsrSegment]:
    if not raw_result or not isinstance(raw_result, Sequence):
        return []
    first = raw_result[0]
    if not isinstance(first, Mapping):
        return []
    sentence_info = first.get("sentence_info")
    if not isinstance(sentence_info, Sequence) or isinstance(sentence_info, (str, bytes)):
        return []

    segments: list[AsrSegment] = []
    for item in sentence_info:
        if not isinstance(item, Mapping):
            raise InferenceExecutionError("FunASR returned a malformed sentence segment")
        text = str(item.get("text", ""))
        if not text.strip():
            continue
        try:
            start_ms = max(0, int(item.get("start", 0)))
            raw_end = item.get("end", duration_ms)
            end_ms = max(start_ms + 1, int(raw_end))
            raw_confidence = item.get("confidence")
            confidence = None if raw_confidence is None else float(raw_confidence)
        except (TypeError, ValueError) as exc:
            raise InferenceExecutionError("FunASR returned invalid sentence metadata") from exc
        if confidence is not None and (
            not math.isfinite(confidence) or confidence < 0.0 or confidence > 1.0
        ):
            raise InferenceExecutionError("FunASR returned confidence outside [0, 1]")
        segments.append(
            AsrSegment(
                text=text,
                confidence=confidence,
                start_ms=start_ms,
                end_ms=end_ms,
            )
        )
    return segments


def _audio_duration_ms(path: Path) -> float:
    try:
        import soundfile as sf

        info = sf.info(str(path))
        return round((float(info.frames) / float(info.samplerate or 1)) * 1000.0, 3)
    except Exception as exc:
        raise InvalidInferenceInputError("unsupported or corrupted audio") from exc


def _postprocess_rich_text(text: str) -> str:
    try:
        from funasr.utils.postprocess_utils import rich_transcription_postprocess
    except Exception:
        return text
    try:
        return rich_transcription_postprocess(text)
    except Exception:
        return text


def _wrap_pcm16_as_wav(pcm_bytes: bytes, *, sample_rate_hz: int, channels: int) -> bytes:
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as wav_file:
        wav_file.setnchannels(max(1, channels))
        wav_file.setsampwidth(2)
        wav_file.setframerate(max(8000, sample_rate_hz))
        wav_file.writeframes(pcm_bytes)
    return buffer.getvalue()


def _elapsed_ms(started: float) -> float:
    return round((time.perf_counter() - started) * 1000.0, 3)
