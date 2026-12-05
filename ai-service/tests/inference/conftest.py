"""Shared synthetic media builders and pure fake engines for tests/inference."""

from __future__ import annotations

import io
import threading
import time
import wave
from collections.abc import AsyncIterator, Callable, Sequence

from app.inference import (
    AsrRequest,
    AsrResult,
    AsrSegment,
    LlmChunk,
    LlmMessage,
    OcrLine,
    OcrRequest,
    OcrResult,
    TaskDeadline,
)
from PIL import Image


def make_png_bytes(
    width: int = 120, height: int = 80, color: tuple[int, int, int] = (255, 255, 255)
) -> bytes:
    """Create a valid in-memory PNG image of the requested dimensions."""
    img = Image.new("RGB", (width, height), color=color)
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def make_wav_bytes(duration_s: float = 1.0, sample_rate: int = 8000, channels: int = 1) -> bytes:
    """Create a valid in-memory 16-bit PCM WAV buffer of exact duration_s."""
    frames = max(1, round(duration_s * sample_rate))
    pcm = b"\x00\x00" * (frames * channels)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wav:
        wav.setnchannels(channels)
        wav.setsampwidth(2)
        wav.setframerate(sample_rate)
        wav.writeframes(pcm)
    return buf.getvalue()


def make_pcm_bytes(duration_s: float = 1.0, sample_rate: int = 8000, channels: int = 1) -> bytes:
    """Create raw 16-bit PCM bytes of exact duration_s."""
    frames = max(1, round(duration_s * sample_rate))
    return b"\x00\x00" * (frames * channels)


class FakeOcrEngine:
    """Thread-safe fake OCR engine recording concurrency, image sizes, and deadlines."""

    def __init__(
        self,
        *,
        text: str = "x + 2 = 5",
        delay_s: float = 0.0,
        is_available: bool = True,
        gate: threading.Event | None = None,
        on_start: Callable[[], None] | None = None,
    ) -> None:
        self.text = text
        self.delay_s = delay_s
        self._available = is_available
        self._gate = gate
        self._on_start = on_start
        self._lock = threading.Lock()
        self.active = 0
        self.max_active = 0
        self.calls: list[OcrRequest] = []
        self.thread_names: list[str] = []

    def available(self) -> bool:
        return self._available

    def recognize(
        self,
        req: OcrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> OcrResult:
        with self._lock:
            self.active += 1
            self.max_active = max(self.max_active, self.active)
            self.calls.append(req)
            self.thread_names.append(threading.current_thread().name)
        try:
            if self._on_start is not None:
                self._on_start()
            if self._gate is not None:
                self._gate.wait(timeout=5.0)
            if self.delay_s > 0:
                time.sleep(self.delay_s)
            if deadline is not None:
                deadline.check()
            return OcrResult(
                request_id=req.request_id,
                engine="fake-ocr",
                text=self.text,
                confidence=0.98,
                min_confidence=0.98,
                lines=(OcrLine(text=self.text, confidence=0.98),) if self.text else (),
                inference_ms=1.0,
            )
        finally:
            with self._lock:
                self.active -= 1


class FakeAsrEngine:
    """Thread-safe fake ASR engine recording concurrency and calls."""

    def __init__(
        self,
        *,
        text: str = "床前明月光",
        delay_s: float = 0.0,
        is_available: bool = True,
        gate: threading.Event | None = None,
        on_start: Callable[[], None] | None = None,
    ) -> None:
        self.text = text
        self.delay_s = delay_s
        self._available = is_available
        self._gate = gate
        self._on_start = on_start
        self._lock = threading.Lock()
        self.active = 0
        self.max_active = 0
        self.calls: list[AsrRequest] = []
        self.thread_names: list[str] = []

    def available(self) -> bool:
        return self._available

    def transcribe(
        self,
        req: AsrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> AsrResult:
        with self._lock:
            self.active += 1
            self.max_active = max(self.max_active, self.active)
            self.calls.append(req)
            self.thread_names.append(threading.current_thread().name)
        try:
            if self._on_start is not None:
                self._on_start()
            if self._gate is not None:
                self._gate.wait(timeout=5.0)
            if self.delay_s > 0:
                time.sleep(self.delay_s)
            if deadline is not None:
                deadline.check()
            return AsrResult(
                request_id=req.request_id,
                engine="fake-asr",
                language=req.language,
                text=self.text,
                confidence=0.95,
                segments=(AsrSegment(text=self.text, start_ms=0, end_ms=1000, confidence=0.95),),
                audio_duration_ms=1000.0,
                inference_ms=1.0,
            )
        finally:
            with self._lock:
                self.active -= 1


class FakeLlmClient:
    """Scripted async streaming LLM fake capturing all prompt messages."""

    def __init__(
        self,
        responses: Sequence[Sequence[str] | Exception],
    ) -> None:
        self._responses = list(responses)
        self.calls: list[tuple[list[LlmMessage], str, bool]] = []
        self.thinking_flags: list[bool | None] = []
        self.user_ids: list[str] = []

    async def stream_json(
        self,
        messages: Sequence[LlmMessage],
        *,
        req_id: str,
        user_id: str = "",
        use_pro: bool = False,
        thinking: bool | None = None,
        image_bytes: bytes | None = None,
        mime_type: str = "",
    ) -> AsyncIterator[LlmChunk]:
        _ = (image_bytes, mime_type)
        idx = len(self.calls)
        self.calls.append((list(messages), req_id, use_pro))
        self.thinking_flags.append(thinking)
        self.user_ids.append(user_id)
        plan = self._responses[min(idx, len(self._responses) - 1)]
        if isinstance(plan, Exception):
            raise plan
        for piece in plan:
            yield LlmChunk(delta=piece, field="content")
