"""CLI health probe invoked by Dockerfile HEALTHCHECK."""

from __future__ import annotations

import ipaddress
import sys

import httpx

from app.config.loader import ConfigError, load_settings
from app.health.http import split_host_port
from app.util.env import get_env


def _probe_host(host: str) -> str:
    if not host:
        return "127.0.0.1"
    try:
        if ipaddress.ip_address(host).is_unspecified:
            return "127.0.0.1"
    except ValueError:
        return host
    return host


def _resolve_url() -> str:
    env_url = get_env("AI_SERVICE_READY_URL")
    if env_url and env_url.strip():
        return env_url.strip()
    try:
        cfg = load_settings()
        host, port = split_host_port(cfg.ai_service.health_addr)
    except (ConfigError, ValueError):
        return "http://127.0.0.1:9091/health/ready"
    else:
        return f"http://{_probe_host(host)}:{port}/health/ready"


def main() -> int:
    """Return 0 if /health/ready responds HTTP 200, else 1."""
    url = _resolve_url()
    try:
        resp = httpx.get(url, timeout=3.0)
    except httpx.HTTPError as exc:
        sys.stderr.write(f"healthcheck failed: {exc.__class__.__name__}\n")
        return 1
    if resp.status_code == 200:
        return 0
    sys.stderr.write(f"healthcheck unhealthy: HTTP {resp.status_code}\n")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
