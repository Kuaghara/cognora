"""Unit tests for InferenceExecutor semaphores, queue cap=4, timeouts, deadlines, and shutdown."""

from __future__ import annotations

import asyncio
import io
import threading
from collections.abc import AsyncIterator

import pytest
from app.inference import (
    AsrConfig,
    AsrRequest,
    AsrStreamMeta,
    EngineUnavailableError,
    InferenceErrorCode,
    InferenceExecutor,
    InferenceLimits,
    InferenceOverloadError,
    InferenceTimeoutError,
    InvalidInputError,
    OcrConfig,
    OcrRequest,
)
from PIL import Image

from tests.inference.conftest import FakeAsrEngine, FakeOcrEngine, make_png_bytes, make_wav_bytes


async def test_ocr_semaphore_caps_concurrency_and_uses_dedicated_pool() -> None:
    gate = threading.Event()
    started = threading.Event()
    count = 0
    count_lock = threading.Lock()

    def on_start() -> None:
        nonlocal count
        with count_lock:
            count += 1
            if count >= 2:
                started.set()

    engine = FakeOcrEngine(gate=gate, on_start=on_start)
    executor = InferenceExecutor(
        ocr_cfg=OcrConfig(max_concurrency=2, max_queue_size=4, queue_timeout_seconds=5.0),
        limits=InferenceLimits(worker_pool_max_workers=2),
    )
    img = make_png_bytes(64, 64)
    try:
        tasks = [
            asyncio.create_task(
                executor.recognize(
                    engine,
                    OcrRequest(request_id=f"ocr-{idx}", image_bytes=img, mime_type="image/png"),
                )
            )
            for idx in range(5)
        ]
        await asyncio.to_thread(started.wait, 2.0)
        await asyncio.sleep(0.05)
        assert engine.active == 2
        assert executor.ocr_waiting == 3
        gate.set()
        results = await asyncio.gather(*tasks)
        assert len(results) == 5
        assert engine.max_active == 2
        assert all(name.startswith("inference") for name in engine.thread_names)
    finally:
        gate.set()
        await executor.aclose()


async def test_queue_cap_4_fails_fast_with_resource_exhausted() -> None:
    gate = threading.Event()
    started = threading.Event()
    engine = FakeAsrEngine(gate=gate, on_start=started.set)
    executor = InferenceExecutor(
        asr_cfg=AsrConfig(max_concurrency=1, max_queue_size=4, queue_timeout_seconds=5.0),
        limits=InferenceLimits(worker_pool_max_workers=2),
    )
    wav = make_wav_bytes(duration_s=0.5)
    try:
        admitted = [
            asyncio.create_task(
                executor.transcribe(
                    engine,
                    AsrRequest(request_id=f"asr-{idx}", audio_bytes=wav, mime_type="audio/wav"),
                )
            )
            for idx in range(5)  # 1 active + 4 queued
        ]
        await asyncio.to_thread(started.wait, 2.0)
        await asyncio.sleep(0.05)
        assert executor.asr_waiting == 4

        with pytest.raises(InferenceOverloadError) as overload:
            await executor.transcribe(
                engine,
                AsrRequest(request_id="asr-overflow", audio_bytes=wav, mime_type="audio/wav"),
            )
        assert overload.value.code is InferenceErrorCode.RESOURCE_EXHAUSTED

        gate.set()
        results = await asyncio.gather(*admitted)
        assert len(results) == 5
        assert executor.asr_waiting == 0
    finally:
        gate.set()
        await executor.aclose()


async def test_ocr_and_asr_lanes_are_independent() -> None:
    asr_gate = threading.Event()
    asr_started = threading.Event()
    asr_engine = FakeAsrEngine(gate=asr_gate, on_start=asr_started.set)
    ocr_engine = FakeOcrEngine(text="independent ok")
    executor = InferenceExecutor(
        ocr_cfg=OcrConfig(max_concurrency=2, max_queue_size=4),
        asr_cfg=AsrConfig(max_concurrency=1, max_queue_size=4),
        limits=InferenceLimits(worker_pool_max_workers=2),
    )
    wav = make_wav_bytes(0.5)
    img = make_png_bytes(64, 64)
    try:
        asr_tasks = [
            asyncio.create_task(
                executor.transcribe(
                    asr_engine,
                    AsrRequest(request_id=f"asr-{idx}", audio_bytes=wav, mime_type="audio/wav"),
                )
            )
            for idx in range(5)
        ]
        await asyncio.to_thread(asr_started.wait, 2.0)
        await asyncio.sleep(0.05)
        assert executor.asr_waiting == 4

        ocr_res = await executor.recognize(
            ocr_engine,
            OcrRequest(request_id="ocr-fast", image_bytes=img, mime_type="image/png"),
        )
        assert ocr_res.text == "independent ok"

        asr_gate.set()
        await asyncio.gather(*asr_tasks)
    finally:
        asr_gate.set()
        await executor.aclose()


