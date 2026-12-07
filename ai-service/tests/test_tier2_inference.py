"""Phase 5 Tier 2: Real local RapidOCR, MathOCR ONNX, and FunASR SenseVoice load tests.

Opt-in only (0 LLM API cost):
    $env:RUN_TIER2_INFERENCE_TESTS = "1"; uv run pytest -v -s tests/test_tier2_inference.py
"""

from __future__ import annotations

import asyncio
import io
import math
import os
import struct
import sys
import time
import wave
from pathlib import Path
from typing import Any

import grpc
import pytest
from app.auth import METHOD_SCOPES, InternalClaims, auth_metadata
from app.config import load_settings
from app.inference import (
    AsrConfig,
    AsrRequest,
    InferenceExecutor,
    InferenceLimits,
    InvalidInputError,
    MathOcrAdapter,
    OcrConfig,
    OcrRequest,
    RapidOcrAdapter,
    SenseVoiceAdapter,
)
from app.providers.fake import FakeChatProvider
from app.providers.types import ChatResponse
from app.runtime import ServiceRuntime
from cognora.v1 import (
    assistant_harness_pb2,
    assistant_harness_pb2_grpc,
    inference_pb2,
    inference_pb2_grpc,
)
from PIL import Image, ImageDraw, ImageFont

pytestmark = pytest.mark.skipif(
    os.getenv("RUN_TIER2_INFERENCE_TESTS") != "1",
    reason="Tier 2 live local OCR/ASR tests require RUN_TIER2_INFERENCE_TESTS=1",
)

REPO_ROOT = Path(__file__).resolve().parents[2]
APP_YAML = REPO_ROOT / "config" / "app.yaml"
MATH_OCR_DIR = REPO_ROOT / "models" / "math_ocr"
SENSEVOICE_DIR = REPO_ROOT / "models" / "SenseVoiceSmall"
TEST_KEY = "t" * 32


