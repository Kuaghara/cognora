"""Dependency-free HTTP liveness and readiness endpoints."""

from __future__ import annotations

import json
import logging
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread

from app.health.state import HealthState
from app.util.address import split_host_port

logger = logging.getLogger(__name__)


class _HealthHttpServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, server_address: tuple[str, int], health_state: HealthState) -> None:
        self.health_state = health_state
        super().__init__(server_address, _HealthRequestHandler)


class _HealthRequestHandler(BaseHTTPRequestHandler):
    server: _HealthHttpServer
    protocol_version = "HTTP/1.1"

    def do_GET(self) -> None:
        snapshot = self.server.health_state.snapshot()

        if self.path == "/health/live":
            status_code = 503 if snapshot.draining else 200
            payload = {
                "service": "ai-service",
                "status": "draining" if snapshot.draining else "ok",
                "checks": {"process": "up"},
            }
        elif self.path in {"/health", "/health/ready"}:
            ready = snapshot.ready and not snapshot.draining
            status_code = 200 if ready else 503
            payload = {
                "service": "ai-service",
                "status": "ok" if ready else "not_ready",
                "checks": {
                    "process": "up",
                    "ready": "up" if ready else "down",
                },
            }
        else:
            status_code = 404
            payload = {
                "service": "ai-service",
                "status": "not_found",
                "checks": {},
            }

        self._send_json(status_code, payload)

    def _send_json(self, status_code: int, payload: dict[str, object]) -> None:
        body = json.dumps(payload, separators=(",", ":"), sort_keys=True).encode("utf-8")
        self.send_response(status_code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format: str, *args: object) -> None:
        logger.debug("http_health_request " + format, *args)


class HealthHttpServer:
    """Manage the configured HTTP health listener and its serving thread."""

    def __init__(self, address: str, state: HealthState) -> None:
        endpoint = split_host_port(address, allow_zero=True)
        self._server = _HealthHttpServer((endpoint.host, endpoint.port), state)
        self._thread: Thread | None = None

    @property
    def address(self) -> str:
        host, port = self._server.server_address[:2]
        return f"{host}:{port}"

    def start(self) -> None:
        if self._thread is not None:
            raise RuntimeError("HTTP health server is already running")
        self._thread = Thread(
            target=self._server.serve_forever,
            name="ai-service-health-http",
            daemon=True,
        )
        self._thread.start()
        logger.info("http_health_started address=%s", self.address)

    def stop(self) -> None:
        thread = self._thread
        if thread is None:
            return
        self._thread = None
        self._server.shutdown()
        self._server.server_close()
        thread.join(timeout=5)
        logger.info("http_health_stopped")
