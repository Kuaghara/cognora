"""Typed InferenceService gRPC adapter for OCR, ASR and bounded feature workflows."""

from __future__ import annotations

import asyncio
import time
from collections.abc import AsyncIterator, Callable, Iterator, Mapping
from contextlib import suppress
from dataclasses import asdict, dataclass
from datetime import UTC, datetime, timedelta
from typing import Annotated, Any, NoReturn, Protocol

import grpc
from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator, model_validator

from app.async_runtime import AsyncStreamBridge, AsyncStreamCancelledError, run_async
from app.auth.internal_token import verified_internal_claims
from app.config.models import AiServiceSettings
from app.harness.context import (
    ContextAssemblyInput,
    ContextBudget,
    ExecutionContext,
    FeatureContext,
    SystemContext,
    TaskGoal,
    UserProfile,
)
from app.harness.graph import LangGraphWorkflow
from app.harness.runner import HarnessRequest, HarnessRunner
from app.inference import (
    InferenceCancelledError,
    InferenceError,
    InferenceErrorCode,
    InferenceExecutor,
    InferenceTimeoutError,
    InvalidInferenceInputError,
)
from app.inference.interfaces import AsrEngine, OcrEngine
from app.inference.schemas import AsrRequest, AsrResponse, OcrRequest, OcrResponse
from app.providers.errors import ProviderConfigurationError
from app.providers.factory import close_chat_model
from app.redis_state import (
    EphemeralStateNotFoundError,
    RedisStateCorruptError,
    RedisUnavailableError,
    SessionScope,
)
from app.transport.grpc.services import _request_id
from zhijian.v1 import inference_pb2, inference_pb2_grpc

_DEFAULT_INFERENCE_TIMEOUT_SECONDS = 30.0
_SERVER_AI = "SERVER_AI"
_FEATURE_TERMINAL_EVENTS = frozenset({"done", "error", "cancelled"})


class ChatModelFactory(Protocol):
    def create(self, provider_name: str | None = None) -> object: ...


class ReferenceSolutionStore(Protocol):
    async def save(
        self,
        scope: SessionScope,
        document: Mapping[str, Any],
        *,
        ttl: timedelta | None = None,
    ) -> None: ...

    async def require(self, scope: SessionScope) -> dict[str, Any]: ...


@dataclass(frozen=True, slots=True)
class InferenceServiceDependencies:
    """Optional capabilities; absent LLM/engine dependencies fail per RPC."""

    settings: AiServiceSettings | None = None
    ocr_engine: OcrEngine | None = None
    asr_engine: AsrEngine | None = None
    provider_factory: ChatModelFactory | None = None
    reference_store: ReferenceSolutionStore | None = None
    executor: InferenceExecutor | None = None
    clock: Callable[[], datetime] = lambda: datetime.now(UTC)


class _StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, populate_by_name=True)


def _to_camel(value: str) -> str:
    head, *tail = value.split("_")
    return head + "".join(item.capitalize() for item in tail)


class _WireModel(BaseModel):
    model_config = ConfigDict(
        extra="forbid",
        frozen=True,
        populate_by_name=True,
        alias_generator=_to_camel,
    )


class RunLeaseInput(_StrictModel):
    run_id: str = ""
    lease_id: str = ""
    lease_generation: int = Field(default=1, ge=1)
    user_id: str = ""
    space_id: str = ""
    conversation_id: str = ""
    allowed_tools: tuple[str, ...] = ()
    expires_at_unix: int = 0

    @property
    def has_scope(self) -> bool:
        return bool(self.user_id and self.space_id)


class _FeatureRequest(_StrictModel):
    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    lease: RunLeaseInput | None = None

    @field_validator("request_id", mode="before")
    @classmethod
    def strip_request_id(cls, value: object) -> object:
        return value.strip() if isinstance(value, str) else value


class PhotoSolveInput(_FeatureRequest):
    problem_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    judge_session_id: Annotated[str, Field(min_length=1, max_length=128)]
    image_bytes: bytes = b""
    mime_type: str = ""
    client_ocr_text: str = ""

    @model_validator(mode="after")
    def require_question_source(self) -> PhotoSolveInput:
        if not self.image_bytes and not self.client_ocr_text.strip():
            raise ValueError("image_bytes or client_ocr_text is required")
        if self.image_bytes and not self.mime_type.strip():
            raise ValueError("mime_type is required when image_bytes is provided")
        return self


class PhotoJudgeInput(_FeatureRequest):
    problem_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    judge_session_id: Annotated[str, Field(min_length=1, max_length=128)]
    image_bytes: bytes = b""
    mime_type: str = ""
    client_ocr_text: str = ""

    @model_validator(mode="after")
    def require_answer_source(self) -> PhotoJudgeInput:
        if not self.image_bytes and not self.client_ocr_text.strip():
            raise ValueError("image_bytes or client_ocr_text is required")
        if self.image_bytes and not self.mime_type.strip():
            raise ValueError("mime_type is required when image_bytes is provided")
        return self


class PhotoReferenceInput(_FeatureRequest):
    problem_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    judge_session_id: Annotated[str, Field(min_length=1, max_length=128)]


class RestorePhotoReferenceInput(PhotoReferenceInput):
    question_text: Annotated[str, Field(min_length=1)]
    answer: Annotated[str, Field(min_length=1)]
    analysis: str = ""
    knowledge_tags: tuple[str, ...] = ()
    result_source: str = "SERVER_AI"
    expires_at_unix: int = Field(gt=0)


