"""Async facade over MySQL persistence for Assistant conversations and Runs."""

from __future__ import annotations

import asyncio
import json
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import UTC, datetime
from threading import Lock
from typing import Any

import pymysql
from pymysql.cursors import DictCursor

from app.assistant.errors import (
    ConversationNotFoundError,
    PendingActionStateError,
    RunNotFoundError,
    StateVersionConflictError,
    TerminalRunError,
)
from app.assistant.models import (
    TERMINAL_RUN_STATUSES,
    AssistantMemoryRecord,
    ConversationRecord,
    MessageRecord,
    PendingAction,
    PendingActionStatus,
    RunRecord,
    RunStatus,
    RunTransition,
    RunTurnRecord,
    ToolInvocationRecord,
    WaitingKind,
)
from app.database.migrations import MysqlConnectionSettings


class MySQLAssistantRepository:
    """Transaction-safe enough for one ai-service process; Run CAS fences writes."""

    def __init__(self, settings: MysqlConnectionSettings) -> None:
        self._settings = settings
        self._locks: dict[str, Lock] = {}

    @asynccontextmanager
    async def conversation_lock(self, conversation_id: str) -> AsyncIterator[None]:
        lock = self._locks.setdefault(conversation_id, Lock())
        acquired = await asyncio.to_thread(lock.acquire)
        if not acquired:
            raise RuntimeError("conversation lock could not be acquired")
        try:
            yield
        finally:
            lock.release()

    async def create_conversation(self, conversation: ConversationRecord) -> None:
        await asyncio.to_thread(self._create_conversation, conversation)

    async def create_conversation_with_messages(
        self,
        conversation: ConversationRecord,
        messages: tuple[MessageRecord, ...],
    ) -> None:
        await asyncio.to_thread(
            self._create_conversation_with_messages,
            conversation,
            messages,
        )

    async def get_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> ConversationRecord | None:
        return await asyncio.to_thread(
            self._get_conversation,
            conversation_id,
            user_id,
            space_id,
        )

    async def get_conversation_by_quick_session(
        self,
        user_id: str,
        space_id: str,
        quick_session_id: str,
    ) -> ConversationRecord | None:
        return await asyncio.to_thread(
            self._get_conversation_by_quick_session,
            user_id,
            space_id,
            quick_session_id,
        )

    async def list_conversations(
        self,
        user_id: str,
        space_id: str,
        *,
        limit: int,
        cursor: str | None = None,
    ) -> tuple[list[ConversationRecord], str | None]:
        return await asyncio.to_thread(
            self._list_conversations,
            user_id,
            space_id,
            limit,
            cursor,
        )

    async def rename_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        title: str,
    ) -> ConversationRecord | None:
        return await asyncio.to_thread(
            self._rename_conversation,
            conversation_id,
            user_id,
            space_id,
            title,
        )

    async def delete_conversation(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> bool:
        return await asyncio.to_thread(
            self._delete_conversation,
            conversation_id,
            user_id,
            space_id,
        )

    async def append_message(self, message: MessageRecord) -> None:
        await asyncio.to_thread(self._append_message, message)

    async def list_messages(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        limit: int,
        before: str | None = None,
    ) -> tuple[list[MessageRecord], str | None]:
        return await asyncio.to_thread(
            self._list_messages,
            conversation_id,
            user_id,
            space_id,
            limit,
            before,
        )

    async def list_messages_for_context(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        limit: int,
    ) -> list[MessageRecord]:
        return await asyncio.to_thread(
            self._list_messages_for_context,
            conversation_id,
            user_id,
            space_id,
            limit,
        )

    async def list_messages_after(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        after_message_id: str | None,
        limit: int,
    ) -> list[MessageRecord]:
        return await asyncio.to_thread(
            self._list_messages_after,
            conversation_id,
            user_id,
            space_id,
            after_message_id,
            limit,
        )

    async def get_conversation_memory(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        memory_type: str,
    ) -> AssistantMemoryRecord | None:
        return await asyncio.to_thread(
            self._get_conversation_memory,
            conversation_id,
            user_id,
            space_id,
            memory_type,
        )

    async def save_conversation_summary(
        self,
        memory: AssistantMemoryRecord,
        *,
        last_summarized_message_id: str,
        summary_version: int,
        summary_updated_at: datetime,
    ) -> None:
        await asyncio.to_thread(
            self._save_conversation_summary,
            memory,
            last_summarized_message_id,
            summary_version,
            summary_updated_at,
        )

    async def create_run(self, run: RunRecord) -> None:
        await asyncio.to_thread(self._create_run, run)

    async def list_runs_by_status(
        self,
        statuses: tuple[str, ...],
        *,
        limit: int = 1000,
    ) -> list[RunRecord]:
        return await asyncio.to_thread(self._list_runs_by_status, statuses, limit)

    async def get_run(
        self,
        run_id: str,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> RunRecord | None:
        return await asyncio.to_thread(
            self._get_run,
            run_id,
            conversation_id,
            user_id,
            space_id,
        )

    async def get_run_by_client_message(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
        client_message_id: str,
    ) -> RunRecord | None:
        return await asyncio.to_thread(
            self._get_run_by_client_message,
            conversation_id,
            user_id,
            space_id,
            client_message_id,
        )

    async def replace_run(
        self,
        run: RunRecord,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        checkpoint_json: dict[str, Any] | None = None,
    ) -> None:
        await asyncio.to_thread(
            self._replace_run,
            run,
            expected_state_version,
            expected_lease_generation,
            checkpoint_json,
        )

    async def get_run_checkpoint(self, run_id: str) -> dict[str, Any] | None:
        return await asyncio.to_thread(self._get_run_checkpoint, run_id)

    async def set_active_run(
        self,
        conversation_id: str,
        run_id: str,
        *,
        expected_active_run_id: str | None,
    ) -> None:
        await asyncio.to_thread(
            self._set_active_run,
            conversation_id,
            run_id,
            expected_active_run_id,
        )

    async def clear_active_run(
        self,
        conversation_id: str,
        *,
        run_id: str,
        expected_active_run_id: str | None = None,
    ) -> None:
        await asyncio.to_thread(
            self._clear_active_run,
            conversation_id,
            run_id,
            expected_active_run_id,
        )

    async def append_transition(self, transition: RunTransition) -> None:
        await asyncio.to_thread(self._append_transition, transition)

    async def create_run_turn(self, turn: RunTurnRecord) -> None:
        await asyncio.to_thread(self._create_run_turn, turn)

    async def complete_latest_run_turn(
        self,
        run_id: str,
        *,
        status: str,
        state_version_after: int,
        finished_at: datetime,
    ) -> None:
        await asyncio.to_thread(
            self._complete_latest_run_turn,
            run_id,
            status,
            state_version_after,
            finished_at,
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
        await asyncio.to_thread(
            self._commit_run_transition,
            run,
            transition,
            expected_state_version,
            expected_lease_generation,
            terminal,
            checkpoint_json,
        )

    async def save_pending_action(
        self,
        action: PendingAction,
        *,
        expected_status: PendingActionStatus | None = None,
    ) -> None:
        await asyncio.to_thread(
            self._save_pending_action,
            action,
            expected_status,
        )

    async def get_pending_action(
        self,
        run_id: str,
        sequence_no: int,
    ) -> PendingAction | None:
        return await asyncio.to_thread(self._get_pending_action, run_id, sequence_no)

    async def get_latest_pending_action(self, run_id: str) -> PendingAction | None:
        return await asyncio.to_thread(self._get_latest_pending_action, run_id)

    async def create_tool_invocation(
        self,
        invocation: ToolInvocationRecord,
    ) -> None:
        await asyncio.to_thread(self._create_tool_invocation, invocation)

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
        await asyncio.to_thread(
            self._complete_tool_invocation,
            invocation_id,
            status,
            result_json,
            duration_ms,
        )

    def _connect(self):
        kwargs = self._settings.connect_kwargs()
        kwargs["autocommit"] = False
        return pymysql.connect(**kwargs, cursorclass=DictCursor)

    def _create_conversation(self, conversation: ConversationRecord) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """INSERT INTO assistant_conversations
                       (id,user_id,space_id,title,source_quick_session_id,lifecycle_status,active_run_id,
                        last_run_id,last_message_at,created_at,updated_at)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                    (
                        conversation.conversation_id,
                        conversation.user_id,
                        conversation.space_id,
                        conversation.title,
                        conversation.source_quick_session_id,
                        conversation.lifecycle_status,
                        conversation.active_run_id,
                        conversation.last_run_id,
                        conversation.last_message_at,
                        conversation.created_at,
                        conversation.updated_at,
                    ),
                )
            connection.commit()

    def _create_conversation_with_messages(
        self,
        conversation: ConversationRecord,
        messages: tuple[MessageRecord, ...],
    ) -> None:
        with self._connect() as connection:
            try:
                with connection.cursor() as cursor:
                    cursor.execute(
                        """INSERT INTO assistant_conversations
                           (id,user_id,space_id,title,source_quick_session_id,lifecycle_status,
                            active_run_id,last_run_id,last_message_at,created_at,updated_at)
                           VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                        (
                            conversation.conversation_id,
                            conversation.user_id,
                            conversation.space_id,
                            conversation.title,
                            conversation.source_quick_session_id,
                            conversation.lifecycle_status,
                            conversation.active_run_id,
                            conversation.last_run_id,
                            conversation.last_message_at,
                            conversation.created_at,
                            conversation.updated_at,
                        ),
                    )
                    for message in messages:
                        cursor.execute(
                            """INSERT INTO assistant_messages
                               (id,conversation_id,user_id,role,content,run_id,created_at)
                               VALUES (%s,%s,%s,%s,%s,%s,%s)""",
                            (
                                message.message_id,
                                message.conversation_id,
                                message.user_id,
                                message.role,
                                message.content,
                                message.run_id,
                                message.created_at,
                            ),
                        )
                    if messages:
                        cursor.execute(
                            """UPDATE assistant_conversations
                                  SET last_message_at=%s,updated_at=CURRENT_TIMESTAMP(6)
                                WHERE id=%s AND user_id=%s""",
                            (
                                messages[-1].created_at,
                                conversation.conversation_id,
                                conversation.user_id,
                            ),
                        )
                connection.commit()
            except pymysql.err.IntegrityError as exc:
                connection.rollback()
                raise ValueError("conversation or message already exists") from exc
            except Exception:
                connection.rollback()
                raise

    def _get_conversation(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> ConversationRecord | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT c.*, r.status AS active_run_status
                         FROM assistant_conversations c
                         LEFT JOIN assistant_runs r ON r.id = c.active_run_id
                        WHERE c.id=%s AND c.user_id=%s AND c.space_id=%s
                          AND c.lifecycle_status='ACTIVE'""",
                (conversation_id, user_id, space_id),
            )
            row = cursor.fetchone()
        return _conversation_from_row(row) if row else None

    def _get_conversation_by_quick_session(
        self,
        user_id: str,
        space_id: str,
        quick_session_id: str,
    ) -> ConversationRecord | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT c.*, r.status AS active_run_status
                     FROM assistant_conversations c
                     LEFT JOIN assistant_runs r ON r.id=c.active_run_id
                    WHERE c.user_id=%s AND c.space_id=%s
                      AND c.source_quick_session_id=%s
                      AND c.lifecycle_status='ACTIVE'""",
                (user_id, space_id, quick_session_id),
            )
            row = cursor.fetchone()
        return _conversation_from_row(row) if row else None

    def _list_conversations(
        self,
        user_id: str,
        space_id: str,
        limit: int,
        cursor_value: str | None,
    ) -> tuple[list[ConversationRecord], str | None]:
        sql = """SELECT c.*, r.status AS active_run_status
                   FROM assistant_conversations c
                   LEFT JOIN assistant_runs r ON r.id = c.active_run_id
                  WHERE c.user_id=%s AND c.space_id=%s
                    AND c.lifecycle_status='ACTIVE'"""
        args: list[Any] = [user_id, space_id]
        if cursor_value is not None:
            sql += """ AND (COALESCE(c.last_message_at,c.created_at),c.id) <
                        (SELECT COALESCE(last_message_at,created_at),id
                           FROM assistant_conversations
                          WHERE id=%s AND user_id=%s AND space_id=%s)"""
            args.extend((cursor_value, user_id, space_id))
        sql += """ ORDER BY COALESCE(c.last_message_at,c.created_at) DESC,c.id DESC
                   LIMIT %s"""
        args.append(limit + 1)
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(sql, tuple(args))
            rows = cursor.fetchall()
        page = [_conversation_from_row(row) for row in rows]
        next_cursor = page[limit - 1].conversation_id if len(page) > limit and limit > 0 else None
        return page[:limit], next_cursor

    def _rename_conversation(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
        title: str,
    ) -> ConversationRecord | None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """UPDATE assistant_conversations
                          SET title=%s,updated_at=CURRENT_TIMESTAMP(6)
                        WHERE id=%s AND user_id=%s AND space_id=%s
                          AND lifecycle_status='ACTIVE'""",
                    (title, conversation_id, user_id, space_id),
                )
                affected = cursor.rowcount
            connection.commit()
        if affected == 0:
            return None
        return self._get_conversation(conversation_id, user_id, space_id)

    def _delete_conversation(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> bool:
        with self._connect() as connection:
            try:
                with connection.cursor() as cursor:
                    cursor.execute(
                        """UPDATE assistant_conversations
                              SET lifecycle_status='DELETED',active_run_id=NULL,
                                  updated_at=CURRENT_TIMESTAMP(6)
                            WHERE id=%s AND user_id=%s AND space_id=%s
                              AND lifecycle_status='ACTIVE'""",
                        (conversation_id, user_id, space_id),
                    )
                    affected = cursor.rowcount
                    if affected:
                        cursor.execute(
                            """DELETE FROM assistant_memory
                                WHERE source_conversation_id=%s AND user_id=%s AND space_id=%s""",
                            (conversation_id, user_id, space_id),
                        )
                connection.commit()
            except Exception:
                connection.rollback()
                raise
        return affected > 0

    def _append_message(self, message: MessageRecord) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """INSERT INTO assistant_messages
                       (id,conversation_id,user_id,role,content,run_id,created_at)
                       VALUES (%s,%s,%s,%s,%s,%s,%s)""",
                    (
                        message.message_id,
                        message.conversation_id,
                        message.user_id,
                        message.role,
                        message.content,
                        message.run_id,
                        message.created_at,
                    ),
                )
                cursor.execute(
                    """UPDATE assistant_conversations
                          SET last_message_at=%s,updated_at=CURRENT_TIMESTAMP(6)
                        WHERE id=%s AND user_id=%s AND lifecycle_status='ACTIVE'""",
                    (message.created_at, message.conversation_id, message.user_id),
                )
            connection.commit()

    def _list_messages(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
        limit: int,
        before: str | None,
    ) -> tuple[list[MessageRecord], str | None]:
        conversation = self._get_conversation(conversation_id, user_id, space_id)
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        sql = """SELECT id,conversation_id,user_id,role,content,run_id,created_at
                   FROM assistant_messages
                  WHERE conversation_id=%s AND user_id=%s"""
        args: list[Any] = [conversation_id, user_id]
        if before is not None:
            sql += """ AND (created_at,id) <
                        (SELECT created_at,id FROM assistant_messages
                          WHERE id=%s AND conversation_id=%s AND user_id=%s)"""
            args.extend((before, conversation_id, user_id))
        sql += " ORDER BY created_at DESC,id DESC LIMIT %s"
        args.append(limit + 1)
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(sql, tuple(args))
            rows = cursor.fetchall()
        page = [_message_from_row(row) for row in rows]
        next_cursor = page[limit - 1].message_id if len(page) > limit and limit > 0 else None
        return page[:limit], next_cursor

    def _list_messages_for_context(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
        limit: int,
    ) -> list[MessageRecord]:
        conversation = self._get_conversation(conversation_id, user_id, space_id)
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT id,conversation_id,user_id,role,content,run_id,created_at
                     FROM assistant_messages
                    WHERE conversation_id=%s AND user_id=%s
                    ORDER BY created_at DESC,id DESC LIMIT %s""",
                (conversation_id, user_id, limit),
            )
            rows = cursor.fetchall()
        return [_message_from_row(row) for row in reversed(rows)]

    def _list_messages_after(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
        after_message_id: str | None,
        limit: int,
    ) -> list[MessageRecord]:
        conversation = self._get_conversation(conversation_id, user_id, space_id)
        if conversation is None:
            raise ConversationNotFoundError("conversation was not found")
        sql = """SELECT id,conversation_id,user_id,role,content,run_id,created_at
                   FROM assistant_messages
                  WHERE conversation_id=%s AND user_id=%s"""
        args: list[Any] = [conversation_id, user_id]
        if after_message_id is not None:
            sql += """ AND (created_at,id) >
                         (SELECT created_at,id FROM assistant_messages
                           WHERE id=%s AND conversation_id=%s AND user_id=%s)"""
            args.extend((after_message_id, conversation_id, user_id))
        sql += " ORDER BY created_at ASC,id ASC LIMIT %s"
        args.append(limit)
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(sql, tuple(args))
            rows = cursor.fetchall()
        return [_message_from_row(row) for row in rows]

    def _get_conversation_memory(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
        memory_type: str,
    ) -> AssistantMemoryRecord | None:
        conversation = self._get_conversation(conversation_id, user_id, space_id)
        if conversation is None:
            return None
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT id,user_id,space_id,source_conversation_id,memory_type,
                          content_json,updated_at
                     FROM assistant_memory
                    WHERE user_id=%s AND space_id=%s AND source_conversation_id=%s
                      AND memory_type=%s
                    ORDER BY updated_at DESC LIMIT 1""",
                (user_id, space_id, conversation_id, memory_type),
            )
            row = cursor.fetchone()
        return _memory_from_row(row) if row else None

    def _save_conversation_summary(
        self,
        memory: AssistantMemoryRecord,
        last_summarized_message_id: str,
        summary_version: int,
        summary_updated_at: datetime,
    ) -> None:
        with self._connect() as connection:
            try:
                with connection.cursor() as cursor:
                    cursor.execute(
                        """INSERT INTO assistant_memory
                           (id,user_id,space_id,source_conversation_id,memory_type,
                            content_json,updated_at)
                           VALUES (%s,%s,%s,%s,%s,%s,%s)
                           ON DUPLICATE KEY UPDATE
                             content_json=VALUES(content_json),
                             updated_at=VALUES(updated_at)""",
                        (
                            memory.memory_id,
                            memory.user_id,
                            memory.space_id,
                            memory.source_conversation_id,
                            memory.memory_type,
                            json.dumps(memory.content_json, ensure_ascii=False),
                            summary_updated_at,
                        ),
                    )
                    cursor.execute(
                        """UPDATE assistant_conversations
                              SET last_summarized_message_id=%s,summary_version=%s,
                                  summary_updated_at=%s,updated_at=%s
                            WHERE id=%s AND user_id=%s AND space_id=%s""",
                        (
                            last_summarized_message_id,
                            summary_version,
                            summary_updated_at,
                            summary_updated_at,
                            memory.source_conversation_id,
                            memory.user_id,
                            memory.space_id,
                        ),
                    )
                connection.commit()
            except Exception:
                connection.rollback()
                raise

    def _create_run(self, run: RunRecord) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """INSERT INTO assistant_runs
                       (id,conversation_id,user_id,origin_request_id,client_message_id,last_request_id,
                        status,state_version,lease_id,lease_generation,waiting_kind,
                        waiting_since,waiting_deadline,resume_count,terminal_code,
                        created_at,updated_at,finished_at)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                    (
                        run.run_id,
                        run.conversation_id,
                        run.user_id,
                        run.origin_request_id,
                        run.client_message_id,
                        run.last_request_id,
                        run.status.value,
                        run.state_version,
                        run.lease_id,
                        run.lease_generation,
                        run.waiting_kind.value if run.waiting_kind else None,
                        run.waiting_since,
                        run.waiting_deadline,
                        run.resume_count,
                        run.terminal_code,
                        run.created_at,
                        run.updated_at,
                        run.finished_at,
                    ),
                )
            connection.commit()

    def _list_runs_by_status(
        self,
        statuses: tuple[str, ...],
        limit: int,
    ) -> list[RunRecord]:
        normalized = tuple(
            sorted({status.strip().upper() for status in statuses if status.strip()})
        )
        if not normalized or limit <= 0:
            return []
        placeholders = ",".join(["%s"] * len(normalized))
        sql = f"""SELECT r.*, c.space_id
                    FROM assistant_runs r
                    JOIN assistant_conversations c ON c.id=r.conversation_id
                   WHERE r.status IN ({placeholders})
                     AND c.lifecycle_status='ACTIVE'
                   ORDER BY r.updated_at ASC,r.id ASC
                   LIMIT %s"""
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(sql, (*normalized, limit))
            rows = cursor.fetchall()
        return [_run_from_row(row) for row in rows]

    def _get_run_by_client_message(
        self,
        conversation_id: str,
        user_id: str,
        space_id: str,
        client_message_id: str,
    ) -> RunRecord | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT r.*,c.space_id
                     FROM assistant_runs r
                     JOIN assistant_conversations c ON c.id=r.conversation_id
                    WHERE r.conversation_id=%s AND r.user_id=%s
                      AND r.client_message_id=%s AND c.space_id=%s
                      AND c.lifecycle_status='ACTIVE'""",
                (conversation_id, user_id, client_message_id, space_id),
            )
            row = cursor.fetchone()
        return _run_from_row(row) if row else None

    def _get_run(
        self,
        run_id: str,
        conversation_id: str,
        user_id: str,
        space_id: str,
    ) -> RunRecord | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT r.*,c.space_id
                         FROM assistant_runs r
                         JOIN assistant_conversations c ON c.id=r.conversation_id
                        WHERE r.id=%s AND r.conversation_id=%s AND r.user_id=%s
                          AND c.space_id=%s AND c.lifecycle_status='ACTIVE'""",
                (run_id, conversation_id, user_id, space_id),
            )
            row = cursor.fetchone()
        return _run_from_row(row) if row else None

    def _replace_run(
        self,
        run: RunRecord,
        expected_state_version: int,
        expected_lease_generation: int,
        checkpoint_json: dict[str, Any] | None,
    ) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                affected = _update_run_cursor(
                    cursor,
                    run,
                    expected_state_version,
                    expected_lease_generation,
                    checkpoint_json,
                )
            connection.commit()
        if affected == 0:
            current = self._get_run(
                run.run_id,
                run.conversation_id,
                run.user_id,
                run.space_id,
            )
            if current is None:
                raise RunNotFoundError("run was not found")
            if current.status in TERMINAL_RUN_STATUSES:
                raise TerminalRunError("run is already terminal")
            raise StateVersionConflictError(expected_state_version, current.state_version)

    def _commit_run_transition(
        self,
        run: RunRecord,
        transition: RunTransition,
        expected_state_version: int,
        expected_lease_generation: int,
        terminal: bool,
        checkpoint_json: dict[str, Any] | None,
    ) -> None:
        with self._connect() as connection:
            try:
                with connection.cursor() as cursor:
                    affected = _update_run_cursor(
                        cursor,
                        run,
                        expected_state_version,
                        expected_lease_generation,
                        checkpoint_json,
                    )
                    if affected == 0:
                        raise StateVersionConflictError(
                            expected_state_version,
                            expected_state_version + 1,
                        )
                    _insert_transition_cursor(cursor, transition)
                    if terminal:
                        cleared = _clear_active_run_cursor(
                            cursor,
                            run.conversation_id,
                            run.run_id,
                        )
                        if cleared == 0:
                            raise StateVersionConflictError(1, 0)
                connection.commit()
            except Exception:
                connection.rollback()
                raise

    def _get_run_checkpoint(self, run_id: str) -> dict[str, Any] | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                "SELECT checkpoint_json FROM assistant_runs WHERE id=%s",
                (run_id,),
            )
            row = cursor.fetchone()
        if row is None or row.get("checkpoint_json") is None:
            return None
        return _json_value(row["checkpoint_json"])

    def _set_active_run(
        self,
        conversation_id: str,
        run_id: str,
        expected_active_run_id: str | None,
    ) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                if expected_active_run_id is None:
                    cursor.execute(
                        """UPDATE assistant_conversations SET active_run_id=%s
                            WHERE id=%s AND active_run_id IS NULL
                              AND lifecycle_status='ACTIVE'""",
                        (run_id, conversation_id),
                    )
                else:
                    cursor.execute(
                        """UPDATE assistant_conversations SET active_run_id=%s
                            WHERE id=%s AND active_run_id=%s
                              AND lifecycle_status='ACTIVE'""",
                        (run_id, conversation_id, expected_active_run_id),
                    )
                affected = cursor.rowcount
            connection.commit()
        if affected == 0:
            raise StateVersionConflictError(0, 1)

    def _clear_active_run(
        self,
        conversation_id: str,
        run_id: str,
        expected_active_run_id: str | None,
    ) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                affected = _clear_active_run_cursor(
                    cursor,
                    conversation_id,
                    run_id,
                    expected_active_run_id,
                )
            connection.commit()
        if affected == 0:
            raise StateVersionConflictError(1, 0)

    def _append_transition(self, transition: RunTransition) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                _insert_transition_cursor(cursor, transition)
            connection.commit()

    def _create_run_turn(self, turn: RunTurnRecord) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """INSERT INTO assistant_run_turns
                       (id,run_id,request_id,client_message_id,input_kind,
                        lease_generation,state_version_before,state_version_after,
                        status,started_at,finished_at)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                    (
                        turn.run_turn_id,
                        turn.run_id,
                        turn.request_id,
                        turn.client_message_id,
                        turn.input_kind,
                        turn.lease_generation,
                        turn.state_version_before,
                        turn.state_version_after,
                        turn.status,
                        turn.started_at,
                        turn.finished_at,
                    ),
                )
            connection.commit()

    def _complete_latest_run_turn(
        self,
        run_id: str,
        status: str,
        state_version_after: int,
        finished_at: datetime,
    ) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """UPDATE assistant_run_turns
                          SET status=%s,state_version_after=%s,finished_at=%s
                        WHERE run_id=%s AND status='RUNNING'
                        ORDER BY started_at DESC,id DESC
                        LIMIT 1""",
                    (status, state_version_after, finished_at, run_id),
                )
            connection.commit()

    def _save_pending_action(
        self,
        action: PendingAction,
        expected_status: PendingActionStatus | None,
    ) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                if expected_status is None:
                    try:
                        cursor.execute(
                            """INSERT INTO assistant_pending_actions
                               (run_id,sequence_no,tool_name,arguments_json,args_hash,
                                preview_json,status,idempotency_key,created_at,expires_at,
                                decided_at)
                               VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                            _pending_args(action),
                        )
                    except pymysql.err.IntegrityError as exc:
                        raise PendingActionStateError("pending action already exists") from exc
                else:
                    cursor.execute(
                        """UPDATE assistant_pending_actions
                              SET status=%s,decided_at=%s
                            WHERE run_id=%s AND sequence_no=%s AND status=%s""",
                        (
                            action.status.value,
                            action.decided_at,
                            action.run_id,
                            action.sequence_no,
                            expected_status.value,
                        ),
                    )
                    if cursor.rowcount == 0:
                        raise PendingActionStateError("pending action status changed")
            connection.commit()

    def _get_pending_action(
        self,
        run_id: str,
        sequence_no: int,
    ) -> PendingAction | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT * FROM assistant_pending_actions
                        WHERE run_id=%s AND sequence_no=%s""",
                (run_id, sequence_no),
            )
            row = cursor.fetchone()
        return _pending_from_row(row) if row else None

    def _get_latest_pending_action(self, run_id: str) -> PendingAction | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """SELECT * FROM assistant_pending_actions
                        WHERE run_id=%s ORDER BY sequence_no DESC LIMIT 1""",
                (run_id,),
            )
            row = cursor.fetchone()
        return _pending_from_row(row) if row else None

    def _create_tool_invocation(self, invocation: ToolInvocationRecord) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """INSERT INTO assistant_tool_invocations
                       (id,run_id,tool_name,status,arguments_json,args_hash,
                        result_json,lease_id,lease_generation,duration_ms,
                        idempotency_key,created_at)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                    (
                        invocation.invocation_id,
                        invocation.run_id,
                        invocation.tool_name,
                        invocation.status,
                        json.dumps(invocation.arguments, ensure_ascii=False),
                        invocation.args_hash,
                        None,
                        invocation.lease_id,
                        invocation.lease_generation,
                        invocation.duration_ms,
                        invocation.idempotency_key,
                        invocation.created_at,
                    ),
                )
            connection.commit()

    def _complete_tool_invocation(
        self,
        invocation_id: str,
        status: str,
        result_json: Any,
        duration_ms: int,
    ) -> None:
        with self._connect() as connection:
            with connection.cursor() as cursor:
                cursor.execute(
                    """UPDATE assistant_tool_invocations
                          SET status=%s,result_json=%s,duration_ms=%s
                        WHERE id=%s AND status='RUNNING'""",
                    (
                        status,
                        json.dumps(result_json, ensure_ascii=False),
                        duration_ms,
                        invocation_id,
                    ),
                )
                affected = cursor.rowcount
            connection.commit()
        if affected == 0:
            raise ValueError("tool invocation is missing or already terminal")


def _conversation_from_row(row: dict[str, Any]) -> ConversationRecord:
    active_status = row.get("active_run_status")
    return ConversationRecord(
        conversation_id=row["id"],
        user_id=row["user_id"],
        space_id=row["space_id"],
        title=row.get("title"),
        source_quick_session_id=row.get("source_quick_session_id"),
        lifecycle_status=row["lifecycle_status"],
        active_run_id=row.get("active_run_id"),
        active_run_status=RunStatus(active_status) if active_status else None,
        last_run_id=row.get("last_run_id"),
        last_message_at=_aware(row.get("last_message_at")),
        last_summarized_message_id=row.get("last_summarized_message_id"),
        summary_version=int(row.get("summary_version") or 0),
        summary_updated_at=_aware(row.get("summary_updated_at")),
        created_at=_aware(row["created_at"]),
        updated_at=_aware(row["updated_at"]),
    )


def _run_from_row(row: dict[str, Any]) -> RunRecord:
    waiting_kind = row.get("waiting_kind")
    return RunRecord(
        run_id=row["id"],
        conversation_id=row["conversation_id"],
        user_id=row["user_id"],
        space_id=row["space_id"],
        origin_request_id=row["origin_request_id"],
        client_message_id=row.get("client_message_id"),
        last_request_id=row.get("last_request_id"),
        status=RunStatus(row["status"]),
        state_version=int(row["state_version"]),
        lease_generation=int(row["lease_generation"]),
        lease_id=row.get("lease_id"),
        waiting_kind=WaitingKind(waiting_kind) if waiting_kind else None,
        waiting_since=_aware(row.get("waiting_since")),
        waiting_deadline=_aware(row.get("waiting_deadline")),
        resume_count=int(row.get("resume_count") or 0),
        terminal_code=row.get("terminal_code"),
        created_at=_aware(row["created_at"]),
        updated_at=_aware(row["updated_at"]),
        finished_at=_aware(row.get("finished_at")),
    )


def _message_from_row(row: dict[str, Any]) -> MessageRecord:
    return MessageRecord(
        message_id=row["id"],
        conversation_id=row["conversation_id"],
        user_id=row["user_id"],
        role=row["role"],
        content=row["content"],
        run_id=row.get("run_id"),
        created_at=_aware(row["created_at"]),
    )


def _memory_from_row(row: dict[str, Any]) -> AssistantMemoryRecord:
    return AssistantMemoryRecord(
        memory_id=row["id"],
        user_id=row["user_id"],
        space_id=row["space_id"],
        source_conversation_id=row.get("source_conversation_id"),
        memory_type=row["memory_type"],
        content_json=_json_value(row["content_json"]),
        updated_at=_aware(row["updated_at"]),
    )


def _pending_args(action: PendingAction) -> tuple[Any, ...]:
    return (
        action.run_id,
        action.sequence_no,
        action.tool_name,
        json.dumps(action.arguments, ensure_ascii=False),
        action.args_hash,
        json.dumps(action.preview, ensure_ascii=False),
        action.status.value,
        action.idempotency_key,
        action.created_at,
        action.expires_at,
        action.decided_at,
    )


def _pending_from_row(row: dict[str, Any]) -> PendingAction:
    return PendingAction(
        run_id=row["run_id"],
        sequence_no=int(row["sequence_no"]),
        tool_name=row["tool_name"],
        arguments=_json_value(row["arguments_json"]),
        args_hash=row["args_hash"],
        preview=_json_value(row["preview_json"]),
        status=PendingActionStatus(row["status"]),
        idempotency_key=row.get("idempotency_key"),
        created_at=_aware(row["created_at"]),
        expires_at=_aware(row["expires_at"]),
        decided_at=_aware(row.get("decided_at")),
    )


def _json_value(value: Any) -> dict[str, Any]:
    if isinstance(value, dict):
        return value
    parsed = json.loads(value or "{}")
    return parsed if isinstance(parsed, dict) else {}


def _update_run_cursor(
    cursor: Any,
    run: RunRecord,
    expected_state_version: int,
    expected_lease_generation: int,
    checkpoint_json: dict[str, Any] | None,
) -> int:
    cursor.execute(
        """UPDATE assistant_runs
              SET status=%s,state_version=%s,lease_id=%s,lease_generation=%s,
                  checkpoint_json=COALESCE(%s,checkpoint_json),
                  waiting_kind=%s,waiting_since=%s,waiting_deadline=%s,
                  resume_count=%s,terminal_code=%s,last_request_id=%s,
                  updated_at=%s,finished_at=%s
            WHERE id=%s AND state_version=%s AND lease_generation=%s
              AND status NOT IN ('COMPLETED','CANCELLED','FAILED','EXPIRED')""",
        (
            run.status.value,
            run.state_version,
            run.lease_id,
            run.lease_generation,
            (
                json.dumps(checkpoint_json, ensure_ascii=False)
                if checkpoint_json is not None
                else None
            ),
            run.waiting_kind.value if run.waiting_kind else None,
            run.waiting_since,
            run.waiting_deadline,
            run.resume_count,
            run.terminal_code,
            run.last_request_id,
            run.updated_at,
            run.finished_at,
            run.run_id,
            expected_state_version,
            expected_lease_generation,
        ),
    )
    return int(cursor.rowcount)


def _insert_transition_cursor(cursor: Any, transition: RunTransition) -> None:
    cursor.execute(
        """INSERT INTO assistant_run_transitions
           (id,run_id,from_status,to_status,event_type,actor_type,actor_id,
            lease_generation,reason_code,created_at)
           VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
        (
            transition.transition_id,
            transition.run_id,
            transition.from_status.value if transition.from_status else None,
            transition.to_status.value,
            transition.event_type,
            transition.actor_type.value,
            transition.actor_id,
            transition.lease_generation,
            transition.reason_code,
            transition.created_at,
        ),
    )


def _clear_active_run_cursor(
    cursor: Any,
    conversation_id: str,
    run_id: str,
    expected_active_run_id: str | None = None,
) -> int:
    expected = expected_active_run_id or run_id
    cursor.execute(
        """UPDATE assistant_conversations
              SET active_run_id=NULL,last_run_id=%s
            WHERE id=%s AND active_run_id=%s
              AND lifecycle_status='ACTIVE'""",
        (run_id, conversation_id, expected),
    )
    return int(cursor.rowcount)


def _aware(value: datetime | None) -> datetime | None:
    if value is None:
        return None
    return value.replace(tzinfo=UTC) if value.tzinfo is None else value.astimezone(UTC)
