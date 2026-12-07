"""HarnessRunner with bounded EventBus, clean CancelledError propagation, and safe errors."""

from __future__ import annotations

import asyncio
import logging
from collections.abc import AsyncIterator, Awaitable, Callable

from app.harness.errors import HarnessError
from app.harness.events import DEFAULT_BUS_SIZE, EventBus, EventKind, HarnessEvent
from app.providers.errors import ProviderError

_LOG = logging.getLogger(__name__)
ProducerFn = Callable[[EventBus], Awaitable[None]]


class HarnessRunner:
    """Run an async event producer decoupled by a bounded EventBus."""

    def __init__(self, event_bus_max_size: int = DEFAULT_BUS_SIZE) -> None:
        self._max_size = event_bus_max_size

    async def run(
        self,
        producer_fn: ProducerFn,
        *,
        request_id: str,
        run_id: str = "",
    ) -> AsyncIterator[HarnessEvent]:
        """Stream events from producer_fn; re-raise CancelledError without yielding."""
        bus = EventBus(maxsize=self._max_size)
        task = asyncio.create_task(_run_producer(producer_fn, bus, request_id, run_id))
        try:
            async for event in bus:
                yield event
        except asyncio.CancelledError:
            await bus.close(task)
            raise
        finally:
            if not bus.closed:
                await bus.close(task)


async def _run_producer(
    producer_fn: ProducerFn,
    bus: EventBus,
    request_id: str,
    run_id: str,
) -> None:
    cancelled = False
    try:
        await producer_fn(bus)
    except asyncio.CancelledError:
        cancelled = True
        raise
    except (HarnessError, ProviderError) as exc:
        _LOG.warning("harness domain error", exc_info=True, extra={"error_code": exc.code})
        await bus.emit(
            HarnessEvent(
                event=EventKind.ERROR,
                request_id=request_id,
                run_id=run_id,
                error_code=exc.code,
                error_message=_safe_domain_msg(exc.code),
            )
        )
    except Exception:  # noqa: BLE001
        _LOG.exception("unexpected harness producer error")
        await bus.emit(
            HarnessEvent(
                event=EventKind.ERROR,
                request_id=request_id,
                run_id=run_id,
                error_code="5000",
                error_message="internal service error",
            )
        )
    finally:
        if not cancelled and not bus.closed:
            await bus.finish()


def _safe_domain_msg(code: str) -> str:
    messages = {
        "4000": "invalid request parameters",
        "4220": "AI output failed validation",
        "4290": "AI service rate limit reached",
        "5020": "AI upstream call failed",
        "5021": "AI upstream request timed out",
        "5023": "AI upstream service unavailable",
    }
    return messages.get(code, "internal service error")
