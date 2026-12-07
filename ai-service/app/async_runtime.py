"""One long-lived asyncio loop for loop-bound service clients."""

from __future__ import annotations

import asyncio
import queue
import threading
from collections.abc import AsyncIterator, Callable, Coroutine, Iterator
from contextlib import suppress
from typing import Any, TypeVar

_T = TypeVar("_T")
_STREAM_END = object()


class AsyncStreamCancelledError(ConnectionError):
    """The synchronous consumer stopped consuming an async stream."""


class AsyncStreamProtocolError(RuntimeError):
    """An async stream ended or emitted events in a way its contract forbids."""


class AsyncRuntime:
    """Run all application coroutines on one shared background event loop."""

    def __init__(self) -> None:
        self._loop: asyncio.AbstractEventLoop | None = None
        self._thread: threading.Thread | None = None
        self._start_lock = threading.Lock()
        self._ready = threading.Event()

    def run(self, coroutine: Coroutine[Any, Any, _T]) -> _T:
        future = self.submit(coroutine)
        return future.result()

    def submit(self, coroutine: Coroutine[Any, Any, _T]):
        """Submit a coroutine without taking ownership of the process event loop."""

        self._ensure_started()
        assert self._loop is not None
        return asyncio.run_coroutine_threadsafe(coroutine, self._loop)

    def _ensure_started(self) -> None:
        if self._thread is not None and self._thread.is_alive() and self._loop is not None:
            return
        with self._start_lock:
            if self._thread is not None and self._thread.is_alive() and self._loop is not None:
                return
            self._ready.clear()
            self._thread = threading.Thread(
                target=self._run_loop,
                name="zhijian-async-runtime",
                daemon=True,
            )
            self._thread.start()
            if not self._ready.wait(timeout=10):
                raise RuntimeError("async runtime event loop did not start")
            if self._thread is None or not self._thread.is_alive():
                raise RuntimeError("async runtime thread exited during startup")

    def _run_loop(self) -> None:
        loop = asyncio.new_event_loop()
        self._loop = loop
        asyncio.set_event_loop(loop)
        self._ready.set()
        try:
            loop.run_forever()
        finally:
            with suppress(Exception):
                loop.run_until_complete(loop.shutdown_asyncgens())
            with suppress(Exception):
                loop.run_until_complete(loop.shutdown_default_executor())
            loop.close()
            if self._loop is loop:
                self._loop = None


class AsyncStreamBridge[T]:
    """Bridge one async iterator to blocking code on the long-lived runtime loop.

    The bridge never owns an event loop. Provider HTTP clients therefore remain on
    one loop for their whole lifetime, and cancellation closes async generators
    before their clients are finalized.
    """

    def __init__(
        self,
        factory: Callable[[], AsyncIterator[_T]],
        *,
        thread_name: str = "async-stream-bridge",
    ) -> None:
        self._factory = factory
        self._queue: queue.Queue[_T | BaseException | object] = queue.Queue()
        self._future = None
        self._ready = threading.Event()
        self._thread = threading.Thread(
            target=self._run,
            name=thread_name,
            daemon=True,
        )
        self._thread.start()

    def __iter__(self) -> Iterator[_T]:
        return self.iter_until(None)

    def iter_until(self, should_stop: Callable[[], bool] | None) -> Iterator[_T]:
        """Yield until EOF, failure, or the optional stop predicate becomes true."""

        if not self._ready.wait(timeout=10):
            raise TimeoutError("async stream bridge did not start")
        cancelled = False
        try:
            while True:
                if should_stop is not None and should_stop():
                    cancelled = True
                    self.cancel()
                    self.join()
                    raise AsyncStreamCancelledError("async stream consumer stopped")
                try:
                    item = self._queue.get(timeout=0.05)
                except queue.Empty:
                    if not self._thread.is_alive() and self._queue.empty():
                        raise AsyncStreamProtocolError(
                            "async stream bridge exited without a terminal marker"
                        ) from None
                    continue
                if item is _STREAM_END:
                    return
                if isinstance(item, BaseException):
                    raise item
                yield item
        finally:
            self.cancel()
            if not cancelled:
                self.join()
    def cancel(self) -> None:
        future = self._future
        if future is not None and not future.done():
            future.cancel()

    def join(self, timeout: float = 5.0) -> None:
        self._thread.join(timeout=timeout)
        if self._thread.is_alive():
            raise TimeoutError("async stream bridge did not stop within the deadline")

    def _run(self) -> None:
        try:
            future = ASYNC_RUNTIME.submit(self._pump())
            self._future = future
            self._ready.set()
            future.result()
        except BaseException as exc:  # noqa: BLE001 - marshalled to the consumer thread
            self._queue.put(exc)
        finally:
            self._ready.set()
            self._queue.put(_STREAM_END)

    async def _pump(self) -> None:
        iterator = self._factory()
        try:
            async for item in iterator:
                self._queue.put(item)
        except asyncio.CancelledError:
            raise
        except BaseException as exc:  # noqa: BLE001 - marshalled to the consumer thread
            self._queue.put(exc)
        finally:
            await _aclose_async_iterator(iterator)


async def _aclose_async_iterator(iterator: AsyncIterator[Any]) -> None:
    aclose = getattr(iterator, "aclose", None)
    if not callable(aclose):
        return
    closer = asyncio.create_task(aclose())
    try:
        await asyncio.shield(closer)
    except asyncio.CancelledError:
        await asyncio.shield(closer)
        raise
    except BaseException:  # noqa: BLE001 - cleanup must not replace the primary error
        pass


ASYNC_RUNTIME = AsyncRuntime()


def run_async[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return ASYNC_RUNTIME.run(coroutine)
