"""Unit tests for in-memory image (5 MB / 2048px) and audio (10 MB / 120s) guards."""

from __future__ import annotations

import io
import wave

import pytest
from app.inference import (
    AsrConfig,
    AsrRequest,
    InferenceErrorCode,
    InvalidInputError,
    OcrConfig,
    OcrRequest,
)
from app.inference.guards import (
    measure_audio_seconds,
    patch_wav_header,
    prepare_image,
    validate_audio,
    validate_audio_size,
    validate_image_size,
)
from PIL import Image

from tests.inference.conftest import make_pcm_bytes, make_png_bytes, make_wav_bytes


def test_image_size_guard_rejects_empty_oversized_and_bad_mime() -> None:
    cfg = OcrConfig(max_image_bytes=5 * 1024 * 1024)

    with pytest.raises(InvalidInputError) as empty_exc:
        validate_image_size(b"", "image/png", cfg)
    assert isinstance(empty_exc.value, ValueError)
    assert empty_exc.value.code is InferenceErrorCode.INVALID_ARGUMENT

    oversized = b"\x00" * (5 * 1024 * 1024 + 1)
    with pytest.raises(InvalidInputError, match="maximum size"):
        validate_image_size(oversized, "image/jpeg", cfg)

    with pytest.raises(InvalidInputError, match="unsupported image mime"):
        validate_image_size(b"abc", "application/pdf", cfg)


def test_prepare_image_rejects_corrupted_bytes() -> None:
    req = OcrRequest(request_id="req-bad", image_bytes=b"not-a-valid-image", mime_type="image/png")
    with pytest.raises(InvalidInputError, match="corrupted"):
        prepare_image(req, OcrConfig())


def test_prepare_image_preserves_small_and_resizes_over_2048px_in_memory() -> None:
    cfg = OcrConfig(max_image_dimension=2048)

    small_bytes = make_png_bytes(800, 600)
    small_req = OcrRequest(request_id="req-small", image_bytes=small_bytes, mime_type="image/png")
    small_out = prepare_image(small_req, cfg)
    assert small_out.image_bytes == small_bytes

    wide_bytes = make_png_bytes(3000, 1500)
    wide_req = OcrRequest(request_id="req-wide", image_bytes=wide_bytes, mime_type="image/png")
    wide_out = prepare_image(wide_req, cfg)
    with Image.open(io.BytesIO(wide_out.image_bytes)) as resized:
        assert resized.size == (2048, 1024)

    tall_bytes = make_png_bytes(1000, 4000)
    tall_req = OcrRequest(request_id="req-tall", image_bytes=tall_bytes, mime_type="image/png")
    tall_out = prepare_image(tall_req, cfg)
    with Image.open(io.BytesIO(tall_out.image_bytes)) as resized_tall:
        assert resized_tall.size == (512, 2048)


def test_audio_guards_enforce_10mb_and_120s_limits() -> None:
    cfg = AsrConfig(max_audio_bytes=10 * 1024 * 1024, max_audio_seconds=120.0)

    with pytest.raises(InvalidInputError):
        validate_audio_size(b"", "audio/wav", cfg)

    with pytest.raises(InvalidInputError, match="maximum size"):
        validate_audio_size(b"\x00" * (10 * 1024 * 1024 + 1), "audio/wav", cfg)

    with pytest.raises(InvalidInputError, match="unsupported audio mime"):
        validate_audio_size(b"abc", "image/png", cfg)

    ok_wav = make_wav_bytes(duration_s=2.5, sample_rate=8000)
    ok_req = AsrRequest(request_id="asr-ok", audio_bytes=ok_wav, mime_type="audio/wav")
    assert validate_audio(ok_req, cfg) == pytest.approx(2.5, abs=0.02)

    long_wav = make_wav_bytes(duration_s=121.0, sample_rate=8000)
    assert len(long_wav) < cfg.max_audio_bytes
    long_req = AsrRequest(request_id="asr-long", audio_bytes=long_wav, mime_type="audio/wav")
    with pytest.raises(InvalidInputError, match="exceeds limit"):
        validate_audio(long_req, cfg)

    long_pcm = make_pcm_bytes(duration_s=125.0, sample_rate=8000, channels=1)
    assert len(long_pcm) < cfg.max_audio_bytes
    pcm_req = AsrRequest(
        request_id="asr-pcm",
        audio_bytes=long_pcm,
        mime_type="audio/pcm",
        sample_rate_hz=8000,
        channels=1,
    )
    assert measure_audio_seconds(pcm_req) == pytest.approx(125.0, abs=0.01)
    with pytest.raises(InvalidInputError, match="exceeds limit"):
        validate_audio(pcm_req, cfg)


def test_audio_guard_rejects_corrupted_wav() -> None:
    bad_req = AsrRequest(request_id="asr-bad", audio_bytes=b"broken-wav", mime_type="audio/wav")
    with pytest.raises(InvalidInputError, match="corrupted"):
        validate_audio(bad_req, AsrConfig())


def test_patch_wav_header_fixes_truncated_stream() -> None:
    full = make_wav_bytes(duration_s=2.0, sample_rate=8000)
    truncated = full[: 44 + 8000]  # 0.5s of 16-bit mono 8kHz audio
    patched = patch_wav_header(truncated)
    with wave.open(io.BytesIO(patched), "rb") as wav:
        assert wav.getnframes() == 4000


def test_prepare_image_never_persists_raw_photo_to_disk(monkeypatch: pytest.MonkeyPatch) -> None:
    import tempfile

    def _forbid(*_args: object, **_kwargs: object) -> None:
        raise AssertionError("raw photo must never touch disk")

    monkeypatch.setattr(tempfile, "NamedTemporaryFile", _forbid)
    monkeypatch.setattr(tempfile, "mkstemp", _forbid)
    large_req = OcrRequest(
        request_id="mem-only",
        image_bytes=make_png_bytes(2500, 1200),
        mime_type="image/png",
    )
    out = prepare_image(large_req, OcrConfig(max_image_dimension=2048))
    with Image.open(io.BytesIO(out.image_bytes)) as img:
        assert max(img.size) == 2048