async def test_queue_wait_timeout_raises_deadline_exceeded() -> None:
    assert OcrConfig().queue_timeout_seconds == 5.0
    assert AsrConfig().queue_timeout_seconds == 5.0

    gate = threading.Event()
    started = threading.Event()
    engine = FakeOcrEngine(gate=gate, on_start=started.set)
    executor = InferenceExecutor(
        ocr_cfg=OcrConfig(max_concurrency=1, max_queue_size=4, queue_timeout_seconds=0.08),
    )
    img = make_png_bytes(64, 64)
    try:
        holder = asyncio.create_task(
            executor.recognize(
                engine,
                OcrRequest(request_id="holder", image_bytes=img, mime_type="image/png"),
            )
        )
        await asyncio.to_thread(started.wait, 2.0)

        with pytest.raises(InferenceTimeoutError) as timeout_exc:
            await executor.recognize(
                engine,
                OcrRequest(request_id="waiter", image_bytes=img, mime_type="image/png"),
            )
        assert timeout_exc.value.code is InferenceErrorCode.DEADLINE_EXCEEDED
        assert executor.ocr_waiting == 0

        gate.set()
        await holder
    finally:
        gate.set()
        await executor.aclose()


async def test_caller_deadline_expiry_bails_out_before_engine_runs() -> None:
    gate = threading.Event()
    started = threading.Event()
    engine = FakeOcrEngine(gate=gate, on_start=started.set)
    executor = InferenceExecutor(
        ocr_cfg=OcrConfig(max_concurrency=1, max_queue_size=4, queue_timeout_seconds=5.0),
    )
    img = make_png_bytes(64, 64)
    try:
        holder = asyncio.create_task(
            executor.recognize(
                engine,
                OcrRequest(request_id="holder", image_bytes=img, mime_type="image/png"),
            )
        )
        await asyncio.to_thread(started.wait, 2.0)

        with pytest.raises(InferenceTimeoutError):
            await executor.recognize(
                engine,
                OcrRequest(request_id="short-deadline", image_bytes=img, mime_type="image/png"),
                timeout_s=0.06,
            )

        gate.set()
        await holder
        assert [call.request_id for call in engine.calls] == ["holder"]
    finally:
        gate.set()
        await executor.aclose()


async def test_executor_resizes_image_over_2048px_and_rejects_oversized_before_queue() -> None:
    engine = FakeOcrEngine(text="resized ok")
    executor = InferenceExecutor(
        ocr_cfg=OcrConfig(max_image_bytes=5 * 1024 * 1024, max_image_dimension=2048),
    )
    try:
        oversized = b"\x00" * (5 * 1024 * 1024 + 1)
        with pytest.raises(InvalidInputError):
            await executor.recognize(
                engine,
                OcrRequest(request_id="too-big", image_bytes=oversized, mime_type="image/png"),
            )
        assert len(engine.calls) == 0

        large_img = make_png_bytes(2600, 1300)
        res = await executor.recognize(
            engine,
            OcrRequest(request_id="resize-me", image_bytes=large_img, mime_type="image/png"),
        )
        assert res.text == "resized ok"
        with Image.open(io.BytesIO(engine.calls[0].image_bytes)) as seen:
            assert seen.size == (2048, 1024)
    finally:
        await executor.aclose()


async def test_executor_transcribe_stream_emits_final_and_enforces_10mb_cap() -> None:
    engine = FakeAsrEngine(text="静夜思")
    executor = InferenceExecutor(asr_cfg=AsrConfig(max_audio_bytes=10 * 1024 * 1024))
    wav = make_wav_bytes(duration_s=1.0)
    meta = AsrStreamMeta(request_id="stream-1", mime_type="audio/wav", language="zh")

    async def _good_chunks() -> AsyncIterator[bytes]:
        mid = len(wav) // 2
        yield wav[:mid]
        yield wav[mid:]

    async def _huge_chunks() -> AsyncIterator[bytes]:
        yield wav
        yield b"\x00" * (10 * 1024 * 1024)

    try:
        emitted = [item async for item in executor.transcribe_stream(engine, meta, _good_chunks())]
        assert len(emitted) >= 1
        assert emitted[-1].is_final is True
        assert emitted[-1].text == "静夜思"

        with pytest.raises(InvalidInputError, match="exceeds limit"):
            _ = [item async for item in executor.transcribe_stream(engine, meta, _huge_chunks())]
    finally:
        await executor.aclose()


async def test_executor_clean_shutdown_is_idempotent_and_rejects_new_work() -> None:
    engine = FakeOcrEngine()
    executor = InferenceExecutor()
    assert executor.is_closed is False
    executor.close()
    executor.close()  # idempotent
    await executor.aclose()  # idempotent async
    assert executor.is_closed is True

    with pytest.raises(EngineUnavailableError):
        await executor.recognize(
            engine,
            OcrRequest(
                request_id="after-close",
                image_bytes=make_png_bytes(32, 32),
                mime_type="image/png",
            ),
        )
