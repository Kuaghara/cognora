"""Environment references used by the YAML configuration."""

from __future__ import annotations

import os
import re
from collections.abc import Mapping

ENV_NAME_PATTERN = re.compile(r"^[A-Z][A-Z0-9_]*$")
ENV_REFERENCE_PATTERN = re.compile(r"^\$\{(?P<name>[A-Z][A-Z0-9_]*)\}$")


class EnvironmentVariableError(RuntimeError):
    """An explicitly required runtime secret is absent or invalid."""


def validate_env_name(value: object) -> str:
    if not isinstance(value, str) or ENV_NAME_PATTERN.fullmatch(value) is None:
        raise ValueError(
            "environment variable name must use uppercase letters, digits and underscores"
        )
    return value


def env_reference_name(value: object) -> str:
    if not isinstance(value, str):
        raise ValueError("environment reference must be a string")
    match = ENV_REFERENCE_PATTERN.fullmatch(value.strip())
    if match is None:
        raise ValueError("value must use the ${ENV_VAR} form")
    return match.group("name")


def require_environment_variable(
    name: str,
    *,
    environ: Mapping[str, str] | None = None,
) -> str:
    """Resolve a secret only when a concrete component needs it."""

    validate_env_name(name)
    source = os.environ if environ is None else environ
    value = source.get(name)
    if value is None or not value.strip():
        raise EnvironmentVariableError(f"required environment variable {name} is not set")
    return value


def resolve_optional_environment_reference(
    value: str | None,
    *,
    environ: Mapping[str, str] | None = None,
) -> str | None:
    """Resolve an optional literal or ${ENV_VAR} path/value reference."""

    if value is None or not value.strip():
        return None
    match = ENV_REFERENCE_PATTERN.fullmatch(value.strip())
    if match is None:
        return value.strip()
    source = os.environ if environ is None else environ
    resolved = source.get(match.group("name"))
    return resolved.strip() if resolved is not None and resolved.strip() else None
