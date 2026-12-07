"""Run-scoped TTL tool result cache."""

from __future__ import annotations

from collections.abc import Mapping
from datetime import timedelta
from typing import Any

from app.redis_state.client import RedisMetadataClientProtocol
from app.redis_state.errors import RedisStateValidationError
from app.redis_state.scopes import RedisKeyBuilder, RunScope, validate_identifier
from app.redis_state.serialization import dump_mapping, load_mapping


class ToolCacheStore:
    def __init__(
        self,
        client: RedisMetadataClientProtocol,
        keys: RedisKeyBuilder,
        *,
        default_ttl: timedelta,
    ) -> None:
        self._client = client
        self._keys = keys
        self._default_ttl = default_ttl

    async def put(
        self,
        scope: RunScope,
        *,
        tool_name: str,
        args_hash: str,
        result: Mapping[str, Any],
        ttl: timedelta | None = None,
    ) -> None:
        _require_run_scope(scope)
        name = validate_identifier(tool_name, field="tool_name")
        arguments_hash = validate_identifier(args_hash, field="args_hash")
        payload = dump_mapping(result, object_name="tool cache result")
        await self._client.set(
            self._keys.tool_cache(scope, tool_name=name, args_hash=arguments_hash),
            payload,
            ttl=self._default_ttl if ttl is None else ttl,
        )

    async def get(
        self,
        scope: RunScope,
        *,
        tool_name: str,
        args_hash: str,
    ) -> dict[str, Any] | None:
        _require_run_scope(scope)
        name = validate_identifier(tool_name, field="tool_name")
        arguments_hash = validate_identifier(args_hash, field="args_hash")
        raw = await self._client.get(
            self._keys.tool_cache(scope, tool_name=name, args_hash=arguments_hash)
        )
        if raw is None:
            return None
        return load_mapping(raw, object_name="tool cache result")

    async def delete(
        self,
        scope: RunScope,
        *,
        tool_name: str,
        args_hash: str,
    ) -> bool:
        _require_run_scope(scope)
        name = validate_identifier(tool_name, field="tool_name")
        arguments_hash = validate_identifier(args_hash, field="args_hash")
        return bool(
            await self._client.delete(
                self._keys.tool_cache(scope, tool_name=name, args_hash=arguments_hash)
            )
        )


def _require_run_scope(scope: RunScope) -> None:
    if not isinstance(scope, RunScope):
        raise RedisStateValidationError("scope must be a RunScope")
