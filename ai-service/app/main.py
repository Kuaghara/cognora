"""Process entrypoint for stateless Cognora ai-service."""

from __future__ import annotations

import asyncio
import signal
from contextlib import suppress

from app.config import load_settings
from app.runtime import ServiceRuntime


async def _run_service() -> None:
    settings = load_settings(require_auth_secret=True)
    runtime = ServiceRuntime(settings)
    stop_event = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGINT, signal.SIGTERM):
        with suppress(NotImplementedError):
            loop.add_signal_handler(sig, stop_event.set)
    await runtime.start()
    try:
        await stop_event.wait()
    finally:
        await runtime.shutdown()


def main() -> int:
    """Start the asyncio runtime and exit cleanly on SIGINT/SIGTERM."""
    with suppress(KeyboardInterrupt):
        asyncio.run(_run_service())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
