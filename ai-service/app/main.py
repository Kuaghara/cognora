"""AI service process entrypoint for M1-03/M1-04."""

from __future__ import annotations

import logging
import signal
from threading import Event

from app.config import ConfigError, load_settings
from app.runtime import ServiceRuntime
from app.util.logging import configure_logging

logger = logging.getLogger(__name__)


def _install_signal_handlers(stop_event: Event) -> None:
    def request_shutdown(signum: int, _frame: object) -> None:
        logger.info("shutdown_signal_received signal=%s", signum)
        stop_event.set()

    for signal_name in ("SIGINT", "SIGTERM"):
        signal_value = getattr(signal, signal_name, None)
        if signal_value is not None:
            signal.signal(signal_value, request_shutdown)


def main() -> int:
    configure_logging()
    try:
        settings = load_settings()
    except ConfigError as exc:
        logger.error("configuration_error: %s", exc)
        return 2

    runtime = ServiceRuntime(settings)
    stop_event = Event()
    _install_signal_handlers(stop_event)

    try:
        runtime.start()
        runtime.wait(stop_event)
    except KeyboardInterrupt:
        stop_event.set()
    except Exception:
        logger.exception("ai_service_failed")
        return 1
    finally:
        runtime.stop()

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
