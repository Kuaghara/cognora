from __future__ import annotations

import asyncio

import pytest
from app.inference import (
    EngineUnavailableError,
    FakeOcrEngine,
    InferenceCancelledError,
    InferenceErrorCode,
    InferenceExecutionError,
    InferenceExecutor,
    InferenceTimeoutError,
    InvalidInferenceInputError,
    OcrRequest,
)

REQUEST = OcrRequest(request_id="timeout", image_bytes=b"image", mime_type="image/png")


def test_executor_returns_successful_result() -> None:
    executor = InferenceExecutor(timeout_seconds=1)
    response = asyncio.run(executor.recognize(FakeOcrEngine(text="ok", confidence=0.8), REQUEST))

    assert response.text == "ok"
    assert executor.running_task_count == 0


def test_executor_maps_timeout() -> None:
    executor = InferenceExecutor()
    with pytest.raises(InferenceTimeoutError) as error:
        asyncio.run(
            executor.recognize(
                FakeOcrEngine(delay_seconds=0.1),
                REQUEST,
                timeout_seconds=0.001,
            )
        )

    assert error.value.code is InferenceErrorCode.DEADLINE_EXCEEDED
    assert error.value.retryable is True


def test_executor_maps_caller_cancellation() -> None:
    async def run() -> None:
        executor = InferenceExecutor(timeout_seconds=1)
        task = asyncio.create_task(executor.recognize(FakeOcrEngine(delay_seconds=0.1), REQUEST))
        await asyncio.sleep(0)
        task.cancel()
        with pytest.raises(InferenceCancelledError) as error:
            await task
        assert error.value.code is InferenceErrorCode.CANCELLED
        assert executor.running_task_count == 0

    asyncio.run(run())


@pytest.mark.parametrize(
    ("engine_error", "expected_error"),
    [
        (ValueError("bad"), InvalidInferenceInputError),
        (RuntimeError("boom"), InferenceExecutionError),
        (EngineUnavailableError("offline"), EngineUnavailableError),
    ],
)
def test_executor_maps_engine_errors(
    engine_error: Exception,
    expected_error: type[Exception],
) -> None:
    executor = InferenceExecutor(timeout_seconds=1)
    with pytest.raises(expected_error):
        asyncio.run(executor.recognize(FakeOcrEngine(error=engine_error), REQUEST))


def test_executor_rejects_non_positive_timeout() -> None:
    with pytest.raises(ValueError, match="timeout_seconds"):
        InferenceExecutor(timeout_seconds=0)
