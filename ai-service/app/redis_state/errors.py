"""Explicit failures for TTL-backed Redis state."""

from __future__ import annotations


class RedisStateError(RuntimeError):
    """Base error for Redis-backed ephemeral state."""


class RedisUnavailableError(RedisStateError):
    """Redis could not serve the request; callers must degrade or fail safely."""


class RedisStateCorruptError(RedisStateError):
    """A stored value no longer matches the expected schema."""


class EphemeralStateNotFoundError(RedisStateError):
    """A required temporary state object is absent or expired."""


class RedisStateValidationError(ValueError):
    """A scope, TTL, or JSON payload violates local invariants."""
