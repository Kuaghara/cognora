"""Contract tests for the lazy redis-py metadata wrapper."""

from __future__ import annotations

import asyncio
from datetime import timedelta

from app.redis_state import RedisMetadataClient


class RecordingRedisCommands:
    def __init__(self) -> None:
        self.calls: list[tuple[str, tuple[object, ...], dict[str, object]]] = []
        self.closed = False
        self.set_result: object = "OK"

    async def get(self, key: str) -> bytes:
        self.calls.append(("get", (key,), {}))
        return b"value"

    async def set(self, key: str, value: str, **kwargs: object) -> object:
        self.calls.append(("set", (key, value), kwargs))
        return self.set_result

    async def delete(self, *keys: str) -> int:
        self.calls.append(("delete", keys, {}))
        return len(keys)

    async def eval(self, script: str, numkeys: int, *args: object) -> int:
        self.calls.append(("eval", (script, numkeys, *args), {}))
        return 1 if "RPUSH" not in script else 3

    async def lrange(self, key: str, start: int, end: int) -> list[bytes]:
        self.calls.append(("lrange", (key, start, end), {}))
        return [b"one", b"two"]

    async def ping(self) -> bool:
        self.calls.append(("ping", (), {}))
        return True

    async def aclose(self) -> None:
        self.calls.append(("aclose", (), {}))
        self.closed = True


def _run(coroutine):
    return asyncio.run(coroutine)


def test_metadata_wrapper_maps_commands_and_ttls() -> None:
    async def scenario() -> None:
        backend = RecordingRedisCommands()
        client = RedisMetadataClient(
            "redis://example.test:6379/0",
            client_factory=lambda _url: backend,
        )
        ttl = timedelta(milliseconds=1500)

        assert await client.get("k") == "value"
        assert await client.set("k", "v", ttl=ttl, nx=True) is True
        assert await client.delete("a", "b") == 2
        assert await client.compare_and_delete("k", "old") is True
        assert await client.compare_and_expire("k", "old", ttl=ttl) is True
        assert (
            await client.append_bounded(
                "events",
                "{}",
                ttl=ttl,
                max_length=5,
            )
            == 3
        )
        assert await client.list_range("events") == ["one", "two"]
        assert await client.ping() is True
        await client.aclose()

        set_call = next(call for call in backend.calls if call[0] == "set")
        assert set_call[2] == {"px": 1500, "nx": True}
        eval_calls = [call for call in backend.calls if call[0] == "eval"]
        assert eval_calls[1][1][4] == 1500
        assert eval_calls[2][1][4] == 5
        assert eval_calls[2][1][5] == 1500
        assert backend.closed is True

        backend.set_result = None
        assert await client.set("k", "v", ttl=ttl, nx=True) is False

    _run(scenario())
