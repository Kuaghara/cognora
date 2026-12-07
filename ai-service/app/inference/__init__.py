"""Public exports and adapter factories for Cognora stateless local inference."""

from __future__ import annotations

from .asr import SenseVoiceAdapter
from .errors import (
    EngineUnavailableError,
    InferenceCancelledError,
    InferenceError,
    InferenceErrorCode,
    InferenceExecutionError,
    InferenceOverloadError,
    InferenceTimeoutError,
    InvalidInputError,
)
from .executor import InferenceExecutor
from .math_layout import FormulaBox, FormulaRegion
from .math_ocr import MathOcrAdapter
from .models import (
    AsrChunk,
    AsrConfig,
    AsrEngine,
    AsrRequest,
    AsrResult,
    AsrSegment,
    AsrStreamMeta,
    FeatureEvent,
    FeatureEventKind,
    InferenceLimits,
    LlmChunk,
    LlmClient,
    LlmMessage,
    OcrConfig,
    OcrEngine,
    OcrLine,
    OcrPoint,
    OcrPolygon,
    OcrRequest,
    OcrResult,
    PhotoJudgeRequest,
    PhotoJudgeResult,
    PhotoSolveRequest,
    PhotoSolveResult,
    ReciteReviewRequest,
    ReciteReviewResult,
    TaskDeadline,
)
from .ocr import RapidOcrAdapter
from .workflows import InferenceWorkflows


def build_ocr_engine(cfg: OcrConfig, limits: InferenceLimits | None = None) -> OcrEngine:
    """Construct RapidOCR wrapped with MathOCR when a local math_model_dir is configured."""
    eff_limits = limits or InferenceLimits()
    base = RapidOcrAdapter(cfg=cfg, limits=eff_limits)
    if (cfg.math_model_dir or "").strip():
        return MathOcrAdapter(base_ocr=base, cfg=cfg, limits=eff_limits)
    return base


def build_asr_engine(cfg: AsrConfig, limits: InferenceLimits | None = None) -> AsrEngine:
    """Construct the configured local FunASR SenseVoice adapter."""
    eff_limits = limits or InferenceLimits()
    return SenseVoiceAdapter(cfg=cfg, limits=eff_limits)


__all__ = [
    "AsrChunk",
    "AsrConfig",
    "AsrEngine",
    "AsrRequest",
    "AsrResult",
    "AsrSegment",
    "AsrStreamMeta",
    "EngineUnavailableError",
    "FeatureEvent",
    "FeatureEventKind",
    "FormulaBox",
    "FormulaRegion",
    "InferenceCancelledError",
    "InferenceError",
    "InferenceErrorCode",
    "InferenceExecutionError",
    "InferenceExecutor",
    "InferenceLimits",
    "InferenceOverloadError",
    "InferenceTimeoutError",
    "InferenceWorkflows",
    "InvalidInputError",
    "LlmChunk",
    "LlmClient",
    "LlmMessage",
    "MathOcrAdapter",
    "OcrConfig",
    "OcrEngine",
    "OcrLine",
    "OcrPoint",
    "OcrPolygon",
    "OcrRequest",
    "OcrResult",
    "PhotoJudgeRequest",
    "PhotoJudgeResult",
    "PhotoSolveRequest",
    "PhotoSolveResult",
    "RapidOcrAdapter",
    "ReciteReviewRequest",
    "ReciteReviewResult",
    "SenseVoiceAdapter",
    "TaskDeadline",
    "build_asr_engine",
    "build_ocr_engine",
]
