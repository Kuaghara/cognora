"""Lazy gRPC client for the business-api BusinessToolService scaffold."""

from __future__ import annotations

import grpc

from app.auth import InternalClaims, internal_auth_metadata
from zhijian.v1 import business_tool_pb2, business_tool_pb2_grpc


class BusinessToolClient:
    """Owns a lazy connection so an unavailable business-api does not block startup."""

    def __init__(
        self,
        address: str,
        *,
        channel: grpc.Channel | None = None,
        options: tuple[tuple[str, object], ...] = (),
        channel_credentials: grpc.ChannelCredentials | None = None,
        internal_auth_secret: bytes = b"",
        internal_auth_ttl_seconds: int = 600,
    ) -> None:
        address = address.strip()
        if not address:
            raise ValueError("business-api gRPC address is required")
        self._address = address
        self._options = options
        self._channel_credentials = channel_credentials
        self._owns_channel = channel is None
        self._channel = channel or (
            grpc.secure_channel(address, channel_credentials, options=options)
            if channel_credentials is not None
            else grpc.insecure_channel(address, options=options)
        )
        self._stub = business_tool_pb2_grpc.BusinessToolServiceStub(self._channel)
        self._internal_auth_secret = internal_auth_secret
        self._internal_auth_ttl_seconds = internal_auth_ttl_seconds

    @property
    def address(self) -> str:
        return self._address

    def ping(self, request_id: str = "", *, timeout: float = 3.0):
        response = self._stub.PingBusinessTool(
            business_tool_pb2.PingBusinessToolRequest(request_id=request_id),
            metadata=self._metadata(request_id),
            timeout=timeout,
        )
        return response

    def execute(
        self,
        *,
        request_id: str,
        tool_name: str,
        arguments_json: str,
        lease,
        approval_sequence: int = 0,
        idempotency_key: str = "",
        arguments_hash: str = "",
        timeout: float = 30.0,
    ):
        return self._stub.ExecuteBusinessTool(
            business_tool_pb2.ExecuteBusinessToolRequest(
                request_id=request_id,
                tool_name=tool_name,
                arguments_json=arguments_json,
                lease=lease,
                approval_sequence=approval_sequence,
                idempotency_key=idempotency_key,
                arguments_hash=arguments_hash,
            ),
            metadata=self._metadata(request_id, lease=lease),
            timeout=timeout,
        )

    async def execute_async(
        self,
        *,
        request_id: str,
        tool_name: str,
        arguments_json: str,
        lease,
        approval_sequence: int = 0,
        idempotency_key: str = "",
        arguments_hash: str = "",
        rpc_timeout: float = 30.0,
    ):
        """Execute a tool on the active asyncio loop so cancellation propagates."""

        channel = (
            grpc.aio.secure_channel(
                self._address,
                self._channel_credentials,
                options=self._options,
            )
            if self._channel_credentials is not None
            else grpc.aio.insecure_channel(self._address, options=self._options)
        )
        try:
            stub = business_tool_pb2_grpc.BusinessToolServiceStub(channel)
            return await stub.ExecuteBusinessTool(
                business_tool_pb2.ExecuteBusinessToolRequest(
                    request_id=request_id,
                    tool_name=tool_name,
                    arguments_json=arguments_json,
                    lease=lease,
                    approval_sequence=approval_sequence,
                    idempotency_key=idempotency_key,
                    arguments_hash=arguments_hash,
                ),
                metadata=self._metadata(request_id, lease=lease),
                timeout=rpc_timeout,
            )
        finally:
            await channel.close()

    def _metadata(self, request_id: str, *, lease=None):
        if not self._internal_auth_secret:
            return ()
        claims = InternalClaims(
            iss="ai-service",
            aud="business-api",
            sub="ai-service",
            scope="business-tools:execute",
            jti=request_id or "business-tool",
        )
        if lease is not None:
            claims = InternalClaims(
                iss="ai-service",
                aud="business-api",
                sub=lease.user_id,
                scope="business-tools:execute",
                uid=lease.user_id,
                sid=lease.space_id,
                cid=lease.conversation_id,
                rid=lease.run_id,
                lid=lease.lease_id,
                gen=lease.lease_generation,
                jti=request_id or "business-tool",
            )
        return internal_auth_metadata(
            self._internal_auth_secret,
            claims,
            self._internal_auth_ttl_seconds,
        )

    def close(self) -> None:
        if self._owns_channel:
            self._channel.close()
