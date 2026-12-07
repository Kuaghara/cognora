"""Dual-guarantee structured JSON extraction and 1-retry Pydantic validation."""

from __future__ import annotations

import json
import logging
import re

from pydantic import BaseModel, ValidationError

from app.harness.errors import SchemaOutputError
from app.providers.types import ChatMsg, ChatProvider, ChatRequest, MessageRole, TokenUsage

_LOG = logging.getLogger(__name__)
_FENCE_RE = re.compile(r"```(?:json)?\s*([\s\S]*?)```", re.IGNORECASE)


def extract_json_text(raw: str) -> str:
    """Strip whitespace, unwrap fenced code block or outermost JSON object."""
    text = raw.strip()
    if not text:
        raise SchemaOutputError("model returned empty JSON output")
    fenced = _FENCE_RE.search(text)
    if fenced is not None:
        inner = fenced.group(1).strip()
        if not inner:
            raise SchemaOutputError("model returned empty fenced JSON block")
        text = inner
    if _is_valid_json(text):
        return text
    extracted = _find_outer_object(text)
    if extracted is not None and _is_valid_json(extracted):
        return extracted
    raise SchemaOutputError("could not locate valid JSON object in model output")


async def generate_structured[T: BaseModel](
    provider: ChatProvider,
    req: ChatRequest,
    model_cls: type[T],
    *,
    max_retries: int = 1,
) -> tuple[T, TokenUsage]:
    """Request JSON output with json_object mode, strict Pydantic check, and 1 retry."""
    msgs = list(req.messages)
    total_usage = TokenUsage()
    for attempt in range(max_retries + 1):
        call_req = ChatRequest(
            messages=tuple(msgs),
            tools=(),
            model=req.model,
            temperature=req.temperature,
            max_tokens=req.max_tokens,
            json_mode=True,
            user_id=req.user_id,
            thinking=req.thinking,
            reasoning_effort=req.reasoning_effort,
        )
        resp = await provider.generate(call_req)
        total_usage = total_usage.add(resp.usage)
        try:
            clean = extract_json_text(resp.content)
            parsed = json.loads(clean)
            return model_cls.model_validate(parsed), total_usage
        except (SchemaOutputError, json.JSONDecodeError, ValidationError) as exc:
            _LOG.warning(
                "structured json validation failed",
                exc_info=True,
                extra={"attempt": attempt + 1, "model_cls": model_cls.__name__},
            )
            if attempt >= max_retries:
                raise SchemaOutputError("AI output failed schema validation") from exc
            feedback = _format_feedback(exc)
            msgs.append(ChatMsg(role=MessageRole.ASSISTANT, content=resp.content or ""))
            msgs.append(
                ChatMsg(
                    role=MessageRole.USER,
                    content=f"Your JSON output failed validation: {feedback}. Return valid JSON.",
                )
            )
    raise SchemaOutputError("AI output failed schema validation")


def _is_valid_json(text: str) -> bool:
    try:
        json.loads(text)
    except json.JSONDecodeError:
        return False
    return True


def _find_outer_object(text: str) -> str | None:
    start = text.find("{")
    if start < 0:
        return None
    depth = 0
    in_str = False
    escaped = False
    for idx in range(start, len(text)):
        ch = text[idx]
        if in_str:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[start : idx + 1]
    return None


def _format_feedback(exc: Exception) -> str:
    if isinstance(exc, ValidationError):
        parts = [
            f"{'.'.join(str(p) for p in err['loc'])}: {err['msg']}" for err in exc.errors()[:5]
        ]
        return "; ".join(parts)
    if isinstance(exc, json.JSONDecodeError):
        return f"JSON syntax error at pos {exc.pos}"
    return "empty or non-JSON response"
