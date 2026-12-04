"""Centralized environment variable lookup and placeholder resolution."""

from __future__ import annotations

import os
import re
from collections.abc import Mapping

_ENV_REF_RE = re.compile(r"\$\{([A-Z0-9_]+)\}")


class EnvError(RuntimeError):
    """Raised when a required environment variable is missing or invalid."""


def get_env(
    name: str,
    default: str | None = None,
    env: Mapping[str, str] | None = None,
) -> str | None:
    """Read an optional environment variable safely."""
    source = os.environ if env is None else env
    raw = source.get(name)
    if raw is None:
        return default
    return raw


def require_env(name: str, env: Mapping[str, str] | None = None) -> str:
    """Read a required non-empty environment variable."""
    raw = get_env(name, env=env)
    if raw is None or not raw.strip():
        raise EnvError(f"missing required environment variable: {name}")
    return raw.strip()


def resolve_env_refs(
    value: str,
    env: Mapping[str, str] | None = None,
    *,
    strict: bool = False,
) -> str:
    """Replace ${VAR} placeholders in a string from env."""
    source = os.environ if env is None else env

    def _replace(match: re.Match[str]) -> str:
        key = match.group(1)
        resolved = source.get(key)
        if resolved is None:
            if strict:
                raise EnvError(f"missing environment variable referenced by config: {key}")
            return ""
        return resolved

    return _ENV_REF_RE.sub(_replace, value)
