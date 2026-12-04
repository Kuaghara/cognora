"""Authentication and mTLS exception types."""

from __future__ import annotations


class AuthError(RuntimeError):
    """Base internal authentication failure."""


class TokenError(AuthError):
    """Delegated internal JWT is missing, malformed, expired, or unauthorized."""


class MtlsError(AuthError):
    """mTLS certificate material or peer identity verification failed."""
