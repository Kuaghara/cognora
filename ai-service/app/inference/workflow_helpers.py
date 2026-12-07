"""Prompt builders, JSON extraction, and rule fallback helpers for inference workflows."""

from __future__ import annotations

import json
import re
from datetime import UTC, datetime
from typing import Annotated

from pydantic import BaseModel, ConfigDict, Field

from .models import (
    FeatureEvent,
    FeatureEventKind,
    LlmMessage,
    PhotoJudgeRequest,
    ReciteReviewRequest,
    ReciteReviewResult,
)

ALLOWED_SOURCES = frozenset({"RULE", "SERVER_AI", "HYBRID"})
RECITE_MIN_SCORE = 85.0
RECITE_MAX_SCORE = 95.0
SERVER_AI = "SERVER_AI"
RULE_SOURCE = "RULE"

_FENCE_RE = re.compile(r"```(?:json)?\s*(.*?)```", re.DOTALL | re.IGNORECASE)


def _to_camel(name: str) -> str:
    head, *tail = name.split("_")
    return head + "".join(part.capitalize() for part in tail)


class _LlmOutput(BaseModel):
    model_config = ConfigDict(
        extra="forbid",
        frozen=True,
        populate_by_name=True,
        alias_generator=_to_camel,
    )


class SolveLlmOut(_LlmOutput):
    """Structured LLM schema for PhotoSolve."""

    answer: Annotated[str, Field(min_length=1)]
    analysis: Annotated[str, Field(min_length=1)]
    knowledge_tags: tuple[str, ...] = ()


class JudgeLlmOut(_LlmOutput):
    """Structured LLM schema for PhotoJudge."""

    is_correct: bool
    score: Annotated[float, Field(ge=0.0, le=100.0, allow_inf_nan=False)]
    error_type: str = "NONE"
    explanation: Annotated[str, Field(min_length=1)]
    analysis: Annotated[str, Field(min_length=1)]
    knowledge_tags: tuple[str, ...] = ()


class ReciteLlmOut(_LlmOutput):
    """Structured LLM schema for ReciteReview."""

    suggestion: Annotated[str, Field(min_length=1)]
    suggestion_source: str = SERVER_AI
    missing_words: tuple[str, ...] = ()
    wrong_words: tuple[str, ...] = ()
    low_confidence_words: tuple[str, ...] = ()


def utc_now() -> datetime:
    """Return current timezone-aware UTC datetime."""
    return datetime.now(UTC)


def fmt_utc(dt: datetime) -> str:
    """Format a datetime as UTC RFC3339 string with Z suffix."""
    utc = dt.replace(tzinfo=UTC) if dt.tzinfo is None else dt.astimezone(UTC)
    return utc.isoformat().replace("+00:00", "Z")


def extract_json_object(raw: str) -> str:
    """Strip whitespace and extract the first fenced block or outermost JSON object."""
    text = raw.strip()
    if not text:
        raise ValueError("empty json payload")
    fence = _FENCE_RE.search(text)
    if fence is not None:
        inner = fence.group(1).strip()
        if inner:
            text = inner
    start = text.find("{")
    if start == -1:
        raise ValueError("no json object found")
    end = _find_matching_brace(text, start)
    if end == -1:
        raise ValueError("unclosed json object")
    return text[start : end + 1]


def _find_matching_brace(text: str, start: int) -> int:
    depth = 0
    in_str = False
    esc = False
    for idx in range(start, len(text)):
        ch = text[idx]
        if esc:
            esc = False
            continue
        if ch == "\\" and in_str:
            esc = True
            continue
        if ch == '"':
            in_str = not in_str
            continue
        if in_str:
            continue
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return idx
    return -1


def parse_comp_words(
    comp_json: str,
) -> tuple[tuple[str, ...], tuple[str, ...], tuple[str, ...]]:
    """Extract missing, wrong, and low-confidence word tuples from comparison_json."""
    try:
        data = json.loads(comp_json or "{}")
    except ValueError:
        return (), (), ()
    if not isinstance(data, dict):
        return (), (), ()

    def _words(*keys: str) -> tuple[str, ...]:
        for key in keys:
            val = data.get(key)
            if isinstance(val, list):
                return tuple(str(item).strip() for item in val if str(item).strip())
        return ()

    return (
        _words("missingWords", "missing_words"),
        _words("wrongWords", "wrong_words"),
        _words("lowConfidenceWords", "low_confidence_words"),
    )


