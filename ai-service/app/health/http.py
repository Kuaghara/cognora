"""Non-blocking asyncio HTTP server exposing /health/live and /health/ready."""

from __future__ import annotations

import asyncio
import json
import logging

from app.health.state import HealthState

_LOG = logging.getLogger(__name__)


def split_host_port(addr: str) -> tuple[str, int]:
    """Parse host:port or [ipv6]:port address into (host, port)."""
    raw = addr.strip()
    if raw.startswith("["):
        end = raw.find("]")
        if end < 0 or end + 2 > len(raw) or raw[end + 1] != ":":
            raise ValueError(f"invalid IPv6 address: {addr!r}")
        return raw[1:end], int(raw[end + 2 :])
    if ":" not in raw:
        raise ValueError(f"address must include port: {addr!r}")
    host, port_str = raw.rsplit(":", 1)
    return host or "127.0.0.1", int(port_str)


class HealthHttpServer:
    """Lightweight asyncio HTTP health endpoint server."""

    def __init__(self, addr: str, state: HealthState) -> None:
        self._host, self._port = split_host_port(addr)
        self._state = state
        self._server: asyncio.Server | None = None

    @property
    def bound_port(self) -> int:
        """Return actual bound TCP port after start()."""
        if self._server is not None and self._server.sockets:
            return int(self._server.sockets[0].getsockname()[1])
        return self._port

    async def start(self) -> None:
        """Bind and begin serving HTTP health checks."""
        self._server = await asyncio.start_server(self._handle_conn, self._host, self._port)
        _LOG.info("health http server started", extra={"host": self._host, "port": self.bound_port})

    async def close(self) -> None:
        """Close the health HTTP server cleanly."""
        if self._server is None:
            return
        self._server.close()
        await self._server.wait_closed()
        self._server = None
        _LOG.info("health http server closed")

    async def _handle_conn(
        self,
        reader: asyncio.StreamReader,
        writer: asyncio.StreamWriter,
    ) -> None:
        try:
            line = await asyncio.wait_for(reader.readline(), timeout=5.0)
            req_line = line.decode("ascii", errors="replace").strip()
            parts = req_line.split()
            method = parts[0] if len(parts) >= 2 else ""
            path = parts[1].split("?", 1)[0] if len(parts) >= 2 else ""
            status, body = self._route(method, path)
            raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
            header = (
                f"HTTP/1.1 {status}\r\n"
                "Content-Type: application/json; charset=utf-8\r\n"
                f"Content-Length: {len(raw)}\r\n"
                "Connection: close\r\n\r\n"
            ).encode("ascii")
            writer.write(header + raw)
            await writer.drain()
        except (TimeoutError, OSError):
            _LOG.warning("health http connection error", exc_info=True)
        finally:
            writer.close()
            await writer.wait_closed()

    def _route(self, method: str, path: str) -> tuple[str, dict[str, object]]:
        if method != "GET":
            return "405 Method Not Allowed", {"status": "method_not_allowed"}
        if path in {"/health/live", "/livez"}:
            code = "200 OK" if self._state.live else "503 Service Unavailable"
            return code, self._state.snapshot(probe="live")
        if path in {"/health/ready", "/readyz"}:
            code = "200 OK" if self._state.ready else "503 Service Unavailable"
            return code, self._state.snapshot(probe="ready")
        return "404 Not Found", {"status": "not_found"}
