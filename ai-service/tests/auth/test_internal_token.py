from __future__ import annotations

import json
import time

import grpc
import pytest
from app.auth import InternalClaims, sign_internal_token, verify_internal_token
from app.auth.internal_token import (
    InternalTokenAuthInterceptor,
    InternalTokenError,
    verified_internal_claims,
)

SECRET = b"0123456789abcdef0123456789abcdef"


def test_internal_token_round_trip() -> None:
    token = sign_internal_token(
        SECRET,
        InternalClaims(
            iss="business-api",
            aud="ai-service",
            sub="usr_1",
            scope="assistant:chat",
            uid="usr_1",
            sid="space_1",
            jti="request-1",
        ),
        ttl_seconds=60,
    )

    claims = verify_internal_token(
        SECRET,
        token,
        expected_issuer="business-api",
        expected_audience="ai-service",
    )

    assert claims.sub == "usr_1"
    assert claims.sid == "space_1"
    assert claims.jti == "request-1"


def test_internal_token_rejects_tampering_and_wrong_audience() -> None:
    token = sign_internal_token(
        SECRET,
        InternalClaims(
            iss="ai-service",
            aud="business-api",
            sub="ai-service",
            scope="business-tools:execute",
            jti="request-1",
        ),
        ttl_seconds=60,
    )
    with pytest.raises(InternalTokenError):
        verify_internal_token(
            SECRET,
            token + "x",
            expected_issuer="ai-service",
            expected_audience="business-api",
        )
    with pytest.raises(InternalTokenError):
        verify_internal_token(
            SECRET,
            token,
            expected_issuer="business-api",
            expected_audience="ai-service",
        )


def test_internal_token_rejects_expired() -> None:
    token = sign_internal_token(
        SECRET,
        InternalClaims(
            iss="business-api",
            aud="ai-service",
            sub="usr_1",
            scope="assistant:chat",
            iat=int(time.time()) - 120,
            exp=int(time.time()) - 60,
            jti="request-1",
        ),
        ttl_seconds=60,
    )
    with pytest.raises(InternalTokenError):
        verify_internal_token(
            SECRET,
            token,
            expected_issuer="business-api",
            expected_audience="ai-service",
        )


class _Details:
    def __init__(self, method: str, metadata=()) -> None:
        self.method = method
        self.invocation_metadata = metadata


def _metadata(scope: str):
    token = sign_internal_token(
        SECRET,
        InternalClaims(
            iss="business-api",
            aud="ai-service",
            sub="usr_1",
            scope=scope,
            uid="usr_1",
            sid="space_1",
            cid="conv_1",
            rid="run_1",
            lid="lease_1",
            gen=1,
            jti="request-1",
        ),
        ttl_seconds=60,
    )
    return (("authorization", f"Bearer {token}"),)


def test_interceptor_binds_method_scope_and_injects_claims() -> None:
    interceptor = InternalTokenAuthInterceptor(SECRET)
    captured = {}

    def continuation(details):
        captured["details"] = details
        return object()

    result = interceptor.intercept_service(
        continuation,
        _Details(
            "/zhijian.v1.AssistantHarnessService/Chat",
            _metadata("assistant:chat"),
        ),
    )
    assert result is not None
    claims = json.loads(dict(captured["details"].invocation_metadata)["x-zhijian-internal-claims"])
    assert claims["uid"] == "usr_1"
    assert claims["rid"] == "run_1"


def test_interceptor_exposes_verified_claims_to_wrapped_handler() -> None:
    interceptor = InternalTokenAuthInterceptor(SECRET)

    def continuation(_details):
        return grpc.unary_unary_rpc_method_handler(
            lambda _request, context: verified_internal_claims(context)
        )

    handler = interceptor.intercept_service(
        continuation,
        _Details(
            "/zhijian.v1.AssistantHarnessService/CreateConversation",
            _metadata("assistant:conversation:create"),
        ),
    )

    claims = handler.unary_unary(object(), object())
    assert claims is not None
    assert claims.uid == "usr_1"
    assert claims.sid == "space_1"


def test_interceptor_rejects_wrong_method_scope() -> None:
    interceptor = InternalTokenAuthInterceptor(SECRET)

    def continuation(_details):
        raise AssertionError("wrong-scope request must not continue")

    outcome = interceptor.intercept_service(
        continuation,
        _Details(
            "/zhijian.v1.AssistantHarnessService/Chat",
            _metadata("inference:ocr"),
        ),
    )

    class _Context:
        def abort(self, code, message):
            raise RuntimeError(f"{code}:{message}")

    with pytest.raises(RuntimeError, match="PERMISSION_DENIED"):
        list(outcome.unary_stream(object(), _Context()))
