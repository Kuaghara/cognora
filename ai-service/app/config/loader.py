"""YAML configuration loading and ${ENV} resolution for ai-service."""

from __future__ import annotations

import os
from collections.abc import Mapping
from pathlib import Path
from typing import Any

import yaml
from pydantic import ValidationError

from app.config.models import AiServiceConfig, AppSettings, SharedConfig
from app.util.env import resolve_env_refs

MIN_SECRET_BYTES = 32
_SHARED_KEYS = frozenset({"grpc", "internal_auth", "request_timeout", "stream_idle_timeout"})


class ConfigError(RuntimeError):
    """Raised when configuration cannot be loaded or fails validation."""


def _default_config_path() -> Path:
    candidates = (
        Path(__file__).resolve().parents[3] / "config" / "app.yaml",
        Path("/app/config/app.yaml"),
        Path("config/app.yaml"),
    )
    for path in candidates:
        if path.exists():
            return path
    return candidates[0]


def _resolve_tree(node: Any, env: Mapping[str, str]) -> Any:
    if isinstance(node, str):
        return resolve_env_refs(node, env=env, strict=False)
    if isinstance(node, list):
        return [_resolve_tree(item, env) for item in node]
    if isinstance(node, dict):
        return {k: _resolve_tree(v, env) for k, v in node.items()}
    return node


def _read_yaml(path: Path) -> dict[str, Any]:
    if not path.exists():
        raise ConfigError(f"config file not found: {path}")
    try:
        raw = yaml.safe_load(path.read_text(encoding="utf-8"))
    except (OSError, yaml.YAMLError) as exc:
        raise ConfigError(f"failed to read config file {path}: {exc}") from exc
    if not isinstance(raw, dict):
        raise ConfigError("config root must be a YAML mapping")
    return raw


def load_settings(
    config_path: Path | str | None = None,
    profile: str | None = None,
    env: Mapping[str, str] | None = None,
    *,
    require_auth_secret: bool = False,
) -> AppSettings:
    """Load and validate AppSettings from config/app.yaml and environment."""
    source = os.environ if env is None else env
    path_raw = config_path or source.get("APP_CONFIG_FILE")
    path = Path(path_raw) if path_raw else _default_config_path()
    doc = _read_yaml(path)

    active = (profile or source.get("APP_PROFILE") or str(doc.get("app_profile", "local"))).strip()
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or active not in profiles:
        raise ConfigError(f"profile '{active}' not found in {path}")
    prof_doc = profiles[active]
    if not isinstance(prof_doc, dict) or "ai_service" not in prof_doc:
        raise ConfigError(f"profile '{active}' missing ai_service section")

    raw_shared = doc.get("shared") or {}
    if not isinstance(raw_shared, dict):
        raise ConfigError("shared section must be a mapping")
    shared_subset = {k: v for k, v in raw_shared.items() if k in _SHARED_KEYS}

    ai_raw = _resolve_tree(prof_doc["ai_service"], source)
    shared_raw = _resolve_tree(shared_subset, source)
    secret = source.get("INTERNAL_AUTH_SIGNING_KEY", "").strip()
    if require_auth_secret and len(secret.encode("utf-8")) < MIN_SECRET_BYTES:
        raise ConfigError(f"INTERNAL_AUTH_SIGNING_KEY must be at least {MIN_SECRET_BYTES} bytes")
    if secret and len(secret.encode("utf-8")) < MIN_SECRET_BYTES:
        raise ConfigError(f"INTERNAL_AUTH_SIGNING_KEY must be at least {MIN_SECRET_BYTES} bytes")
    fake_flag = source.get("COGNORA_FAKE_MODE", "").strip().lower() in {"1", "true", "yes"}

    try:
        ai_cfg = AiServiceConfig.model_validate(ai_raw)
        shared_cfg = SharedConfig.model_validate(shared_raw)
    except ValidationError as exc:
        raise ConfigError(f"invalid ai-service configuration: {exc}") from exc

    return AppSettings(
        profile=active,
        ai_service=ai_cfg,
        shared=shared_cfg,
        internal_auth_secret=secret,
        fake_mode=fake_flag,
    )
