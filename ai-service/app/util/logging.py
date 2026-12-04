"""Structured JSON logging aligned with Go business-api slog output."""

from __future__ import annotations

import json
import logging
import sys
from collections.abc import Iterator
from contextlib import contextmanager
from contextvars import ContextVar

from app.util.clock import utc_iso

_LOG_CTX: ContextVar[dict[str, str] | None] = ContextVar("cognora_log_ctx", default=None)

_SENSITIVE_KEYS = frozenset(
    {
        "api_key",
        "authorization",
        "password",
        "prompt",
        "raw_prompt",
        "secret",
        "token",
    }
)
_STD_RECORD_ATTRS = frozenset(
    {
        "args",
        "asctime",
        "created",
        "exc_info",
        "exc_text",
        "filename",
        "funcName",
        "levelname",
        "levelno",
        "lineno",
        "module",
        "msecs",
        "message",
        "msg",
        "name",
        "pathname",
        "process",
        "processName",
        "relativeCreated",
        "stack_info",
        "taskName",
        "thread",
        "threadName",
    }
)


def get_log_context() -> dict[str, str]:
    """Return a copy of the active structured log context."""
    return dict(_LOG_CTX.get() or {})


@contextmanager
def bind_log_context(
    *,
    request_id: str | None = None,
    run_id: str | None = None,
    conversation_id: str | None = None,
) -> Iterator[None]:
    """Bind request/run/conversation IDs for structured logs in this scope."""
    current = dict(_LOG_CTX.get() or {})
    if request_id is not None:
        current["request_id"] = request_id
    if run_id is not None:
        current["run_id"] = run_id
    if conversation_id is not None:
        current["conversation_id"] = conversation_id
    token = _LOG_CTX.set(current)
    try:
        yield
    finally:
        _LOG_CTX.reset(token)


class JsonFormatter(logging.Formatter):
    """Render stdlib log records as single-line JSON with fixed core fields."""

    def format(self, record: logging.LogRecord) -> str:
        """Serialize a LogRecord into a JSON object line."""
        ctx = _LOG_CTX.get() or {}
        payload: dict[str, object] = {
            "timestamp": utc_iso(),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
            "request_id": str(getattr(record, "request_id", ctx.get("request_id", ""))),
            "run_id": str(getattr(record, "run_id", ctx.get("run_id", ""))),
            "conversation_id": str(
                getattr(record, "conversation_id", ctx.get("conversation_id", ""))
            ),
        }
        for key, val in record.__dict__.items():
            if key in _STD_RECORD_ATTRS or key in payload or key.startswith("_"):
                continue
            if key.lower() in _SENSITIVE_KEYS:
                payload[key] = "[REDACTED]"
            else:
                payload[key] = val
        if record.exc_info:
            payload["exception"] = self.formatException(record.exc_info)
        return json.dumps(payload, ensure_ascii=False, default=str)


def configure_logging(level: str = "INFO") -> None:
    """Configure root stdlib logging with JsonFormatter to stdout."""
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(JsonFormatter())
    root = logging.getLogger()
    root.handlers.clear()
    root.addHandler(handler)
    root.setLevel(getattr(logging, level.upper(), logging.INFO))
