"""TTL documents for optional feature workflows."""

from __future__ import annotations

from collections.abc import Mapping
from datetime import timedelta
from typing import Any

from app.redis_state.client import RedisMetadataClientProtocol
from app.redis_state.errors import EphemeralStateNotFoundError, RedisStateValidationError
from app.redis_state.scopes import RedisKeyBuilder, SessionScope
from app.redis_state.serialization import dump_mapping, load_mapping


class _SessionDocumentStore:
    _object_name = "temporary session"
    _missing_message = "temporary session is absent or expired"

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

    def _key(self, scope: SessionScope) -> str:
        raise NotImplementedError

    async def save(
        self,
        scope: SessionScope,
        document: Mapping[str, Any],
        *,
        ttl: timedelta | None = None,
    ) -> None:
        _require_session_scope(scope)
        payload = dump_mapping(document, object_name=self._object_name)
        await self._client.set(
            self._key(scope),
            payload,
            ttl=self._default_ttl if ttl is None else ttl,
        )

    async def load(self, scope: SessionScope) -> dict[str, Any] | None:
        _require_session_scope(scope)
        raw = await self._client.get(self._key(scope))
        if raw is None:
            return None
        return load_mapping(raw, object_name=self._object_name)

    async def require(self, scope: SessionScope) -> dict[str, Any]:
        document = await self.load(scope)
        if document is None:
            raise EphemeralStateNotFoundError(self._missing_message)
        return document

    async def delete(self, scope: SessionScope) -> bool:
        _require_session_scope(scope)
        return bool(await self._client.delete(self._key(scope)))


class PhotoJudgeReferenceStore(_SessionDocumentStore):
    """Judge-session reference solution kept only for the configured TTL."""

    _object_name = "photo judge reference"
    _missing_message = "photo judge session is absent or expired"

    def _key(self, scope: SessionScope) -> str:
        return self._keys.photo_judge_reference(scope)


class QuickReaderSessionStore(_SessionDocumentStore):
    """Quick reader context, citations, and follow-up messages."""

    _object_name = "quick reader session"
    _missing_message = "quick reader session is absent or expired"

    def _key(self, scope: SessionScope) -> str:
        return self._keys.quick_reader_session(scope)


def _require_session_scope(scope: SessionScope) -> None:
    if not isinstance(scope, SessionScope):
        raise RedisStateValidationError("scope must be a SessionScope")
