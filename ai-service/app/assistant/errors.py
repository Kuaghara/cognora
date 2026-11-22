"""Stable domain failures for the Assistant Harness core."""

from __future__ import annotations


class AssistantDomainError(RuntimeError):
    """Base error carrying a stable public code and safe message."""

    code = "ASSISTANT_ERROR"

    def __init__(self, message: str) -> None:
        super().__init__(message)
        self.public_message = message


class ConversationNotFoundError(AssistantDomainError):
    code = "CONVERSATION_NOT_FOUND"


class RunNotFoundError(AssistantDomainError):
    code = "RUN_NOT_FOUND"


class InvalidRunTransitionError(AssistantDomainError):
    code = "INVALID_RUN_TRANSITION"


class TerminalRunError(AssistantDomainError):
    code = "RUN_ALREADY_TERMINAL"


class StateVersionConflictError(AssistantDomainError):
    code = "STATE_VERSION_CONFLICT"

    def __init__(self, expected: int, actual: int) -> None:
        super().__init__(f"state version conflict: expected {expected}, actual {actual}")
        self.expected = expected
        self.actual = actual


class LeaseGenerationConflictError(AssistantDomainError):
    code = "LEASE_GENERATION_CONFLICT"

    def __init__(self, expected: int, actual: int) -> None:
        super().__init__(f"lease generation conflict: expected {expected}, actual {actual}")
        self.expected = expected
        self.actual = actual


class ConversationBusyError(AssistantDomainError):
    code = "CONVERSATION_BUSY"


class InvalidTurnInputError(AssistantDomainError):
    code = "INVALID_TURN_INPUT"


class RunExpiredError(AssistantDomainError):
    code = "RUN_EXPIRED"


class RunNotExpiredError(AssistantDomainError):
    code = "RUN_NOT_EXPIRED"


class PendingActionNotFoundError(AssistantDomainError):
    code = "PENDING_ACTION_NOT_FOUND"


class PendingActionStateError(AssistantDomainError):
    code = "PENDING_ACTION_STATE_INVALID"


class PendingActionExpiredError(AssistantDomainError):
    code = "PENDING_ACTION_EXPIRED"


class ToolNotFoundError(AssistantDomainError):
    code = "TOOL_NOT_FOUND"


class ToolNotExposedError(AssistantDomainError):
    code = "TOOL_NOT_EXPOSED"


class ToolPermissionDeniedError(AssistantDomainError):
    code = "TOOL_PERMISSION_DENIED"


class ToolArgumentsInvalidError(AssistantDomainError):
    code = "TOOL_ARGUMENTS_INVALID"


class ApprovalPreviewRequiredError(AssistantDomainError):
    code = "APPROVAL_PREVIEW_REQUIRED"


class CheckpointError(AssistantDomainError):
    code = "CHECKPOINT_ERROR"


class CheckpointUnavailableError(CheckpointError):
    code = "CHECKPOINT_UNAVAILABLE"


class CheckpointNotFoundError(CheckpointError):
    code = "CHECKPOINT_NOT_FOUND"


class CheckpointCorruptError(CheckpointError):
    code = "CHECKPOINT_CORRUPT"


class CheckpointStateMismatchError(CheckpointError):
    code = "CHECKPOINT_STATE_MISMATCH"
