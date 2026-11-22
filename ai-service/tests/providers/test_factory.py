from __future__ import annotations

import asyncio
from pathlib import Path

import pytest
from app.config import load_settings
from app.providers import FakeChatModel, ProviderConfigurationError, ProviderFactory

CONFIG_PATH = Path(__file__).resolve().parents[3] / "config" / "app.yaml"


def _llm_settings():
    return load_settings(config_path=CONFIG_PATH, profile="local", environ={}).ai_service.llm


def test_factory_builds_all_configured_protocols_from_config_only() -> None:
    captured: list[tuple[str, dict[str, object]]] = []

    def openai_builder(**kwargs):
        captured.append(("openai", kwargs))
        return object()

    def anthropic_builder(**kwargs):
        captured.append(("anthropic", kwargs))
        return object()

    factory = ProviderFactory(
        _llm_settings(),
        environ={
            "DEEPSEEK_API_KEY": "deepseek-test-key",
            "ANTHROPIC_API_KEY": "anthropic-test-key",
        },
        builders={
            "openai_compatible": openai_builder,
            "anthropic": anthropic_builder,
        },
    )

    factory.create()
    factory.create("claude")

    assert captured[0][0] == "openai"
    assert captured[0][1]["base_url"] == "https://api.deepseek.com"
    assert captured[0][1]["model"] == "deepseek-chat"
    assert captured[0][1]["max_retries"] == 0
    assert captured[1][0] == "anthropic"
    assert captured[1][1]["base_url"] == "https://api.anthropic.com"
    assert captured[1][1]["model"] == "claude-sonnet-4-5"


def test_missing_key_is_lazy_and_uses_safe_provider_error() -> None:
    settings = _llm_settings()
    factory = ProviderFactory(settings, environ={}, builders={"openai_compatible": object})

    with pytest.raises(ProviderConfigurationError) as error:
        factory.create()

    assert error.value.code == "PROVIDER_NOT_CONFIGURED"
    assert "DEEPSEEK_API_KEY" in error.value.public_message
    assert "deepseek-test-key" not in error.value.public_message


def test_unknown_provider_is_rejected() -> None:
    factory = ProviderFactory(_llm_settings(), environ={}, builders={})

    with pytest.raises(ProviderConfigurationError, match="not configured"):
        factory.create("missing")


def test_fake_model_streams_deterministically() -> None:
    async def scenario() -> list[str]:
        model = FakeChatModel(["a", "b", "c"])
        chunks = [chunk.content async for chunk in model.astream(["prompt"])]
        return chunks

    assert asyncio.run(scenario()) == ["a", "b", "c"]
