"""Typed harness errors with user-safe contract codes."""

from __future__ import annotations


class HarnessError(RuntimeError):
    """Base error raised inside the generic AI harness engine."""

    def __init__(self, message: str, *, code: str = "5000") -> None:
        super().__init__(message)
        self.code = code


class SchemaOutputError(HarnessError):
    """Model output failed JSON extraction or Pydantic schema validation."""

    def __init__(self, message: str) -> None:
        super().__init__(message, code="4220")


class BudgetExceededError(HarnessError):
    """Prompt context exceeded hard token budget even after trimming."""

    def __init__(self, message: str) -> None:
        super().__init__(message, code="4000")
