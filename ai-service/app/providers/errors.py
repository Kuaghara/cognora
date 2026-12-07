"""Provider-level failures that are safe to map into Harness error events."""

from __future__ import annotations


class ProviderConfigurationError(RuntimeError):
    """A provider cannot be constructed from the current runtime configuration."""

    def __init__(self, code: str, message: str, *, provider: str | None = None) -> None:
        super().__init__(message)
        self.code = code
        self.public_message = message
        self.provider = provider
