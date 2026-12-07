"""Harness failures mapped into stable public error codes."""

from __future__ import annotations


class HarnessExecutionError(RuntimeError):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.public_message = message


class ContextBudgetExceeded(HarnessExecutionError):
    def __init__(self, message: str) -> None:
        super().__init__("CONTEXT_BUDGET_EXCEEDED", message)
