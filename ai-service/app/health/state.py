"""In-memory liveness and readiness state for ai-service."""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass(slots=True)
class HealthState:
    """Mutable process liveness and readiness flags."""

    service_name: str = "cognora-ai-service"
    live: bool = True
    ready: bool = False
    reason: str = "starting"
    checks: dict[str, str] = field(default_factory=dict)

    def mark_ready(self, checks: dict[str, str] | None = None) -> None:
        """Mark the service ready to serve gRPC traffic."""
        self.ready = True
        self.reason = "ready"
        if checks:
            self.checks.update(checks)

    def mark_not_ready(self, reason: str = "shutting_down") -> None:
        """Mark the service unready during startup rollback or shutdown."""
        self.ready = False
        self.reason = reason

    def snapshot(self, *, probe: str) -> dict[str, object]:
        """Return JSON-serializable status body for HTTP health endpoints."""
        ok = self.live if probe == "live" else self.ready
        return {
            "service": self.service_name,
            "probe": probe,
            "status": "ok" if ok else "not_ready",
            "reason": self.reason,
            "checks": dict(self.checks),
        }
