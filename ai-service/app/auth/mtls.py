"""mTLS PEM material loader and X.509 peer identity verification."""

from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path

from cryptography import x509
from cryptography.x509.oid import NameOID

from app.auth.errors import MtlsError


@dataclass(frozen=True, slots=True)
class TlsMaterial:
    """Loaded PEM bytes for mutual TLS server or client credentials."""

    cert_pem: bytes
    key_pem: bytes
    ca_pem: bytes


def load_tls_material(cert_path: str, key_path: str, ca_path: str) -> TlsMaterial:
    """Read and validate PEM certificate, private key, and CA bundle files."""
    if not cert_path or not key_path or not ca_path:
        raise MtlsError("mTLS cert_path, key_path, and ca_cert_path are required")
    cert_pem = _read_pem(Path(cert_path), "certificate")
    key_pem = _read_pem(Path(key_path), "private key")
    ca_pem = _read_pem(Path(ca_path), "CA bundle")
    try:
        x509.load_pem_x509_certificate(cert_pem)
        x509.load_pem_x509_certificate(ca_pem)
    except ValueError as exc:
        raise MtlsError("mTLS certificate PEM is invalid") from exc
    return TlsMaterial(cert_pem=cert_pem, key_pem=key_pem, ca_pem=ca_pem)


def verify_peer_cert(cert_blobs: Iterable[bytes], expected_identity: str) -> None:
    """Verify at least one presented peer certificate matches expected CN or SAN."""
    if not expected_identity:
        raise MtlsError("expected peer identity must be non-empty")
    blobs = list(cert_blobs)
    if not blobs:
        raise MtlsError("peer did not present an mTLS certificate")
    for raw in blobs:
        identities = _extract_identities(raw)
        if expected_identity in identities:
            return
    raise MtlsError(f"peer certificate does not match expected identity '{expected_identity}'")


def _read_pem(path: Path, label: str) -> bytes:
    if not path.is_file():
        raise MtlsError(f"mTLS {label} file not found: {path}")
    try:
        data = path.read_bytes()
    except OSError as exc:
        raise MtlsError(f"failed to read mTLS {label} file: {path}") from exc
    if not data.strip():
        raise MtlsError(f"mTLS {label} file is empty: {path}")
    return data


def _extract_identities(raw: bytes) -> set[str]:
    cert = _load_cert(raw)
    names: set[str] = set()
    for attr in cert.subject.get_attributes_for_oid(NameOID.COMMON_NAME):
        if isinstance(attr.value, str) and attr.value.strip():
            names.add(attr.value.strip())
    try:
        san = cert.extensions.get_extension_for_class(x509.SubjectAlternativeName).value
    except x509.ExtensionNotFound:
        return names
    for dns in san.get_values_for_type(x509.DNSName):
        if dns.strip():
            names.add(dns.strip())
    return names


def _load_cert(raw: bytes) -> x509.Certificate:
    try:
        if b"BEGIN CERTIFICATE" in raw:
            return x509.load_pem_x509_certificate(raw)
        return x509.load_der_x509_certificate(raw)
    except ValueError as exc:
        raise MtlsError("peer certificate bytes could not be parsed") from exc
