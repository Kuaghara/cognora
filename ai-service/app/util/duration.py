"""Duration parsing for YAML string values such as ``60s`` and ``90d``."""

from __future__ import annotations

import re
from datetime import timedelta

_DURATION_PATTERN = re.compile(r"^(?P<amount>\d+)(?P<unit>ms|s|m|h|d)$")
_MULTIPLIERS = {
    "ms": 0.001,
    "s": 1.0,
    "m": 60.0,
    "h": 3600.0,
    "d": 86400.0,
}


def parse_duration(value: object) -> timedelta:
    """Return a positive timedelta from a config duration string."""

    if isinstance(value, timedelta):
        duration = value
    elif isinstance(value, str):
        match = _DURATION_PATTERN.fullmatch(value.strip())
        if match is None:
            raise ValueError("duration must use ms, s, m, h, or d, for example '60s'")
        duration = timedelta(seconds=int(match.group("amount")) * _MULTIPLIERS[match.group("unit")])
    else:
        raise ValueError("duration must be a string such as '60s'")

    if duration.total_seconds() <= 0:
        raise ValueError("duration must be greater than zero")
    return duration
