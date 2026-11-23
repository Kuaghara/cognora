"""Opaque execution scopes and collision-safe Redis key construction."""

from __future__ import annotations

import re
from dataclasses import dataclass

from app.redis_state.errors import RedisStateValidationError

_COMPONENT_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")


def validate_identifier(value: str, *, field: str) -> str:
    """Validate one key component without allowing separator or control injection."""

    if not isinstance(value, str) or not _COMPONENT_PATTERN.fullmatch(value):
        raise RedisStateValidationError(
            f"{field} must be 1-128 ASCII letters, digits, '.', '_' or '-'"
        )
    return value


def _component(value: str, *, field: str) -> str:
    return validate_identifier(value, field=field)


@dataclass(frozen=True, slots=True)
class RunScope:
    """State belonging to one user-space conversation run."""

    user_id: str
    space_id: str
    conversation_id: str
    run_id: str

    def __post_init__(self) -> None:
        _component(self.user_id, field="user_id")
        _component(self.space_id, field="space_id")
        _component(self.conversation_id, field="conversation_id")
        _component(self.run_id, field="run_id")


@dataclass(frozen=True, slots=True)
class SessionScope:
    """State belonging to one user-space temporary session."""

    user_id: str
    space_id: str
    session_id: str

    def __post_init__(self) -> None:
        _component(self.user_id, field="user_id")
        _component(self.space_id, field="space_id")
        _component(self.session_id, field="session_id")


class RedisKeyBuilder:
    """Build every ai-redis key from an explicit owner scope.

    There is intentionally no unscoped key method. Run/session identifiers are
    part of every key so two users, spaces, runs, or sessions cannot share state.
    """

    def __init__(self, key_prefix: str) -> None:
        if not isinstance(key_prefix, str) or not key_prefix.strip():
            raise RedisStateValidationError("key_prefix must be a non-empty string")
        prefix = key_prefix.strip()
        if any(character.isspace() or ord(character) < 32 for character in prefix):
            raise RedisStateValidationError("key_prefix must not contain whitespace or controls")
        self._prefix = f"{prefix.rstrip(':')}:"

    @property
    def prefix(self) -> str:
        return self._prefix

    @staticmethod
    def _run_scope(scope: RunScope) -> str:
        return (
            f"user:{scope.user_id}:space:{scope.space_id}:"
            f"conversation:{scope.conversation_id}:run:{scope.run_id}"
        )

    @staticmethod
    def _session_scope(scope: SessionScope) -> str:
        return f"user:{scope.user_id}:space:{scope.space_id}:session:{scope.session_id}"

    def run_snapshot(self, scope: RunScope) -> str:
        return f"{self._prefix}run:{self._run_scope(scope)}:snapshot"

    def run_lock(self, scope: RunScope) -> str:
        return f"{self._prefix}lock:{self._run_scope(scope)}"

    def conversation_lock(self, conversation_id: str) -> str:
        conversation = _component(conversation_id, field="conversation_id")
        return f"{self._prefix}lock:{conversation}"

    def summary_lock(self, conversation_id: str) -> str:
        conversation = _component(conversation_id, field="conversation_id")
        return f"{self._prefix}summary:{conversation}"

    def stream_buffer(self, scope: RunScope) -> str:
        return f"{self._prefix}stream:{self._run_scope(scope)}"

    def photo_judge_reference(self, scope: SessionScope) -> str:
        return f"{self._prefix}judge:{self._session_scope(scope)}"

    def quick_reader_session(self, scope: SessionScope) -> str:
        return f"{self._prefix}quick_reader:{self._session_scope(scope)}"

    def tool_cache(self, scope: RunScope, *, tool_name: str, args_hash: str) -> str:
        tool = _component(tool_name, field="tool_name")
        arguments_hash = _component(args_hash, field="args_hash")
        return f"{self._prefix}tool:{self._run_scope(scope)}:tool:{tool}:args:{arguments_hash}"
