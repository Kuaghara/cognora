from __future__ import annotations

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, computed_field, field_validator, model_validator

OcrMimeType = Literal["image/png", "image/jpeg", "image/webp", "image/bmp"]
AsrMimeType = Literal[
    "audio/wav",
    "audio/pcm",
    "audio/mpeg",
    "audio/flac",
    "audio/mp4",
    "audio/ogg",
    "audio/aac",
]
LanguageCode = Literal["auto", "zh", "en", "yue", "ja", "ko"]
RequestID = Annotated[str, Field(min_length=1, max_length=128)]
FiniteFloat = Annotated[float, Field(allow_inf_nan=False)]
UnitInterval = Annotated[float, Field(ge=0.0, le=1.0, allow_inf_nan=False)]
NonNegativeFloat = Annotated[float, Field(ge=0.0, allow_inf_nan=False)]
PositiveInt = Annotated[int, Field(gt=0)]
NonNegativeInt = Annotated[int, Field(ge=0)]


class InferenceModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, populate_by_name=True)


def _normalize_token(value: object) -> object:
    if isinstance(value, str):
        return value.strip().lower()
    return value


def _normalize_request_id(value: object) -> object:
    if isinstance(value, str):
        return value.strip()
    return value


class OcrPoint(InferenceModel):
    x: FiniteFloat
    y: FiniteFloat


class OcrPolygon(InferenceModel):
    points: tuple[OcrPoint, ...] = Field(min_length=3, max_length=64)


class OcrLine(InferenceModel):
    text: str
    confidence: UnitInterval
    box: OcrPolygon | None = None


class OcrRequest(InferenceModel):
    request_id: RequestID
    image_bytes: bytes = Field(min_length=1)
    mime_type: OcrMimeType

    @field_validator("request_id", mode="before")
    @classmethod
    def strip_request_id(cls, value: object) -> object:
        return _normalize_request_id(value)

    @field_validator("mime_type", mode="before")
    @classmethod
    def normalize_mime_type(cls, value: object) -> object:
        normalized = _normalize_token(value)
        aliases = {
            "image/jpg": "image/jpeg",
            "image/x-png": "image/png",
            "image/x-ms-bmp": "image/bmp",
        }
        return aliases.get(normalized, normalized) if isinstance(normalized, str) else normalized


class OcrResponse(InferenceModel):
    request_id: RequestID
    engine: str = Field(min_length=1)
    model: str | None = None
    device: str | None = None
    text: str
    confidence: UnitInterval
    min_confidence: UnitInterval
    lines: tuple[OcrLine, ...] = ()
    inference_ms: NonNegativeFloat = 0.0

    @computed_field
    @property
    def empty(self) -> bool:
        return not self.text.strip() and not self.lines


class AsrSegment(InferenceModel):
    text: str
    confidence: UnitInterval | None = None
    start_ms: NonNegativeInt
    end_ms: NonNegativeInt

    @model_validator(mode="after")
    def validate_time_range(self) -> AsrSegment:
        if self.end_ms <= self.start_ms:
            raise ValueError("end_ms must be greater than start_ms")
        return self


class AudioChunk(InferenceModel):
    request_id: RequestID
    sequence: NonNegativeInt
    data: bytes = Field(min_length=1)
    start_ms: NonNegativeInt
    end_ms: NonNegativeInt
    is_final: bool = False

    @field_validator("request_id", mode="before")
    @classmethod
    def strip_request_id(cls, value: object) -> object:
        return _normalize_request_id(value)

    @model_validator(mode="after")
    def validate_time_range(self) -> AudioChunk:
        if self.end_ms <= self.start_ms:
            raise ValueError("end_ms must be greater than start_ms")
        return self


class AsrChunkResult(InferenceModel):
    sequence: NonNegativeInt
    text: str
    confidence: UnitInterval | None = None
    start_ms: NonNegativeInt
    end_ms: NonNegativeInt
    is_final: bool = False

    @model_validator(mode="after")
    def validate_time_range(self) -> AsrChunkResult:
        if self.end_ms <= self.start_ms:
            raise ValueError("end_ms must be greater than start_ms")
        return self


class AsrRequest(InferenceModel):
    request_id: RequestID
    audio_bytes: bytes = Field(min_length=1)
    mime_type: AsrMimeType
    language: LanguageCode = "auto"
    sample_rate_hz: PositiveInt | None = None
    channels: PositiveInt | None = None

    @field_validator("request_id", mode="before")
    @classmethod
    def strip_request_id(cls, value: object) -> object:
        return _normalize_request_id(value)

    @field_validator("mime_type", mode="before")
    @classmethod
    def normalize_mime_type(cls, value: object) -> object:
        normalized = _normalize_token(value)
        aliases = {
            "audio/x-wav": "audio/wav",
            "audio/wave": "audio/wav",
            "audio/x-m4a": "audio/mp4",
            "audio/m4a": "audio/mp4",
        }
        return aliases.get(normalized, normalized) if isinstance(normalized, str) else normalized


class AsrResponse(InferenceModel):
    request_id: RequestID
    engine: str = Field(min_length=1)
    model: str | None = None
    device: str | None = None
    language: LanguageCode = "auto"
    text: str
    confidence: UnitInterval | None = None
    segments: tuple[AsrSegment, ...] = ()
    chunk_results: tuple[AsrChunkResult, ...] = ()
    audio_duration_ms: NonNegativeFloat | None = None
    inference_ms: NonNegativeFloat = 0.0

    @computed_field
    @property
    def empty(self) -> bool:
        return not self.text.strip() and not self.segments and not self.chunk_results
