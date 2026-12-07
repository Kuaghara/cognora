"""Thread-safe liveness and readiness state."""

from __future__ import annotations

from dataclasses import dataclass
from threading import Lock


@dataclass(frozen=True, slots=True)
class HealthSnapshot:
    ready: bool
    draining: bool


class HealthState:
    def __init__(self) -> None:
        self._lock = Lock()
        self._ready = False
        self._draining = False

    def mark_ready(self) -> None:
        with self._lock:
            self._ready = True
            self._draining = False

    def begin_shutdown(self) -> None:
        with self._lock:
            self._draining = True

    def snapshot(self) -> HealthSnapshot:
        with self._lock:
            return HealthSnapshot(ready=self._ready, draining=self._draining)
