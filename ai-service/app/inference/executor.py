"""Coroutine-level OCR/ASR isolation with independent semaphores and dedicated thread pool."""

from __future__ import annotations

import asyncio
import threading
import time
from collections.abc import AsyncIterator
from concurrent.futures import ThreadPoolExecutor

from .errors import (
    EngineUnavailableError,
    InferenceOverloadError,
    InferenceTimeoutError,
    InvalidInputError,
)
from .guards import (
    patch_wav_header,
    prepare_image,
    validate_audio,
    validate_audio_size,
    validate_image_size,
)
from .models import (
    AsrChunk,
    AsrConfig,
    AsrEngine,
    AsrRequest,
    AsrResult,
    AsrStreamMeta,
    InferenceLimits,
    OcrConfig,
    OcrEngine,
    OcrRequest,
    OcrResult,
    TaskDeadline,
)


class _LaneGate:
    """Independent semaphore + bounded wait queue + wait timeout for one inference lane."""

    def __init__(self, concurrency: int, max_queue: int, wait_timeout: float) -> None:
        self._sem = asyncio.Semaphore(max(1, concurrency))
        self._max_queue = max(0, max_queue)
        self._wait_timeout = max(0.001, wait_timeout)
        self._waiting = 0

    @property
    def waiting(self) -> int:
        return self._waiting

    async def acquire(self, deadline: TaskDeadline) -> None:
        """Acquire a concurrency slot or fail fast on queue overflow / wait timeout."""
        deadline.check()
        if not self._sem.locked() and self._waiting == 0:
            await self._sem.acquire()
            return
        if self._waiting >= self._max_queue:
            raise InferenceOverloadError("inference queue capacity reached")

        rem = deadline.remaining()
        if rem is not None and rem <= 0.0:
            raise InferenceTimeoutError("inference deadline exceeded")
        wait_s = self._wait_timeout if rem is None else min(self._wait_timeout, rem)

        self._waiting += 1
        acquired = False
        try:
            async with asyncio.timeout(wait_s):
                await self._sem.acquire()
                acquired = True
        except TimeoutError as exc:
            raise InferenceTimeoutError("inference queue wait timed out") from exc
        except BaseException:
            if acquired:
                self._sem.release()
            raise
        finally:
            self._waiting -= 1

        try:
            deadline.check()
        except BaseException:
            self._sem.release()
            raise

    def release(self) -> None:
        """Release one concurrency slot."""
        self._sem.release()


def _make_deadline(timeout: float | None) -> TaskDeadline:
    mono = None if timeout is None else time.monotonic() + max(0.0, timeout)
    return TaskDeadline(deadline_monotonic=mono, cancel_event=threading.Event())


def _run_ocr_job(
    engine: OcrEngine,
    req: OcrRequest,
    cfg: OcrConfig,
    deadline: TaskDeadline,
) -> OcrResult:
    deadline.check()
    ready = prepare_image(req, cfg)
    deadline.check()
    return engine.recognize(ready, deadline=deadline)


def _run_asr_job(
    engine: AsrEngine,
    req: AsrRequest,
    cfg: AsrConfig,
    deadline: TaskDeadline,
) -> AsrResult:
    deadline.check()
    validate_audio(req, cfg)
    deadline.check()
    return engine.transcribe(req, deadline=deadline)


async def _await_future[T](fut: asyncio.Future[T], deadline: TaskDeadline) -> T:
    rem = deadline.remaining()
    if rem is not None and rem <= 0.0:
        if deadline.cancel_event is not None:
            deadline.cancel_event.set()
        fut.cancel()
        raise InferenceTimeoutError("inference deadline exceeded")
    try:
        if rem is None:
            return await fut
        async with asyncio.timeout(rem):
            return await fut
    except TimeoutError as exc:
        if deadline.cancel_event is not None:
            deadline.cancel_event.set()
        fut.cancel()
        raise InferenceTimeoutError("inference execution timed out") from exc
    except BaseException:
        if deadline.cancel_event is not None:
            deadline.cancel_event.set()
        fut.cancel()
        raise


