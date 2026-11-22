"""Strict JSON serialization helpers shared by TTL stores."""

from __future__ import annotations

import json
from collections.abc import Mapping
from typing import Any

from app.redis_state.errors import RedisStateCorruptError, RedisStateValidationError


def dump_mapping(value: Mapping[str, Any], *, object_name: str) -> str:
    if not isinstance(value, Mapping):
        raise RedisStateValidationError(f"{object_name} must be a JSON object")
    try:
        return json.dumps(
            dict(value),
            ensure_ascii=False,
            allow_nan=False,
            separators=(",", ":"),
            sort_keys=True,
        )
    except (TypeError, ValueError) as exc:
        raise RedisStateValidationError(f"{object_name} must contain only JSON values") from exc


def load_mapping(raw: str, *, object_name: str) -> dict[str, Any]:
    try:
        value = json.loads(raw)
    except (TypeError, json.JSONDecodeError) as exc:
        raise RedisStateCorruptError(f"stored {object_name} is not valid JSON") from exc
    if not isinstance(value, dict):
        raise RedisStateCorruptError(f"stored {object_name} must be a JSON object")
    return value
