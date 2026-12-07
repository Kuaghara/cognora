"""mTLS peer identity checks for internal gRPC traffic."""

from __future__ import annotations

import re
from collections.abc import Iterable
from typing import Any

import grpc
from cryptography import x509
from cryptography.x509.oid import NameOID

_CERTIFICATE_PATTERN = re.compile(
    rb"-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----",
    re.DOTALL,
)


class PeerIdentityError(RuntimeError):
    """The peer certificate is missing or has the wrong service identity."""


class PeerIdentityInterceptor(grpc.ServerInterceptor):
    """Require every non-health RPC to present the configured client identity.

    TLS already verifies the certificate chain. This interceptor adds a
    service-level check so another certificate signed by the same CA cannot
    impersonate the only allowed internal caller.
    """

    def __init__(self, expected_identity: str) -> None:
        expected_identity = expected_identity.strip()
        if not expected_identity or any(ch.isspace() or ch in "/:" for ch in expected_identity):
            raise ValueError("expected peer identity must be a single service identity")
        self._expected_identity = expected_identity

    def intercept_service(self, continuation, handler_call_details):
        if handler_call_details.method.startswith("/grpc.health."):
            return continuation(handler_call_details)
        handler = continuation(handler_call_details)
        return _wrap_handler_with_identity(handler, self._expected_identity)


def certificate_identity(certificate_pem: bytes) -> str:
    """Return the single Common Name from the first PEM certificate."""
    match = _CERTIFICATE_PATTERN.search(certificate_pem)
    if match is None:
        raise PeerIdentityError("TLS certificate is not PEM encoded")
    try:
        certificate = x509.load_pem_x509_certificate(match.group(0))
    except ValueError as exc:
        raise PeerIdentityError("TLS certificate could not be parsed") from exc
    common_names = certificate.subject.get_attributes_for_oid(NameOID.COMMON_NAME)
    if len(common_names) != 1:
        raise PeerIdentityError("TLS certificate must contain exactly one common name")
    return common_names[0].value


def validate_local_certificate_identity(certificate_pem: bytes, expected_identity: str) -> str:
    """Validate the certificate this service is about to present as its own."""
    actual = certificate_identity(certificate_pem)
    expected = expected_identity.strip()
    if not expected:
        raise PeerIdentityError("configured service identity is required")
    if actual != expected:
        raise PeerIdentityError(
            f"local certificate identity {actual!r} does not match expected identity {expected!r}"
        )
    return actual


def _wrap_handler_with_identity(handler, expected_identity: str):
    if not isinstance(handler, grpc.RpcMethodHandler):
        return handler
    serializers = {
        "request_deserializer": handler.request_deserializer,
        "response_serializer": handler.response_serializer,
    }

    def require_identity(_context: Any) -> None:
        try:
            _require_peer_identity(_context, expected_identity)
        except PeerIdentityError as exc:
            _context.abort(grpc.StatusCode.PERMISSION_DENIED, str(exc))

    if handler.request_streaming and handler.response_streaming:

        def stream_stream(request_iterator, context):
            try:
                _require_peer_identity(context, expected_identity)
            except PeerIdentityError as exc:
                context.abort(grpc.StatusCode.PERMISSION_DENIED, str(exc))
            yield from handler.stream_stream(request_iterator, context)

        return grpc.stream_stream_rpc_method_handler(stream_stream, **serializers)

    if handler.request_streaming:

        def stream_unary(request_iterator, context):
            try:
                _require_peer_identity(context, expected_identity)
            except PeerIdentityError as exc:
                context.abort(grpc.StatusCode.PERMISSION_DENIED, str(exc))
            return handler.stream_unary(request_iterator, context)

        return grpc.stream_unary_rpc_method_handler(stream_unary, **serializers)

    if handler.response_streaming:

        def unary_stream(request, context):
            try:
                _require_peer_identity(context, expected_identity)
            except PeerIdentityError as exc:
                context.abort(grpc.StatusCode.PERMISSION_DENIED, str(exc))
            yield from handler.unary_stream(request, context)

        return grpc.unary_stream_rpc_method_handler(unary_stream, **serializers)

    def unary_unary(request, context):
        require_identity(context)
        return handler.unary_unary(request, context)

    return grpc.unary_unary_rpc_method_handler(unary_unary, **serializers)


def _require_peer_identity(context: Any, expected_identity: str) -> None:
    auth_context = context.auth_context()
    raw_certificates = (
        auth_context.get("x509_pem_cert")
        or auth_context.get("x509_pem_cert_chain")
        or auth_context.get("ssl_peer_cert_chain")
        or auth_context.get("ssl_peer_cert")
    )
    certificates = _auth_context_bytes(raw_certificates)
    if not certificates:
        raise PeerIdentityError("mTLS client certificate is missing")
    actual_identity = certificate_identity(certificates[0])
    if actual_identity != expected_identity:
        raise PeerIdentityError(
            f"peer certificate identity {actual_identity!r} "
            f"does not match expected identity {expected_identity!r}"
        )


def _auth_context_bytes(values: Any) -> list[bytes]:
    if values is None:
        return []
    if isinstance(values, (bytes, bytearray)):
        return [bytes(values)]
    if isinstance(values, str):
        return [values.encode("utf-8")]
    if isinstance(values, Iterable):
        result: list[bytes] = []
        for value in values:
            if isinstance(value, (bytes, bytearray)):
                result.append(bytes(value))
            elif isinstance(value, str):
                result.append(value.encode("utf-8"))
        return result
    return []
