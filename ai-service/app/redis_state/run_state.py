"""TTL-backed Run checkpoint/status snapshots."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from app.redis_state.client import RedisMetadataClientProtocol
from app.redis_state.errors import RedisStateCorruptError, RedisStateValidationError
from app.redis_state.scopes import RedisKeyBuilder, RunScope

RunStatus = Literal[
    "RUNNING",
    "WAITING_INPUT",
    "WAITING_APPROVAL",
    "INTERRUPTED",
    "RECOVERING",
    "COMPLETED",
    "CANCELLED",
    "FAILED",
    "EXPIRED",
]


def _utc_now() -> datetime:
    return datetime.now(UTC)


class RunSnapshot(BaseModel):
    """Accelerator snapshot only; ai_db remains the recovery authority."""

    model_config = ConfigDict(extra="forbid", frozen=True)

    status: RunStatus
    state_version: int = Field(ge=1)
    lease_generation: int = Field(ge=1)
    last_event_seq: int = Field(default=0, ge=0)
    checkpoint: dict[str, Any] = Field(default_factory=dict)
    updated_at: datetime = Field(default_factory=_utc_now)


class RunStateStore:
    def __init__(
        self,
        client: RedisMetadataClientProtocol,
        keys: RedisKeyBuilder,
        *,
        default_ttl: timedelta,
    ) -> None:
        self._client = client
        self._keys = keys
        self._default_ttl = default_ttl

    async def save(
        self,
        scope: RunScope,
        snapshot: RunSnapshot,
        *,
        ttl: timedelta | None = None,
    ) -> None:
        _require_run_scope(scope)
        if not isinstance(snapshot, RunSnapshot):
            raise RedisStateValidationError("snapshot must be a RunSnapshot")
        await self._client.set(
            self._keys.run_snapshot(scope),
            snapshot.model_dump_json(),
            ttl=self._default_ttl if ttl is None else ttl,
        )

    async def load(self, scope: RunScope) -> RunSnapshot | None:
        _require_run_scope(scope)
        raw = await self._client.get(self._keys.run_snapshot(scope))
        if raw is None:
            return None
        try:
            return RunSnapshot.model_validate_json(raw)
        except (ValidationError, ValueError) as exc:
            raise RedisStateCorruptError("stored Run snapshot is invalid") from exc

    async def delete(self, scope: RunScope) -> bool:
        _require_run_scope(scope)
        return bool(await self._client.delete(self._keys.run_snapshot(scope)))


def _require_run_scope(scope: RunScope) -> None:
    if not isinstance(scope, RunScope):
        raise RedisStateValidationError("scope must be a RunScope")
