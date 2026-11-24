from __future__ import annotations

from datetime import UTC, datetime, timedelta

import pytest
from app.auth.mtls import (
    PeerIdentityError,
    _require_peer_identity,
    certificate_identity,
    validate_local_certificate_identity,
)
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID


def _certificate_pem(common_name: str) -> bytes:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, common_name)])
    now = datetime.now(UTC)
    certificate = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - timedelta(minutes=1))
        .not_valid_after(now + timedelta(days=1))
        .sign(key, hashes.SHA256())
    )
    return certificate.public_bytes(serialization.Encoding.PEM)


def test_certificate_identity_reads_single_common_name() -> None:
    pem = _certificate_pem("ai-service")
    assert certificate_identity(pem) == "ai-service"


def test_validate_local_certificate_identity_rejects_wrong_identity() -> None:
    pem = _certificate_pem("business-api")
    with pytest.raises(PeerIdentityError, match="does not match"):
        validate_local_certificate_identity(pem, "ai-service")


class _Context:
    def __init__(self, certificate_pem: bytes, key: str = "ssl_peer_cert_chain") -> None:
        self._certificate_pem = certificate_pem
        self._key = key

    def auth_context(self):
        return {self._key: [self._certificate_pem]}


def test_require_peer_identity_accepts_expected_certificate() -> None:
    _require_peer_identity(_Context(_certificate_pem("business-api")), "business-api")


def test_require_peer_identity_accepts_x509_pem_cert_from_grpc() -> None:
    _require_peer_identity(
        _Context(_certificate_pem("business-api"), key="x509_pem_cert"),
        "business-api",
    )


def test_require_peer_identity_rejects_unexpected_certificate() -> None:
    with pytest.raises(PeerIdentityError, match="does not match"):
        _require_peer_identity(_Context(_certificate_pem("ai-service")), "business-api")
