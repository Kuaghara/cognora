"""Deterministic in-memory implementation of the metadata protocol for tests."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass
from datetime import timedelta

from app.redis_state import (
    RedisStateCorruptError,
    RedisStateValidationError,
    RedisUnavailableError,
)


@dataclass(slots=True)
class _Entry:
    value: str | list[str]
    expires_at: float


class ManualClock:
    def __init__(self, now: float = 1_000.0) -> None:
        self.now = now

    def __call__(self) -> float:
        return self.now

    def advance(self, seconds: float) -> None:
        self.now += seconds


class InMemoryRedisMetadataClient:
    def __init__(self, *, clock: Callable[[], float] | None = None) -> None:
        self.clock = clock or ManualClock()
        self.available = True
        self._data: dict[str, _Entry] = {}

    def _raise_if_unavailable(self) -> None:
        if not self.available:
            raise RedisUnavailableError("Redis is unavailable in the test double")

    @staticmethod
    def _validate_ttl(ttl: timedelta) -> None:
        if not isinstance(ttl, timedelta) or ttl <= timedelta(0):
            raise RedisStateValidationError("Redis TTL must be a positive duration")

    def _entry(self, key: str) -> _Entry | None:
        entry = self._data.get(key)
        if entry is None:
            return None
        if entry.expires_at <= self.clock():
            self._data.pop(key, None)
            return None
        return entry

    async def get(self, key: str) -> str | None:
        self._raise_if_unavailable()
        entry = self._entry(key)
        if entry is None:
            return None
        if not isinstance(entry.value, str):
            raise RedisStateCorruptError("expected a scalar Redis value")
        return entry.value

    async def set(
        self,
        key: str,
        value: str,
        *,
        ttl: timedelta,
        nx: bool = False,
    ) -> bool:
        self._raise_if_unavailable()
        self._validate_ttl(ttl)
        if self._entry(key) is not None and nx:
            return False
        self._data[key] = _Entry(
            value=value,
            expires_at=self.clock() + ttl.total_seconds(),
        )
        return True

    async def delete(self, *keys: str) -> int:
        self._raise_if_unavailable()
        deleted = 0
        for key in keys:
            if self._entry(key) is not None:
                self._data.pop(key, None)
                deleted += 1
        return deleted

    async def compare_and_delete(self, key: str, expected: str) -> bool:
        self._raise_if_unavailable()
        entry = self._entry(key)
        if entry is None or entry.value != expected:
            return False
        self._data.pop(key, None)
        return True

    async def compare_and_expire(
        self,
        key: str,
        expected: str,
        *,
        ttl: timedelta,
    ) -> bool:
        self._raise_if_unavailable()
        self._validate_ttl(ttl)
        entry = self._entry(key)
        if entry is None or entry.value != expected:
            return False
        entry.expires_at = self.clock() + ttl.total_seconds()
        return True

    async def append_bounded(
        self,
        key: str,
        value: str,
        *,
        ttl: timedelta,
        max_length: int,
    ) -> int:
        self._raise_if_unavailable()
        self._validate_ttl(ttl)
        if max_length <= 0:
            raise RedisStateValidationError("max_length must be positive")
        entry = self._entry(key)
        if entry is None:
            values: list[str] = []
        elif isinstance(entry.value, list):
            values = entry.value
        else:
            raise RedisStateCorruptError("expected a Redis list value")
        values.append(value)
        del values[:-max_length]
        self._data[key] = _Entry(
            value=values,
            expires_at=self.clock() + ttl.total_seconds(),
        )
        return len(values)

    async def list_range(self, key: str) -> list[str]:
        self._raise_if_unavailable()
        entry = self._entry(key)
        if entry is None:
            return []
        if not isinstance(entry.value, list):
            raise RedisStateCorruptError("expected a Redis list value")
        return list(entry.value)

    async def ping(self) -> bool:
        self._raise_if_unavailable()
        return True

    async def aclose(self) -> None:
        self._raise_if_unavailable()
