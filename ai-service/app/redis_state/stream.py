"""Bounded TTL stream-event replay buffer."""

from __future__ import annotations

from collections.abc import Mapping
from datetime import timedelta
from typing import Any

from app.redis_state.client import RedisMetadataClientProtocol
from app.redis_state.errors import RedisStateCorruptError, RedisStateValidationError
from app.redis_state.scopes import RedisKeyBuilder, RunScope
from app.redis_state.serialization import dump_mapping, load_mapping


class StreamBufferStore:
    def __init__(
        self,
        client: RedisMetadataClientProtocol,
        keys: RedisKeyBuilder,
        *,
        default_ttl: timedelta,
        max_events: int = 512,
    ) -> None:
        if max_events <= 0:
            raise RedisStateValidationError("max_events must be positive")
        self._client = client
        self._keys = keys
        self._default_ttl = default_ttl
        self._max_events = max_events

    async def append(
        self,
        scope: RunScope,
        event: Mapping[str, Any],
        *,
        ttl: timedelta | None = None,
    ) -> int:
        _require_run_scope(scope)
        payload = dump_mapping(event, object_name="stream event")
        sequence = event.get("seq")
        if not isinstance(sequence, int) or isinstance(sequence, bool) or sequence < 1:
            raise RedisStateValidationError("stream event seq must be a positive integer")
        return await self._client.append_bounded(
            self._keys.stream_buffer(scope),
            payload,
            ttl=self._default_ttl if ttl is None else ttl,
            max_length=self._max_events,
        )

    async def read(self, scope: RunScope) -> list[dict[str, Any]]:
        _require_run_scope(scope)
        raw_events = await self._client.list_range(self._keys.stream_buffer(scope))
        return [load_mapping(raw, object_name="stream event") for raw in raw_events]

    async def read_after(self, scope: RunScope, *, after_seq: int = 0) -> list[dict[str, Any]]:
        if not isinstance(after_seq, int) or isinstance(after_seq, bool) or after_seq < 0:
            raise RedisStateValidationError("after_seq must be a non-negative integer")
        events = await self.read(scope)
        replay: list[dict[str, Any]] = []
        for event in events:
            sequence = event.get("seq")
            if not isinstance(sequence, int) or isinstance(sequence, bool) or sequence < 1:
                raise RedisStateCorruptError("stored stream event has an invalid seq")
            if sequence > after_seq:
                replay.append(event)
        return replay

    async def last_sequence(self, scope: RunScope) -> int | None:
        events = await self.read(scope)
        if not events:
            return None
        sequence = events[-1].get("seq")
        if not isinstance(sequence, int) or isinstance(sequence, bool) or sequence < 1:
            raise RedisStateCorruptError("stored stream event has an invalid seq")
        return sequence

    async def clear(self, scope: RunScope) -> bool:
        _require_run_scope(scope)
        return bool(await self._client.delete(self._keys.stream_buffer(scope)))


def _require_run_scope(scope: RunScope) -> None:
    if not isinstance(scope, RunScope):
        raise RedisStateValidationError("scope must be a RunScope")