def rule_recite_result(req: ReciteReviewRequest) -> ReciteReviewResult:
    """Build deterministic RULE suggestion when score is outside [85, 95)."""
    missing, wrong, low_conf = parse_comp_words(req.comparison_json)
    if req.deterministic_score >= RECITE_MAX_SCORE:
        msg = "Recitation accuracy is high; keep reinforcing memory with spaced review."
    elif missing or wrong:
        parts = []
        if missing:
            parts.append(f"omitted: {', '.join(missing[:5])}")
        if wrong:
            parts.append(f"misread: {', '.join(wrong[:5])}")
        msg = f"Focus on weak phrases ({'; '.join(parts)}) and recite again."
    else:
        msg = "Review the target passage sentence by sentence and practice again."
    return ReciteReviewResult(
        suggestion=msg,
        suggestion_source=RULE_SOURCE,
        missing_words=missing,
        wrong_words=wrong,
        low_confidence_words=low_conf,
    )


def make_evt(
    req_id: str,
    seq: int,
    kind: FeatureEventKind,
    *,
    stage: str = "",
    field: str = "",
    delta: str = "",
) -> FeatureEvent:
    """Construct a standard FeatureEvent."""
    return FeatureEvent(
        event=kind,
        request_id=req_id,
        seq=seq,
        stage=stage,
        field=field,
        delta=delta,
    )


def final_evt(req_id: str, seq: int, result_json: str) -> FeatureEvent:
    """Construct a final structured-result FeatureEvent."""
    return FeatureEvent(
        event=FeatureEventKind.FINAL,
        request_id=req_id,
        seq=seq,
        field="result",
        result_json=result_json,
    )


def err_evt(req_id: str, seq: int, code: str, msg: str) -> FeatureEvent:
    """Construct a terminal error FeatureEvent with a safe message."""
    return FeatureEvent(
        event=FeatureEventKind.ERROR,
        request_id=req_id,
        seq=seq,
        error_code=code,
        error_message=msg,
    )


def retry_prompt(exc: Exception) -> str:
    """Build a concise validation-error retry instruction for JSON mode."""
    detail = str(exc)[:300]
    return (
        f"Your previous json response failed validation ({detail}). "
        "Return ONLY one valid json object matching the required schema."
    )


def solve_messages(question: str) -> list[LlmMessage]:
    """Build PhotoSolve prompt messages with explicit json schema example."""
    sys_msg = (
        "You are a Cognora study tutor. Solve the question accurately and return ONLY one "
        'valid json object with exact keys: {"answer": "string", "analysis": "string", '
        '"knowledgeTags": ["string"]}. Do not output markdown fences or extra text.'
    )
    return [
        LlmMessage(role="system", content=sys_msg),
        LlmMessage(role="user", content=f"Question:\n{question}"),
    ]


def judge_messages(req: PhotoJudgeRequest, answer_text: str) -> list[LlmMessage]:
    """Build PhotoJudge prompt messages using Go-supplied reference fields."""
    sys_msg = (
        "You are a Cognora grading tutor. Compare the student answer with the reference "
        "solution and return ONLY one valid json object with exact keys: "
        '{"isCorrect": true, "score": 95, "errorType": "NONE", "explanation": "string", '
        '"analysis": "string", "knowledgeTags": ["string"]}.'
    )
    user_msg = (
        f"Question:\n{req.question_text}\n\n"
        f"Reference Answer:\n{req.reference_answer}\n\n"
        f"Reference Analysis:\n{req.reference_analysis}\n\n"
        f"Student Answer:\n{answer_text}"
    )
    return [
        LlmMessage(role="system", content=sys_msg),
        LlmMessage(role="user", content=user_msg),
    ]


def recite_messages(req: ReciteReviewRequest) -> list[LlmMessage]:
    """Build ReciteReview semantic review prompt messages."""
    sys_msg = (
        "You are a Cognora recitation reviewer. Provide concise semantic feedback without "
        "changing the deterministic score. Return ONLY one valid json object with exact keys: "
        '{"suggestion": "string", "suggestionSource": "SERVER_AI", "missingWords": [], '
        '"wrongWords": [], "lowConfidenceWords": []}.'
    )
    user_msg = (
        f"Target Text:\n{req.target_text}\n\n"
        f"ASR Text (confidence={req.asr_confidence:.2f}):\n{req.asr_text}\n\n"
        f"Deterministic Score: {req.deterministic_score:.2f}\n"
        f"Comparison JSON: {req.comparison_json}"
    )
    return [
        LlmMessage(role="system", content=sys_msg),
        LlmMessage(role="user", content=user_msg),
    ]
