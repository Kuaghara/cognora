"""Internal service authentication primitives."""

from app.auth.internal_token import (
    InternalClaims,
    InternalTokenAuthInterceptor,
    internal_auth_metadata,
    sign_internal_token,
    verify_internal_token,
)

__all__ = [
    "InternalClaims",
    "InternalTokenAuthInterceptor",
    "internal_auth_metadata",
    "sign_internal_token",
    "verify_internal_token",
]
