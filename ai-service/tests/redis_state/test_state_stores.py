"""TTL, scope isolation, lock fencing, and failure semantics."""

from __future__ import annotations

import asyncio
import json
from dataclasses import replace
from datetime import timedelta

import pytest
from app.redis_state import (
    EphemeralStateNotFoundError,
    PhotoJudgeReferenceStore,
    QuickReaderSessionStore,
    RedisKeyBuilder,
    RedisMetadataClient,
    RedisStateValidationError,
    RedisUnavailableError,
    RunLockStore,
    RunScope,
    RunSnapshot,
    RunStateStore,
    SessionScope,
    StreamBufferStore,
    ToolCacheStore,
)

from tests.redis_state.fake_redis import InMemoryRedisMetadataClient, ManualClock


def _run(coroutine):
    return asyncio.run(coroutine)


def test_key_builder_requires_owner_scope_and_normalizes_prefix() -> None:
    keys = RedisKeyBuilder("zhijian:ai")
    first = RunScope("user-a", "space-a", "conversation-a", "run-a")
    second = RunScope("user-a", "space-a", "conversation-a", "run-b")

    first_key = keys.run_snapshot(first)
    second_key = keys.run_snapshot(second)

    assert keys.prefix == "zhijian:ai:"
    assert first_key.startswith("zhijian:ai:run:user:user-a:space:space-a:")
    assert first_key != second_key
    assert "conversation:conversation-a" in first_key
    assert "run:run-a" in first_key

    with pytest.raises(RedisStateValidationError):
        RunScope("../../other", "space-a", "conversation-a", "run-a")
    with pytest.raises(RedisStateValidationError):
        keys.tool_cache(first, tool_name="plan_update:unsafe", args_hash="abc123")


def test_redis_client_materializes_only_on_first_command() -> None:
    calls: list[str] = []

    class PingClient:
        async def ping(self) -> bool:
            return True

        async def aclose(self) -> None:
            return None

    def factory(url: str):
        calls.append(url)
        return PingClient()

    client = RedisMetadataClient("redis://example.test:6379/0", client_factory=factory)
    assert client.connected is False
    assert calls == []

    assert _run(client.ping()) is True
    assert client.connected is True
    assert calls == ["redis://example.test:6379/0"]
    _run(client.aclose())


def test_run_snapshot_ttl_and_scope_isolation() -> None:
    async def scenario() -> None:
        clock = ManualClock()
        client = InMemoryRedisMetadataClient(clock=clock)
        keys = RedisKeyBuilder("zhijian:ai:")
        store = RunStateStore(client, keys, default_ttl=timedelta(minutes=60))
        scope = RunScope("usr_1", "spc_1", "cnv_1", "run_1")
        other_run = replace(scope, run_id="run_2")
        snapshot = RunSnapshot(
            status="WAITING_INPUT",
            state_version=3,
            lease_generation=7,
            last_event_seq=12,
            checkpoint={"messages": [{"role": "user", "content": "hello"}]},
        )

        await store.save(scope, snapshot)

        loaded = await store.load(scope)
        assert loaded is not None
        assert loaded.status == "WAITING_INPUT"
        assert loaded.checkpoint["messages"][0]["content"] == "hello"
        assert await store.load(other_run) is None

        clock.advance(timedelta(minutes=60).total_seconds() - 1)
        assert await store.load(scope) is not None
        clock.advance(2)
        assert await store.load(scope) is None

    _run(scenario())


def test_run_snapshot_rejects_non_positive_override_ttl() -> None:
    async def scenario() -> None:
        client = InMemoryRedisMetadataClient()
        store = RunStateStore(
            client,
            RedisKeyBuilder("zhijian:ai:"),
            default_ttl=timedelta(minutes=60),
        )
        scope = RunScope("usr_1", "spc_1", "cnv_1", "run_1")
        snapshot = RunSnapshot(status="RUNNING", state_version=1, lease_generation=1)

        with pytest.raises(RedisStateValidationError):
            await store.save(scope, snapshot, ttl=timedelta(0))

    _run(scenario())


def test_lock_competition_owner_generation_heartbeat_and_release() -> None:
    async def scenario() -> None:
        clock = ManualClock()
        client = InMemoryRedisMetadataClient(clock=clock)
        keys = RedisKeyBuilder("zhijian:ai:")
        store = RunLockStore(client, keys, default_ttl=timedelta(seconds=60))
        scope = RunScope("usr_1", "spc_1", "cnv_1", "run_1")

        owned = await store.acquire(scope, owner_id="worker-a", generation=4)
        assert owned is not None
        record = json.loads(await client.get(keys.run_lock(scope)) or "{}")
        assert record["owner_id"] == "worker-a"
        assert record["generation"] == 4
        assert record["token"]

        blocked = await store.acquire(scope, owner_id="worker-b", generation=5)
        assert blocked is None

        wrong_owner = replace(owned, token="forged-token")
        assert await store.heartbeat(wrong_owner) is False
        assert await store.release(wrong_owner) is False

        clock.advance(30)
        assert await store.heartbeat(owned) is True
        clock.advance(31)
        assert await store.acquire(scope, owner_id="worker-b", generation=5) is None

        clock.advance(30)
        replacement = await store.acquire(scope, owner_id="worker-b", generation=5)
        assert replacement is not None
        assert await store.release(owned) is False
        assert await store.release(replacement) is True

    _run(scenario())


