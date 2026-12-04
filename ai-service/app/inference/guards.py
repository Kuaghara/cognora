"""In-memory image and audio input guards for OCR and ASR isolation."""

from __future__ import annotations

import io
import math
import wave

from .errors import EngineUnavailableError, InvalidInputError
from .models import AsrConfig, AsrRequest, OcrConfig, OcrRequest

ALLOWED_IMAGE_MIMES = frozenset(
    {
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp",
        "image/bmp",
        "image/tiff",
    }
)
ALLOWED_AUDIO_MIMES = frozenset(
    {
        "audio/wav",
        "audio/x-wav",
        "audio/wave",
        "audio/pcm",
        "audio/mpeg",
        "audio/mp3",
        "audio/flac",
        "audio/mp4",
        "audio/m4a",
        "audio/ogg",
        "audio/aac",
        "audio/webm",
    }
)
MAX_DECODE_PIXELS = 40_000_000


def _normalize_mime(raw: str) -> str:
    return raw.split(";", 1)[0].strip().lower()


def validate_image_size(data: bytes, mime: str, cfg: OcrConfig) -> str:
    """Fail fast on empty, oversized (>5 MB), or unsupported image payloads before queueing."""
    if not data:
        raise InvalidInputError("image payload is empty")
    if len(data) > cfg.max_image_bytes:
        raise InvalidInputError(f"image exceeds maximum size of {cfg.max_image_bytes} bytes")
    norm = _normalize_mime(mime) if mime.strip() else "image/jpeg"
    if norm not in ALLOWED_IMAGE_MIMES:
        raise InvalidInputError(f"unsupported image mime type: {norm}")
    return norm


def prepare_image(req: OcrRequest, cfg: OcrConfig) -> OcrRequest:
    """Validate and resize an image strictly in memory so its longest edge is <= 2048px."""
    norm = validate_image_size(req.image_bytes, req.mime_type, cfg)
    try:
        from PIL import Image, ImageOps, UnidentifiedImageError
    except ImportError as exc:
        raise EngineUnavailableError(
            "Pillow is required for image validation and resizing"
        ) from exc

    Image.MAX_IMAGE_PIXELS = MAX_DECODE_PIXELS
    try:
        with Image.open(io.BytesIO(req.image_bytes)) as opened:
            opened.load()
            img = ImageOps.exif_transpose(opened)
            width, height = img.size
            out_bytes: bytes | None = None
            if width > 0 and height > 0:
                longest = max(width, height)
                if longest > cfg.max_image_dimension or img is not opened:
                    out_bytes = _resize_encode(img, cfg.max_image_dimension)
    except (
        UnidentifiedImageError,
        Image.DecompressionBombError,
        OSError,
        ValueError,
        SyntaxError,
    ) as exc:
        raise InvalidInputError("unsupported or corrupted image") from exc

    if width <= 0 or height <= 0:
        raise InvalidInputError("image has invalid dimensions")
    if out_bytes is None:
        return OcrRequest(
            request_id=req.request_id,
            image_bytes=req.image_bytes,
            mime_type=norm,
        )
    return OcrRequest(
        request_id=req.request_id,
        image_bytes=out_bytes,
        mime_type="image/png",
    )


def _resize_encode(img: object, max_dim: int) -> bytes:
    from PIL import Image

    if not isinstance(img, Image.Image):
        raise InvalidInputError("unsupported or corrupted image")
    width, height = img.size
    longest = max(width, height)
    work = img
    if longest > max_dim:
        scale = max_dim / float(longest)
        new_w = max(1, round(width * scale))
        new_h = max(1, round(height * scale))
        work = img.resize((new_w, new_h), Image.Resampling.LANCZOS)
    if work.mode not in {"RGB", "L"}:
        work = work.convert("RGB")
    buf = io.BytesIO()
    work.save(buf, format="PNG")
    return buf.getvalue()


def validate_audio_size(data: bytes, mime: str, cfg: AsrConfig) -> str:
    """Fail fast on empty, oversized (>10 MB), or unsupported audio payloads before queueing."""
    if not data:
        raise InvalidInputError("audio payload is empty")
    if len(data) > cfg.max_audio_bytes:
        raise InvalidInputError(f"audio exceeds maximum size of {cfg.max_audio_bytes} bytes")
    norm = _normalize_mime(mime) if mime.strip() else "audio/wav"
    if norm not in ALLOWED_AUDIO_MIMES:
        raise InvalidInputError(f"unsupported audio mime type: {norm}")
    return norm


def _pcm_duration(req: AsrRequest) -> float:
    rate = req.sample_rate_hz or 16_000
    ch = req.channels or 1
    frame_bytes = ch * 2
    if len(req.audio_bytes) < frame_bytes:
        raise InvalidInputError("PCM audio payload is too short")
    return len(req.audio_bytes) / float(rate * frame_bytes)


def _wav_duration(data: bytes) -> float | None:
    try:
        with wave.open(io.BytesIO(data), "rb") as wav:
            rate = wav.getframerate()
            frames = wav.getnframes()
            if rate <= 0 or frames <= 0:
                return None
            return float(frames) / float(rate)
    except (wave.Error, EOFError, OSError):
        return None


def measure_audio_seconds(req: AsrRequest) -> float:
    """Compute audio duration in seconds strictly in memory."""
    norm = _normalize_mime(req.mime_type) if req.mime_type.strip() else "audio/wav"
    if norm == "audio/pcm":
        return _pcm_duration(req)
    if norm in {"audio/wav", "audio/x-wav", "audio/wave"}:
        wav_sec = _wav_duration(req.audio_bytes)
        if wav_sec is not None:
            return wav_sec
    try:
        import soundfile as sf
    except ImportError as exc:
        raise EngineUnavailableError("soundfile is required for audio duration checks") from exc
    try:
        info = sf.info(io.BytesIO(req.audio_bytes))
    except (RuntimeError, ValueError, OSError) as exc:
        raise InvalidInputError("unsupported or corrupted audio") from exc
    rate = float(info.samplerate or 0)
    frames = float(info.frames or 0)
    if rate <= 0.0 or frames <= 0.0:
        raise InvalidInputError("audio duration is invalid")
    sec = frames / rate
    if not math.isfinite(sec) or sec <= 0.0:
        raise InvalidInputError("audio duration is invalid")
    return sec


def validate_audio(req: AsrRequest, cfg: AsrConfig) -> float:
    """Validate audio size, mime, and duration (<= 120s) in memory."""
    validate_audio_size(req.audio_bytes, req.mime_type, cfg)
    sec = measure_audio_seconds(req)
    if sec > cfg.max_audio_seconds:
        raise InvalidInputError(
            f"audio duration {sec:.2f}s exceeds limit of {cfg.max_audio_seconds:.0f}s"
        )
    return sec


def patch_wav_header(raw: bytes) -> bytes:
    """Fix RIFF and data chunk sizes on a truncated streaming WAV buffer in memory."""
    if len(raw) < 44 or raw[0:4] != b"RIFF" or raw[8:12] != b"WAVE":
        return raw
    patched = bytearray(raw)
    patched[4:8] = (len(patched) - 8).to_bytes(4, "little", signed=False)
    idx = patched.find(b"data", 12, min(len(patched), 256))
    if idx != -1 and idx + 8 <= len(patched):
        size = len(patched) - (idx + 8)
        patched[idx + 4 : idx + 8] = size.to_bytes(4, "little", signed=False)
    return bytes(patched)
