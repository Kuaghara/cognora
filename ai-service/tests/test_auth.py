"""Tests for internal HS256 delegated JWT and mTLS certificate verification."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from pathlib import Path

import pytest
from app.auth import (
    METHOD_SCOPES,
    InternalClaims,
    MtlsError,
    TokenError,
    load_tls_material,
    sign_token,
    verify_peer_cert,
    verify_token,
)
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

SECRET = b"cognora-test-secret-key-32-bytes!"


def _make_cert_pem(cn: str, san_dns: str) -> tuple[bytes, bytes]:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    now = datetime.now(UTC)
    subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])
    cert = (
        x509.CertificateBuilder()
        .subject_name(subject)
        .issuer_name(subject)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - timedelta(minutes=5))
        .not_valid_after(now + timedelta(days=1))
        .add_extension(x509.SubjectAlternativeName([x509.DNSName(san_dns)]), critical=False)
        .sign(key, hashes.SHA256())
    )
    cert_pem = cert.public_bytes(serialization.Encoding.PEM)
    key_pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    )
    return cert_pem, key_pem


def test_delegated_jwt_sign_verify_and_clock_skew() -> None:
    claims = InternalClaims(
        iss="business-api",
        aud="ai-service",
        sub="business-api",
        scope=METHOD_SCOPES["/cognora.v1.AssistantHarnessService/ExecuteTurn"],
        uid="usr_01",
        sid="spc_01",
        cid="conv_01",
        rid="run_01",
        allowed_tools=("plan_query", "wrongbook_query"),
    )
    token = sign_token(SECRET, claims, ttl_seconds=60, now=1_000)
    verified = verify_token(
        SECRET,
        token,
        expected_issuer="business-api",
        expected_audience="ai-service",
        expected_scope="assistant:execute-turn",
        clock_skew_seconds=30,
        now=1_080,  # within 30s skew past exp=1060
    )
    assert verified.uid == "usr_01"
    assert verified.allowed_tools == ("plan_query", "wrongbook_query")

    with pytest.raises(TokenError):
        verify_token(
            SECRET,
            token,
            expected_issuer="business-api",
            expected_audience="ai-service",
            clock_skew_seconds=30,
            now=1_090,  # expired beyond skew
        )

    with pytest.raises(TokenError):
        verify_token(
            SECRET,
            token,
            expected_issuer="business-api",
            expected_audience="ai-service",
            expected_scope="inference:ocr",
            now=1_010,
        )

    with pytest.raises(TokenError):
        verify_token(
            b"x" * 32,
            token,
            expected_issuer="business-api",
            expected_audience="ai-service",
            now=1_010,
        )


def test_mtls_material_loading_and_peer_identity_check(tmp_path: Path) -> None:
    cert_pem, key_pem = _make_cert_pem("business-api", "business-api")
    cert_path = tmp_path / "client.crt"
    key_path = tmp_path / "client.key"
    ca_path = tmp_path / "ca.crt"
    cert_path.write_bytes(cert_pem)
    key_path.write_bytes(key_pem)
    ca_path.write_bytes(cert_pem)

    mat = load_tls_material(str(cert_path), str(key_path), str(ca_path))
    assert b"BEGIN CERTIFICATE" in mat.cert_pem
    verify_peer_cert([mat.cert_pem], "business-api")

    with pytest.raises(MtlsError):
        verify_peer_cert([mat.cert_pem], "unknown-service")
    with pytest.raises(MtlsError):
        verify_peer_cert([], "business-api")
