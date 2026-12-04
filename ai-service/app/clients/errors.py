"""Errors for reverse BusinessToolService gRPC client."""

from __future__ import annotations


class ToolClientError(RuntimeError):
    """Raised on BusinessToolService transport, auth, or policy violations."""

    def __init__(self, message: str, *, code: str = "5020") -> None:
        super().__init__(message)
        self.code = code
