from __future__ import annotations

from copy import deepcopy
from pathlib import Path

import pytest
import yaml
from app.config import ConfigError, load_settings
from app.util.duration import parse_duration
from app.util.env import EnvironmentVariableError, require_environment_variable

REPOSITORY_ROOT = Path(__file__).resolve().parents[3]
CONFIG_PATH = REPOSITORY_ROOT / "config" / "app.yaml"


def _config_payload() -> dict[str, object]:
    payload = yaml.safe_load(CONFIG_PATH.read_text(encoding="utf-8"))
    assert isinstance(payload, dict)
    return payload


def _write_payload(tmp_path: Path, payload: dict[str, object]) -> Path:
    path = tmp_path / "app.yaml"
    path.write_text(yaml.safe_dump(payload, allow_unicode=True), encoding="utf-8")
    return path


def test_loads_repository_config_and_selected_profile() -> None:
    settings = load_settings(config_path=CONFIG_PATH, environ={"APP_PROFILE": "local"})

    assert settings.profile == "local"
    assert settings.ai_service.grpc_addr == "127.0.0.1:9090"
    assert settings.ai_service.health_addr == "127.0.0.1:9091"
    assert settings.ai_service.database_dsn_env == "AI_DB_DSN"
    assert settings.ai_service.internal_auth.identity == "ai-service"
    assert settings.ai_service.internal_auth.peer_identity == "business-api"
    assert settings.ai_service.internal_auth.peer_server_name == "business-api"
    assert settings.ai_service.llm.providers["deepseek"].api_key_env == "DEEPSEEK_API_KEY"
    budget = settings.ai_service.llm.budget
    assert budget.input_token_budget == 24576
    assert budget.summary_max_tokens == 1024
    assert budget.summary_trigger_message_count == 20
    assert budget.summary_trigger_input_ratio == 0.60
    assert budget.summary_keep_recent_messages == 10
    assert settings.ai_service.redis.run_ttl.total_seconds() == 3600
    assert settings.shared.request_timeout.total_seconds() == 30


def test_app_profile_environment_overrides_yaml_default() -> None:
    payload = _config_payload()
    assert payload["app_profile"] == "docker"

    settings = load_settings(config_path=CONFIG_PATH, environ={"APP_PROFILE": "local"})

    assert settings.profile == "local"


def test_yaml_default_profile_is_used_without_environment_override() -> None:
    settings = load_settings(config_path=CONFIG_PATH, environ={})

    assert settings.profile == "docker"


def test_explicit_profile_takes_precedence_over_environment() -> None:
    settings = load_settings(
        config_path=CONFIG_PATH,
        profile="local",
        environ={"APP_PROFILE": "docker"},
    )

    assert settings.profile == "local"


def test_unknown_profile_fails_clearly() -> None:
    with pytest.raises(ConfigError, match="profile 'missing' does not exist"):
        load_settings(config_path=CONFIG_PATH, environ={"APP_PROFILE": "missing"})


def test_missing_config_file_fails_clearly(tmp_path: Path) -> None:
    with pytest.raises(ConfigError, match="configuration file not found"):
        load_settings(config_path=tmp_path / "missing.yaml", environ={})


def test_missing_ai_service_section_fails(tmp_path: Path) -> None:
    payload = _config_payload()
    del payload["profiles"]["local"]["ai_service"]  # type: ignore[index]
    path = _write_payload(tmp_path, payload)

    with pytest.raises(ConfigError, match="missing ai_service"):
        load_settings(config_path=path, profile="local", environ={})


def test_invalid_port_fails_validation(tmp_path: Path) -> None:
    payload = _config_payload()
    payload["profiles"]["local"]["ai_service"]["grpc_addr"] = "127.0.0.1:not-a-port"  # type: ignore[index]
    path = _write_payload(tmp_path, payload)

    with pytest.raises(ConfigError, match="grpc_addr"):
        load_settings(config_path=path, profile="local", environ={})


def test_invalid_provider_url_fails_validation(tmp_path: Path) -> None:
    payload = _config_payload()
    payload["profiles"]["local"]["ai_service"]["llm"]["providers"]["deepseek"]["base_url"] = (
        "ftp://invalid"  # type: ignore[index]
    )
    path = _write_payload(tmp_path, payload)

    with pytest.raises(ConfigError, match="base_url"):
        load_settings(config_path=path, profile="local", environ={})


def test_duplicate_listener_ports_fail_validation(tmp_path: Path) -> None:
    payload = _config_payload()
    payload["profiles"]["local"]["ai_service"]["health_addr"] = "127.0.0.1:9090"  # type: ignore[index]
    path = _write_payload(tmp_path, payload)

    with pytest.raises(ConfigError, match="different ports"):
        load_settings(config_path=path, profile="local", environ={})


def test_hardcoded_provider_key_is_rejected(tmp_path: Path) -> None:
    payload = _config_payload()
    payload["profiles"]["local"]["ai_service"]["llm"]["providers"]["deepseek"]["api_key"] = (
        "sk-secret"  # type: ignore[index]
    )
    path = _write_payload(tmp_path, payload)

    with pytest.raises(ConfigError, match="api_key"):
        load_settings(config_path=path, profile="local", environ={})


def test_inactive_provider_is_rejected(tmp_path: Path) -> None:
    payload = deepcopy(_config_payload())
    payload["profiles"]["local"]["ai_service"]["llm"]["active_provider"] = "missing"  # type: ignore[index]
    path = _write_payload(tmp_path, payload)

    with pytest.raises(ConfigError, match="active_provider"):
        load_settings(config_path=path, profile="local", environ={})


def test_missing_runtime_secret_is_resolved_lazily_without_leaking_value() -> None:
    with pytest.raises(EnvironmentVariableError, match="DEEPSEEK_API_KEY"):
        require_environment_variable("DEEPSEEK_API_KEY", environ={})

    assert (
        require_environment_variable(
            "DEEPSEEK_API_KEY", environ={"DEEPSEEK_API_KEY": "test-only-value"}
        )
        == "test-only-value"
    )


def test_duration_validation() -> None:
    assert parse_duration("60s").total_seconds() == 60
    assert parse_duration("30m").total_seconds() == 1800
    assert parse_duration("90d").total_seconds() == 7_776_000

    with pytest.raises(ValueError, match="greater than zero"):
        parse_duration("0s")
