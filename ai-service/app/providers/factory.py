"""Production LLM provider factory without fake fallbacks."""

from __future__ import annotations

from app.config.models import LlmConfig, ProviderProtocol
from app.providers.anthropic_adapter import AnthropicProvider
from app.providers.errors import ProviderConfigError
from app.providers.openai_compat import OpenAiCompatProvider
from app.providers.types import ChatProvider


def build_provider(
    cfg: LlmConfig,
    *,
    provider_name: str | None = None,
    use_pro: bool = False,
) -> ChatProvider:
    """Build a configured production ChatProvider for standard or pro model tier."""
    name = provider_name or cfg.active_provider
    entry = cfg.providers.get(name)
    if entry is None:
        raise ProviderConfigError(f"unknown LLM provider: {name}")
    model = entry.pro_model if use_pro and entry.pro_model else entry.model
    if entry.protocol is ProviderProtocol.OPENAI_COMPATIBLE:
        effort = entry.reasoning_effort.value if entry.reasoning_effort else None
        return OpenAiCompatProvider(
            base_url=entry.base_url,
            api_key=entry.api_key,
            model=model,
            timeout_seconds=cfg.timeout_seconds,
            reasoning_effort=effort,
        )
    if entry.protocol is ProviderProtocol.ANTHROPIC:
        return AnthropicProvider(
            base_url=entry.base_url,
            api_key=entry.api_key,
            model=model,
            timeout_seconds=cfg.timeout_seconds,
        )
    raise ProviderConfigError(f"unsupported provider protocol: {entry.protocol}")
