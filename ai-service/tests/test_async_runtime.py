from __future__ import annotations

import asyncio
import queue
import threading

import pytest
from app.async_runtime import AsyncStreamBridge, AsyncStreamCancelledError


def test_async_stream_bridge_reuses_runtime_loop_and_closes_generator() -> None:
    loop_ids: queue.Queue[int] = queue.Queue()
    cleanup_events = {
        "first": threading.Event(),
        "second": threading.Event(),
    }

    async def stream(name: str):
        loop_ids.put(id(asyncio.get_running_loop()))
        try:
            yield name
            await asyncio.Event().wait()
        finally:
            cleanup_events[name].set()

    first = AsyncStreamBridge[str](
        lambda: stream("first"),
        thread_name="test-async-stream-first",
    )
    first_iterator = iter(first)
    assert next(first_iterator) == "first"
    first_iterator.close()
    assert cleanup_events["first"].wait(timeout=2)

    second = AsyncStreamBridge[str](
        lambda: stream("second"),
        thread_name="test-async-stream-second",
    )
    second_iterator = iter(second)
    assert next(second_iterator) == "second"
    second_iterator.close()
    assert cleanup_events["second"].wait(timeout=2)

    assert loop_ids.get(timeout=1) == loop_ids.get(timeout=1)


def test_async_stream_bridge_cancels_when_consumer_stops() -> None:
    cleaned_up = threading.Event()

    async def stream():
        try:
            yield "ready"
            await asyncio.Event().wait()
        finally:
            cleaned_up.set()

    stop = threading.Event()
    bridge = AsyncStreamBridge[str](
        lambda: stream(),
        thread_name="test-async-stream-cancel",
    )
    iterator = bridge.iter_until(stop.is_set)
    assert next(iterator) == "ready"
    stop.set()
    with pytest.raises(AsyncStreamCancelledError):
        next(iterator)
    assert cleaned_up.wait(timeout=2)

def test_close_chat_model_closes_provider_clients() -> None:
    calls: list[str] = []

    class AsyncClient:
        async def aclose(self) -> None:
            calls.append("async")

    class SyncClient:
        def close(self) -> None:
            calls.append("sync")

    class Model:
        root_async_client = AsyncClient()
        root_client = SyncClient()

    from app.providers.factory import close_chat_model

    asyncio.run(close_chat_model(Model()))
    assert calls == ["async", "sync"]
