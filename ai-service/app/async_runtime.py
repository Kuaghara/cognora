"""One long-lived asyncio loop for loop-bound service clients."""

from __future__ import annotations

import asyncio
import threading
from collections.abc import Coroutine
from typing import Any, TypeVar

_T = TypeVar("_T")


class AsyncRuntime:
    """Run all application coroutines on one shared background event loop."""

    def __init__(self) -> None:
        self._loop: asyncio.AbstractEventLoop | None = None
        self._thread: threading.Thread | None = None
        self._start_lock = threading.Lock()
        self._ready = threading.Event()

    def run(self, coroutine: Coroutine[Any, Any, _T]) -> _T:
        self._ensure_started()
        assert self._loop is not None
        future = asyncio.run_coroutine_threadsafe(coroutine, self._loop)
        return future.result()

    def _ensure_started(self) -> None:
        if self._thread is not None and self._thread.is_alive():
            return
        with self._start_lock:
            if self._thread is not None and self._thread.is_alive():
                return
            self._ready.clear()
            self._thread = threading.Thread(
                target=self._run_loop,
                name="zhijian-async-runtime",
                daemon=True,
            )
            self._thread.start()
            self._ready.wait()

    def _run_loop(self) -> None:
        loop = asyncio.new_event_loop()
        self._loop = loop
        asyncio.set_event_loop(loop)
        self._ready.set()
        loop.run_forever()


ASYNC_RUNTIME = AsyncRuntime()


def run_async[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return ASYNC_RUNTIME.run(coroutine)
