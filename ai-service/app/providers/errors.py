"""Typed LLM provider errors with safe user-facing codes."""

from __future__ import annotations


class ProviderError(RuntimeError):
    """Base error raised by LLM provider adapters."""

    def __init__(
        self,
        message: str,
        *,
        code: str = "5020",
        status_code: int | None = None,
        retryable: bool = False,
    ) -> None:
        super().__init__(message)
        self.code = code
        self.status_code = status_code
        self.retryable = retryable


class ProviderConfigError(ProviderError):
    """Provider configuration or API key is missing or invalid."""

    def __init__(self, message: str) -> None:
        super().__init__(message, code="5023", retryable=False)


class ProviderAuthError(ProviderError):
    """Upstream provider rejected credentials or billing quota."""

    def __init__(self, message: str, *, status_code: int | None = None) -> None:
        super().__init__(message, code="5020", status_code=status_code, retryable=False)


class ProviderRateLimitError(ProviderError):
    """Upstream provider throttled the request (HTTP 429)."""

    def __init__(self, message: str) -> None:
        super().__init__(message, code="4290", status_code=429, retryable=True)


class ProviderUpstreamError(ProviderError):
    """Upstream provider returned a 5xx or network error."""

    def __init__(
        self,
        message: str,
        *,
        code: str = "5020",
        status_code: int | None = None,
        retryable: bool = True,
    ) -> None:
        super().__init__(message, code=code, status_code=status_code, retryable=retryable)
