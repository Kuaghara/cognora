"""HS256 delegated internal JWT signing, verification, and scope registry."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
from collections.abc import Mapping
from contextvars import ContextVar, Token
from dataclasses import asdict, dataclass

from app.auth.errors import TokenError
from app.util.ids import new_id

MIN_SECRET_BYTES = 32
_CLAIMS_VAR: ContextVar[InternalClaims | None] = ContextVar("cognora_claims", default=None)

METHOD_SCOPES: dict[str, str] = {
    "/cognora.v1.AssistantHarnessService/PingAssistantHarness": "assistant:ping",
    "/cognora.v1.AssistantHarnessService/ExecuteTurn": "assistant:execute-turn",
    "/cognora.v1.AssistantHarnessService/InterpretReport": "report:interpret",
    "/cognora.v1.AssistantHarnessService/GenerateRecommendations": "recommendation:generate",
    "/cognora.v1.AssistantHarnessService/QuickReaderChat": "reader:quick-chat",
    "/cognora.v1.AssistantHarnessService/CorrectText": "assistant:correct-text",
    "/cognora.v1.InferenceService/PingInference": "inference:ping",
    "/cognora.v1.InferenceService/RecognizeOcr": "inference:ocr",
    "/cognora.v1.InferenceService/TranscribeAsr": "inference:asr",
    "/cognora.v1.InferenceService/TranscribeAsrStream": "inference:asr-stream",
    "/cognora.v1.InferenceService/PhotoSolve": "inference:photo-solve",
    "/cognora.v1.InferenceService/PhotoJudge": "inference:photo-judge",
    "/cognora.v1.InferenceService/ReciteReview": "inference:recite-review",
    "/cognora.v1.BusinessToolService/PingBusinessTool": "business-tool:ping",
    "/cognora.v1.BusinessToolService/ExecuteBusinessTool": "business-tool:execute",
}


@dataclass(frozen=True, slots=True)
class InternalClaims:
    """Delegated JWT claims shared between Go business-api and Python ai-service."""

    iss: str
    aud: str
    sub: str
    scope: str
    uid: str | None = None
    sid: str | None = None
    cid: str | None = None
    rid: str | None = None
    allowed_tools: tuple[str, ...] | None = None
    iat: int = 0
    exp: int = 0
    jti: str = ""


def get_verified_claims() -> InternalClaims | None:
    """Return the verified delegated JWT claims for the current RPC task."""
    return _CLAIMS_VAR.get()


def set_verified_claims(claims: InternalClaims | None) -> Token[InternalClaims | None]:
    """Bind verified delegated JWT claims into the active async context."""
    return _CLAIMS_VAR.set(claims)


def reset_verified_claims(token: Token[InternalClaims | None]) -> None:
    """Restore previous delegated JWT claims context."""
    _CLAIMS_VAR.reset(token)


def sign_token(
    secret: bytes,
    claims: InternalClaims,
    ttl_seconds: int,
    *,
    now: int | None = None,
) -> str:
    """Sign an HS256 delegated internal JWT."""
    _check_secret(secret)
    if ttl_seconds <= 0:
        raise ValueError("ttl_seconds must be positive")
    ts = int(time.time()) if now is None else now
    payload = asdict(claims)
    for key in ("uid", "sid", "cid", "rid", "allowed_tools"):
        if payload.get(key) is None:
            payload.pop(key, None)
    if "allowed_tools" in payload:
        payload["allowed_tools"] = list(payload["allowed_tools"])
    payload["iat"] = claims.iat or ts
    payload["exp"] = claims.exp or (payload["iat"] + ttl_seconds)
    payload["jti"] = claims.jti or new_id("jti")
    unsigned = f"{_encode_json({'alg': 'HS256', 'typ': 'JWT'})}.{_encode_json(payload)}"
    sig = hmac.new(secret, unsigned.encode("utf-8"), hashlib.sha256).digest()
    return f"{unsigned}.{_b64_encode(sig)}"


def verify_token(
    secret: bytes,
    raw: str,
    *,
    expected_issuer: str,
    expected_audience: str,
    expected_scope: str | None = None,
    clock_skew_seconds: int = 30,
    now: int | None = None,
) -> InternalClaims:
    """Verify HS256 signature, issuer, audience, clock skew, and optional scope."""
    _check_secret(secret)
    if clock_skew_seconds < 0:
        raise ValueError("clock_skew_seconds must be non-negative")
    parts = raw.split(".")
    if len(parts) != 3:
        raise TokenError("internal token format is invalid")
    _verify_header(parts[0])
    unsigned = f"{parts[0]}.{parts[1]}"
    expected = hmac.new(secret, unsigned.encode("utf-8"), hashlib.sha256).digest()
    try:
        actual = _b64_decode(parts[2])
    except ValueError as exc:
        raise TokenError("internal token signature is malformed") from exc
    if not hmac.compare_digest(actual, expected):
        raise TokenError("internal token signature is invalid")
    claims = _parse_claims(parts[1])
    ts = int(time.time()) if now is None else now
    if claims.exp + clock_skew_seconds <= ts:
        raise TokenError("internal token has expired")
    if claims.iat > ts + clock_skew_seconds:
        raise TokenError("internal token issued in the future")
    if claims.iss != expected_issuer or claims.aud != expected_audience:
        raise TokenError("internal token issuer or audience mismatch")
    if expected_scope is not None and claims.scope != expected_scope:
        raise TokenError("internal token scope mismatch")
    return claims


def auth_metadata(
    secret: bytes,
    claims: InternalClaims,
    ttl_seconds: int,
    *,
    request_id: str = "",
) -> tuple[tuple[str, str], ...]:
    """Build gRPC metadata tuples carrying Bearer JWT and optional x-request-id."""
    tok = sign_token(secret, claims, ttl_seconds)
    items: list[tuple[str, str]] = [("authorization", f"Bearer {tok}")]
    if request_id:
        items.append(("x-request-id", request_id))
    return tuple(items)


def _verify_header(segment: str) -> None:
    try:
        header = json.loads(_b64_decode(segment))
    except (ValueError, json.JSONDecodeError) as exc:
        raise TokenError("internal token header is malformed") from exc
    if not isinstance(header, dict) or header.get("alg") != "HS256":
        raise TokenError("unsupported internal token algorithm")


def _parse_claims(segment: str) -> InternalClaims:
    try:
        data = json.loads(_b64_decode(segment))
    except (ValueError, json.JSONDecodeError) as exc:
        raise TokenError("internal token payload is malformed") from exc
    if not isinstance(data, dict):
        raise TokenError("internal token payload must be an object")
    tools = data.get("allowed_tools")
    if tools is not None:
        if not isinstance(tools, list) or not all(isinstance(t, str) for t in tools):
            raise TokenError("allowed_tools claim must be a string list")
        data["allowed_tools"] = tuple(tools)
    allowed_fields = {
        "iss",
        "aud",
        "sub",
        "scope",
        "uid",
        "sid",
        "cid",
        "rid",
        "allowed_tools",
        "iat",
        "exp",
        "jti",
    }
    if not set(data.keys()).issubset(allowed_fields):
        raise TokenError("internal token contains unexpected claims")
    try:
        claims = InternalClaims(**data)
    except TypeError as exc:
        raise TokenError("internal token is missing required claims") from exc
    if not claims.iss or not claims.aud or not claims.sub or not claims.scope:
        raise TokenError("internal token core claims must be non-empty")
    return claims


def _check_secret(secret: bytes) -> None:
    if len(secret) < MIN_SECRET_BYTES:
        raise ValueError(f"internal auth secret must be at least {MIN_SECRET_BYTES} bytes")


def _encode_json(value: Mapping[str, object]) -> str:
    raw = json.dumps(value, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
    return _b64_encode(raw.encode("utf-8"))


def _b64_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _b64_decode(raw: str) -> bytes:
    pad = "=" * (-len(raw) % 4)
    return base64.urlsafe_b64decode(raw + pad)