def _load_font(size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    candidates = (
        Path("C:/Windows/Fonts/msyh.ttc"),
        Path("C:/Windows/Fonts/simhei.ttf"),
        Path("C:/Windows/Fonts/arial.ttf"),
        Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
    )
    for path in candidates:
        if path.is_file():
            return ImageFont.truetype(str(path), size=size)
    return ImageFont.load_default()


def _make_question_png(width: int = 1000, height: int = 340, repeat_lines: int = 1) -> bytes:
    """Render a crisp Chinese + math question PNG purely in memory."""
    img = Image.new("RGB", (width, height), color=(255, 255, 255))
    draw = ImageDraw.Draw(img)
    font = _load_font(34)
    lines = [
        "题目: 已知函数 f(x) = 2x + 4, 求当 f(x) = 10 时 x 的值。",
        "步骤1: 移项得 2x = 10 - 4 = 6。",
        "步骤2: 两边同除以 2, 解得 x = 3。",
    ]
    y = 36
    for idx in range(repeat_lines):
        for line in lines:
            if y > height - 48:
                break
            prefix = f"[{idx + 1}] " if repeat_lines > 1 else ""
            draw.text((40, y), f"{prefix}{line}", fill=(15, 15, 15), font=font)
            y += 54
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def _make_formula_png() -> bytes:
    """Render a clean mathematical formula PNG (fractions + polynomial) in memory."""
    img = Image.new("RGB", (960, 320), color=(255, 255, 255))
    draw = ImageDraw.Draw(img)
    font_lg = _load_font(44)
    font_sm = _load_font(34)
    draw.text((50, 40), "Calculate:", fill=(10, 10, 10), font=font_sm)
    draw.text((250, 32), "x^2 + 2x + 1", fill=(10, 10, 10), font=font_lg)
    draw.line((240, 92, 540, 92), fill=(10, 10, 10), width=4)
    draw.text((320, 102), "x + 1", fill=(10, 10, 10), font=font_lg)
    draw.text((560, 62), "= x + 1", fill=(10, 10, 10), font=font_lg)
    draw.text((50, 195), "y = 3x^2 - 6x + 5 = 0", fill=(10, 10, 10), font=font_lg)
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def _make_oversized_png(min_bytes: int = 5 * 1024 * 1024 + 262_144) -> bytes:
    """Create a valid PNG strictly exceeding 5 MB (incompressible random RGB pixels)."""
    side = 1400
    raw_rgb = os.urandom(side * side * 3)
    img = Image.frombytes("RGB", (side, side), raw_rgb)
    buf = io.BytesIO()
    img.save(buf, format="PNG", compress_level=1)
    data = buf.getvalue()
    assert len(data) > min_bytes
    assert len(data) < 12 * 1024 * 1024
    return data


def _make_10s_wav(sample_rate: int = 16_000, duration_s: float = 10.0) -> bytes:
    """Generate a 10-second 16 kHz mono 16-bit PCM WAV sample purely in memory."""
    total_frames = int(sample_rate * duration_s)
    samples: list[int] = []
    for idx in range(total_frames):
        t = idx / sample_rate
        # Modulated speech-band tone bursts with pauses to exercise VAD + SenseVoice cleanly
        envelope = 0.25 if int(t) % 2 == 0 else 0.0
        val = envelope * math.sin(2.0 * math.pi * 220.0 * t)
        samples.append(int(val * 32767))
    pcm = struct.pack(f"<{total_frames}h", *samples)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(sample_rate)
        wav.writeframes(pcm)
    return buf.getvalue()


def _md(method: str, req_id: str) -> tuple[tuple[str, str], ...]:
    claims = InternalClaims(
        iss="business-api",
        aud="ai-service",
        sub="business-api",
        scope=METHOD_SCOPES[method],
        uid="usr_tier2",
    )
    return auth_metadata(TEST_KEY.encode("utf-8"), claims, 120, request_id=req_id)


def _log_metric(line: str) -> None:
    sys.stdout.write(f"[tier2] {line}\n")
    sys.stdout.flush()


async def test_tier2_real_ocr_math_oversize_and_sensevoice_samples() -> None:
    assert MATH_OCR_DIR.is_dir(), f"Missing local MathOCR models at {MATH_OCR_DIR}"
    assert SENSEVOICE_DIR.is_dir(), f"Missing local SenseVoice models at {SENSEVOICE_DIR}"

    limits = InferenceLimits(worker_pool_max_workers=2, max_operator_threads=4)
    ocr_cfg = OcrConfig(
        provider="rapidocr",
        device="cpu",
        math_model_dir=str(MATH_OCR_DIR),
        max_image_bytes=5 * 1024 * 1024,
        max_image_dimension=2048,
        max_concurrency=2,
        max_queue_size=4,
        queue_timeout_seconds=5.0,
    )
    asr_cfg = AsrConfig(
        provider="sensevoice",
        device="cpu",
        model_path=str(SENSEVOICE_DIR),
        max_audio_bytes=10 * 1024 * 1024,
        max_audio_seconds=120.0,
        max_concurrency=1,
        max_queue_size=4,
        queue_timeout_seconds=5.0,
    )
    base_ocr = RapidOcrAdapter(cfg=ocr_cfg, limits=limits)
    math_ocr = MathOcrAdapter(base_ocr=base_ocr, cfg=ocr_cfg, limits=limits)
    asr_engine = SenseVoiceAdapter(cfg=asr_cfg, limits=limits)

    assert base_ocr.available() is True
    assert math_ocr.math_available() is True
    assert asr_engine.available() is True

    executor = InferenceExecutor(ocr_cfg=ocr_cfg, asr_cfg=asr_cfg, limits=limits)
    try:
        # 1. Normal Chinese/math question PNG
        q_png = _make_question_png()
        q_res = await executor.recognize(
            math_ocr,
            OcrRequest(request_id="t2-question", image_bytes=q_png, mime_type="image/png"),
            timeout_s=30.0,
        )
        _log_metric(
            f"sample1_question engine={q_res.engine} ms={q_res.inference_ms:.1f} "
            f"conf={q_res.confidence:.3f} text={q_res.text!r}"
        )
        assert q_res.text.strip() != ""
        assert any(tok in q_res.text for tok in ("2x", "10", "3", "题目", "函数"))

        # 2. Math formula PNG (verify MathOCR / RapidOCR pipeline)
        f_png = _make_formula_png()
        f_res = await executor.recognize(
            math_ocr,
            OcrRequest(request_id="t2-formula", image_bytes=f_png, mime_type="image/png"),
            timeout_s=30.0,
        )
        _log_metric(
            f"sample2_formula engine={f_res.engine} ms={f_res.inference_ms:.1f} "
            f"conf={f_res.confidence:.3f} text={f_res.text!r}"
        )
        assert f_res.text.strip() != ""
        assert f_res.engine in {"rapidocr", "rapidocr+pix2text-onnx"}

        # 3. Oversized > 5 MB PNG -> immediate INVALID_ARGUMENT rejection
        big_png = _make_oversized_png()
        t0 = time.perf_counter()
        with pytest.raises(InvalidInputError) as big_err:
            await executor.recognize(
                math_ocr,
                OcrRequest(request_id="t2-oversize", image_bytes=big_png, mime_type="image/png"),
                timeout_s=5.0,
            )
        reject_ms = (time.perf_counter() - t0) * 1000.0
        _log_metric(
            f"sample3_oversize bytes={len(big_png)} reject_ms={reject_ms:.2f} "
            f"code={big_err.value.code.value}"
        )
        assert big_err.value.code.value == "INVALID_ARGUMENT"
        assert reject_ms < 500.0

        # 4. 10-second 16kHz mono PCM WAV audio -> real SenseVoice execution
        wav_10s = _make_10s_wav(sample_rate=16_000, duration_s=10.0)
        asr_res = await executor.transcribe(
            asr_engine,
            AsrRequest(
                request_id="t2-asr-10s",
                audio_bytes=wav_10s,
                mime_type="audio/wav",
                language="zh",
                sample_rate_hz=16_000,
                channels=1,
            ),
            timeout_s=60.0,
        )
        _log_metric(
            f"sample4_asr engine={asr_res.engine} model={asr_res.model} "
            f"dur_ms={asr_res.audio_duration_ms} infer_ms={asr_res.inference_ms:.1f} "
            f"text={asr_res.text!r}"
        )
        assert asr_res.engine == "sensevoice"
        assert asr_res.audio_duration_ms == pytest.approx(10_000.0, abs=100.0)
        assert asr_res.inference_ms > 0.0
    finally:
        await executor.aclose()


async def test_tier2_concurrency_load_8_ocr_plus_2_chat_streams() -> None:
    """Fire 8 large-image OCR requests + 2 chat streams simultaneously over real grpc.aio."""
    assert MATH_OCR_DIR.is_dir(), f"Missing local MathOCR models at {MATH_OCR_DIR}"
    assert SENSEVOICE_DIR.is_dir(), f"Missing local SenseVoice models at {SENSEVOICE_DIR}"

    settings = load_settings(
        APP_YAML,
        profile="local",
        env={
            "INTERNAL_AUTH_SIGNING_KEY": TEST_KEY,
            "MATH_OCR_MODEL_DIR": str(MATH_OCR_DIR),
            "SENSEVOICE_MODEL_PATH": str(SENSEVOICE_DIR),
            "COGNORA_FAKE_MODE": "0",
        },
        require_auth_secret=True,
    )
    settings.ai_service.grpc_addr = "127.0.0.1:0"
    settings.ai_service.health_addr = "127.0.0.1:0"
    settings.shared.internal_auth.mtls_enabled = False
    settings.ai_service.ocr.device = "cpu"
    settings.ai_service.ocr.max_concurrency = 2
    settings.ai_service.ocr.max_queue_size = 4
    settings.ai_service.ocr.queue_timeout = "15s"

    fake_llm = FakeChatProvider(
        responses=[
            ChatResponse(content="第一条流式对话回复, 首字不被 OCR 阻塞。", model="deepseek-flash"),
            ChatResponse(
                content="第二条流式对话回复, 协程事件循环保持流畅。", model="deepseek-flash"
            ),
        ],
    )
    rt = ServiceRuntime(settings, provider=fake_llm, pro_provider=fake_llm)
    await rt.start()

    # Large valid image (2400x1800, < 5 MB, multi-line text -> resized <= 2048px + heavy OCR)
    large_valid_png = _make_question_png(width=2400, height=1800, repeat_lines=10)
    oversized_png = _make_oversized_png()
    assert len(large_valid_png) < 5 * 1024 * 1024
    assert len(oversized_png) > 5 * 1024 * 1024

    try:
        opts = [
            ("grpc.max_receive_message_length", 12 * 1024 * 1024),
            ("grpc.max_send_message_length", 12 * 1024 * 1024),
        ]
        async with grpc.aio.insecure_channel(f"127.0.0.1:{rt.grpc_port}", options=opts) as ch:
            inf = inference_pb2_grpc.InferenceServiceStub(ch)
            asst = assistant_harness_pb2_grpc.AssistantHarnessServiceStub(ch)

            # Warm up ONNX/RapidOCR weights once so timing measures inference rather than cold init
            warm = await inf.RecognizeOcr(
                inference_pb2.RecognizeOcrRequest(
                    request_id="t2-warm",
                    image_bytes=_make_question_png(),
                    mime_type="image/png",
                ),
                metadata=_md("/cognora.v1.InferenceService/RecognizeOcr", "t2-warm"),
                timeout=30.0,
            )
            assert warm.text.strip() != ""

            async def _run_ocr(idx: int, payload: bytes) -> tuple[int, str, float]:
                t0 = time.perf_counter()
                req_id = f"t2-load-ocr-{idx}"
                try:
                    res = await inf.RecognizeOcr(
                        inference_pb2.RecognizeOcrRequest(
                            request_id=req_id,
                            image_bytes=payload,
                            mime_type="image/png",
                        ),
                        metadata=_md("/cognora.v1.InferenceService/RecognizeOcr", req_id),
                        timeout=45.0,
                    )
                    assert res.text.strip() != ""
                    return idx, "OK", (time.perf_counter() - t0) * 1000.0
                except grpc.aio.AioRpcError as exc:
                    return idx, exc.code().name, (time.perf_counter() - t0) * 1000.0

            async def _run_chat(idx: int) -> tuple[int, float, float, str]:
                t0 = time.perf_counter()
                first_delta_ms = -1.0
                parts: list[str] = []
                req_id = f"t2-load-chat-{idx}"
                stream: Any = asst.ExecuteTurn(
                    assistant_harness_pb2.ExecuteTurnRequest(
                        request_id=req_id,
                        conversation_id=f"conv-t2-{idx}",
                        run_id=f"run-t2-{idx}",
                        turn_mode=assistant_harness_pb2.TURN_MODE_NEW_MESSAGE,
                        user_input="你好, 帮我总结一下今天的复习重点",
                    ),
                    metadata=_md("/cognora.v1.AssistantHarnessService/ExecuteTurn", req_id),
                    timeout=15.0,
                )
                async for ev in stream:
                    if ev.event == "delta":
                        if first_delta_ms < 0:
                            first_delta_ms = (time.perf_counter() - t0) * 1000.0
                        parts.append(ev.delta)
                total_ms = (time.perf_counter() - t0) * 1000.0
                return idx, first_delta_ms, total_ms, "".join(parts)

            # 8 large-image OCR requests (7 valid 2400x1800 > max_concurrency+max_queue=6,
            # plus 1 oversized >5 MB) + 2 chat streams fired simultaneously.
            ocr_payloads = [large_valid_png] * 7 + [oversized_png]
            burst_t0 = time.perf_counter()
            ocr_tasks = [
                asyncio.create_task(_run_ocr(i, data)) for i, data in enumerate(ocr_payloads)
            ]
            # Tiny 10ms yield so OCR tasks enter the gRPC loop and saturate the inference pool
            await asyncio.sleep(0.01)
            chat_tasks = [asyncio.create_task(_run_chat(i)) for i in range(2)]

            chat_results = await asyncio.gather(*chat_tasks)
            ocr_results = await asyncio.gather(*ocr_tasks)
            burst_ms = (time.perf_counter() - burst_t0) * 1000.0

        status_counts: dict[str, int] = {}
        for _, status, _ in ocr_results:
            status_counts[status] = status_counts.get(status, 0) + 1

        _log_metric(f"load_ocr_results={ocr_results}")
        _log_metric(f"load_ocr_status_counts={status_counts} burst_total_ms={burst_ms:.1f}")
        _log_metric(f"load_chat_results={chat_results}")

        # 1. Oversized (>5 MB) OCR rejected immediately with INVALID_ARGUMENT
        assert ocr_results[7][1] == "INVALID_ARGUMENT"
        assert ocr_results[7][2] < 500.0

        # 2. Queue overflow (> 2 concurrency + 4 queue = 6) returns RESOURCE_EXHAUSTED
        assert status_counts.get("RESOURCE_EXHAUSTED", 0) >= 1
        assert status_counts.get("OK", 0) >= 2
        assert status_counts.get("INTERNAL", 0) == 0
        assert status_counts.get("UNKNOWN", 0) == 0

        # 3. Both chat streams complete with low first-token latency (unblocked by CPU OCR)
        for idx, first_ms, total_ms, text in chat_results:
            assert text != "", f"chat stream {idx} returned empty reply"
            assert first_ms >= 0.0
            assert first_ms < 1000.0, f"chat stream {idx} first-token blocked: {first_ms:.1f}ms"
            assert first_ms < burst_ms, (
                f"chat stream {idx} ({first_ms:.1f}ms) blocked until OCR burst ({burst_ms:.1f}ms)"
            )
            assert total_ms < 2000.0
    finally:
        await rt.shutdown()
