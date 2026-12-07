"""Concurrency-safe in-memory fakes for Assistant domain tests."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import UTC, datetime
from typing import Any

from app.assistant.errors import (
    ConversationNotFoundError,
    PendingActionStateError,
    RunNotFoundError,
    StateVersionConflictError,
    TerminalRunError,
)
from app.assistant.models import (
    AssistantMemoryRecord,
    ConversationRecord,
    MessageRecord,
    PendingAction,
    PendingActionStatus,
    RunRecord,
    RunTransition,
    RunTurnRecord,
    ToolInvocationRecord,
)


class InMemoryAssistantRepository:
    """Atomic in-process repository used by tests and local harness fakes."""

    def __init__(self) -> None:
        self._conversations: dict[str, ConversationRecord] = {}
        self._runs: dict[str, RunRecord] = {}
        self._run_turns: dict[str, RunTurnRecord] = {}
        self._transitions: list[RunTransition] = []
        self._pending_actions: dict[tuple[str, int], PendingAction] = {}
        self._tool_invocations: dict[str, ToolInvocationRecord] = {}
        self._messages: list[MessageRecord] = []
        self._memory: dict[str, AssistantMemoryRecord] = {}
        self._checkpoints: dict[str, dict[str, Any]] = {}
        self._locks: dict[str, asyncio.Lock] = {}

    @asynccontextmanager
    async def conversation_lock(self, conversation_id: str) -> AsyncIterator[None]:
        lock = self._locks.setdefault(conversation_id, asyncio.Lock())
        async with lock:
            yield

    async def create_conversation(self, conversation: ConversationRecord) -> None:
        if conversation.conversation_id in self._conversations:
            raise ValueError("conversation already exists")
        self._conversations[conversation.conversation_id] = conversation

    async def create_conversation_with_messages(
        self,
        conversation: ConversationRecord,
        messages: tuple[MessageRecord, ...],
    ) -> None:
        await self.create_conversation(conversation)
        for message in messages:
            await self.append_message(message)

    async def get_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> ConversationRecord | None:
        conversation = self._conversations.get(conversation_id)
        if conversation is None:
            return None
        if conversation.user_id != user_id or conversation.space_id != space_id:
            return None
        if conversation.lifecycle_status != "ACTIVE":
            return None
        return conversation

    async def get_conversation_by_quick_session(
        self,
        user_id: str,
        space_id: str,
        quick_session_id: str,
    ) -> ConversationRecord | None:
        return next(
            (
                conversation
                for conversation in self._conversations.values()
                if conversation.user_id == user_id
                and conversation.space_id == space_id
                and conversation.source_quick_session_id == quick_session_id
                and conversation.lifecycle_status == "ACTIVE"
            ),
            None,
        )

    async def list_conversations(
        self,
        user_id: str,
        space_id: str,
        *,
        limit: int,
        cursor: str | None = None,
    ) -> tuple[list[ConversationRecord], str | None]:
        items = [
            item
            for item in self._conversations.values()
            if item.user_id == user_id
            and item.space_id == space_id
            and item.lifecycle_status == "ACTIVE"
        ]
        items.sort(
            key=lambda item: (
                item.last_message_at or item.created_at,
                item.conversation_id,
            ),
            reverse=True,
        )
        if cursor is not None:
            items = [
                item
                for item in items
                if (item.last_message_at or item.created_at, item.conversation_id)
                < _conversation_cursor(cursor, self._conversations)
            ]
        page = items[: limit + 1]
        next_cursor = page[limit - 1].conversation_id if len(page) > limit and limit > 0 else None
        return page[:limit], next_cursor

    async def rename_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        title: str,
    ) -> ConversationRecord | None:
        conversation = await self.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            return None
        updated = conversation.model_copy(update={"title": title})
        self._conversations[conversation_id] = updated
        return updated

    async def delete_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> bool:
        conversation = await self.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            return False
        self._conversations[conversation_id] = conversation.model_copy(
            update={"lifecycle_status": "DELETED", "active_run_id": None}
        )
        self._memory = {
            key: item
            for key, item in self._memory.items()
            if item.source_conversation_id != conversation_id
        }
        return True

    async def append_message(self, message: MessageRecord) -> None:
        if any(item.message_id == message.message_id for item in self._messages):
            raise ValueError("message already exists")
        conversation = self._conversations.get(message.conversation_id)
        if conversation is None or conversation.lifecycle_status != "ACTIVE":
            raise ConversationNotFoundError("conversation was not found")
        self._messages.append(message)
        self._conversations[message.conversation_id] = conversation.model_copy(
            update={"last_message_at": message.created_at}
        )

    async def list_messages(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        limit: int,
        before: str | None = None,
    ) -> tuple[list[MessageRecord], str | None]:
        conversation = await self.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        items = [
            item
            for item in self._messages
            if item.conversation_id == conversation_id and item.user_id == user_id
        ]
        items.sort(key=lambda item: (item.created_at, item.message_id), reverse=True)
        if before is not None:
            cursor_item = next(
                (item for item in items if item.message_id == before),
                None,
            )
            if cursor_item is not None:
                cursor_key = (cursor_item.created_at, cursor_item.message_id)
                items = [item for item in items if (item.created_at, item.message_id) < cursor_key]
        page = items[: limit + 1]
        next_cursor = page[limit - 1].message_id if len(page) > limit and limit > 0 else None
        return page[:limit], next_cursor

    async def list_messages_for_context(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        limit: int,
    ) -> list[MessageRecord]:
        _, _ = await self.list_messages(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
            limit=limit,
        )
        items = [
            item
            for item in self._messages
            if item.conversation_id == conversation_id and item.user_id == user_id
        ]
        items.sort(key=lambda item: (item.created_at, item.message_id))
        return items[-limit:]

    async def list_messages_after(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        after_message_id: str | None,
        limit: int,
    ) -> list[MessageRecord]:
        conversation = await self.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        items = [
            item
            for item in self._messages
            if item.conversation_id == conversation_id and item.user_id == user_id
        ]
        items.sort(key=lambda item: (item.created_at, item.message_id))
        if after_message_id is not None:
            cursor = next((item for item in items if item.message_id == after_message_id), None)
            if cursor is not None:
                cursor_key = (cursor.created_at, cursor.message_id)
                items = [item for item in items if (item.created_at, item.message_id) > cursor_key]
        return items[:limit]

    async def get_conversation_memory(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        memory_type: str,
    ) -> AssistantMemoryRecord | None:
        conversation = await self.get_conversation(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
        )
        if conversation is None:
            return None
        return next(
            (
                item
                for item in self._memory.values()
                if item.user_id == user_id
                and item.space_id == space_id
                and item.source_conversation_id == conversation_id
                and item.memory_type == memory_type
            ),
            None,
        )

    async def save_conversation_summary(
        self,
        memory: AssistantMemoryRecord,
        *,
        last_summarized_message_id: str,
        summary_version: int,
        summary_updated_at: datetime,
    ) -> None:
        conversation = self._conversations.get(memory.source_conversation_id or "")
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        self._memory[memory.memory_id] = memory
        self._conversations[conversation.conversation_id] = conversation.model_copy(
            update={
                "last_summarized_message_id": last_summarized_message_id,
                "summary_version": summary_version,
                "summary_updated_at": summary_updated_at,
                "updated_at": summary_updated_at,
            }
        )

    async def create_run(self, run: RunRecord) -> None:
        if run.run_id in self._runs:
            raise ValueError("run already exists")
        self._runs[run.run_id] = run

    async def list_runs_by_status(
        self,
        statuses: tuple[str, ...],
        *,
        limit: int = 1000,
    ) -> list[RunRecord]:
        wanted = {str(status).upper() for status in statuses}
        items = [run for run in self._runs.values() if run.status.value in wanted]
        items.sort(key=lambda run: (run.updated_at, run.run_id))
        return items[:limit]

    async def get_run(
        self,
        run_id: str,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> RunRecord | None:
        run = self._runs.get(run_id)
        if run is None:
            return None
        if (
            run.conversation_id != conversation_id
            or run.user_id != user_id
            or run.space_id != space_id
        ):
            return None
        return run

    async def get_run_by_client_message(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        client_message_id: str,
    ) -> RunRecord | None:
        return next(
            (
                run
                for run in self._runs.values()
                if run.conversation_id == conversation_id
                and run.user_id == user_id
                and run.space_id == space_id
                and run.client_message_id == client_message_id
            ),
            None,
        )

    async def replace_run(
        self,
        run: RunRecord,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        checkpoint_json: dict[str, Any] | None = None,
    ) -> None:
        current = self._runs.get(run.run_id)
        if current is None:
            raise RunNotFoundError(f"run {run.run_id} was not found")
        if current.state_version != expected_state_version:
            raise StateVersionConflictError(expected_state_version, current.state_version)
        if current.lease_generation != expected_lease_generation:
            raise StateVersionConflictError(
                expected_lease_generation,
                current.lease_generation,
            )
        if current.is_terminal and run != current:
            raise TerminalRunError(f"run {run.run_id} is terminal")
        if (
            run.conversation_id != current.conversation_id
            or run.user_id != current.user_id
            or run.space_id != current.space_id
            or run.origin_request_id != current.origin_request_id
        ):
            raise ValueError("run identity fields are immutable")
        self._runs[run.run_id] = run
        if checkpoint_json is not None:
            self._checkpoints[run.run_id] = checkpoint_json

    async def get_run_checkpoint(self, run_id: str) -> dict[str, Any] | None:
        checkpoint = self._checkpoints.get(run_id)
        return None if checkpoint is None else dict(checkpoint)

    async def set_active_run(
        self,
        conversation_id: str,
        run_id: str,
        *,
        expected_active_run_id: str | None,
    ) -> None:
        conversation = self._conversations.get(conversation_id)
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        if conversation.active_run_id != expected_active_run_id:
            raise StateVersionConflictError(
                0 if expected_active_run_id is None else 1,
                0 if conversation.active_run_id is None else 1,
            )
        if run_id not in self._runs:
            raise RunNotFoundError(f"run {run_id} was not found")
        self._conversations[conversation_id] = conversation.model_copy(
            update={"active_run_id": run_id}
        )

    async def clear_active_run(
        self,
        conversation_id: str,
        *,
        run_id: str,
        expected_active_run_id: str | None = None,
    ) -> None:
        conversation = self._conversations.get(conversation_id)
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        expected = run_id if expected_active_run_id is None else expected_active_run_id
        if conversation.active_run_id != expected:
            raise StateVersionConflictError(
                1 if expected is not None else 0,
                1 if conversation.active_run_id is not None else 0,
            )
        self._conversations[conversation_id] = conversation.model_copy(
            update={"active_run_id": None, "last_run_id": run_id}
        )

    async def append_transition(self, transition: RunTransition) -> None:
        self._transitions.append(transition)

    async def create_run_turn(self, turn: RunTurnRecord) -> None:
        if any(item.request_id == turn.request_id for item in self._run_turns.values()):
            raise ValueError("run turn request already exists")
        self._run_turns[turn.run_turn_id] = turn

    async def complete_latest_run_turn(
        self,
        run_id: str,
        *,
        status: str,
        state_version_after: int,
        finished_at: datetime,
    ) -> None:
        matches = [
            item
            for item in self._run_turns.values()
            if item.run_id == run_id and item.status == "RUNNING"
        ]
        if not matches:
            return
        current = max(matches, key=lambda item: (item.started_at, item.run_turn_id))
        self._run_turns[current.run_turn_id] = current.model_copy(
            update={
                "status": status,
                "state_version_after": state_version_after,
                "finished_at": finished_at,
            }
        )

    async def commit_run_transition(
        self,
        run: RunRecord,
        transition: RunTransition,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        terminal: bool,
        checkpoint_json: dict[str, Any] | None = None,
    ) -> None:
        await self.replace_run(
            run,
            expected_state_version=expected_state_version,
            expected_lease_generation=expected_lease_generation,
            checkpoint_json=checkpoint_json,
        )
        await self.append_transition(transition)
        if terminal:
            await self.clear_active_run(
                run.conversation_id,
                run_id=run.run_id,
                expected_active_run_id=run.run_id,
            )

    async def save_pending_action(
        self,
        action: PendingAction,
        *,
        expected_status: PendingActionStatus | None = None,
    ) -> None:
        key = (action.run_id, action.sequence_no)
        current = self._pending_actions.get(key)
        if expected_status is None:
            if current is not None:
                raise PendingActionStateError("pending action already exists")
        elif current is None or current.status is not expected_status:
            raise PendingActionStateError("pending action status changed")
        self._pending_actions[key] = action

    async def get_pending_action(
        self,
        run_id: str,
        sequence_no: int,
    ) -> PendingAction | None:
        return self._pending_actions.get((run_id, sequence_no))

    async def get_latest_pending_action(self, run_id: str) -> PendingAction | None:
        matches = [action for action in self._pending_actions.values() if action.run_id == run_id]
        if not matches:
            return None
        return max(matches, key=lambda action: action.sequence_no)

    async def create_tool_invocation(
        self,
        invocation: ToolInvocationRecord,
    ) -> None:
        if invocation.invocation_id in self._tool_invocations:
            raise ValueError("tool invocation already exists")
        self._tool_invocations[invocation.invocation_id] = invocation

    async def complete_tool_invocation(
        self,
        invocation_id: str,
        *,
        status: str,
        result_json: Any,
        duration_ms: int,
        finished_at: datetime,
    ) -> None:
        del finished_at
        current = self._tool_invocations.get(invocation_id)
        if current is None:
            raise ValueError("tool invocation was not found")
        if current.status != "RUNNING":
            raise ValueError("tool invocation is already terminal")
        self._tool_invocations[invocation_id] = current.model_copy(
            update={
                "status": status,
                "result_json": result_json,
                "duration_ms": duration_ms,
            }
        )

    async def list_transitions(self, run_id: str) -> tuple[RunTransition, ...]:
        return tuple(item for item in self._transitions if item.run_id == run_id)

    def tool_invocations(self) -> tuple[ToolInvocationRecord, ...]:
        return tuple(self._tool_invocations.values())

    def run_turns(self) -> tuple[RunTurnRecord, ...]:
        return tuple(self._run_turns.values())

    async def get_conversation_record(self, conversation_id: str) -> ConversationRecord | None:
        return self._conversations.get(conversation_id)

    async def get_run_record(self, run_id: str) -> RunRecord | None:
        return self._runs.get(run_id)


def utc_now() -> datetime:
    return datetime.now(UTC)


def _conversation_cursor(
    cursor: str,
    conversations: dict[str, ConversationRecord],
) -> tuple[datetime, str]:
    item = conversations.get(cursor)
    if item is None:
        return (datetime.max.replace(tzinfo=UTC), cursor)
    return (item.last_message_at or item.created_at, item.conversation_id)
