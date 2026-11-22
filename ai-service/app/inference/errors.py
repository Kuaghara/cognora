from __future__ import annotations

from enum import StrEnum
from typing import Any


class InferenceErrorCode(StrEnum):
    """Stable error categories that the gRPC layer can map to status codes."""

    INVALID_ARGUMENT = "INVALID_ARGUMENT"
    UNAVAILABLE = "UNAVAILABLE"
    DEADLINE_EXCEEDED = "DEADLINE_EXCEEDED"
    CANCELLED = "CANCELLED"
    RESOURCE_EXHAUSTED = "RESOURCE_EXHAUSTED"
    INTERNAL = "INTERNAL"


class InferenceError(RuntimeError):
    """Base class for safe, boundary-level inference failures."""

    code: InferenceErrorCode = InferenceErrorCode.INTERNAL
    retryable: bool = False

    def __init__(self, message: str, *, retryable: bool | None = None) -> None:
        super().__init__(message)
        self.message = message
        if retryable is not None:
            self.retryable = retryable

    def to_payload(self) -> dict[str, Any]:
        return {
            "code": self.code.value,
            "message": self.message,
            "retryable": self.retryable,
        }


class InvalidInferenceInputError(InferenceError):
    code = InferenceErrorCode.INVALID_ARGUMENT


class UnsupportedMediaFormatError(InvalidInferenceInputError):
    pass


class EngineUnavailableError(InferenceError):
    code = InferenceErrorCode.UNAVAILABLE
    retryable = True


class InferenceTimeoutError(InferenceError):
    code = InferenceErrorCode.DEADLINE_EXCEEDED
    retryable = True


class InferenceCancelledError(InferenceError):
    code = InferenceErrorCode.CANCELLED


class InferenceExecutionError(InferenceError):
    code = InferenceErrorCode.INTERNAL
