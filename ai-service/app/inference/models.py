"""Typed configs, Pydantic contracts, and engine/LLM protocols for app/inference."""

from __future__ import annotations

import os
import threading
import time
from collections.abc import AsyncIterator, Sequence
from dataclasses import dataclass
from enum import StrEnum
from typing import Annotated, Protocol

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from .errors import InferenceCancelledError, InferenceTimeoutError

_DEFAULT_IMAGE_BYTES = 5 * 1024 * 1024
_DEFAULT_AUDIO_BYTES = 10 * 1024 * 1024


def _to_camel(name: str) -> str:
    head, *tail = name.split("_")
    return head + "".join(part.capitalize() for part in tail)


class _StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, populate_by_name=True)


class _WireModel(BaseModel):
    model_config = ConfigDict(
        extra="forbid",
        frozen=True,
        populate_by_name=True,
        alias_generator=_to_camel,
    )


@dataclass(slots=True, frozen=True)
class InferenceLimits:
    """Process-wide worker pool and operator thread caps injected from app config."""

    worker_pool_max_workers: int = 2
    max_operator_threads: int = 4

    def operator_threads(self) -> int:
        """Compute ONNX/PyTorch thread cap bounded by min(cpu_count // 2, max_operator_threads)."""
        cpus = os.cpu_count() or 2
        half = max(1, cpus // 2)
        cap = max(1, self.max_operator_threads)
        return min(half, cap)


@dataclass(slots=True, frozen=True)
class OcrConfig:
    """Injected OCR engine and concurrency limits (no env reads inside app/inference)."""

    provider: str = "rapidocr"
    device: str = "auto"
    math_model_dir: str | None = None
    max_image_bytes: int = _DEFAULT_IMAGE_BYTES
    max_image_dimension: int = 2048
    max_concurrency: int = 2
    max_queue_size: int = 4
    queue_timeout_seconds: float = 5.0


@dataclass(slots=True, frozen=True)
class AsrConfig:
    """Injected ASR engine and concurrency limits (no env reads inside app/inference)."""

    provider: str = "sensevoice"
    device: str = "cpu"
    model_path: str | None = None
    language: str = "auto"
    max_audio_bytes: int = _DEFAULT_AUDIO_BYTES
    max_audio_seconds: float = 120.0
    max_concurrency: int = 1
    max_queue_size: int = 4
    queue_timeout_seconds: float = 5.0


@dataclass(slots=True, frozen=True)
class TaskDeadline:
    """Monotonic deadline and cooperative cancel event checked before and after adapter locks."""

    deadline_monotonic: float | None = None
    cancel_event: threading.Event | None = None

    def check(self) -> None:
        """Abort immediately if the caller cancelled or the deadline has already elapsed."""
        if self.cancel_event is not None and self.cancel_event.is_set():
            raise InferenceCancelledError("inference request was cancelled")
        if self.deadline_monotonic is not None and time.monotonic() >= self.deadline_monotonic:
            raise InferenceTimeoutError("inference deadline exceeded")

    def remaining(self) -> float | None:
        """Return remaining seconds until deadline, or None when unbounded."""
        if self.deadline_monotonic is None:
            return None
        return self.deadline_monotonic - time.monotonic()


class OcrPoint(_StrictModel):
    """Single 2D vertex of an OCR bounding polygon."""

    x: float
    y: float


class OcrPolygon(_StrictModel):
    """Bounding polygon around a recognized OCR text line."""

    points: tuple[OcrPoint, ...]


class OcrLine(_StrictModel):
    """Recognized OCR text line with confidence and optional bounding box."""

    text: str
    confidence: Annotated[float, Field(ge=0.0, le=1.0, allow_inf_nan=False)]
    box: OcrPolygon | None = None


class OcrRequest(_StrictModel):
    """In-memory OCR request; raw image bytes are never persisted."""

    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    image_bytes: bytes
    mime_type: str = "image/jpeg"

    @field_validator("request_id", mode="before")
    @classmethod
    def _strip_req_id(cls, val: object) -> object:
        return val.strip() if isinstance(val, str) else val


class OcrResult(_StrictModel):
    """Typed OCR output mapped directly to RecognizeOcrResponse."""

    request_id: str
    engine: str
    text: str
    confidence: Annotated[float, Field(ge=0.0, le=1.0, allow_inf_nan=False)]
    min_confidence: Annotated[float, Field(ge=0.0, le=1.0, allow_inf_nan=False)]
    lines: tuple[OcrLine, ...] = ()
    inference_ms: float = 0.0
    model: str | None = None
    device: str | None = None


class AsrSegment(_StrictModel):
    """Timestamped ASR segment."""

    text: str
    start_ms: int = Field(ge=0)
    end_ms: int = Field(ge=0)
    confidence: Annotated[float | None, Field(default=None, ge=0.0, le=1.0, allow_inf_nan=False)]


class AsrChunk(_StrictModel):
    """Streaming ASR partial or final chunk."""

    sequence: int = Field(ge=1)
    text: str
    start_ms: int = Field(default=0, ge=0)
    end_ms: int = Field(default=0, ge=0)
    confidence: Annotated[float | None, Field(default=None, ge=0.0, le=1.0, allow_inf_nan=False)]
    is_final: bool = False


class AsrRequest(_StrictModel):
    """In-memory unary ASR request."""

    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    audio_bytes: bytes
    mime_type: str = "audio/wav"
    language: str = "auto"
    sample_rate_hz: int | None = Field(default=None, gt=0)
    channels: int | None = Field(default=None, gt=0)

    @field_validator("request_id", mode="before")
    @classmethod
    def _strip_req_id(cls, val: object) -> object:
        return val.strip() if isinstance(val, str) else val


class AsrStreamMeta(_StrictModel):
    """Header metadata opening a streaming ASR session."""

    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    mime_type: str = "audio/wav"
    language: str = "auto"
    sample_rate_hz: int | None = Field(default=None, gt=0)
    channels: int | None = Field(default=None, gt=0)


class AsrResult(_StrictModel):
    """Typed ASR output mapped directly to TranscribeAsrResponse."""

    request_id: str
    engine: str
    language: str
    text: str
    confidence: Annotated[float | None, Field(default=None, ge=0.0, le=1.0, allow_inf_nan=False)]
    segments: tuple[AsrSegment, ...] = ()
    chunk_results: tuple[AsrChunk, ...] = ()
    audio_duration_ms: float | None = None
    inference_ms: float = 0.0
    model: str | None = None
    device: str | None = None


class FeatureEventKind(StrEnum):
    """Canonical event names emitted by PhotoSolve, PhotoJudge, and ReciteReview streams."""

    META = "meta"
    PROGRESS = "progress"
    DELTA = "delta"
    FINAL = "final"
    DONE = "done"
    ERROR = "error"
    CANCELLED = "cancelled"


class FeatureEvent(_StrictModel):
    """Typed streaming event mapped directly to cognora.v1.FeatureEvent."""

    event: FeatureEventKind
    request_id: str
    seq: int = Field(ge=1)
    stage: str = ""
    field: str = ""
    delta: str = ""
    result_json: str = ""
    error_code: str = ""
    error_message: str = ""


class PhotoSolveRequest(_StrictModel):
    """Stateless photo solve request."""

    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    problem_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    judge_session_id: Annotated[str, Field(min_length=1, max_length=128)]
    image_bytes: bytes = b""
    mime_type: str = ""
    client_ocr_text: str = ""

    @model_validator(mode="after")
    def _check_source(self) -> PhotoSolveRequest:
        if not self.image_bytes and not self.client_ocr_text.strip():
            raise ValueError("image_bytes or client_ocr_text is required")
        if self.image_bytes and not self.mime_type.strip():
            raise ValueError("mime_type is required when image_bytes is provided")
        return self


class PhotoSolveResult(_WireModel):
    """Final structured result serialized into FeatureEvent.result_json for PhotoSolve."""

    question_text: str
    answer: str
    analysis: str
    knowledge_tags: tuple[str, ...] = ()
    judge_session_id: str
    expires_at: str
    result_source: str = "SERVER_AI"


class PhotoJudgeRequest(_StrictModel):
    """Stateless photo judge request carrying Go-provided reference fields (no Redis)."""

    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    problem_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    judge_session_id: Annotated[str, Field(min_length=1, max_length=128)]
    question_text: Annotated[str, Field(min_length=1)]
    reference_answer: Annotated[str, Field(min_length=1)]
    reference_analysis: str = ""
    reference_knowledge_tags: tuple[str, ...] = ()
    image_bytes: bytes = b""
    mime_type: str = ""
    client_ocr_text: str = ""

    @model_validator(mode="after")
    def _check_source(self) -> PhotoJudgeRequest:
        if not self.image_bytes and not self.client_ocr_text.strip():
            raise ValueError("image_bytes or client_ocr_text is required")
        if self.image_bytes and not self.mime_type.strip():
            raise ValueError("mime_type is required when image_bytes is provided")
        return self


class PhotoJudgeResult(_WireModel):
    """Final structured result serialized into FeatureEvent.result_json for PhotoJudge."""

    is_correct: bool
    score: Annotated[float, Field(ge=0.0, le=100.0, allow_inf_nan=False)]
    error_type: str = "NONE"
    explanation: str
    analysis: str
    knowledge_tags: tuple[str, ...] = ()
    result_source: str = "SERVER_AI"


class ReciteReviewRequest(_StrictModel):
    """Stateless recitation semantic review request (score is never overwritten)."""

    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    recite_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    target_text: Annotated[str, Field(min_length=1)]
    asr_text: Annotated[str, Field(min_length=1)]
    asr_confidence: Annotated[float, Field(ge=0.0, le=1.0, allow_inf_nan=False)]
    deterministic_score: Annotated[float, Field(ge=0.0, le=100.0, allow_inf_nan=False)]
    comparison_json: str = "{}"


class ReciteReviewResult(_WireModel):
    """Final structured result serialized into FeatureEvent.result_json for ReciteReview."""

    suggestion: Annotated[str, Field(min_length=1)]
    suggestion_source: str = "SERVER_AI"
    missing_words: tuple[str, ...] = ()
    wrong_words: tuple[str, ...] = ()
    low_confidence_words: tuple[str, ...] = ()


@dataclass(slots=True, frozen=True)
class LlmMessage:
    """Single prompt message sent to an injected LlmClient."""

    role: str
    content: str


@dataclass(slots=True, frozen=True)
class LlmChunk:
    """Single streaming chunk yielded by an injected LlmClient."""

    delta: str = ""
    field: str = "content"


class OcrEngine(Protocol):
    """Synchronous OCR engine interface executed inside the dedicated inference pool."""

    def available(self) -> bool: ...

    def recognize(
        self,
        req: OcrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> OcrResult: ...


class AsrEngine(Protocol):
    """Synchronous ASR engine interface executed inside the dedicated inference pool."""

    def available(self) -> bool: ...

    def transcribe(
        self,
        req: AsrRequest,
        *,
        deadline: TaskDeadline | None = None,
    ) -> AsrResult: ...


class LlmClient(Protocol):
    """Async streaming LLM protocol injected from app/runtime.py (supports text or vision)."""

    def stream_json(
        self,
        messages: Sequence[LlmMessage],
        *,
        req_id: str,
        user_id: str = "",
        use_pro: bool = False,
        thinking: bool | None = None,
        image_bytes: bytes | None = None,
        mime_type: str = "",
    ) -> AsyncIterator[LlmChunk]: ...
