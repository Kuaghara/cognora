"""HS256 delegated tokens for private gRPC calls."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
from collections.abc import Mapping
from contextvars import ContextVar
from dataclasses import asdict, dataclass

import grpc

MINIMUM_SECRET_BYTES = 32
_VERIFIED_CLAIMS: ContextVar[InternalClaims | dict[str, object] | None] = ContextVar(
    "verified_internal_claims",
    default=None,
)


class InternalTokenError(RuntimeError):
    """An internal token is absent, malformed, expired or unauthorized."""


@dataclass(frozen=True, slots=True)
class InternalClaims:
    iss: str
    aud: str
    sub: str
    scope: str
    uid: str | None = None
    sid: str | None = None
    cid: str | None = None
    rid: str | None = None
    lid: str | None = None
    gen: int | None = None
    allowed_tools: tuple[str, ...] | None = None
    iat: int = 0
    exp: int = 0
    jti: str = ""


def sign_internal_token(secret: bytes, claims: InternalClaims, ttl_seconds: int) -> str:
    _validate_secret(secret)
    if ttl_seconds <= 0:
        raise ValueError("internal token TTL must be positive")
    now = int(time.time())
    payload = asdict(claims)
    if payload.get("allowed_tools") is None:
        payload.pop("allowed_tools", None)
    else:
        payload["allowed_tools"] = list(payload["allowed_tools"])
    payload["iat"] = payload["iat"] or now
    payload["exp"] = payload["exp"] or now + ttl_seconds
    header = _encode({"alg": "HS256", "typ": "JWT"})
    body = _encode(payload)
    unsigned = f"{header}.{body}"
    signature = hmac.new(secret, unsigned.encode("utf-8"), hashlib.sha256).digest()
    return f"{unsigned}.{_encode_bytes(signature)}"


def verify_internal_token(
    secret: bytes,
    raw: str,
    *,
    expected_issuer: str,
    expected_audience: str,
    clock_skew_seconds: int = 60,
) -> InternalClaims:
    _validate_secret(secret)
    if clock_skew_seconds < 0:
        raise ValueError("internal token clock skew must not be negative")
    parts = raw.split(".")
    if len(parts) != 3:
        raise InternalTokenError("internal token has an invalid format")
    unsigned = f"{parts[0]}.{parts[1]}"
    expected = hmac.new(secret, unsigned.encode("utf-8"), hashlib.sha256).digest()
    try:
        actual = _decode(parts[2])
    except ValueError as exc:
        raise InternalTokenError("internal token signature is malformed") from exc
    if not hmac.compare_digest(actual, expected):
        raise InternalTokenError("internal token signature is invalid")
    try:
        payload = json.loads(_decode(parts[1]))
        raw_tools = payload.get("allowed_tools")
        if raw_tools is not None:
            if not isinstance(raw_tools, list) or not all(isinstance(t, str) for t in raw_tools):
                raise ValueError("allowed_tools must be a list of strings")
            payload["allowed_tools"] = tuple(raw_tools)
        claims = InternalClaims(**payload)
    except (ValueError, TypeError, json.JSONDecodeError) as exc:
        raise InternalTokenError("internal token claims are malformed") from exc
    now = int(time.time())
    if claims.exp + clock_skew_seconds <= now:
        raise InternalTokenError("internal token has expired")
    if claims.iat > now + clock_skew_seconds:
        raise InternalTokenError("internal token was issued in the future")
    if claims.iss != expected_issuer or claims.aud != expected_audience:
        raise InternalTokenError("internal token issuer or audience is invalid")
    return claims


def internal_auth_metadata(
    secret: bytes,
    claims: InternalClaims,
    ttl_seconds: int,
) -> tuple[tuple[str, str], ...]:
    token = sign_internal_token(secret, claims, ttl_seconds)
    return (("authorization", f"Bearer {token}"),)


class InternalTokenAuthInterceptor(grpc.ServerInterceptor):
    """Verify delegated JWT metadata on private gRPC methods."""

    def __init__(
        self,
        secret: bytes,
        *,
        expected_issuer: str = "business-api",
        expected_audience: str = "ai-service",
        clock_skew_seconds: int = 60,
    ) -> None:
        _validate_secret(secret)
        self._secret = secret
        self._expected_issuer = expected_issuer
        self._expected_audience = expected_audience
        self._clock_skew_seconds = clock_skew_seconds

    def intercept_service(self, continuation, handler_call_details):
        method = handler_call_details.method
        if method.startswith("/grpc.health."):
            return continuation(handler_call_details)
        metadata = dict(handler_call_details.invocation_metadata or ())
        authorization = metadata.get("authorization", "")
        parts = authorization.split()
        if len(parts) != 2 or parts[0].lower() != "bearer":
            return _abort_handler(
                grpc.StatusCode.UNAUTHENTICATED,
                "internal token is required",
                method,
            )
        try:
            claims = verify_internal_token(
                self._secret,
                parts[1],
                expected_issuer=self._expected_issuer,
                expected_audience=self._expected_audience,
                clock_skew_seconds=self._clock_skew_seconds,
            )
        except InternalTokenError as exc:
            return _abort_handler(grpc.StatusCode.UNAUTHENTICATED, str(exc), method)
        expected_scope = _METHOD_SCOPES.get(method)
        if expected_scope is None or claims.scope != expected_scope:
            return _abort_handler(
                grpc.StatusCode.PERMISSION_DENIED,
                "internal token scope does not authorize this RPC",
                method,
            )
        metadata = tuple(dict(handler_call_details.invocation_metadata or ()).items())
        metadata += (("x-zhijian-internal-claims", json.dumps(asdict(claims), sort_keys=True)),)
        handler = continuation(
            _HandlerCallDetails(method=method, invocation_metadata=metadata)
        )
        return _wrap_handler_with_claims(handler, claims)


def verified_internal_claims(context) -> InternalClaims | dict[str, object] | None:
    """Return claims verified for the active interceptor-wrapped call."""
    claims = _VERIFIED_CLAIMS.get()
    if claims is not None:
        return claims
    try:
        metadata = dict(context.invocation_metadata() or ())
        raw = metadata.get("x-zhijian-internal-claims")
        if raw:
            claims = json.loads(raw)
            if isinstance(claims, dict):
                return claims
    except (AttributeError, TypeError, ValueError, json.JSONDecodeError):
        return None
    return None


_METHOD_SCOPES = {
    "/zhijian.v1.AssistantHarnessService/PingAssistantHarness": "assistant:ping",
    "/zhijian.v1.AssistantHarnessService/CreateConversation": "assistant:conversation:create",
    "/zhijian.v1.AssistantHarnessService/ListConversations": "assistant:conversation:list",
    "/zhijian.v1.AssistantHarnessService/GetConversation": "assistant:conversation:get",
    "/zhijian.v1.AssistantHarnessService/GetMessages": "assistant:messages:get",
    "/zhijian.v1.AssistantHarnessService/RenameConversation": "assistant:conversation:rename",
    "/zhijian.v1.AssistantHarnessService/DeleteConversation": "assistant:conversation:delete",
    "/zhijian.v1.AssistantHarnessService/ResolveTurn": "assistant:resolve-turn",
    "/zhijian.v1.AssistantHarnessService/Chat": "assistant:chat",
    "/zhijian.v1.AssistantHarnessService/ResumeRun": "assistant:resume",
    "/zhijian.v1.AssistantHarnessService/InterpretReport": "report:interpret",
    "/zhijian.v1.AssistantHarnessService/GenerateRecommendations": "recommendation:generate",
    "/zhijian.v1.AssistantHarnessService/QuickReaderChat": "reader:quick-chat",
    "/zhijian.v1.AssistantHarnessService/SaveQuickReaderConversation": "reader:save-conversation",
    "/zhijian.v1.AssistantHarnessService/CorrectText": "assistant:correct-text",
    "/zhijian.v1.InferenceService/PingInference": "inference:ping",
    "/zhijian.v1.InferenceService/RecognizeOcr": "inference:ocr",
    "/zhijian.v1.InferenceService/TranscribeAsr": "inference:asr",
    "/zhijian.v1.InferenceService/TranscribeAsrStream": "inference:asr-stream",
    "/zhijian.v1.InferenceService/PhotoSolve": "inference:photo-solve",
    "/zhijian.v1.InferenceService/PhotoJudge": "inference:photo-judge",
    "/zhijian.v1.InferenceService/GetPhotoReference": "inference:photo-reference",
    "/zhijian.v1.InferenceService/RestorePhotoReference": "inference:photo-reference",
    "/zhijian.v1.InferenceService/ReciteReview": "inference:recite-review",
}


class _HandlerCallDetails(grpc.HandlerCallDetails):
    def __init__(self, *, method: str, invocation_metadata) -> None:
        self._method = method
        self._invocation_metadata = tuple(invocation_metadata)

    @property
    def method(self) -> str:
        return self._method

    @property
    def invocation_metadata(self):
        return self._invocation_metadata


def _wrap_handler_with_claims(handler, claims: InternalClaims):
    if not isinstance(handler, grpc.RpcMethodHandler):
        return handler
    serializers = {
        "request_deserializer": handler.request_deserializer,
        "response_serializer": handler.response_serializer,
    }
    if handler.request_streaming and handler.response_streaming:

        def stream_stream(request_iterator, context):
            token = _VERIFIED_CLAIMS.set(claims)
            try:
                yield from handler.stream_stream(request_iterator, context)
            finally:
                _VERIFIED_CLAIMS.reset(token)

        return grpc.stream_stream_rpc_method_handler(stream_stream, **serializers)

    if handler.request_streaming:

        def stream_unary(request_iterator, context):
            token = _VERIFIED_CLAIMS.set(claims)
            try:
                return handler.stream_unary(request_iterator, context)
            finally:
                _VERIFIED_CLAIMS.reset(token)

        return grpc.stream_unary_rpc_method_handler(stream_unary, **serializers)

    if handler.response_streaming:

        def unary_stream(request, context):
            token = _VERIFIED_CLAIMS.set(claims)
            try:
                yield from handler.unary_stream(request, context)
            finally:
                _VERIFIED_CLAIMS.reset(token)

        return grpc.unary_stream_rpc_method_handler(unary_stream, **serializers)

    def unary_unary(request, context):
        token = _VERIFIED_CLAIMS.set(claims)
        try:
            return handler.unary_unary(request, context)
        finally:
            _VERIFIED_CLAIMS.reset(token)

    return grpc.unary_unary_rpc_method_handler(unary_unary, **serializers)


_STREAMING_METHODS = frozenset(
    {
        "/zhijian.v1.AssistantHarnessService/Chat",
        "/zhijian.v1.AssistantHarnessService/ResumeRun",
        "/zhijian.v1.AssistantHarnessService/InterpretReport",
        "/zhijian.v1.AssistantHarnessService/QuickReaderChat",
        "/zhijian.v1.InferenceService/PhotoSolve",
        "/zhijian.v1.InferenceService/PhotoJudge",
        "/zhijian.v1.InferenceService/ReciteReview",
    }
)

_BIDI_METHODS = frozenset(
    {
        "/zhijian.v1.InferenceService/TranscribeAsrStream",
    }
)


def _abort_handler(code: grpc.StatusCode, message: str, method: str):
    if method in _BIDI_METHODS:

        def abort_stream(_requests, context):
            context.abort(code, message)

        return grpc.stream_stream_rpc_method_handler(abort_stream)

    def abort(request, context):
        context.abort(code, message)

    if method in _STREAMING_METHODS:
        return grpc.unary_stream_rpc_method_handler(abort)
    return grpc.unary_unary_rpc_method_handler(abort)


def _validate_secret(secret: bytes) -> None:
    if len(secret) < MINIMUM_SECRET_BYTES:
        raise ValueError(f"internal auth secret must contain at least {MINIMUM_SECRET_BYTES} bytes")


def _encode(value: Mapping[str, object]) -> str:
    return _encode_bytes(
        json.dumps(value, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8")
    )


def _encode_bytes(value: bytes) -> str:
    return base64.urlsafe_b64encode(value).rstrip(b"=").decode("ascii")


def _decode(value: str) -> bytes:
    padding = "=" * (-len(value) % 4)
    return base64.urlsafe_b64decode(value + padding)