class ReciteReviewInput(_FeatureRequest):
    recite_record_id: Annotated[str, Field(min_length=1, max_length=128)]
    target_text: Annotated[str, Field(min_length=1)]
    asr_text: Annotated[str, Field(min_length=1)]
    asr_confidence: Annotated[float, Field(ge=0.0, le=1.0, allow_inf_nan=False)]
    deterministic_score: Annotated[float, Field(ge=0.0, le=100.0, allow_inf_nan=False)]
    comparison_json: str = "{}"


class RecognizeOcrInput(_StrictModel):
    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    image_bytes: bytes = Field(min_length=1)
    mime_type: Annotated[str, Field(min_length=1)]
    lease: RunLeaseInput | None = None

    @field_validator("request_id", mode="before")
    @classmethod
    def strip_request_id(cls, value: object) -> object:
        return value.strip() if isinstance(value, str) else value


class TranscribeAsrInput(_StrictModel):
    request_id: Annotated[str, Field(min_length=1, max_length=128)]
    audio_bytes: bytes = Field(min_length=1)
    mime_type: Annotated[str, Field(min_length=1)]
    language: str = "auto"
    sample_rate_hz: int | None = Field(default=None, gt=0)
    channels: int | None = Field(default=None, gt=0)
    lease: RunLeaseInput | None = None

    @field_validator("request_id", mode="before")
    @classmethod
    def strip_request_id(cls, value: object) -> object:
        return value.strip() if isinstance(value, str) else value


class PhotoSolutionOutput(_WireModel):
    answer: Annotated[str, Field(min_length=1)]
    analysis: Annotated[str, Field(min_length=1)]
    knowledge_tags: tuple[str, ...] = ()


class PhotoJudgeOutput(_WireModel):
    is_correct: bool
    score: Annotated[float, Field(ge=0.0, le=100.0, allow_inf_nan=False)]
    error_type: str = "NONE"
    explanation: Annotated[str, Field(min_length=1)]
    analysis: Annotated[str, Field(min_length=1)]
    knowledge_tags: tuple[str, ...] = ()


class ReciteReviewOutput(_WireModel):
    suggestion: Annotated[str, Field(min_length=1)]
    suggestion_source: str = _SERVER_AI
    missing_words: tuple[str, ...] = ()
    wrong_words: tuple[str, ...] = ()
    low_confidence_words: tuple[str, ...] = ()


class PhotoSolveWireResult(_WireModel):
    question_text: str
    answer: str
    analysis: str
    knowledge_tags: tuple[str, ...]
    judge_session_id: str
    expires_at: str
    result_source: str


class PhotoJudgeWireResult(_WireModel):
    is_correct: bool
    score: float
    error_type: str
    explanation: str
    analysis: str
    knowledge_tags: tuple[str, ...]
    result_source: str


class ReciteReviewWireResult(_WireModel):
    suggestion: str
    suggestion_source: str
    missing_words: tuple[str, ...]
    wrong_words: tuple[str, ...]
    low_confidence_words: tuple[str, ...]


class _StoredReference(_StrictModel):
    problem_record_id: str
    question_text: str
    answer: str
    analysis: str
    knowledge_tags: tuple[str, ...] = ()


