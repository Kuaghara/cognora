"""Final-output schema validation independent from provider implementations."""

from __future__ import annotations

import json
import re
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from app.harness.errors import HarnessExecutionError

_FENCED_JSON = re.compile(r"^```(?:json)?\s*(?P<body>.*?)\s*```$", re.DOTALL | re.IGNORECASE)


class TextOutput(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    content: str = Field(min_length=1)


def validate_model_output[T: BaseModel](
    raw_output: str,
    *,
    schema: type[T] | None,
    response_format: Literal["text", "json"],
) -> T | TextOutput:
    if schema is None:
        content = raw_output.strip()
        if not content:
            raise HarnessExecutionError("OUTPUT_EMPTY", "model returned an empty response")
        return TextOutput(content=content)
    if response_format != "json":
        raise HarnessExecutionError(
            "OUTPUT_SCHEMA_INVALID",
            "a structured output schema requires json response format",
        )

    candidate = _extract_json(raw_output)
    try:
        return schema.model_validate_json(candidate)
    except (ValidationError, ValueError, json.JSONDecodeError) as exc:
        raise HarnessExecutionError(
            "OUTPUT_SCHEMA_INVALID",
            "model output did not match the required schema",
        ) from exc


def _extract_json(raw_output: str) -> str:
    text = raw_output.strip()
    match = _FENCED_JSON.fullmatch(text)
    if match is not None:
        return match.group("body").strip()
    return text
