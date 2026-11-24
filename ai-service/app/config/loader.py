"""Load ai-service and shared settings from the repository YAML file."""

from __future__ import annotations

import os
from collections.abc import Mapping
from pathlib import Path
from typing import Any

import yaml
from pydantic import ValidationError

from app.config.models import AiServiceSettings, Settings, SharedSettings

DEFAULT_CONFIG_PATH = Path(__file__).resolve().parents[3] / "config" / "app.yaml"


class ConfigError(RuntimeError):
    """Configuration is absent, malformed, or selected incorrectly."""


def default_config_path() -> Path:
    return DEFAULT_CONFIG_PATH


def load_settings(
    *,
    config_path: str | Path | None = None,
    profile: str | None = None,
    environ: Mapping[str, str] | None = None,
) -> Settings:
    """Load one profile while validating only the ai-service and shared sections."""

    environment = os.environ if environ is None else environ
    if config_path is not None:
        path = Path(config_path)
    else:
        env_config_file = environment.get("APP_CONFIG_FILE", "").strip()
        path = Path(env_config_file) if env_config_file else default_config_path()

    try:
        raw = yaml.safe_load(path.read_text(encoding="utf-8"))
    except FileNotFoundError as exc:
        raise ConfigError(f"configuration file not found: {path}") from exc
    except OSError as exc:
        raise ConfigError(f"cannot read configuration file {path}: {exc.strerror or exc}") from exc
    except yaml.YAMLError as exc:
        raise ConfigError(f"configuration file is not valid YAML: {path}") from exc

    if not isinstance(raw, dict):
        raise ConfigError("configuration root must be a mapping")

    selected_profile = _select_profile(raw=raw, profile=profile, environ=environment)
    profiles = raw.get("profiles")
    if not isinstance(profiles, dict):
        raise ConfigError("configuration must contain a profiles mapping")

    profile_data = profiles.get(selected_profile)
    if not isinstance(profile_data, dict):
        raise ConfigError(f"profile '{selected_profile}' is not configured")

    ai_service_data = profile_data.get("ai_service")
    shared_data = raw.get("shared")
    if not isinstance(ai_service_data, dict):
        raise ConfigError(f"profile '{selected_profile}' is missing ai_service")
    if not isinstance(shared_data, dict):
        raise ConfigError("configuration is missing shared")

    try:
        ai_service = AiServiceSettings.model_validate(ai_service_data)
        shared = SharedSettings.model_validate(shared_data)
    except ValidationError as exc:
        details = _validation_details(exc)
        raise ConfigError(f"invalid ai-service configuration: {details}") from exc

    return Settings(profile=selected_profile, ai_service=ai_service, shared=shared)


def _select_profile(
    *,
    raw: Mapping[str, Any],
    profile: str | None,
    environ: Mapping[str, str],
) -> str:
    default_profile = raw.get("app_profile")
    environment_profile = environ.get("APP_PROFILE")
    selected = profile if profile is not None else environment_profile

    if selected is None:
        selected = default_profile
    if not isinstance(selected, str) or not selected.strip():
        raise ConfigError("app_profile or APP_PROFILE must be a non-empty string")
    if selected != selected.strip() or any(character.isspace() for character in selected):
        raise ConfigError("APP_PROFILE must not contain whitespace")

    profiles = raw.get("profiles")
    if not isinstance(profiles, dict) or selected not in profiles:
        raise ConfigError(f"profile '{selected}' does not exist")

    return selected


def _validation_details(error: ValidationError) -> str:
    parts: list[str] = []
    for item in error.errors(include_input=False, include_url=False):
        location = ".".join(str(component) for component in item["loc"])
        parts.append(f"{location}: {item['msg']}")
    return "; ".join(parts)
