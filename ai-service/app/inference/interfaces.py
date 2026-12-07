from __future__ import annotations

from typing import Protocol, runtime_checkable

from .schemas import AsrRequest, AsrResponse, OcrRequest, OcrResponse


@runtime_checkable
class OcrEngine(Protocol):
    """Inference boundary consumed by a future gRPC Ocr handler."""

    def available(self) -> bool: ...

    async def recognize(self, request: OcrRequest) -> OcrResponse: ...


@runtime_checkable
class AsrEngine(Protocol):
    """Inference boundary consumed by a future streaming ASR handler."""

    def available(self) -> bool: ...

    async def transcribe(self, request: AsrRequest) -> AsrResponse: ...
