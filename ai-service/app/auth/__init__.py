"""Internal service authentication primitives."""

from app.auth.internal_token import (
    InternalClaims,
    InternalTokenAuthInterceptor,
    internal_auth_metadata,
    sign_internal_token,
    verify_internal_token,
)
from app.auth.mtls import (
    PeerIdentityError,
    PeerIdentityInterceptor,
    validate_local_certificate_identity,
)

__all__ = [
    "InternalClaims",
    "InternalTokenAuthInterceptor",
    "PeerIdentityError",
    "PeerIdentityInterceptor",
    "internal_auth_metadata",
    "sign_internal_token",
    "validate_local_certificate_identity",
    "verify_internal_token",
]
