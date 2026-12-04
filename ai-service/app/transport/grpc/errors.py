"""Unified gRPC error boundary (_abort_grpc) preventing raw exception leakage."""

from __future__ import annotations

import asyncio
import logging
from typing import Any, NoReturn

import grpc
from pydantic import ValidationError

from app.auth.errors import AuthError
from app.harness.errors import HarnessError, SchemaOutputError
from app.providers.errors import ProviderConfigError, ProviderError, ProviderRateLimitError

_CODE_STATUS: dict[str, tuple[grpc.StatusCode, str]] = {
    "INVALID_ARGUMENT": (grpc.StatusCode.INVALID_ARGUMENT, "invalid request parameters"),
    "RESOURCE_EXHAUSTED": (grpc.StatusCode.RESOURCE_EXHAUSTED, "inference queue limit reached"),
    "DEADLINE_EXCEEDED": (grpc.StatusCode.DEADLINE_EXCEEDED, "request deadline exceeded"),
    "UNAVAILABLE": (grpc.StatusCode.UNAVAILABLE, "service temporarily unavailable"),
    "CANCELLED": (grpc.StatusCode.CANCELLED, "request cancelled"),
    "INTERNAL": (grpc.StatusCode.INTERNAL, "internal service error"),
}


async def _abort_grpc(
    context: grpc.aio.ServicerContext[Any, Any],
    exc: BaseException,
    logger: logging.Logger,
) -> NoReturn:
    """Map domain/validation/system exceptions to safe gRPC status codes."""
    if isinstance(exc, asyncio.CancelledError):
        raise exc
    if isinstance(exc, ValidationError | ValueError):
        logger.warning("grpc invalid argument", exc_info=True)
        await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "invalid request parameters")
    if isinstance(exc, AuthError):
        logger.warning("grpc auth failure", exc_info=True)
        await context.abort(grpc.StatusCode.UNAUTHENTICATED, "authentication failed")
    if isinstance(exc, ProviderRateLimitError):
        logger.warning("grpc upstream rate limited", exc_info=True)
        await context.abort(grpc.StatusCode.RESOURCE_EXHAUSTED, "AI service rate limit reached")
    if isinstance(exc, ProviderConfigError):
        logger.warning("grpc provider unavailable", exc_info=True)
        await context.abort(grpc.StatusCode.UNAVAILABLE, "AI service unavailable")
    if isinstance(exc, ProviderError):
        logger.warning("grpc provider error", exc_info=True, extra={"error_code": exc.code})
        status, msg = _map_provider_code(exc.code)
        await context.abort(status, msg)
    if isinstance(exc, SchemaOutputError):
        logger.warning("grpc schema validation error", exc_info=True)
        await context.abort(grpc.StatusCode.FAILED_PRECONDITION, "AI output failed validation")
    if isinstance(exc, HarnessError):
        logger.warning("grpc harness error", exc_info=True, extra={"error_code": exc.code})
        status = (
            grpc.StatusCode.INVALID_ARGUMENT if exc.code == "4000" else grpc.StatusCode.INTERNAL
        )
        msg = "invalid request parameters" if exc.code == "4000" else "internal service error"
        await context.abort(status, msg)
    mapped = _map_coded_error(exc)
    if mapped is not None:
        logger.warning("grpc coded domain error", exc_info=True, extra={"error_code": mapped[0]})
        await context.abort(mapped[0], mapped[1])
    logger.exception("unexpected grpc handler exception")
    await context.abort(grpc.StatusCode.INTERNAL, "internal service error")


def _map_provider_code(code: str) -> tuple[grpc.StatusCode, str]:
    if code == "5021":
        return grpc.StatusCode.DEADLINE_EXCEEDED, "AI upstream request timed out"
    if code == "5023":
        return grpc.StatusCode.UNAVAILABLE, "AI upstream service unavailable"
    return grpc.StatusCode.INTERNAL, "AI upstream call failed"


def _map_coded_error(exc: BaseException) -> tuple[grpc.StatusCode, str] | None:
    raw_code = getattr(exc, "code", None)
    if raw_code is None:
        return None
    key = str(getattr(raw_code, "value", raw_code)).upper()
    return _CODE_STATUS.get(key)
