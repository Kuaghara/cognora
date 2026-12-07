"""Tests for app/config loading and app/util foundation modules."""

from __future__ import annotations

import json
import logging
from pathlib import Path

import pytest
from app.config import ConfigError, load_settings
from app.util import (
    JsonFormatter,
    bind_log_context,
    hash_json,
    hash_user_id,
    new_id,
    parse_duration,
    resolve_env_refs,
    today_str,
    utc_iso,
)

REPO_ROOT = Path(__file__).resolve().parents[2]
APP_YAML = REPO_ROOT / "config" / "app.yaml"


def test_load_settings_local_and_docker_profiles() -> None:
    secret = "a" * 32
    env = {
        "DEEPSEEK_API_KEY": "sk-test-deepseek",
        "INTERNAL_AUTH_SIGNING_KEY": secret,
        "MTLS_CERT_PATH": "/app/config/certs/ai-service.crt",
        "MTLS_KEY_PATH": "/app/config/certs/ai-service.key",
        "MTLS_CA_CERT_PATH": "/app/config/certs/dev-ca.crt",
    }
    local = load_settings(APP_YAML, profile="local", env=env, require_auth_secret=True)
    assert local.profile == "local"
    assert local.ai_service.harness.event_bus_max_size == 256
    assert local.ai_service.llm.active_provider == "deepseek"
    assert local.ai_service.llm.budget.context_window_tokens == 32768
    assert local.ai_service.llm.budget.thinking_max_tokens == 8192
    assert local.ai_service.llm.budget.max_tool_loops == 4
    ds = local.ai_service.llm.providers["deepseek"]
    assert ds.model == "deepseek-flash"
    assert ds.pro_model == "deepseek-flash"
    assert ds.reasoning_effort == "medium"
    assert ds.api_key == "sk-test-deepseek"
    assert local.shared.grpc.max_recv_msg_bytes == 12 * 1024 * 1024
    assert local.shared.grpc.max_send_msg_bytes == 12 * 1024 * 1024
    assert local.shared.internal_auth.clock_skew_seconds == 30
    assert local.shared.internal_auth.delegated_ttl_seconds == 300

    docker = load_settings(APP_YAML, profile="docker", env=env)
    assert docker.profile == "docker"
    assert docker.ai_service.grpc_addr == "0.0.0.0:9090"
    assert docker.ai_service.business_api_grpc_url == "business-api:9092"
    assert docker.ai_service.llm.budget.thinking_max_tokens == 8192
    docker_ds = docker.ai_service.llm.providers["deepseek"]
    assert docker_ds.model == "deepseek-flash"
    assert docker_ds.pro_model == "deepseek-flash"
    assert docker_ds.reasoning_effort == "medium"


def test_load_settings_rejects_short_secret_and_unknown_fields(tmp_path: Path) -> None:
    with pytest.raises(ConfigError):
        load_settings(APP_YAML, profile="local", env={"INTERNAL_AUTH_SIGNING_KEY": "short"})

    bad_yaml = tmp_path / "bad.yaml"
    bad_yaml.write_text(
        """
app_profile: local
profiles:
  local:
    ai_service:
      grpc_addr: "127.0.0.1:9090"
      health_addr: "127.0.0.1:9091"
      business_api_grpc_url: "127.0.0.1:9092"
      unexpected_legacy_redis_url: "redis://localhost"
      internal_auth:
        identity: "ai-service"
        peer_identity: "business-api"
        peer_server_name: "business-api"
      llm:
        active_provider: "deepseek"
        providers:
          deepseek:
            protocol: "openai_compatible"
            base_url: "https://api.deepseek.com"
            model: "deepseek-flash"
shared: {}
""",
        encoding="utf-8",
    )
    with pytest.raises(ConfigError):
        load_settings(bad_yaml, profile="local", env={})

    bad_effort = tmp_path / "bad_effort.yaml"
    bad_effort.write_text(
        """
app_profile: local
profiles:
  local:
    ai_service:
      grpc_addr: "127.0.0.1:9090"
      health_addr: "127.0.0.1:9091"
      business_api_grpc_url: "127.0.0.1:9092"
      internal_auth:
        identity: "ai-service"
        peer_identity: "business-api"
        peer_server_name: "business-api"
      llm:
        active_provider: "deepseek"
        providers:
          deepseek:
            protocol: "openai_compatible"
            base_url: "https://api.deepseek.com"
            model: "deepseek-flash"
            reasoning_effort: "ultra"
shared: {}
""",
        encoding="utf-8",
    )
    with pytest.raises(ConfigError):
        load_settings(bad_effort, profile="local", env={})


def test_util_clock_ids_env_and_json_logging() -> None:
    assert parse_duration("40ms") == pytest.approx(0.04)
    assert parse_duration("5s") == 5.0
    assert parse_duration("30m") == 1800.0
    assert parse_duration("2h") == 7200.0
    assert parse_duration("1d") == 86400.0
    assert len(today_str()) == 10
    assert utc_iso().endswith("Z")
    assert new_id("run").startswith("run-")
    assert hash_user_id("usr_123") == hash_user_id("usr_123")
    assert "usr_123" not in hash_user_id("usr_123")
    assert hash_json({"b": 1, "a": 2}) == hash_json({"a": 2, "b": 1})
    assert resolve_env_refs("k=${FOO}", env={"FOO": "bar"}) == "k=bar"
    assert resolve_env_refs("k=${MISSING}", env={}) == "k="

    fmt = JsonFormatter()
    with bind_log_context(request_id="req-1", run_id="run-2", conversation_id="conv-3"):
        rec = logging.LogRecord("cognora.test", logging.INFO, __file__, 1, "hello", (), None)
        rec.api_key = "sk-secret"
        rec.latency_ms = 12.5
        parsed = json.loads(fmt.format(rec))
    assert parsed["request_id"] == "req-1"
    assert parsed["run_id"] == "run-2"
    assert parsed["conversation_id"] == "conv-3"
    assert parsed["api_key"] == "[REDACTED]"
    assert parsed["latency_ms"] == 12.5
