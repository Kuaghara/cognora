"""Lazy grpc.aio BusinessToolService client with 12 MB caps and delegated JWT."""

from __future__ import annotations

import logging
from dataclasses import dataclass

import grpc
from cognora.v1 import business_tool_pb2, business_tool_pb2_grpc

from app.auth.mtls import TlsMaterial, load_tls_material
from app.auth.token import InternalClaims, auth_metadata, get_verified_claims
from app.clients.errors import ToolClientError
from app.config.models import DEFAULT_GRPC_MAX_BYTES

_LOG = logging.getLogger(__name__)

ALLOWED_REVERSE_TOOLS = frozenset(
    {
        "plan_query",
        "wrongbook_query",
        "report_query",
        "plan_update",
        "target_date_update",
        "recite_article_create",
        "recommendation_generate",
    }
)


@dataclass(frozen=True, slots=True)
class ToolCallResult:
    """Structured result returned from business-api BusinessToolService."""

    request_id: str
    result_json: str
    is_error: bool = False
    error_code: str = ""
    error_message: str = ""


class BusinessToolClient:
    """Reverse gRPC client to business-api with lazy channel and 12 MB limits."""

    def __init__(
        self,
        *,
        target: str,
        auth_secret: bytes,
        identity: str = "ai-service",
        peer_identity: str = "business-api",
        peer_server_name: str = "business-api",
        delegated_ttl_seconds: int = 300,
        timeout_seconds: float = 15.0,
        max_recv_bytes: int = DEFAULT_GRPC_MAX_BYTES,
        max_send_bytes: int = DEFAULT_GRPC_MAX_BYTES,
        mtls_enabled: bool = True,
        tls_material: TlsMaterial | None = None,
        cert_path: str = "",
        key_path: str = "",
        ca_cert_path: str = "",
    ) -> None:
        self._target = target
        self._secret = auth_secret
        self._identity = identity
        self._peer_identity = peer_identity
        self._peer_server_name = peer_server_name
        self._ttl = delegated_ttl_seconds
        self._timeout = timeout_seconds
        self._max_recv = max_recv_bytes
        self._max_send = max_send_bytes
        self._mtls_enabled = mtls_enabled
        self._tls_material = tls_material
        self._cert_path = cert_path
        self._key_path = key_path
        self._ca_cert_path = ca_cert_path
        self._channel: grpc.aio.Channel | None = None
        self._stub: business_tool_pb2_grpc.BusinessToolServiceStub | None = None

    @property
    def channel_options(self) -> tuple[tuple[str, object], ...]:
        """Return explicit gRPC channel options including 12 MB message caps."""
        opts: list[tuple[str, object]] = [
            ("grpc.max_receive_message_length", self._max_recv),
            ("grpc.max_send_message_length", self._max_send),
        ]
        if self._mtls_enabled and self._peer_server_name:
            opts.append(("grpc.ssl_target_name_override", self._peer_server_name))
        return tuple(opts)

    def _ensure_stub(self) -> business_tool_pb2_grpc.BusinessToolServiceStub:
        if self._stub is not None:
            return self._stub
        opts = self.channel_options
        if self._mtls_enabled:
            mat = self._tls_material or load_tls_material(
                self._cert_path, self._key_path, self._ca_cert_path
            )
            creds = grpc.ssl_channel_credentials(
                root_certificates=mat.ca_pem,
                private_key=mat.key_pem,
                certificate_chain=mat.cert_pem,
            )
            self._channel = grpc.aio.secure_channel(self._target, creds, options=opts)
        else:
            self._channel = grpc.aio.insecure_channel(self._target, options=opts)
        self._stub = business_tool_pb2_grpc.BusinessToolServiceStub(self._channel)
        return self._stub

    def _build_metadata(
        self, *, scope: str, request_id: str, run_id: str
    ) -> tuple[tuple[str, str], ...]:
        incoming = get_verified_claims()
        claims = InternalClaims(
            iss=self._identity,
            aud=self._peer_identity,
            sub=incoming.sub if incoming else self._identity,
            scope=scope,
            uid=incoming.uid if incoming else None,
            sid=incoming.sid if incoming else None,
            cid=incoming.cid if incoming else None,
            rid=run_id or (incoming.rid if incoming else None),
            allowed_tools=incoming.allowed_tools if incoming else None,
        )
        return auth_metadata(self._secret, claims, self._ttl, request_id=request_id)

    async def ping(self, request_id: str) -> bool:
        """Probe business-api BusinessToolService readiness."""
        stub = self._ensure_stub()
        md = self._build_metadata(scope="business-tool:ping", request_id=request_id, run_id="")
        try:
            resp = await stub.PingBusinessTool(
                business_tool_pb2.PingBusinessToolRequest(request_id=request_id),
                metadata=md,
                timeout=self._timeout,
            )
        except grpc.aio.AioRpcError as exc:
            _LOG.warning("business tool ping failed", exc_info=True)
            raise ToolClientError("business tool service unavailable", code="5023") from exc
        return resp.status.upper() == "OK"

    async def execute(
        self,
        *,
        request_id: str,
        run_id: str,
        tool_name: str,
        arguments_json: str,
        idempotency_key: str,
        arguments_hash: str,
    ) -> ToolCallResult:
        """Execute a whitelisted reverse business tool against business-api."""
        if tool_name not in ALLOWED_REVERSE_TOOLS:
            raise ToolClientError(
                f"tool '{tool_name}' is not allowed on BusinessToolService", code="4030"
            )
        stub = self._ensure_stub()
        md = self._build_metadata(
            scope="business-tool:execute", request_id=request_id, run_id=run_id
        )
        req = business_tool_pb2.ExecuteBusinessToolRequest(
            request_id=request_id,
            run_id=run_id,
            tool_name=tool_name,
            arguments_json=arguments_json,
            idempotency_key=idempotency_key,
            arguments_hash=arguments_hash,
        )
        try:
            resp = await stub.ExecuteBusinessTool(req, metadata=md, timeout=self._timeout)
        except grpc.aio.AioRpcError as exc:
            _LOG.warning(
                "business tool rpc failed",
                exc_info=True,
                extra={"tool_name": tool_name, "grpc_code": str(exc.code())},
            )
            code = "5021" if exc.code() == grpc.StatusCode.DEADLINE_EXCEEDED else "5020"
            raise ToolClientError("business tool execution failed", code=code) from exc
        return ToolCallResult(
            request_id=resp.request_id,
            result_json=resp.result_json,
            is_error=resp.is_error,
            error_code=resp.error_code,
            error_message=resp.error_message,
        )

    async def close(self) -> None:
        """Close underlying gRPC channel if initialized."""
        if self._channel is not None:
            await self._channel.close()
            self._channel = None
            self._stub = None
