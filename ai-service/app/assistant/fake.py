"""Fake BusinessToolCaller for unit tests and explicit fake mode only."""

from __future__ import annotations

import json
from collections.abc import Callable

from app.clients.business_tool import ToolCallResult


class FakeToolCaller:
    """In-memory BusinessToolCaller recording calls for tests and fake mode."""

    def __init__(
        self,
        handler: Callable[[str, dict[str, object]], ToolCallResult] | None = None,
    ) -> None:
        self._handler = handler
        self.calls: list[dict[str, str]] = []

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
        """Record call and return deterministic JSON tool output."""
        self.calls.append(
            {
                "request_id": request_id,
                "run_id": run_id,
                "tool_name": tool_name,
                "arguments_json": arguments_json,
                "idempotency_key": idempotency_key,
                "arguments_hash": arguments_hash,
            }
        )
        if self._handler is not None:
            parsed = json.loads(arguments_json or "{}")
            return self._handler(tool_name, parsed)
        payload = json.dumps({"tool": tool_name, "ok": True}, ensure_ascii=False)
        return ToolCallResult(request_id=request_id, result_json=payload)
