"""Build LangChain chat models from validated repository configuration."""

from __future__ import annotations

import logging
from collections.abc import Callable, Mapping
from inspect import isawaitable
from typing import Any

from app.config.models import LlmProviderSettings, LlmSettings
from app.providers.errors import ProviderConfigurationError
from app.util.env import EnvironmentVariableError, require_environment_variable

ChatModelBuilder = Callable[..., object]
logger = logging.getLogger(__name__)


class ProviderFactory:
    """Construct chat models lazily so a missing key never blocks service startup."""

    def __init__(
        self,
        settings: LlmSettings,
        *,
        environ: Mapping[str, str] | None = None,
        builders: Mapping[str, ChatModelBuilder] | None = None,
    ) -> None:
        self._settings = settings
        self._environ = environ
        self._builders = dict(builders or {})

    @property
    def provider_names(self) -> tuple[str, ...]:
        return tuple(self._settings.providers)

    @property
    def active_provider(self) -> str:
        return self._settings.active_provider

    def create(self, provider_name: str | None = None) -> object:
        """Create one model without making a network request."""

        name = provider_name or self._settings.active_provider
        provider = self._settings.providers.get(name)
        if provider is None:
            raise ProviderConfigurationError(
                "PROVIDER_NOT_CONFIGURED",
                f"LLM provider '{name}' is not configured",
                provider=name,
            )

        api_key = self._resolve_api_key(name, provider)
        builder = self._resolve_builder(provider.protocol)
        return builder(
            api_key=api_key,
            base_url=provider.base_url,
            model=provider.model,
            timeout=self._settings.timeout.total_seconds(),
            max_retries=0,
        )

    def _resolve_api_key(self, name: str, provider: LlmProviderSettings) -> str:
        try:
            return require_environment_variable(provider.api_key_env, environ=self._environ)
        except EnvironmentVariableError as exc:
            raise ProviderConfigurationError(
                "PROVIDER_NOT_CONFIGURED",
                (f"LLM provider '{name}' is unavailable because {provider.api_key_env} is not set"),
                provider=name,
            ) from exc

    def _resolve_builder(self, protocol: str) -> ChatModelBuilder:
        configured = self._builders.get(protocol)
        if configured is not None:
            return configured
        if protocol == "openai_compatible":
            return _build_openai_compatible
        if protocol == "anthropic":
            return _build_anthropic
        raise ProviderConfigurationError(
            "PROVIDER_PROTOCOL_UNSUPPORTED",
            f"LLM protocol '{protocol}' is not supported",
        )


def _build_openai_compatible(**kwargs: Any) -> object:
    from langchain_openai import ChatOpenAI

    return ChatOpenAI(
        api_key=kwargs["api_key"],
        base_url=kwargs["base_url"],
        model=kwargs["model"],
        timeout=kwargs["timeout"],
        max_retries=kwargs["max_retries"],
    )


def _build_anthropic(**kwargs: Any) -> object:
    from langchain_anthropic import ChatAnthropic

    return ChatAnthropic(
        api_key=kwargs["api_key"],
        base_url=kwargs["base_url"],
        model=kwargs["model"],
        timeout=kwargs["timeout"],
        max_retries=kwargs["max_retries"],
    )


async def close_chat_model(model: object) -> None:
    """Close provider clients on the loop that used them.

    LangChain provider objects create both sync and async SDK clients eagerly.
    Leaving those clients to garbage collection can schedule ``aclose()`` after
    their owning event loop has gone away. Feature runtimes therefore close each
    freshly-created model explicitly before the Harness coroutine exits.
    """

    async_client = getattr(model, "root_async_client", None)
    if async_client is not None:
        close = getattr(async_client, "aclose", None) or getattr(
            async_client, "close", None
        )
        if callable(close):
            try:
                result = close()
                if isawaitable(result):
                    await result
            except Exception:
                logger.warning("llm_async_client_close_failed", exc_info=True)

    sync_client = getattr(model, "root_client", None)
    if sync_client is not None:
        close = getattr(sync_client, "close", None)
        if callable(close):
            try:
                close()
            except Exception:
                logger.warning("llm_sync_client_close_failed", exc_info=True)
