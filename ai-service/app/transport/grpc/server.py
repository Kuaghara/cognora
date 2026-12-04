"""Native grpc.aio.server factory with explicit 12 MB message caps and mTLS."""

from __future__ import annotations

from typing import Any

import grpc
from cognora.v1 import assistant_harness_pb2_grpc, health_pb2_grpc, inference_pb2_grpc

from app.auth.mtls import TlsMaterial, load_tls_material
from app.config.models import DEFAULT_GRPC_MAX_BYTES
from app.transport.grpc.assistant_servicer import AssistantServicer
from app.transport.grpc.health_servicer import HealthServicer
from app.transport.grpc.interceptors import AuthInterceptor, LoggingInterceptor


def build_server_options(
    *,
    max_recv_bytes: int = DEFAULT_GRPC_MAX_BYTES,
    max_send_bytes: int = DEFAULT_GRPC_MAX_BYTES,
) -> tuple[tuple[str, int], ...]:
    """Return explicit gRPC server options enforcing 12 MB send/receive limits."""
    return (
        ("grpc.max_receive_message_length", max_recv_bytes),
        ("grpc.max_send_message_length", max_send_bytes),
    )


def _bind_port(
    server: grpc.aio.Server,
    bind_addr: str,
    *,
    mtls_enabled: bool,
    tls_material: TlsMaterial | None,
    cert_path: str,
    key_path: str,
    ca_cert_path: str,
) -> int:
    if not mtls_enabled:
        return server.add_insecure_port(bind_addr)
    mat = tls_material or load_tls_material(cert_path, key_path, ca_cert_path)
    creds = grpc.ssl_server_credentials(
        [(mat.key_pem, mat.cert_pem)],
        root_certificates=mat.ca_pem,
        require_client_auth=True,
    )
    return server.add_secure_port(bind_addr, creds)


def create_grpc_server(
    *,
    bind_addr: str,
    health_servicer: HealthServicer,
    assistant_servicer: AssistantServicer,
    inference_servicer: inference_pb2_grpc.InferenceServiceServicer | None = None,
    auth_secret: bytes | None = None,
    expected_issuer: str = "business-api",
    expected_audience: str = "ai-service",
    peer_identity: str = "business-api",
    clock_skew_seconds: int = 30,
    mtls_enabled: bool = True,
    tls_material: TlsMaterial | None = None,
    cert_path: str = "",
    key_path: str = "",
    ca_cert_path: str = "",
    max_recv_bytes: int = DEFAULT_GRPC_MAX_BYTES,
    max_send_bytes: int = DEFAULT_GRPC_MAX_BYTES,
) -> tuple[grpc.aio.Server, int]:
    """Create and bind a native grpc.aio.server() with interceptors and 12 MB limits."""
    interceptors: list[Any] = [LoggingInterceptor()]
    if auth_secret is not None:
        interceptors.append(
            AuthInterceptor(
                secret=auth_secret,
                expected_issuer=expected_issuer,
                expected_audience=expected_audience,
                peer_identity=peer_identity,
                clock_skew_seconds=clock_skew_seconds,
                mtls_enabled=mtls_enabled,
            )
        )
    options = build_server_options(max_recv_bytes=max_recv_bytes, max_send_bytes=max_send_bytes)
    server = grpc.aio.server(interceptors=interceptors, options=options)
    health_pb2_grpc.add_HealthServiceServicer_to_server(health_servicer, server)
    assistant_harness_pb2_grpc.add_AssistantHarnessServiceServicer_to_server(
        assistant_servicer, server
    )
    if inference_servicer is not None:
        inference_pb2_grpc.add_InferenceServiceServicer_to_server(inference_servicer, server)
    port = _bind_port(
        server,
        bind_addr,
        mtls_enabled=mtls_enabled,
        tls_material=tls_material,
        cert_path=cert_path,
        key_path=key_path,
        ca_cert_path=ca_cert_path,
    )
    return server, port
