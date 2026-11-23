"""Persistence boundary for Assistant domain state."""

from __future__ import annotations

from contextlib import AbstractAsyncContextManager
from datetime import datetime
from typing import Any, Protocol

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


class AssistantRepository(Protocol):
    """Repository boundary expected to be backed by a transaction in production."""

    def conversation_lock(self, conversation_id: str) -> AbstractAsyncContextManager[None]: ...

    async def create_conversation(self, conversation: ConversationRecord) -> None: ...

    async def create_conversation_with_messages(
        self,
        conversation: ConversationRecord,
        messages: tuple[MessageRecord, ...],
    ) -> None: ...

    async def get_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> ConversationRecord | None: ...

    async def get_conversation_by_quick_session(
        self,
        user_id: str,
        space_id: str,
        quick_session_id: str,
    ) -> ConversationRecord | None: ...

    async def list_conversations(
        self,
        user_id: str,
        space_id: str,
        *,
        limit: int,
        cursor: str | None = None,
    ) -> tuple[list[ConversationRecord], str | None]: ...

    async def rename_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        title: str,
    ) -> ConversationRecord | None: ...

    async def delete_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> bool: ...

    async def append_message(self, message: MessageRecord) -> None: ...

    async def list_messages(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        limit: int,
        before: str | None = None,
    ) -> tuple[list[MessageRecord], str | None]: ...

    async def list_messages_for_context(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        limit: int,
    ) -> list[MessageRecord]: ...

    async def list_messages_after(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        after_message_id: str | None,
        limit: int,
    ) -> list[MessageRecord]: ...

    async def get_conversation_memory(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        memory_type: str,
    ) -> AssistantMemoryRecord | None: ...

    async def save_conversation_summary(
        self,
        memory: AssistantMemoryRecord,
        *,
        last_summarized_message_id: str,
        summary_version: int,
        summary_updated_at: datetime,
    ) -> None: ...

    async def create_run(self, run: RunRecord) -> None: ...

    async def list_runs_by_status(
        self,
        statuses: tuple[str, ...],
        *,
        limit: int = 1000,
    ) -> list[RunRecord]: ...

    async def get_run(
        self,
        run_id: str,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> RunRecord | None: ...

    async def get_run_by_client_message(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        client_message_id: str,
    ) -> RunRecord | None: ...

    async def replace_run(
        self,
        run: RunRecord,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        checkpoint_json: dict[str, Any] | None = None,
    ) -> None: ...

    async def get_run_checkpoint(self, run_id: str) -> dict[str, Any] | None: ...

    async def set_active_run(
        self,
        conversation_id: str,
        run_id: str,
        *,
        expected_active_run_id: str | None,
    ) -> None: ...

    async def clear_active_run(
        self,
        conversation_id: str,
        *,
        run_id: str,
        expected_active_run_id: str | None = None,
    ) -> None: ...

    async def append_transition(self, transition: RunTransition) -> None: ...

    async def create_run_turn(self, turn: RunTurnRecord) -> None: ...

    async def complete_latest_run_turn(
        self,
        run_id: str,
        *,
        status: str,
        state_version_after: int,
        finished_at: datetime,
    ) -> None: ...

    async def commit_run_transition(
        self,
        run: RunRecord,
        transition: RunTransition,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        terminal: bool,
        checkpoint_json: dict[str, Any] | None = None,
    ) -> None: ...

    async def save_pending_action(
        self,
        action: PendingAction,
        *,
        expected_status: PendingActionStatus | None = None,
    ) -> None: ...

    async def get_pending_action(
        self,
        run_id: str,
        sequence_no: int,
    ) -> PendingAction | None: ...

    async def get_latest_pending_action(self, run_id: str) -> PendingAction | None: ...

    async def create_tool_invocation(
        self,
        invocation: ToolInvocationRecord,
    ) -> None: ...

    async def complete_tool_invocation(
        self,
        invocation_id: str,
        *,
        status: str,
        result_json: Any,
        duration_ms: int,
        finished_at: datetime,
    ) -> None: ...
