"""Conversation summary refresh backed by ai_db memory and the Redis summary lock."""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Protocol

from langchain_core.messages import HumanMessage, SystemMessage

from app.assistant.models import AssistantMemoryRecord, ConversationRecord, MessageRecord
from app.assistant.repository import AssistantRepository
from app.config.models import LlmBudgetSettings
from app.harness.context import estimate_tokens, truncate_to_tokens
from app.providers.factory import close_chat_model
from app.redis_state import ConversationLockStore, RedisStateError

logger = logging.getLogger(__name__)

_MEMORY_TYPE = "CONVERSATION_SUMMARY"


class SummaryModelFactory(Protocol):
    def create(self, provider_name: str | None = None) -> object: ...


@dataclass(frozen=True, slots=True)
class ConversationContextView:
    summary: str | None
    messages: tuple[tuple[str, str], ...]


class ConversationSummaryService:
    """Compress unsummarized history without making summary failure visible to chat."""

    def __init__(
        self,
        repository: AssistantRepository,
        models: SummaryModelFactory | None,
        *,
        budget: LlmBudgetSettings,
        lock_store: ConversationLockStore | None = None,
        owner_id: str = "summary-worker",
        timeout_seconds: float | None = None,
        clock: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self._repository = repository
        self._models = models
        self._budget = budget
        self._lock_store = lock_store
        self._owner_id = owner_id
        self._timeout_seconds = timeout_seconds
        self._clock = clock

    async def load_context(
        self,
        *,
        conversation_id: str,
        user_id: str,
        space_id: str,
        fallback_history: tuple[tuple[str, str], ...] = (),
    ) -> ConversationContextView:
        try:
            conversation = await self._repository.get_conversation(
                conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            if conversation is None:
                return self._fallback(fallback_history)
            summary = await self._load_summary(
                conversation.conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            summary_text = _summary_text(summary)
            conversation = await self._refresh_if_needed(
                conversation,
                summary_text=summary_text,
            )
            refreshed_summary = await self._load_summary(
                conversation.conversation_id,
                user_id=user_id,
                space_id=space_id,
            )
            summary_text = _summary_text(refreshed_summary) or summary_text
            recent = await self._repository.list_messages_for_context(
                conversation.conversation_id,
                user_id=user_id,
                space_id=space_id,
                limit=self._budget.summary_keep_recent_messages,
            )
            if recent:
                return ConversationContextView(
                    summary=summary_text,
                    messages=tuple((message.role, message.content) for message in recent),
                )
            return self._fallback(fallback_history, summary=summary_text)
        except Exception:
            logger.warning("assistant_context_load_failed", exc_info=True)
            return self._fallback(fallback_history)

    async def _load_summary(
        self,
        conversation_id: str,
        *,
        user_id: str,
        space_id: str,
    ) -> AssistantMemoryRecord | None:
        return await self._repository.get_conversation_memory(
            conversation_id,
            user_id=user_id,
            space_id=space_id,
            memory_type=_MEMORY_TYPE,
        )

    async def _refresh_if_needed(
        self,
        conversation: ConversationRecord,
        *,
        summary_text: str,
    ) -> ConversationRecord:
        if self._models is None:
            return conversation

        pending = await self._repository.list_messages_after(
            conversation.conversation_id,
            user_id=conversation.user_id,
            space_id=conversation.space_id,
            after_message_id=conversation.last_summarized_message_id,
            limit=self._budget.summary_trigger_message_count
            + self._budget.summary_keep_recent_messages
            + 1,
        )
        if len(pending) <= self._budget.summary_keep_recent_messages:
            return conversation

        estimated = sum(estimate_tokens(message.content) for message in pending)
        trigger_tokens = max(
            1,
            int(self._budget.input_token_budget * self._budget.summary_trigger_input_ratio),
        )
        if (
            len(pending) <= self._budget.summary_trigger_message_count
            and estimated < trigger_tokens
        ):
            return conversation

        lock = None
        try:
            if self._lock_store is not None:
                lock = await self._lock_store.acquire(
                    conversation.conversation_id,
                    owner_id=self._owner_id,
                )
                if lock is None:
                    return conversation
            messages_to_summarize = pending[: -self._budget.summary_keep_recent_messages]
            summary = await self._generate_summary(
                summary_text,
                messages_to_summarize,
            )
            if not summary:
                return conversation
            now = self._clock()
            version = conversation.summary_version + 1
            last_message = messages_to_summarize[-1]
            memory = AssistantMemoryRecord(
                memory_id=_memory_id(conversation),
                user_id=conversation.user_id,
                space_id=conversation.space_id,
                source_conversation_id=conversation.conversation_id,
                memory_type=_MEMORY_TYPE,
                content_json={
                    "summary": summary,
                    "lastSummarizedMessageId": last_message.message_id,
                    "messageCount": len(messages_to_summarize),
                },
                updated_at=now,
            )
            await self._repository.save_conversation_summary(
                memory,
                last_summarized_message_id=last_message.message_id,
                summary_version=version,
                summary_updated_at=now,
            )
            return conversation.model_copy(
                update={
                    "last_summarized_message_id": last_message.message_id,
                    "summary_version": version,
                    "summary_updated_at": now,
                    "updated_at": now,
                }
            )
        except RedisStateError:
            logger.warning("assistant_summary_lock_unavailable", exc_info=True)
            return conversation
        except Exception:
            logger.warning("assistant_summary_refresh_failed", exc_info=True)
            return conversation
        finally:
            if lock is not None and self._lock_store is not None:
                try:
                    await self._lock_store.release(lock)
                except RedisStateError:
                    logger.warning("assistant_summary_lock_release_failed", exc_info=True)

    async def _generate_summary(
        self,
        previous_summary: str,
        messages: list[MessageRecord],
    ) -> str | None:
        if self._models is None:
            return None
        model = self._models.create()
        try:
            invocation = model.ainvoke(
                [
                    SystemMessage(
                        content=(
                            "你是学习助手会话摘要器。只保留当前学习目标、已确认事实、"
                            "未完成事项和需要继续追问的问题。不要保存稳定偏好、内部 ID、"
                            "密钥或完整原始对话。用简洁中文输出纯文本。"
                        )
                    ),
                    HumanMessage(
                        content=json.dumps(
                            {
                                "previousSummary": previous_summary,
                                "messages": [
                                    {"role": message.role, "content": message.content}
                                    for message in messages
                                ],
                            },
                            ensure_ascii=False,
                        )
                    ),
                ]
            )
            response = (
                await asyncio.wait_for(invocation, timeout=self._timeout_seconds)
                if self._timeout_seconds is not None
                else await invocation
            )
            content = getattr(response, "content", response)
            if isinstance(content, list):
                content = "".join(
                    str(item.get("text", "")) if isinstance(item, dict) else str(item)
                    for item in content
                )
            summary = str(content).strip()
            if not summary:
                return None
            return truncate_to_tokens(summary, self._budget.summary_max_tokens)
        finally:
            await close_chat_model(model)

    def _fallback(
        self,
        history: tuple[tuple[str, str], ...],
        *,
        summary: str | None = None,
    ) -> ConversationContextView:
        messages = tuple(
            (role, content)
            for role, content in history
            if role in {"user", "assistant", "system"} and content.strip()
        )
        return ConversationContextView(
            summary=summary,
            messages=messages[-self._budget.summary_keep_recent_messages :],
        )


def _memory_id(conversation: ConversationRecord) -> str:
    digest = hashlib.sha256(
        f"{conversation.user_id}:{conversation.space_id}:{conversation.conversation_id}".encode()
    ).hexdigest()
    return f"summary_{digest[:56]}"


def _summary_text(record: AssistantMemoryRecord | None) -> str:
    if record is None:
        return ""
    value = record.content_json.get("summary")
    return value.strip() if isinstance(value, str) else ""
