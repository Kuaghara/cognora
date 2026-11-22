"""Low-level metadata client protocol and lazy redis-py implementation."""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from datetime import timedelta
from typing import Any, Protocol, TypeVar

from redis.asyncio import Redis as AsyncRedis
from redis.exceptions import RedisError

from app.redis_state.errors import RedisStateValidationError, RedisUnavailableError

T = TypeVar("T")

_COMPARE_DELETE_SCRIPT = """
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('DEL', KEYS[1])
end
return 0
"""

_COMPARE_EXPIRE_SCRIPT = """
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
return 0
"""

_APPEND_BOUNDED_SCRIPT = """
redis.call('RPUSH', KEYS[1], ARGV[1])
redis.call('LTRIM', KEYS[1], -tonumber(ARGV[2]), -1)
redis.call('PEXPIRE', KEYS[1], ARGV[3])
return redis.call('LLEN', KEYS[1])
"""


class RedisMetadataClientProtocol(Protocol):
    """Commands required by TTL stores; every write requires a positive TTL."""

    async def get(self, key: str) -> str | None: ...

    async def set(
        self,
        key: str,
        value: str,
        *,
        ttl: timedelta,
        nx: bool = False,
    ) -> bool: ...

    async def delete(self, *keys: str) -> int: ...

    async def compare_and_delete(self, key: str, expected: str) -> bool: ...

    async def compare_and_expire(
        self,
        key: str,
        expected: str,
        *,
        ttl: timedelta,
    ) -> bool: ...

    async def append_bounded(
        self,
        key: str,
        value: str,
        *,
        ttl: timedelta,
        max_length: int,
    ) -> int: ...

    async def list_range(self, key: str) -> list[str]: ...

    async def ping(self) -> bool: ...

    async def aclose(self) -> None: ...


def _ttl_milliseconds(ttl: timedelta) -> int:
    if not isinstance(ttl, timedelta) or ttl <= timedelta(0):
        raise RedisStateValidationError("Redis TTL must be a positive duration")
    milliseconds = int(ttl.total_seconds() * 1000)
    return max(1, milliseconds)


def _default_client_factory(url: str) -> Any:
    # Redis.from_url creates a connection pool but does not open a socket.
    return AsyncRedis.from_url(url, decode_responses=True)


class RedisMetadataClient:
    """Lazy redis-py metadata client that translates transport failures."""

    def __init__(
        self,
        redis_url: str,
        *,
        client_factory: Callable[[str], Any] | None = None,
    ) -> None:
        if not isinstance(redis_url, str) or not redis_url.strip():
            raise RedisStateValidationError("redis_url must be a non-empty string")
        self._redis_url = redis_url
        self._client_factory = client_factory or _default_client_factory
        self._client: Any | None = None

    @property
    def connected(self) -> bool:
        """Whether a client object has been materialized; this is not a live ping."""

        return self._client is not None

    def _get_client(self) -> Any:
        if self._client is None:
            self._client = self._client_factory(self._redis_url)
        return self._client

    async def _run(self, command: str, operation: Callable[[Any], Awaitable[T]]) -> T:
        try:
            return await operation(self._get_client())
        except (RedisError, OSError) as exc:
            raise RedisUnavailableError(f"Redis {command} failed") from exc

    async def get(self, key: str) -> str | None:
        async def operation(client: Any) -> str | None:
            value = await client.get(key)
            if value is None:
                return None
            return value.decode("utf-8") if isinstance(value, bytes) else str(value)

        return await self._run("GET", operation)

    async def set(
        self,
        key: str,
        value: str,
        *,
        ttl: timedelta,
        nx: bool = False,
    ) -> bool:
        milliseconds = _ttl_milliseconds(ttl)

        async def operation(client: Any) -> bool:
            kwargs: dict[str, Any] = {"px": milliseconds}
            if nx:
                kwargs["nx"] = True
            result = await client.set(key, value, **kwargs)
            return result is not None and bool(result)

        return await self._run("SET", operation)

    async def delete(self, *keys: str) -> int:
        if not keys:
            return 0

        async def operation(client: Any) -> int:
            return int(await client.delete(*keys))

        return await self._run("DEL", operation)

    async def compare_and_delete(self, key: str, expected: str) -> bool:
        async def operation(client: Any) -> bool:
            result = await client.eval(_COMPARE_DELETE_SCRIPT, 1, key, expected)
            return bool(result)

        return await self._run("COMPARE_AND_DELETE", operation)

    async def compare_and_expire(
        self,
        key: str,
        expected: str,
        *,
        ttl: timedelta,
    ) -> bool:
        milliseconds = _ttl_milliseconds(ttl)

        async def operation(client: Any) -> bool:
            result = await client.eval(
                _COMPARE_EXPIRE_SCRIPT,
                1,
                key,
                expected,
                milliseconds,
            )
            return bool(result)

        return await self._run("COMPARE_AND_EXPIRE", operation)

    async def append_bounded(
        self,
        key: str,
        value: str,
        *,
        ttl: timedelta,
        max_length: int,
    ) -> int:
        if max_length <= 0:
            raise RedisStateValidationError("max_length must be positive")
        milliseconds = _ttl_milliseconds(ttl)

        async def operation(client: Any) -> int:
            result = await client.eval(
                _APPEND_BOUNDED_SCRIPT,
                1,
                key,
                value,
                max_length,
                milliseconds,
            )
            return int(result)

        return await self._run("APPEND_BOUNDED", operation)

    async def list_range(self, key: str) -> list[str]:
        async def operation(client: Any) -> list[str]:
            values = await client.lrange(key, 0, -1)
            return [
                value.decode("utf-8") if isinstance(value, bytes) else str(value)
                for value in values
            ]

        return await self._run("LRANGE", operation)

    async def ping(self) -> bool:
        async def operation(client: Any) -> bool:
            return bool(await client.ping())

        return await self._run("PING", operation)

    async def aclose(self) -> None:
        client = self._client
        if client is None:
            return
        self._client = None
        try:
            await client.aclose()
        except (RedisError, OSError) as exc:
            raise RedisUnavailableError("Redis CLOSE failed") from exc
