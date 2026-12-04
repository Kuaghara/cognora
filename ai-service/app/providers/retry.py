"""Graded HTTP retry classification and SSE keep-alive filtering."""

from __future__ import annotations

from collections.abc import AsyncIterator

from app.providers.errors import (
    ProviderAuthError,
    ProviderError,
    ProviderRateLimitError,
    ProviderUpstreamError,
)

MAX_RETRIES = 2
RETRYABLE_STATUSES = frozenset({429, 500, 503, 504})
FAIL_FAST_STATUSES = frozenset({400, 401, 402, 413, 422})


def backoff_delay(attempt: int, base: float = 0.5) -> float:
    """Compute bounded exponential retry delay in seconds."""
    return min(base * (2**attempt), 4.0)


def classify_http_error(status: int) -> ProviderError:
    """Map an upstream HTTP status code into a graded ProviderError."""
    if status == 429:
        return ProviderRateLimitError("upstream provider rate limited request")
    if status in {401, 402, 403}:
        return ProviderAuthError("upstream provider rejected credentials", status_code=status)
    if status in FAIL_FAST_STATUSES or 400 <= status < 500:
        return ProviderError(
            f"upstream provider rejected request (HTTP {status})",
            code="5020",
            status_code=status,
            retryable=False,
        )
    if status in RETRYABLE_STATUSES:
        code = "5021" if status == 504 else "5023"
        return ProviderUpstreamError(
            f"upstream provider transient error (HTTP {status})",
            code=code,
            status_code=status,
            retryable=True,
        )
    return ProviderUpstreamError(
        f"upstream provider returned HTTP {status}",
        code="5020",
        status_code=status,
        retryable=False,
    )


async def iter_sse_data(lines: AsyncIterator[str]) -> AsyncIterator[str]:
    """Yield SSE `data:` payloads while silently skipping keep-alive and blank lines."""
    async for raw in lines:
        line = raw.strip()
        if not line or line.startswith(":"):
            continue
        if not line.startswith("data:"):
            continue
        payload = line[5:].strip()
        if not payload:
            continue
        yield payload
