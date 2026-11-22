from __future__ import annotations

import asyncio
import math
from collections.abc import Awaitable, Callable
from contextlib import suppress
from typing import TypeVar

from .errors import (
    InferenceCancelledError,
    InferenceError,
    InferenceExecutionError,
    InferenceTimeoutError,
    InvalidInferenceInputError,
)
from .interfaces import AsrEngine, OcrEngine
from .schemas import AsrRequest, AsrResponse, OcrRequest, OcrResponse

T = TypeVar("T")
DEFAULT_INFERENCE_TIMEOUT_SECONDS = 30.0


class InferenceExecutor:
    """Runs engines with deadline, cancellation and stable error mapping.

    The executor is deliberately independent from gRPC so the future service
    layer can translate InferenceErrorCode into grpc.StatusCode once.
    """

    def __init__(self, timeout_seconds: float | None = DEFAULT_INFERENCE_TIMEOUT_SECONDS) -> None:
        self._timeout_seconds = _validate_timeout(timeout_seconds)
        self._running_tasks: set[asyncio.Task[object]] = set()

    async def recognize(
        self,
        engine: OcrEngine,
        request: OcrRequest,
        *,
        timeout_seconds: float | None = None,
    ) -> OcrResponse:
        return await self._run(
            "OCR",
            lambda: engine.recognize(request),
            timeout_seconds=timeout_seconds,
        )

    async def transcribe(
        self,
        engine: AsrEngine,
        request: AsrRequest,
        *,
        timeout_seconds: float | None = None,
    ) -> AsrResponse:
        return await self._run(
            "ASR",
            lambda: engine.transcribe(request),
            timeout_seconds=timeout_seconds,
        )

    async def _run(
        self,
        operation: str,
        call: Callable[[], Awaitable[T]],
        *,
        timeout_seconds: float | None,
    ) -> T:
        timeout = (
            self._timeout_seconds if timeout_seconds is None else _validate_timeout(timeout_seconds)
        )
        task = asyncio.create_task(call())
        self._running_tasks.add(task)
        task.add_done_callback(self._running_tasks.discard)

        try:
            if timeout is None:
                return await asyncio.shield(task)
            return await asyncio.wait_for(asyncio.shield(task), timeout=timeout)
        except TimeoutError as exc:
            await _cancel_task(task)
            raise InferenceTimeoutError(
                f"{operation} inference exceeded the {timeout:g}s deadline"
            ) from exc
        except asyncio.CancelledError:
            await _cancel_task(task)
            raise InferenceCancelledError(f"{operation} inference was cancelled") from None
        except InferenceError:
            raise
        except ValueError as exc:
            raise InvalidInferenceInputError(f"{operation} input is invalid") from exc
        except Exception as exc:
            raise InferenceExecutionError(f"{operation} inference failed") from exc

    @property
    def running_task_count(self) -> int:
        return len(self._running_tasks)


def _validate_timeout(timeout_seconds: float | None) -> float | None:
    if timeout_seconds is None:
        return None
    if not math.isfinite(timeout_seconds) or timeout_seconds <= 0:
        raise ValueError("timeout_seconds must be a positive finite number or None")
    return timeout_seconds


async def _cancel_task(task: asyncio.Task[object]) -> None:
    if task.done():
        return
    task.cancel()
    with suppress(asyncio.CancelledError, Exception):
        await task


__all__ = ["DEFAULT_INFERENCE_TIMEOUT_SECONDS", "InferenceExecutor"]
