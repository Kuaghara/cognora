"""Async gRPC interceptors for structured logging and mTLS + delegated JWT auth."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator, Awaitable, Callable
from typing import Any

import grpc

from app.auth.errors import AuthError
from app.auth.mtls import verify_peer_cert
from app.auth.token import (
    METHOD_SCOPES,
    InternalClaims,
    reset_verified_claims,
    set_verified_claims,
    verify_token,
)
from app.util.clock import monotonic_ms
from app.util.logging import bind_log_context

_LOG = logging.getLogger(__name__)
_HEALTH_PREFIXES = ("/cognora.v1.HealthService/", "/grpc.health.")


class LoggingInterceptor(grpc.aio.ServerInterceptor):
    """Record structured JSON RPC method, latency, and error status."""

    async def intercept_service(
        self,
        continuation: Callable[[grpc.HandlerCallDetails], Awaitable[Any]],
        handler_call_details: grpc.HandlerCallDetails,
    ) -> Any:
        """Wrap resolved RPC handler with request_id context and timing log."""
        handler = await continuation(handler_call_details)
        if handler is None:
            return None
        method = handler_call_details.method
        req_id = _metadata_value(handler_call_details.invocation_metadata, "x-request-id")
        return _wrap_handler(handler, method=method, req_id=req_id, claims=None, auth_check=None)


class AuthInterceptor(grpc.aio.ServerInterceptor):
    """Verify mTLS peer certificate identity and HS256 delegated JWT metadata."""

    def __init__(
        self,
        *,
        secret: bytes,
        expected_issuer: str = "business-api",
        expected_audience: str = "ai-service",
        peer_identity: str = "business-api",
        clock_skew_seconds: int = 30,
        mtls_enabled: bool = True,
    ) -> None:
        self._secret = secret
        self._issuer = expected_issuer
        self._audience = expected_audience
        self._peer_identity = peer_identity
        self._clock_skew = clock_skew_seconds
        self._mtls_enabled = mtls_enabled

    async def intercept_service(
        self,
        continuation: Callable[[grpc.HandlerCallDetails], Awaitable[Any]],
        handler_call_details: grpc.HandlerCallDetails,
    ) -> Any:
        """Authenticate incoming call before passing execution to the servicer."""
        method = handler_call_details.method
        if method.startswith(_HEALTH_PREFIXES):
            return await continuation(handler_call_details)
        handler = await continuation(handler_call_details)
        if handler is None:
            return None
        raw_auth = _metadata_value(handler_call_details.invocation_metadata, "authorization")
        try:
            claims = self._verify_bearer(raw_auth, method)
        except AuthError:
            _LOG.warning("grpc jwt rejected", exc_info=True, extra={"method": method})
            return _unauth_handler(handler)
        mtls_check = self._verify_mtls if self._mtls_enabled else None
        return _wrap_handler(
            handler, method=method, req_id="", claims=claims, auth_check=mtls_check
        )

    def _verify_bearer(self, header: str, method: str) -> InternalClaims:
        parts = header.split()
        if len(parts) != 2 or parts[0].lower() != "bearer":
            raise AuthError("missing bearer authorization metadata")
        return verify_token(
            self._secret,
            parts[1],
            expected_issuer=self._issuer,
            expected_audience=self._audience,
            expected_scope=METHOD_SCOPES.get(method),
            clock_skew_seconds=self._clock_skew,
        )

    def _verify_mtls(self, context: grpc.aio.ServicerContext[Any, Any]) -> None:
        auth_ctx = context.auth_context()
        certs = auth_ctx.get("x509_pem_cert") or ()
        verify_peer_cert(certs, self._peer_identity)


def _metadata_value(metadata: Any, key: str) -> str:
    if not metadata:
        return ""
    low = key.lower()
    for item_k, item_v in metadata:
        if str(item_k).lower() == low:
            return (
                item_v.decode("utf-8", errors="ignore")
                if isinstance(item_v, bytes)
                else str(item_v)
            )
    return ""


def _unauth_handler(handler: Any) -> Any:
    if handler.request_streaming and handler.response_streaming:

        async def _ss(_req: Any, ctx: grpc.aio.ServicerContext[Any, Any]) -> AsyncIterator[Any]:
            await ctx.abort(grpc.StatusCode.UNAUTHENTICATED, "authentication failed")
            if False:  # pragma: no cover
                yield None

        return grpc.stream_stream_rpc_method_handler(_ss)
    if handler.response_streaming:

        async def _us(_req: Any, ctx: grpc.aio.ServicerContext[Any, Any]) -> AsyncIterator[Any]:
            await ctx.abort(grpc.StatusCode.UNAUTHENTICATED, "authentication failed")
            if False:  # pragma: no cover
                yield None

        return grpc.unary_stream_rpc_method_handler(_us)

    async def _uu(_req: Any, ctx: grpc.aio.ServicerContext[Any, Any]) -> Any:
        await ctx.abort(grpc.StatusCode.UNAUTHENTICATED, "authentication failed")

    return (
        grpc.stream_unary_rpc_method_handler(_uu)
        if handler.request_streaming
        else grpc.unary_unary_rpc_method_handler(_uu)
    )


def _wrap_handler(
    handler: Any,
    *,
    method: str,
    req_id: str,
    claims: InternalClaims | None,
    auth_check: Callable[[grpc.aio.ServicerContext[Any, Any]], None] | None,
) -> Any:
    ser = {
        "request_deserializer": handler.request_deserializer,
        "response_serializer": handler.response_serializer,
    }
    if handler.request_streaming and handler.response_streaming:
        return grpc.stream_stream_rpc_method_handler(
            _wrap_stream(handler.stream_stream, method, req_id, claims, auth_check), **ser
        )
    if handler.response_streaming:
        return grpc.unary_stream_rpc_method_handler(
            _wrap_stream(handler.unary_stream, method, req_id, claims, auth_check), **ser
        )
    if handler.request_streaming:
        return grpc.stream_unary_rpc_method_handler(
            _wrap_unary(handler.stream_unary, method, req_id, claims, auth_check), **ser
        )
    return grpc.unary_unary_rpc_method_handler(
        _wrap_unary(handler.unary_unary, method, req_id, claims, auth_check), **ser
    )


def _wrap_unary(
    fn: Callable[[Any, Any], Awaitable[Any]],
    method: str,
    req_id: str,
    claims: InternalClaims | None,
    auth_check: Callable[[grpc.aio.ServicerContext[Any, Any]], None] | None,
) -> Callable[[Any, Any], Awaitable[Any]]:
    async def _call(req: Any, ctx: grpc.aio.ServicerContext[Any, Any]) -> Any:
        if auth_check is not None:
            try:
                auth_check(ctx)
            except AuthError:
                _LOG.warning("grpc mtls peer check failed", exc_info=True, extra={"method": method})
                await ctx.abort(grpc.StatusCode.UNAUTHENTICATED, "authentication failed")
        start = monotonic_ms()
        tok = set_verified_claims(claims) if claims is not None else None
        try:
            with bind_log_context(
                request_id=req_id or None,
                run_id=claims.rid if claims else None,
                conversation_id=claims.cid if claims else None,
            ):
                resp = await fn(req, ctx)
                if claims is None:
                    _LOG.info(
                        "grpc rpc completed",
                        extra={"method": method, "duration_ms": round(monotonic_ms() - start, 2)},
                    )
                return resp
        finally:
            if tok is not None:
                reset_verified_claims(tok)

    return _call


def _wrap_stream(
    fn: Callable[[Any, Any], AsyncIterator[Any]],
    method: str,
    req_id: str,
    claims: InternalClaims | None,
    auth_check: Callable[[grpc.aio.ServicerContext[Any, Any]], None] | None,
) -> Callable[[Any, Any], AsyncIterator[Any]]:
    async def _call(req: Any, ctx: grpc.aio.ServicerContext[Any, Any]) -> AsyncIterator[Any]:
        if auth_check is not None:
            try:
                auth_check(ctx)
            except AuthError:
                _LOG.warning("grpc mtls peer check failed", exc_info=True, extra={"method": method})
                await ctx.abort(grpc.StatusCode.UNAUTHENTICATED, "authentication failed")
        start = monotonic_ms()
        tok = set_verified_claims(claims) if claims is not None else None
        try:
            with bind_log_context(
                request_id=req_id or None,
                run_id=claims.rid if claims else None,
                conversation_id=claims.cid if claims else None,
            ):
                async for item in fn(req, ctx):
                    yield item
                if claims is None:
                    _LOG.info(
                        "grpc stream completed",
                        extra={"method": method, "duration_ms": round(monotonic_ms() - start, 2)},
                    )
        finally:
            if tok is not None:
                reset_verified_claims(tok)

    return _call
