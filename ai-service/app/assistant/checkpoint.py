"""Opaque checkpoint serialization and an injected Redis-backed store adapter."""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Any, Protocol

from pydantic import Field, ValidationError

from app.assistant.errors import (
    CheckpointCorruptError,
    CheckpointNotFoundError,
    CheckpointStateMismatchError,
    CheckpointUnavailableError,
)
from app.assistant.models import AssistantModel, RunStatus
from app.redis_state.errors import RedisStateCorruptError, RedisStateError, RedisUnavailableError
from app.redis_state.run_state import RunSnapshot, RunStateStore
from app.redis_state.scopes import RunScope


class CheckpointEnvelope(AssistantModel):
    checkpoint_version: int = Field(default=1, ge=1)
    run_id: str = Field(min_length=1, max_length=128)
    conversation_id: str = Field(min_length=1, max_length=128)
    status: RunStatus
    state_version: int = Field(ge=1)
    lease_generation: int = Field(ge=1)
    stage: str = Field(min_length=1, max_length=64)
    payload: dict[str, Any] = Field(default_factory=dict)
    created_at: datetime = Field(default_factory=lambda: datetime.now(UTC))


class CheckpointStore(Protocol):
    async def save(self, scope: RunScope, checkpoint: CheckpointEnvelope) -> None: ...

    async def load(self, scope: RunScope) -> CheckpointEnvelope | None: ...

    async def load_required(self, scope: RunScope) -> CheckpointEnvelope: ...

    async def delete(self, scope: RunScope) -> bool: ...


class InMemoryCheckpointStore:
    """Injected in-memory checkpoint store for unit tests and local fakes."""

    def __init__(self) -> None:
        self._items: dict[RunScope, CheckpointEnvelope] = {}

    async def save(self, scope: RunScope, checkpoint: CheckpointEnvelope) -> None:
        _assert_scope_matches(scope, checkpoint)
        self._items[scope] = checkpoint

    async def load(self, scope: RunScope) -> CheckpointEnvelope | None:
        return self._items.get(scope)

    async def load_required(self, scope: RunScope) -> CheckpointEnvelope:
        checkpoint = await self.load(scope)
        if checkpoint is None:
            raise CheckpointNotFoundError("required checkpoint was not found")
        _assert_scope_matches(scope, checkpoint)
        return checkpoint

    async def delete(self, scope: RunScope) -> bool:
        return self._items.pop(scope, None) is not None


class RedisCheckpointStore:
    """Serialize checkpoints through the existing TTL-only RunStateStore.

    Redis is an accelerator, not completion authority. Transport failures are surfaced
    as CheckpointUnavailableError so callers keep the Run in its previous state.
    """

    def __init__(self, state_store: RunStateStore) -> None:
        self._state_store = state_store

    async def save(self, scope: RunScope, checkpoint: CheckpointEnvelope) -> None:
        _assert_scope_matches(scope, checkpoint)
        snapshot = RunSnapshot(
            status=checkpoint.status.value,
            state_version=checkpoint.state_version,
            lease_generation=checkpoint.lease_generation,
            checkpoint=checkpoint.model_dump(mode="json"),
            updated_at=checkpoint.created_at,
        )
        try:
            await self._state_store.save(scope, snapshot)
        except RedisUnavailableError as exc:
            raise CheckpointUnavailableError("checkpoint store is unavailable") from exc
        except RedisStateError as exc:
            raise CheckpointCorruptError("checkpoint store rejected the snapshot") from exc

    async def load(self, scope: RunScope) -> CheckpointEnvelope | None:
        try:
            snapshot = await self._state_store.load(scope)
        except RedisUnavailableError as exc:
            raise CheckpointUnavailableError("checkpoint store is unavailable") from exc
        except RedisStateCorruptError as exc:
            raise CheckpointCorruptError("stored checkpoint is corrupt") from exc
        except RedisStateError as exc:
            raise CheckpointCorruptError("stored checkpoint could not be read") from exc
        if snapshot is None:
            return None
        try:
            checkpoint = CheckpointEnvelope.model_validate(snapshot.checkpoint)
        except (ValidationError, ValueError, TypeError) as exc:
            raise CheckpointCorruptError("stored checkpoint schema is invalid") from exc
        _assert_scope_matches(scope, checkpoint)
        if (
            checkpoint.status.value != snapshot.status
            or checkpoint.state_version != snapshot.state_version
            or checkpoint.lease_generation != snapshot.lease_generation
        ):
            raise CheckpointStateMismatchError(
                "checkpoint envelope does not match its Run snapshot"
            )
        return checkpoint

    async def load_required(self, scope: RunScope) -> CheckpointEnvelope:
        checkpoint = await self.load(scope)
        if checkpoint is None:
            raise CheckpointNotFoundError("required checkpoint was not found")
        return checkpoint

    async def delete(self, scope: RunScope) -> bool:
        try:
            return await self._state_store.delete(scope)
        except RedisUnavailableError as exc:
            raise CheckpointUnavailableError("checkpoint store is unavailable") from exc
        except RedisStateError as exc:
            raise CheckpointCorruptError("checkpoint store rejected deletion") from exc


def _assert_scope_matches(scope: RunScope, checkpoint: CheckpointEnvelope) -> None:
    if scope.run_id != checkpoint.run_id or scope.conversation_id != checkpoint.conversation_id:
        raise CheckpointStateMismatchError(
            "checkpoint identity does not match the requested Run scope"
        )