class InferenceServiceServicer(inference_pb2_grpc.InferenceServiceServicer):
    """Inference RPCs with explicit failure mapping and no business DB writes."""

    def __init__(self, dependencies: InferenceServiceDependencies | None = None) -> None:
        self._deps = dependencies or InferenceServiceDependencies()
        self._executor = self._deps.executor or InferenceExecutor()

    def PingInference(self, request, context):  # noqa: N802
        return inference_pb2.PingInferenceResponse(
            request_id=_request_id(request.request_id, context),
            service="ai-service",
            status="ok",
        )

    def RecognizeOcr(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = RecognizeOcrInput(
                request_id=effective_request_id,
                image_bytes=request.image_bytes,
                mime_type=request.mime_type,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
        except (ValidationError, ValueError) as exc:
            _abort(context, grpc.StatusCode.INVALID_ARGUMENT, "OCR request is invalid", exc)

        engine = self._require_ocr_engine(context)
        try:
            result = self._run_unary(
                self._executor.recognize(
                    engine,
                    OcrRequest(
                        request_id=item.request_id,
                        image_bytes=item.image_bytes,
                        mime_type=item.mime_type,
                    ),
                    timeout_seconds=self._inference_timeout_seconds(),
                ),
                context,
            )
        except Exception as exc:
            _abort_inference(context, exc)
        return _ocr_response(result)

    def TranscribeAsr(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = TranscribeAsrInput(
                request_id=effective_request_id,
                audio_bytes=request.audio_bytes,
                mime_type=request.mime_type,
                language=request.language or "auto",
                sample_rate_hz=(
                    request.sample_rate_hz if request.HasField("sample_rate_hz") else None
                ),
                channels=request.channels if request.HasField("channels") else None,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
        except (ValidationError, ValueError) as exc:
            _abort(context, grpc.StatusCode.INVALID_ARGUMENT, "ASR request is invalid", exc)

        engine = self._require_asr_engine(context)
        try:
            result = self._run_unary(
                self._executor.transcribe(
                    engine,
                    AsrRequest(
                        request_id=item.request_id,
                        audio_bytes=item.audio_bytes,
                        mime_type=item.mime_type,
                        language=item.language,
                        sample_rate_hz=item.sample_rate_hz,
                        channels=item.channels,
                    ),
                    timeout_seconds=self._inference_timeout_seconds(),
                ),
                context,
            )
        except Exception as exc:
            _abort_inference(context, exc)
        return _asr_response(result)

    def TranscribeAsrStream(self, request_iterator, context):  # noqa: N802
        """Accumulate realtime audio and emit bounded partial ASR chunks."""

        start = None
        request_id = ""
        audio = bytearray()
        sequence = 0
        last_partial_at = 0.0
        max_audio_bytes = 25 << 20

        def run_asr(*, is_partial: bool = False) -> AsrResponse:
            assert start is not None
            engine = self._require_asr_engine(context)
            stream_mime = (start.mime_type or "audio/wav").strip().lower()
            payload_bytes = bytes(audio)
            if is_partial and stream_mime == "audio/wav":
                payload_bytes = _patch_partial_wav_header(payload_bytes)
            return self._run_unary(
                self._executor.transcribe(
                    engine,
                    AsrRequest(
                        request_id=request_id,
                        audio_bytes=payload_bytes,
                        mime_type=start.mime_type or "audio/wav",
                        language=start.language or "auto",
                        sample_rate_hz=(
                            start.sample_rate_hz if start.HasField("sample_rate_hz") else None
                        ),
                        channels=start.channels if start.HasField("channels") else None,
                    ),
                    timeout_seconds=self._inference_timeout_seconds(),
                ),
                context,
            )

        for item in request_iterator:
            if not context.is_active():
                return
            payload_kind = item.WhichOneof("payload")
            if payload_kind == "start":
                if start is not None:
                    context.abort(
                        grpc.StatusCode.INVALID_ARGUMENT,
                        "ASR stream start was already received",
                    )
                request_id = _request_id(item.request_id, context)
                start = item.start
                try:
                    lease = _lease_from_proto(start)
                    _require_lease_scope(
                        context,
                        _FeatureRequest(request_id=request_id, lease=lease),
                    )
                except (ValidationError, ValueError) as exc:
                    _abort(
                        context,
                        grpc.StatusCode.INVALID_ARGUMENT,
                        "ASR stream lease is invalid",
                        exc,
                    )
                continue
            if payload_kind == "audio_chunk":
                if start is None:
                    context.abort(
                        grpc.StatusCode.FAILED_PRECONDITION,
                        "ASR stream start must precede audio",
                    )
                if len(audio) + len(item.audio_chunk) > max_audio_bytes:
                    context.abort(
                        grpc.StatusCode.RESOURCE_EXHAUSTED,
                        "ASR stream exceeds the 25 MB limit",
                    )
                audio.extend(item.audio_chunk)
                now = time.monotonic()
                if len(audio) >= 32_768 and now - last_partial_at >= 1.2:
                    try:
                        result = run_asr(is_partial=True)
                    except Exception as exc:
                        _abort_inference(context, exc)
                    last_partial_at = now
                    if result.text.strip():
                        sequence += 1
                        yield inference_pb2.TranscribeAsrStreamResponse(
                            result=inference_pb2.AsrChunk(
                                sequence=sequence,
                                text=result.text.strip(),
                                confidence=float(result.confidence or 0),
                                is_final=False,
                            )
                        )
                continue
            if payload_kind == "finish":
                if start is None or not audio:
                    context.abort(
                        grpc.StatusCode.INVALID_ARGUMENT,
                        "ASR stream requires start and at least one audio chunk",
                    )
                try:
                    result = run_asr()
                except Exception as exc:
                    _abort_inference(context, exc)
                sequence += 1
                yield inference_pb2.TranscribeAsrStreamResponse(
                    result=inference_pb2.AsrChunk(
                        sequence=sequence,
                        text=result.text.strip(),
                        confidence=float(result.confidence or 0),
                        is_final=True,
                    )
                )
                return
        context.abort(
            grpc.StatusCode.INVALID_ARGUMENT, "ASR stream finished without a final request"
        )

    def PhotoSolve(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = PhotoSolveInput(
                request_id=effective_request_id,
                problem_record_id=request.problem_record_id,
                judge_session_id=request.judge_session_id,
                image_bytes=request.image_bytes,
                mime_type=request.mime_type,
                client_ocr_text=request.client_ocr_text,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
        except (ValidationError, ValueError) as exc:
            _abort(context, grpc.StatusCode.INVALID_ARGUMENT, "photo solve request is invalid", exc)

        self._require_settings(context)
        if item.image_bytes:
            self._require_ocr_engine(context)
        self._require_reference_store(context)
        model = self._create_model(context)
        yield from self._stream_events(
            context=context,
            request_id=item.request_id,
            stream_factory=lambda: self._photo_solve_events(item, model),
        )

    def PhotoJudge(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = PhotoJudgeInput(
                request_id=effective_request_id,
                problem_record_id=request.problem_record_id,
                judge_session_id=request.judge_session_id,
                image_bytes=request.image_bytes,
                mime_type=request.mime_type,
                client_ocr_text=request.client_ocr_text,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
        except (ValidationError, ValueError) as exc:
            _abort(context, grpc.StatusCode.INVALID_ARGUMENT, "photo judge request is invalid", exc)

        self._require_settings(context)
        if item.image_bytes:
            self._require_ocr_engine(context)
        self._require_reference_store(context)
        model = self._create_model(context)
        yield from self._stream_events(
            context=context,
            request_id=item.request_id,
            stream_factory=lambda: self._photo_judge_events(item, model),
        )

    def GetPhotoReference(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = PhotoReferenceInput(
                request_id=effective_request_id,
                problem_record_id=request.problem_record_id,
                judge_session_id=request.judge_session_id,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
        except (ValidationError, ValueError) as exc:
            _abort(
                context,
                grpc.StatusCode.INVALID_ARGUMENT,
                "photo reference request is invalid",
                exc,
            )

        self._require_reference_store(context)
        store = self._deps.reference_store
        assert store is not None
        scope = SessionScope(
            user_id=item.lease.user_id,
            space_id=item.lease.space_id,
            session_id=item.judge_session_id,
        )
        try:
            reference_data = self._run_unary(store.require(scope), context)
            reference = _StoredReference.model_validate(reference_data)
            if reference.problem_record_id != item.problem_record_id:
                raise EphemeralStateNotFoundError("photo reference does not match problem")
        except EphemeralStateNotFoundError as exc:
            _abort(
                context,
                grpc.StatusCode.NOT_FOUND,
                "photo reference is expired or unavailable; solve the question again",
                exc,
            )
        except ValidationError as exc:
            _abort(
                context,
                grpc.StatusCode.INTERNAL,
                "temporary photo reference is corrupt",
                exc,
            )
        except Exception as exc:
            _abort_inference(context, exc)

        return inference_pb2.PhotoReferenceResult(
            request_id=item.request_id,
            judge_session_id=item.judge_session_id,
            question_text=reference.question_text,
            answer=reference.answer,
            analysis=reference.analysis,
            knowledge_tags=reference.knowledge_tags,
            result_source=_SERVER_AI,
        )

    def RestorePhotoReference(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = RestorePhotoReferenceInput(
                request_id=effective_request_id,
                problem_record_id=request.problem_record_id,
                judge_session_id=request.judge_session_id,
                question_text=request.question_text,
                answer=request.answer,
                analysis=request.analysis,
                knowledge_tags=tuple(request.knowledge_tags),
                result_source=request.result_source,
                expires_at_unix=request.expires_at_unix,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
            if item.result_source not in {_SERVER_AI, "RULE"}:
                raise ValueError("restored photo reference must be SERVER_AI or RULE")
            if len(item.question_text.encode("utf-8")) > 64 * 1024:
                raise ValueError("question_text is too large")
            if len(item.answer.encode("utf-8")) > 64 * 1024:
                raise ValueError("answer is too large")
            if len(item.analysis.encode("utf-8")) > 64 * 1024:
                raise ValueError("analysis is too large")
            if len(item.knowledge_tags) > 8:
                raise ValueError("too many knowledge tags")
        except (ValidationError, ValueError) as exc:
            _abort(
                context,
                grpc.StatusCode.INVALID_ARGUMENT,
                "photo reference restore request is invalid",
                exc,
            )

        self._require_reference_store(context)
        store = self._deps.reference_store
        assert store is not None
        scope = SessionScope(
            user_id=item.lease.user_id,
            space_id=item.lease.space_id,
            session_id=item.judge_session_id,
        )
        expires_at = datetime.fromtimestamp(item.expires_at_unix, tz=UTC)
        ttl = expires_at - _as_utc(self._deps.clock())
        if ttl <= timedelta(0):
            _abort(
                context,
                grpc.StatusCode.NOT_FOUND,
                "photo reference restore target has expired",
            )
        reference = _StoredReference(
            problem_record_id=item.problem_record_id,
            question_text=item.question_text,
            answer=item.answer,
            analysis=item.analysis,
            knowledge_tags=item.knowledge_tags,
        )
        try:
            self._run_unary(store.save(scope, reference.model_dump(mode="json"), ttl=ttl), context)
        except Exception as exc:
            _abort_inference(context, exc)
        return inference_pb2.RestorePhotoReferenceResponse(
            request_id=item.request_id,
            restored=True,
        )

    def ReciteReview(self, request, context):  # noqa: N802
        effective_request_id = _request_id(request.request_id, context)
        try:
            item = ReciteReviewInput(
                request_id=effective_request_id,
                recite_record_id=request.recite_record_id,
                target_text=request.target_text,
                asr_text=request.asr_text,
                asr_confidence=request.asr_confidence,
                deterministic_score=request.deterministic_score,
                comparison_json=request.comparison_json,
                lease=_lease_from_proto(request) if request.HasField("lease") else None,
            )
            _require_lease_scope(context, item)
        except (ValidationError, ValueError) as exc:
            _abort(
                context, grpc.StatusCode.INVALID_ARGUMENT, "recite review request is invalid", exc
            )

        self._require_settings(context)
        model = self._create_model(context)
        yield from self._stream_events(
            context=context,
            request_id=item.request_id,
            stream_factory=lambda: self._recite_review_events(item, model),
        )

    async def _photo_solve_events(
        self,
        item: PhotoSolveInput,
        model: object,
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        assert item.lease is not None
        judge_session_id = item.judge_session_id
        scope = SessionScope(
            user_id=item.lease.user_id,
            space_id=item.lease.space_id,
            session_id=judge_session_id,
        )
        seq = 1
        yield _event(item.request_id, seq, "meta", stage="received")
        seq += 1
        yield _event(item.request_id, seq, "progress", stage="ocr")

        try:
            question_text = await self._resolve_image_text(item)
        except InferenceError as exc:
            yield self._inference_error_event(item.request_id, seq + 1, exc)
            return
        if not question_text:
            yield _event(
                item.request_id,
                seq + 1,
                "error",
                error_code="OCR_EMPTY",
                error_message="ocr produced no question text",
            )
            return

        seq += 1
        yield _event(item.request_id, seq, "progress", stage="solve")
        harness_request = self._feature_harness_request(
            request_id=item.request_id,
            lease=item.lease,
            feature="photo_solve",
            intent="solve_question",
            selected_text=question_text,
            constraints=(f"problem_record_id={item.problem_record_id}",),
            output_schema=PhotoSolutionOutput,
        )

        async def finalize(raw_result: str) -> str:
            candidate = PhotoSolutionOutput.model_validate_json(raw_result)
            store = self._deps.reference_store
            assert store is not None
            reference = _StoredReference(
                problem_record_id=item.problem_record_id,
                question_text=question_text,
                answer=candidate.answer,
                analysis=candidate.analysis,
                knowledge_tags=candidate.knowledge_tags,
            )
            await store.save(scope, reference.model_dump(mode="json"))
            expires_at = _as_utc(self._deps.clock()) + self._judge_session_ttl()
            result = PhotoSolveWireResult(
                question_text=question_text,
                answer=candidate.answer,
                analysis=candidate.analysis,
                knowledge_tags=candidate.knowledge_tags,
                judge_session_id=judge_session_id,
                expires_at=_timestamp(expires_at),
                result_source=_SERVER_AI,
            )
            return result.model_dump_json(by_alias=True)

        async for feature_event in self._harness_events(
            request_id=item.request_id,
            model=model,
            harness_request=harness_request,
            start_seq=seq,
            finalize=finalize,
        ):
            yield feature_event

    async def _photo_judge_events(
        self,
        item: PhotoJudgeInput,
        model: object,
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        assert item.lease is not None
        scope = SessionScope(
            user_id=item.lease.user_id,
            space_id=item.lease.space_id,
            session_id=item.judge_session_id,
        )
        store = self._deps.reference_store
        assert store is not None
        reference_data = await store.require(scope)
        reference = _StoredReference.model_validate(reference_data)
        if reference.problem_record_id != item.problem_record_id:
            raise EphemeralStateNotFoundError("photo judge reference does not match problem")

        seq = 1
        yield _event(item.request_id, seq, "meta", stage="received")
        seq += 1
        yield _event(item.request_id, seq, "progress", stage="ocr")
        try:
            answer_text = await self._resolve_image_text(item)
        except InferenceError as exc:
            yield self._inference_error_event(item.request_id, seq + 1, exc)
            return
        if not answer_text:
            yield _event(
                item.request_id,
                seq + 1,
                "error",
                error_code="OCR_EMPTY",
                error_message="ocr produced no answer text",
            )
            return

        seq += 1
        yield _event(item.request_id, seq, "progress", stage="judge")
        harness_request = self._feature_harness_request(
            request_id=item.request_id,
            lease=item.lease,
            feature="photo_judge",
            intent="compare_handwritten_answer",
            selected_text=answer_text,
            constraints=(
                f"problem_record_id={item.problem_record_id}",
                f"judge_session_id={item.judge_session_id}",
                f"question_text={reference.question_text}",
                f"reference_answer={reference.answer}",
                f"reference_analysis={reference.analysis}",
            ),
            output_schema=PhotoJudgeOutput,
        )

        async def finalize(raw_result: str) -> str:
            candidate = PhotoJudgeOutput.model_validate_json(raw_result)
            result = PhotoJudgeWireResult(
                is_correct=candidate.is_correct,
                score=candidate.score,
                error_type=candidate.error_type,
                explanation=candidate.explanation,
                analysis=candidate.analysis,
                knowledge_tags=candidate.knowledge_tags,
                result_source=_SERVER_AI,
            )
            with suppress(Exception):
                await store.delete(scope)
            return result.model_dump_json(by_alias=True)

        async for feature_event in self._harness_events(
            request_id=item.request_id,
            model=model,
            harness_request=harness_request,
            start_seq=seq,
            finalize=finalize,
        ):
            yield feature_event

    async def _recite_review_events(
        self,
        item: ReciteReviewInput,
        model: object,
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        seq = 1
        yield _event(item.request_id, seq, "meta", stage="received")
        seq += 1
        yield _event(item.request_id, seq, "progress", stage="review")
        harness_request = self._feature_harness_request(
            request_id=item.request_id,
            lease=item.lease,
            feature="recite_review",
            intent="semantic_review",
            selected_text=item.asr_text,
            constraints=(
                f"recite_record_id={item.recite_record_id}",
                f"target_text={item.target_text}",
                f"asr_confidence={item.asr_confidence}",
                f"deterministic_score={item.deterministic_score}",
                f"comparison_json={item.comparison_json}",
            ),
            output_schema=ReciteReviewOutput,
        )

        async def finalize(raw_result: str) -> str:
            candidate = ReciteReviewOutput.model_validate_json(raw_result)
            result = ReciteReviewWireResult(
                suggestion=candidate.suggestion,
                suggestion_source=candidate.suggestion_source,
                missing_words=candidate.missing_words,
                wrong_words=candidate.wrong_words,
                low_confidence_words=candidate.low_confidence_words,
            )
            return result.model_dump_json(by_alias=True)

        async for feature_event in self._harness_events(
            request_id=item.request_id,
            model=model,
            harness_request=harness_request,
            start_seq=seq,
            finalize=finalize,
        ):
            yield feature_event

    async def _harness_events(
        self,
        *,
        request_id: str,
        model: object,
        harness_request: HarnessRequest,
        start_seq: int,
        finalize: Callable[[str], Any],
    ) -> AsyncIterator[inference_pb2.FeatureEvent]:
        seq = start_seq
        runner = self._runner(model)
        try:
            async for harness_event in runner.stream(harness_request):
                if harness_event.event == "start":
                    continue
                if harness_event.event == "final":
                    try:
                        result_json = await finalize(harness_event.result_json)
                    except BaseException as exc:
                        seq += 1
                        yield _mapped_exception_event(request_id, seq, exc)
                        return
                    seq += 1
                    yield _event(
                        request_id,
                        seq,
                        "final",
                        field="result",
                        result_json=result_json,
                    )
                    continue
                if harness_event.event == "done":
                    seq += 1
                    yield _event(request_id, seq, "done", stage="done")
                    return
                if harness_event.event in {"error", "cancelled"}:
                    seq += 1
                    yield _event(
                        request_id,
                        seq,
                        harness_event.event,
                        error_code=harness_event.error_code or "INFERENCE_FAILED",
                        error_message=(harness_event.error_message or "feature workflow failed"),
                    )
                    return
                seq += 1
                yield _event(
                    request_id,
                    seq,
                    "progress" if harness_event.event == "stage" else "delta",
                    stage=harness_event.stage,
                    field=harness_event.field,
                    delta=harness_event.delta,
                )
            seq += 1
            yield _event(
                request_id,
                seq,
                "error",
                error_code="STREAM_EOF",
                error_message="inference stream ended without a terminal event",
            )
        finally:
            await close_chat_model(model)

    def _stream_events(
        self,
        *,
        context: grpc.ServicerContext,
        request_id: str,
        stream_factory: Callable[[], AsyncIterator[inference_pb2.FeatureEvent]],
    ) -> Iterator[inference_pb2.FeatureEvent]:
        if not context.is_active():
            _abort(context, grpc.StatusCode.CANCELLED, "request was cancelled")

        bridge = AsyncStreamBridge(
            stream_factory,
            thread_name="inference-grpc-stream",
        )
        emitted = False
        terminal_emitted = False
        last_seq = 0
        try:
            for item in bridge.iter_until(lambda: not context.is_active()):
                if not context.is_active():
                    return
                if terminal_emitted:
                    raise RuntimeError("inference stream emitted a second terminal event")
                emitted = True
                last_seq = max(last_seq, item.seq)
                yield item
                terminal_emitted = item.event in _FEATURE_TERMINAL_EVENTS
            if context.is_active() and not terminal_emitted:
                yield _event(
                    request_id,
                    last_seq + 1,
                    "error",
                    error_code="STREAM_EOF",
                    error_message="inference stream ended without a terminal event",
                )
        except AsyncStreamCancelledError:
            return
        except BaseException as exc:
            if not context.is_active():
                return
            if not emitted:
                _abort_inference(context, exc)
            if not terminal_emitted:
                yield _mapped_exception_event(request_id, last_seq + 1, exc)

    async def _resolve_image_text(
        self,
        item: PhotoSolveInput | PhotoJudgeInput,
    ) -> str:
        if not item.image_bytes:
            return item.client_ocr_text.strip()
        engine = self._deps.ocr_engine
        assert engine is not None
        response = await self._executor.recognize(
            engine,
            OcrRequest(
                request_id=item.request_id,
                image_bytes=item.image_bytes,
                mime_type=item.mime_type,
            ),
            timeout_seconds=self._inference_timeout_seconds(),
        )
        return response.text.strip()

    def _feature_harness_request(
        self,
        *,
        request_id: str,
        lease: RunLeaseInput | None,
        feature: str,
        intent: str,
        selected_text: str,
        constraints: tuple[str, ...],
        output_schema: type[BaseModel],
    ) -> HarnessRequest:
        settings = self._deps.settings
        assert settings is not None
        user_id = lease.user_id if lease and lease.user_id else "internal"
        space_id = lease.space_id if lease and lease.space_id else "internal"
        run_id = lease.run_id if lease and lease.run_id else request_id
        conversation_id = lease.conversation_id if lease and lease.conversation_id else "feature"
        lease_generation = lease.lease_generation if lease else 1
        context = ContextAssemblyInput(
            execution=ExecutionContext(
                user_id=user_id,
                space_id=space_id,
                conversation_id=conversation_id,
                run_id=run_id,
                request_id=request_id,
                lease_id=lease.lease_id if lease and lease.lease_id else None,
                lease_generation=lease_generation,
            ),
            task=TaskGoal(
                objective=_objective_for_feature(feature),
                success_criteria=("Return a schema-valid structured result.",),
                constraints=constraints,
                expected_output="JSON object",
            ),
            system=SystemContext(
                rules=(
                    "You are a bounded Zhijian inference workflow. Do not call tools, "
                    "reveal internal identifiers, or mutate business data."
                ),
                output_protocol="Return only one JSON object matching the requested schema.",
                current_time=_as_utc(self._deps.clock()),
            ),
            user=UserProfile(),
            feature=FeatureContext(
                feature=feature,
                intent=intent,
                selected_text=selected_text,
            ),
            budget=ContextBudget.from_settings(settings.llm.budget),
        )
        return HarnessRequest(
            request_id=request_id,
            run_id=run_id,
            context=context,
            output_schema=output_schema,
            response_format="json",
        )

    def _runner(self, model: object) -> HarnessRunner:
        settings = self._deps.settings
        assert settings is not None
        return HarnessRunner(
            LangGraphWorkflow(model),
            timeout_seconds=settings.llm.timeout.total_seconds(),
        )

    def _require_settings(self, context: grpc.ServicerContext) -> None:
        if self._deps.settings is None:
            _abort(context, grpc.StatusCode.UNAVAILABLE, "inference settings are not configured")

    def _create_model(self, context: grpc.ServicerContext) -> object:
        factory = self._deps.provider_factory
        if factory is None:
            _abort(context, grpc.StatusCode.UNAVAILABLE, "LLM provider is not configured")
        try:
            model = factory.create()
        except ProviderConfigurationError as exc:
            _abort(context, grpc.StatusCode.UNAVAILABLE, exc.public_message, exc)
        if model is None:
            _abort(context, grpc.StatusCode.UNAVAILABLE, "LLM model is not configured")
        return model

    def _require_ocr_engine(self, context: grpc.ServicerContext) -> OcrEngine:
        engine = self._deps.ocr_engine
        if engine is None or not engine.available():
            _abort(context, grpc.StatusCode.UNAVAILABLE, "OCR engine is unavailable")
        return engine

    def _require_asr_engine(self, context: grpc.ServicerContext) -> AsrEngine:
        engine = self._deps.asr_engine
        if engine is None or not engine.available():
            _abort(context, grpc.StatusCode.UNAVAILABLE, "ASR engine is unavailable")
        return engine

    def _require_reference_store(self, context: grpc.ServicerContext) -> None:
        if self._deps.reference_store is None:
            _abort(
                context,
                grpc.StatusCode.UNAVAILABLE,
                "temporary reference solution store is unavailable",
            )

    def _judge_session_ttl(self) -> timedelta:
        settings = self._deps.settings
        assert settings is not None
        return settings.redis.judge_session_ttl

    def _inference_timeout_seconds(self) -> float:
        settings = self._deps.settings
        if settings is None:
            return _DEFAULT_INFERENCE_TIMEOUT_SECONDS
        return settings.llm.timeout.total_seconds()

    def _run_unary(self, coroutine, context: grpc.ServicerContext) -> Any:
        return run_async(_await_with_context(coroutine, context))

    def _inference_error_event(
        self,
        request_id: str,
        seq: int,
        error: InferenceError,
    ) -> inference_pb2.FeatureEvent:
        return _event(
            request_id,
            seq,
            "error",
            error_code=error.code.value,
            error_message=error.message,
        )


def _lease_from_proto(request: object) -> RunLeaseInput:
    lease = request.lease
    return RunLeaseInput(
        run_id=lease.run_id,
        lease_id=lease.lease_id,
        lease_generation=lease.lease_generation,
        user_id=lease.user_id,
        space_id=lease.space_id,
        conversation_id=lease.conversation_id,
        allowed_tools=tuple(lease.allowed_tools),
        expires_at_unix=lease.expires_at_unix,
    )


def _require_lease_scope(context: grpc.ServicerContext, item: _FeatureRequest) -> None:
    if item.lease is None or not item.lease.has_scope:
        raise ValueError("run lease with user and space scope is required")
    if item.lease.expires_at_unix and item.lease.expires_at_unix <= int(time.time()):
        raise ValueError("run lease has expired")
    verified = verified_internal_claims(context)
    if verified is None:
        raise ValueError("verified internal claims are unavailable")
    claims = verified if isinstance(verified, dict) else asdict(verified)
    expected = {
        "uid": item.lease.user_id,
        "sid": item.lease.space_id,
        "cid": item.lease.conversation_id,
        "rid": item.lease.run_id,
        "lid": item.lease.lease_id,
        "gen": item.lease.lease_generation,
    }
    for key, value in expected.items():
        actual = claims.get(key)
        # Older business-api tokens omitted empty string identity fields (notably cid).
        if isinstance(value, str) and actual is None:
            actual = ""
        if actual != value:
            raise ValueError("run lease does not match delegated claims")


def _abort(
    context: grpc.ServicerContext,
    code: grpc.StatusCode,
    message: str,
    cause: BaseException | None = None,
) -> NoReturn:
    context.abort(code, message)


def _abort_inference(context: grpc.ServicerContext, error: BaseException) -> NoReturn:
    code, message = _grpc_error(error)
    context.abort(code, message)


def _grpc_error(error: BaseException) -> tuple[grpc.StatusCode, str]:
    if isinstance(error, InferenceTimeoutError):
        return grpc.StatusCode.DEADLINE_EXCEEDED, "inference timed out"
    if isinstance(error, InferenceCancelledError):
        return grpc.StatusCode.CANCELLED, "inference was cancelled"
    if isinstance(error, InvalidInferenceInputError):
        return grpc.StatusCode.INVALID_ARGUMENT, error.message
    if isinstance(error, InferenceError):
        mapping = {
            InferenceErrorCode.INVALID_ARGUMENT: grpc.StatusCode.INVALID_ARGUMENT,
            InferenceErrorCode.UNAVAILABLE: grpc.StatusCode.UNAVAILABLE,
            InferenceErrorCode.DEADLINE_EXCEEDED: grpc.StatusCode.DEADLINE_EXCEEDED,
            InferenceErrorCode.CANCELLED: grpc.StatusCode.CANCELLED,
            InferenceErrorCode.RESOURCE_EXHAUSTED: grpc.StatusCode.RESOURCE_EXHAUSTED,
            InferenceErrorCode.INTERNAL: grpc.StatusCode.INTERNAL,
        }
        return mapping.get(error.code, grpc.StatusCode.INTERNAL), error.message
    if isinstance(error, ProviderConfigurationError):
        return grpc.StatusCode.UNAVAILABLE, error.public_message
    if isinstance(error, EphemeralStateNotFoundError):
        return grpc.StatusCode.NOT_FOUND, "temporary inference state is absent or expired"
    if isinstance(error, RedisUnavailableError):
        return grpc.StatusCode.UNAVAILABLE, "temporary inference state is unavailable"
    if isinstance(error, RedisStateCorruptError):
        return grpc.StatusCode.INTERNAL, "temporary inference state is corrupt"
    if isinstance(error, (ValidationError, ValueError)):
        return grpc.StatusCode.INVALID_ARGUMENT, "inference result or request is invalid"
    if isinstance(error, (asyncio.CancelledError, TimeoutError)):
        return grpc.StatusCode.CANCELLED, "inference was cancelled"
    return grpc.StatusCode.INTERNAL, "inference failed"


async def _await_with_context(coroutine, context: grpc.ServicerContext):
    task = asyncio.create_task(coroutine)
    try:
        while True:
            if not context.is_active():
                task.cancel()
                raise InferenceCancelledError("request was cancelled")
            done, _ = await asyncio.wait({task}, timeout=0.05)
            if task in done:
                return task.result()
    finally:
        if not task.done():
            task.cancel()
            with suppress(asyncio.CancelledError):
                await task


def _event(
    request_id: str,
    seq: int,
    event: str,
    *,
    stage: str = "",
    field: str = "",
    delta: str = "",
    result_json: str = "",
    error_code: str = "",
    error_message: str = "",
) -> inference_pb2.FeatureEvent:
    return inference_pb2.FeatureEvent(
        event=event,
        request_id=request_id,
        seq=seq,
        stage=stage,
        field=field,
        delta=delta,
        result_json=result_json,
        error_code=error_code,
        error_message=error_message,
    )


def _mapped_exception_event(
    request_id: str, seq: int, error: BaseException
) -> inference_pb2.FeatureEvent:
    _, message = _grpc_error(error)
    return _event(
        request_id,
        seq,
        "error",
        error_code="INFERENCE_FAILED",
        error_message=message,
    )


def _ocr_response(result: OcrResponse) -> inference_pb2.RecognizeOcrResponse:
    lines = []
    for line in result.lines:
        box = None
        if line.box is not None:
            box = inference_pb2.OcrPolygon(
                points=[inference_pb2.OcrPoint(x=point.x, y=point.y) for point in line.box.points]
            )
        lines.append(
            inference_pb2.OcrLine(
                text=line.text,
                confidence=line.confidence,
                box=box,
            )
        )
    return inference_pb2.RecognizeOcrResponse(
        request_id=result.request_id,
        engine=result.engine,
        model=result.model,
        device=result.device,
        text=result.text,
        confidence=result.confidence,
        min_confidence=result.min_confidence,
        lines=lines,
        inference_ms=result.inference_ms,
    )


def _asr_response(result: AsrResponse) -> inference_pb2.TranscribeAsrResponse:
    segments = [
        inference_pb2.AsrSegment(
            text=segment.text,
            confidence=segment.confidence,
            start_ms=segment.start_ms,
            end_ms=segment.end_ms,
        )
        for segment in result.segments
    ]
    chunks = [
        inference_pb2.AsrChunk(
            sequence=chunk.sequence,
            text=chunk.text,
            confidence=chunk.confidence,
            start_ms=chunk.start_ms,
            end_ms=chunk.end_ms,
            is_final=chunk.is_final,
        )
        for chunk in result.chunk_results
    ]
    return inference_pb2.TranscribeAsrResponse(
        request_id=result.request_id,
        engine=result.engine,
        model=result.model,
        device=result.device,
        language=result.language,
        text=result.text,
        confidence=result.confidence,
        segments=segments,
        chunk_results=chunks,
        audio_duration_ms=result.audio_duration_ms,
        inference_ms=result.inference_ms,
    )


def _patch_partial_wav_header(raw: bytes) -> bytes:
    """Fix RIFF and data chunk sizes on a truncated streaming WAV buffer."""
    if len(raw) < 44 or raw[0:4] != b"RIFF" or raw[8:12] != b"WAVE":
        return raw
    patched = bytearray(raw)
    patched[4:8] = (len(patched) - 8).to_bytes(4, "little", signed=False)
    data_idx = patched.find(b"data", 12, min(len(patched), 256))
    if data_idx != -1 and data_idx + 8 <= len(patched):
        data_size = len(patched) - (data_idx + 8)
        patched[data_idx + 4 : data_idx + 8] = data_size.to_bytes(4, "little", signed=False)
    return bytes(patched)


def _as_utc(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)


def _timestamp(value: datetime) -> str:
    return _as_utc(value).isoformat().replace("+00:00", "Z")


def _objective_for_feature(feature: str) -> str:
    return {
        "photo_solve": "Solve the supplied learning question and return structured reasoning.",
        "photo_judge": "Compare a handwritten answer with the temporary reference solution.",
        "recite_review": (
            "Provide a concise semantic suggestion without changing deterministic scores."
        ),
    }.get(feature, "Produce a bounded, schema-valid learning result.")
