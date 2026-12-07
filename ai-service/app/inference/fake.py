from __future__ import annotations

import asyncio
from collections.abc import Sequence

from .schemas import (
    AsrChunkResult,
    AsrRequest,
    AsrResponse,
    AsrSegment,
    OcrLine,
    OcrRequest,
    OcrResponse,
)


class FakeOcrEngine:
    def __init__(
        self,
        *,
        text: str | None = None,
        lines: Sequence[OcrLine] = (),
        confidence: float | None = None,
        min_confidence: float | None = None,
        delay_seconds: float = 0.0,
        error: Exception | None = None,
        available: bool = True,
    ) -> None:
        if delay_seconds < 0:
            raise ValueError("delay_seconds must not be negative")
        self._lines = tuple(lines)
        self._text = "\n".join(line.text for line in self._lines) if text is None else text
        scores = [line.confidence for line in self._lines]
        self._confidence = confidence if confidence is not None else _average(scores)
        self._min_confidence = (
            min_confidence if min_confidence is not None else min(scores, default=0.0)
        )
        self._delay_seconds = delay_seconds
        self._error = error
        self._available = available
        self.requests: list[OcrRequest] = []

    def available(self) -> bool:
        return self._available

    async def recognize(self, request: OcrRequest) -> OcrResponse:
        self.requests.append(request)
        if self._delay_seconds:
            await asyncio.sleep(self._delay_seconds)
        if self._error is not None:
            raise self._error
        return OcrResponse(
            request_id=request.request_id,
            engine="fake-ocr",
            model="fake",
            device="test",
            text=self._text,
            confidence=self._confidence,
            min_confidence=self._min_confidence,
            lines=self._lines,
        )


class FakeAsrEngine:
    def __init__(
        self,
        *,
        text: str = "",
        confidence: float | None = None,
        segments: Sequence[AsrSegment] = (),
        chunk_results: Sequence[AsrChunkResult] = (),
        audio_duration_ms: float | None = None,
        delay_seconds: float = 0.0,
        error: Exception | None = None,
        available: bool = True,
    ) -> None:
        if delay_seconds < 0:
            raise ValueError("delay_seconds must not be negative")
        scores = [segment.confidence for segment in segments if segment.confidence is not None]
        self._text = text
        self._confidence = confidence if confidence is not None else _optional_average(scores)
        self._segments = tuple(segments)
        self._chunk_results = tuple(chunk_results)
        self._audio_duration_ms = audio_duration_ms
        self._delay_seconds = delay_seconds
        self._error = error
        self._available = available
        self.requests: list[AsrRequest] = []

    def available(self) -> bool:
        return self._available

    async def transcribe(self, request: AsrRequest) -> AsrResponse:
        self.requests.append(request)
        if self._delay_seconds:
            await asyncio.sleep(self._delay_seconds)
        if self._error is not None:
            raise self._error
        return AsrResponse(
            request_id=request.request_id,
            engine="fake-asr",
            model="fake",
            device="test",
            language=request.language,
            text=self._text,
            confidence=self._confidence,
            segments=self._segments,
            chunk_results=self._chunk_results,
            audio_duration_ms=self._audio_duration_ms,
        )


def _average(values: Sequence[float]) -> float:
    return sum(values) / len(values) if values else 0.0


def _optional_average(values: Sequence[float]) -> float | None:
    return sum(values) / len(values) if values else None
