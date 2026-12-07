"""Host and port parsing without embedding endpoint values in code."""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True, slots=True)
class HostPort:
    host: str
    port: int


def split_host_port(value: str, *, allow_zero: bool = False) -> HostPort:
    """Parse an IPv4/hostname or bracketed IPv6 endpoint."""

    if not isinstance(value, str) or not value.strip():
        raise ValueError("address must be a non-empty host:port string")

    endpoint = value.strip()
    if endpoint.startswith("["):
        closing = endpoint.find("]")
        if closing < 0 or endpoint[closing + 1 : closing + 2] != ":":
            raise ValueError("invalid bracketed IPv6 host:port")
        host = endpoint[1:closing]
        port_text = endpoint[closing + 2 :]
    else:
        host, separator, port_text = endpoint.rpartition(":")
        if not separator:
            raise ValueError("address must include a port")

    if not host or host != host.strip():
        raise ValueError("address host is empty or contains surrounding whitespace")
    if not port_text.isdecimal():
        raise ValueError("address port must be numeric")

    port = int(port_text)
    minimum = 0 if allow_zero else 1
    if not minimum <= port <= 65535:
        raise ValueError("address port is outside the valid range")

    return HostPort(host=host, port=port)


def format_http_url(host: str, port: int, *, path: str = "/") -> str:
    """Build a loopback-safe HTTP URL for a configured listener."""

    if not path.startswith("/"):
        raise ValueError("HTTP path must start with '/'")

    display_host = host
    if host in {"0.0.0.0", "::"}:
        display_host = "127.0.0.1"
    if ":" in display_host and not display_host.startswith("["):
        display_host = f"[{display_host}]"

    return f"http://{display_host}:{port}{path}"
