"""Typed error hierarchy for local OCR/ASR inference and feature workflows."""

from __future__ import annotations

from enum import StrEnum


class InferenceErrorCode(StrEnum):
    """Canonical error codes mapped 1:1 to gRPC status codes by the transport layer."""

    INVALID_ARGUMENT = "INVALID_ARGUMENT"
    UNAVAILABLE = "UNAVAILABLE"
    DEADLINE_EXCEEDED = "DEADLINE_EXCEEDED"
    CANCELLED = "CANCELLED"
    RESOURCE_EXHAUSTED = "RESOURCE_EXHAUSTED"
    INTERNAL = "INTERNAL"


class InferenceError(Exception):
    """Base error carrying a safe public message and canonical error code."""

    code: InferenceErrorCode = InferenceErrorCode.INTERNAL

    def __init__(
        self,
        public_message: str,
        *,
        code: InferenceErrorCode | None = None,
    ) -> None:
        super().__init__(public_message)
        self.public_message = public_message
        if code is not None:
            self.code = code


class InvalidInputError(InferenceError, ValueError):
    """Raised when image, audio, or workflow input violates size, format, or domain limits."""

    code = InferenceErrorCode.INVALID_ARGUMENT


class InferenceOverloadError(InferenceError):
    """Raised when an OCR or ASR lane exceeds its bounded queue capacity."""

    code = InferenceErrorCode.RESOURCE_EXHAUSTED


class InferenceTimeoutError(InferenceError):
    """Raised when queue wait timeout or caller deadline expires."""

    code = InferenceErrorCode.DEADLINE_EXCEEDED


class InferenceCancelledError(InferenceError):
    """Raised when a task is cancelled before or during worker execution."""

    code = InferenceErrorCode.CANCELLED


class EngineUnavailableError(InferenceError):
    """Raised when an OCR/ASR/LLM dependency, model weight, or executor is unavailable."""

    code = InferenceErrorCode.UNAVAILABLE


class InferenceExecutionError(InferenceError):
    """Raised when a local model runtime or structured output validation fails."""

    code = InferenceErrorCode.INTERNAL