class InferenceExecutor:
    """Coordinates OCR and ASR jobs with independent lanes and a dedicated worker pool."""

    def __init__(
        self,
        *,
        ocr_cfg: OcrConfig | None = None,
        asr_cfg: AsrConfig | None = None,
        limits: InferenceLimits | None = None,
    ) -> None:
        self._ocr_cfg = ocr_cfg or OcrConfig()
        self._asr_cfg = asr_cfg or AsrConfig()
        self._limits = limits or InferenceLimits()
        self._ocr_gate = _LaneGate(
            self._ocr_cfg.max_concurrency,
            self._ocr_cfg.max_queue_size,
            self._ocr_cfg.queue_timeout_seconds,
        )
        self._asr_gate = _LaneGate(
            self._asr_cfg.max_concurrency,
            self._asr_cfg.max_queue_size,
            self._asr_cfg.queue_timeout_seconds,
        )
        workers = max(1, self._limits.worker_pool_max_workers)
        self._pool = ThreadPoolExecutor(
            max_workers=workers,
            thread_name_prefix="inference",
        )
        self._closed = False

    @property
    def is_closed(self) -> bool:
        """Return True once the dedicated worker pool has been shut down."""
        return self._closed

    @property
    def ocr_waiting(self) -> int:
        """Current OCR coroutine queue depth."""
        return self._ocr_gate.waiting

    @property
    def asr_waiting(self) -> int:
        """Current ASR coroutine queue depth."""
        return self._asr_gate.waiting

    async def recognize(
        self,
        engine: OcrEngine,
        req: OcrRequest,
        *,
        timeout_s: float | None = None,
    ) -> OcrResult:
        """Validate image size, gate OCR concurrency/queue, and run on the dedicated pool."""
        if self._closed:
            raise EngineUnavailableError("inference executor is closed")
        if not engine.available():
            raise EngineUnavailableError("OCR engine is unavailable")
        validate_image_size(req.image_bytes, req.mime_type, self._ocr_cfg)
        deadline = _make_deadline(timeout_s)
        await self._ocr_gate.acquire(deadline)
        try:
            loop = asyncio.get_running_loop()
            fut = loop.run_in_executor(
                self._pool,
                _run_ocr_job,
                engine,
                req,
                self._ocr_cfg,
                deadline,
            )
            return await _await_future(fut, deadline)
        finally:
            self._ocr_gate.release()

    async def transcribe(
        self,
        engine: AsrEngine,
        req: AsrRequest,
        *,
        timeout_s: float | None = None,
    ) -> AsrResult:
        """Validate audio size, gate ASR concurrency/queue, and run on the dedicated pool."""
        if self._closed:
            raise EngineUnavailableError("inference executor is closed")
        if not engine.available():
            raise EngineUnavailableError("ASR engine is unavailable")
        validate_audio_size(req.audio_bytes, req.mime_type, self._asr_cfg)
        deadline = _make_deadline(timeout_s)
        await self._asr_gate.acquire(deadline)
        try:
            loop = asyncio.get_running_loop()
            fut = loop.run_in_executor(
                self._pool,
                _run_asr_job,
                engine,
                req,
                self._asr_cfg,
                deadline,
            )
            return await _await_future(fut, deadline)
        finally:
            self._asr_gate.release()

    async def transcribe_stream(
        self,
        engine: AsrEngine,
        meta: AsrStreamMeta,
        chunks: AsyncIterator[bytes],
        *,
        timeout_s: float | None = None,
        partial_interval: float = 1.2,
        partial_bytes: int = 32_768,
    ) -> AsyncIterator[AsrChunk]:
        """Accumulate streaming audio up to 10 MB / 120s and yield partial + final ASR chunks."""
        audio = bytearray()
        seq = 0
        last_at = 0.0
        max_bytes = self._asr_cfg.max_audio_bytes
        mime = meta.mime_type or "audio/wav"

        async for chunk in chunks:
            if not chunk:
                continue
            if len(audio) + len(chunk) > max_bytes:
                raise InvalidInputError(f"audio stream exceeds limit of {max_bytes} bytes")
            audio.extend(chunk)
            now = time.monotonic()
            if len(audio) >= partial_bytes and (now - last_at) >= partial_interval:
                payload = patch_wav_header(bytes(audio)) if "wav" in mime.lower() else bytes(audio)
                res = await self.transcribe(
                    engine,
                    self._stream_req(meta, payload),
                    timeout_s=timeout_s,
                )
                last_at = now
                if res.text.strip():
                    seq += 1
                    yield self._make_chunk(seq, res, is_final=False)

        if not audio:
            raise InvalidInputError("audio stream received no audio chunks")
        final_res = await self.transcribe(
            engine,
            self._stream_req(meta, bytes(audio)),
            timeout_s=timeout_s,
        )
        seq += 1
        yield self._make_chunk(seq, final_res, is_final=True)

    def _stream_req(self, meta: AsrStreamMeta, payload: bytes) -> AsrRequest:
        return AsrRequest(
            request_id=meta.request_id,
            audio_bytes=payload,
            mime_type=meta.mime_type or "audio/wav",
            language=meta.language or "auto",
            sample_rate_hz=meta.sample_rate_hz,
            channels=meta.channels,
        )

    def _make_chunk(self, seq: int, res: AsrResult, *, is_final: bool) -> AsrChunk:
        dur = round(res.audio_duration_ms or 0.0)
        return AsrChunk(
            sequence=seq,
            text=res.text.strip(),
            confidence=res.confidence,
            start_ms=0,
            end_ms=max(0, dur),
            is_final=is_final,
        )

    def close(self, *, wait: bool = True) -> None:
        """Shut down the dedicated inference ThreadPoolExecutor cleanly and idempotently."""
        if self._closed:
            return
        self._closed = True
        self._pool.shutdown(wait=wait, cancel_futures=True)

    async def aclose(self) -> None:
        """Async-safe shutdown for app/runtime.py _close_resources() without blocking the loop."""
        if self._closed:
            return
        await asyncio.to_thread(self.close, wait=True)
