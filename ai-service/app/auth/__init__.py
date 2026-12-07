"""Internal mTLS and delegated HS256 JWT authentication."""

from app.auth.errors import AuthError, MtlsError, TokenError
from app.auth.mtls import TlsMaterial, load_tls_material, verify_peer_cert
from app.auth.token import (
    METHOD_SCOPES,
    MIN_SECRET_BYTES,
    InternalClaims,
    auth_metadata,
    get_verified_claims,
    reset_verified_claims,
    set_verified_claims,
    sign_token,
    verify_token,
)

__all__ = [
    "METHOD_SCOPES",
    "MIN_SECRET_BYTES",
    "AuthError",
    "InternalClaims",
    "MtlsError",
    "TlsMaterial",
    "TokenError",
    "auth_metadata",
    "get_verified_claims",
    "load_tls_material",
    "reset_verified_claims",
    "set_verified_claims",
    "sign_token",
    "verify_peer_cert",
    "verify_token",
]
