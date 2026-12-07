"""Owner/generation fenced distributed Run lock."""

from __future__ import annotations

import json
import secrets
from dataclasses import dataclass
from datetime import timedelta
from typing import Literal

from app.redis_state.client import RedisMetadataClientProtocol
from app.redis_state.errors import RedisStateValidationError
from app.redis_state.scopes import RedisKeyBuilder, RunScope, validate_identifier


@dataclass(frozen=True, slots=True)
class RunLockHandle:
    scope: RunScope
    token: str
    owner_id: str
    generation: int


@dataclass(frozen=True, slots=True)
class ConversationLockHandle:
    conversation_id: str
    token: str
    owner_id: str
    purpose: str


class RunLockStore:
    """Acquire, heartbeat, and release a lock with an exact fencing token."""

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

    async def acquire(
        self,
        scope: RunScope,
        *,
        owner_id: str,
        generation: int,
        ttl: timedelta | None = None,
    ) -> RunLockHandle | None:
        _require_run_scope(scope)
        owner = validate_identifier(owner_id, field="owner_id")
        if not isinstance(generation, int) or generation < 1:
            raise RedisStateValidationError("generation must be a positive integer")
        token = secrets.token_urlsafe(32)
        record = json.dumps(
            {"generation": generation, "owner_id": owner, "token": token},
            ensure_ascii=True,
            separators=(",", ":"),
            sort_keys=True,
        )
        acquired = await self._client.set(
            self._keys.run_lock(scope),
            record,
            ttl=self._default_ttl if ttl is None else ttl,
            nx=True,
        )
        if not acquired:
            return None
        return RunLockHandle(
            scope=scope,
            token=record,
            owner_id=owner,
            generation=generation,
        )

    async def heartbeat(self, handle: RunLockHandle, *, ttl: timedelta | None = None) -> bool:
        _require_handle(handle)
        return await self._client.compare_and_expire(
            self._keys.run_lock(handle.scope),
            handle.token,
            ttl=self._default_ttl if ttl is None else ttl,
        )

    async def release(self, handle: RunLockHandle) -> bool:
        _require_handle(handle)
        return await self._client.compare_and_delete(
            self._keys.run_lock(handle.scope),
            handle.token,
        )


class ConversationLockStore:
    """Short-lived Redis lock for one conversation or its summary worker."""

    def __init__(
        self,
        client: RedisMetadataClientProtocol,
        keys: RedisKeyBuilder,
        *,
        default_ttl: timedelta,
        purpose: Literal["conversation", "summary"] = "conversation",
    ) -> None:
        if purpose not in {"conversation", "summary"}:
            raise RedisStateValidationError("lock purpose must be conversation or summary")
        self._client = client
        self._keys = keys
        self._default_ttl = default_ttl
        self._purpose = purpose

    async def acquire(
        self,
        conversation_id: str,
        *,
        owner_id: str,
        ttl: timedelta | None = None,
    ) -> ConversationLockHandle | None:
        conversation = validate_identifier(conversation_id, field="conversation_id")
        owner = validate_identifier(owner_id, field="owner_id")
        token_value = secrets.token_urlsafe(32)
        record = json.dumps(
            {
                "owner_id": owner,
                "purpose": self._purpose,
                "token": token_value,
            },
            ensure_ascii=True,
            separators=(",", ":"),
            sort_keys=True,
        )
        acquired = await self._client.set(
            self._key(conversation),
            record,
            ttl=self._default_ttl if ttl is None else ttl,
            nx=True,
        )
        if not acquired:
            return None
        return ConversationLockHandle(
            conversation_id=conversation,
            token=record,
            owner_id=owner,
            purpose=self._purpose,
        )

    async def heartbeat(
        self,
        handle: ConversationLockHandle,
        *,
        ttl: timedelta | None = None,
    ) -> bool:
        _require_conversation_handle(handle)
        return await self._client.compare_and_expire(
            self._key(handle.conversation_id),
            handle.token,
            ttl=self._default_ttl if ttl is None else ttl,
        )

    async def release(self, handle: ConversationLockHandle) -> bool:
        _require_conversation_handle(handle)
        return await self._client.compare_and_delete(
            self._key(handle.conversation_id),
            handle.token,
        )

    def _key(self, conversation_id: str) -> str:
        if self._purpose == "summary":
            return self._keys.summary_lock(conversation_id)
        return self._keys.conversation_lock(conversation_id)


def _require_run_scope(scope: RunScope) -> None:
    if not isinstance(scope, RunScope):
        raise RedisStateValidationError("scope must be a RunScope")


def _require_handle(handle: RunLockHandle) -> None:
    if not isinstance(handle, RunLockHandle):
        raise RedisStateValidationError("handle must be a RunLockHandle")
    _require_run_scope(handle.scope)


def _require_conversation_handle(handle: ConversationLockHandle) -> None:
    if not isinstance(handle, ConversationLockHandle):
        raise RedisStateValidationError("handle must be a ConversationLockHandle")
    validate_identifier(handle.conversation_id, field="conversation_id")