def test_stream_buffer_order_trim_ttl_and_isolation() -> None:
    async def scenario() -> None:
        clock = ManualClock()
        client = InMemoryRedisMetadataClient(clock=clock)
        keys = RedisKeyBuilder("zhijian:ai:")
        store = StreamBufferStore(
            client,
            keys,
            default_ttl=timedelta(minutes=10),
            max_events=3,
        )
        scope = RunScope("usr_1", "spc_1", "cnv_1", "run_1")
        other_run = replace(scope, run_id="run_2")

        for sequence in range(1, 5):
            count = await store.append(scope, {"seq": sequence, "event": "delta"})
            assert count == min(sequence, 3)

        events = await store.read(scope)
        assert [event["seq"] for event in events] == [2, 3, 4]
        assert [event["seq"] for event in await store.read_after(scope, after_seq=2)] == [3, 4]
        assert await store.last_sequence(scope) == 4
        assert await store.read(other_run) == []

        clock.advance(timedelta(minutes=10).total_seconds() - 1)
        assert len(await store.read(scope)) == 3
        clock.advance(2)
        assert await store.read(scope) == []

        with pytest.raises(RedisStateValidationError):
            await store.append(scope, {"seq": 0, "event": "delta"})

    _run(scenario())


def test_photo_judge_reference_ttl_expiry_and_require() -> None:
    async def scenario() -> None:
        clock = ManualClock()
        client = InMemoryRedisMetadataClient(clock=clock)
        keys = RedisKeyBuilder("zhijian:ai:")
        store = PhotoJudgeReferenceStore(
            client,
            keys,
            default_ttl=timedelta(minutes=30),
        )
        scope = SessionScope("usr_1", "spc_1", "judge_1")

        await store.save(
            scope,
            {"questionText": "1 + 1", "referenceSolution": "2", "score": 10},
        )
        assert (await store.require(scope))["referenceSolution"] == "2"

        clock.advance(timedelta(minutes=30).total_seconds() + 1)
        assert await store.load(scope) is None
        with pytest.raises(EphemeralStateNotFoundError):
            await store.require(scope)

    _run(scenario())


def test_quick_reader_session_ttl_delete_and_scope_isolation() -> None:
    async def scenario() -> None:
        clock = ManualClock()
        client = InMemoryRedisMetadataClient(clock=clock)
        keys = RedisKeyBuilder("zhijian:ai:")
        store = QuickReaderSessionStore(
            client,
            keys,
            default_ttl=timedelta(minutes=15),
        )
        scope = SessionScope("usr_1", "spc_1", "quick_1")
        other_space = replace(scope, space_id="spc_2")

        await store.save(
            scope,
            {"messages": [{"role": "user", "content": "解释这段"}], "citations": [42]},
        )
        assert (await store.require(scope))["citations"] == [42]
        assert await store.load(other_space) is None
        assert await store.delete(scope) is True
        assert await store.delete(scope) is False

    _run(scenario())


def test_tool_cache_ttl_scope_and_delete() -> None:
    async def scenario() -> None:
        clock = ManualClock()
        client = InMemoryRedisMetadataClient(clock=clock)
        keys = RedisKeyBuilder("zhijian:ai:")
        store = ToolCacheStore(client, keys, default_ttl=timedelta(minutes=10))
        scope = RunScope("usr_1", "spc_1", "cnv_1", "run_1")
        other_run = replace(scope, run_id="run_2")

        await store.put(
            scope,
            tool_name="plan_query",
            args_hash="abc123",
            result={"plans": [{"id": "plan_1"}]},
        )
        assert (await store.get(scope, tool_name="plan_query", args_hash="abc123")) == {
            "plans": [{"id": "plan_1"}]
        }
        assert await store.get(other_run, tool_name="plan_query", args_hash="abc123") is None
        assert await store.delete(scope, tool_name="plan_query", args_hash="abc123") is True
        assert await store.get(scope, tool_name="plan_query", args_hash="abc123") is None

        await store.put(
            scope,
            tool_name="plan_query",
            args_hash="fresh",
            result={"plans": []},
        )
        clock.advance(timedelta(minutes=10).total_seconds() + 1)
        assert await store.get(scope, tool_name="plan_query", args_hash="fresh") is None

    _run(scenario())


def test_unavailable_redis_raises_and_never_returns_completed_state() -> None:
    async def scenario() -> None:
        client = InMemoryRedisMetadataClient()
        keys = RedisKeyBuilder("zhijian:ai:")
        run_scope = RunScope("usr_1", "spc_1", "cnv_1", "run_1")
        session_scope = SessionScope("usr_1", "spc_1", "session_1")
        run_store = RunStateStore(
            client,
            keys,
            default_ttl=timedelta(minutes=60),
        )
        lock_store = RunLockStore(client, keys, default_ttl=timedelta(seconds=60))
        stream_store = StreamBufferStore(
            client,
            keys,
            default_ttl=timedelta(minutes=10),
        )
        judge_store = PhotoJudgeReferenceStore(
            client,
            keys,
            default_ttl=timedelta(minutes=30),
        )
        quick_store = QuickReaderSessionStore(
            client,
            keys,
            default_ttl=timedelta(minutes=15),
        )
        tool_store = ToolCacheStore(client, keys, default_ttl=timedelta(minutes=10))

        client.available = False
        with pytest.raises(RedisUnavailableError):
            await run_store.load(run_scope)
        with pytest.raises(RedisUnavailableError):
            await lock_store.acquire(run_scope, owner_id="worker", generation=1)
        with pytest.raises(RedisUnavailableError):
            await stream_store.append(run_scope, {"seq": 1, "event": "start"})
        with pytest.raises(RedisUnavailableError):
            await judge_store.load(session_scope)
        with pytest.raises(RedisUnavailableError):
            await quick_store.load(session_scope)
        with pytest.raises(RedisUnavailableError):
            await tool_store.get(run_scope, tool_name="plan_query", args_hash="abc")

    _run(scenario())
