"""UTC clock and duration parsing helpers."""

from __future__ import annotations

import re
import time
from datetime import UTC, datetime

_DURATION_RE = re.compile(r"^(?P<num>\d+(?:\.\d+)?)(?P<unit>ms|s|m|h|d)$")
_UNIT_SECONDS = {
    "ms": 0.001,
    "s": 1.0,
    "m": 60.0,
    "h": 3600.0,
    "d": 86400.0,
}


def utc_now() -> datetime:
    """Return the current timezone-aware UTC timestamp."""
    return datetime.now(UTC)


def utc_iso(now: datetime | None = None) -> str:
    """Format a UTC timestamp as an RFC3339 Z string."""
    ts = (now or utc_now()).astimezone(UTC)
    return ts.isoformat().replace("+00:00", "Z")


def today_str(now: datetime | None = None) -> str:
    """Return day-precision YYYY-MM-DD UTC date for prompt prefix caching."""
    ts = (now or utc_now()).astimezone(UTC)
    return ts.strftime("%Y-%m-%d")


def monotonic_ms() -> float:
    """Return monotonic clock value in milliseconds."""
    return time.monotonic() * 1000.0


def parse_duration(raw: str | int | float) -> float:
    """Parse a Go-style duration string (ms/s/m/h/d) into seconds."""
    if isinstance(raw, int | float):
        val = float(raw)
        if val < 0:
            raise ValueError("duration must be non-negative")
        return val
    text = raw.strip()
    match = _DURATION_RE.match(text)
    if match is None:
        raise ValueError(f"invalid duration format: {raw!r}")
    amount = float(match.group("num"))
    unit = match.group("unit")
    return amount * _UNIT_SECONDS[unit]
