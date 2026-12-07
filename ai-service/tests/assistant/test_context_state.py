from __future__ import annotations

import asyncio
from datetime import UTC, datetime, timedelta
from pathlib import Path
from types import SimpleNamespace

from app.assistant import (
    InMemoryAssistantRepository,
    InMemoryCheckpointStore,
    ResolveTurnCommand,
)
from app.assistant.models import MessageRecord
from app.assistant.runtime import AssistantFeatureRunner, AssistantToolWorkflow
from app.assistant.service import AssistantHarnessCore
from app.assistant.summary import ConversationContextView, ConversationSummaryService
from app.assistant.tools import default_tool_registry
from app.config import load_settings
from app.harness.context import (
    ContextAssemblyInput,
    ContextBudget,
    ExecutionContext,
    FeatureContext,
    SystemContext,
    TaskGoal,
    ToolContext,
    UserProfile,
)
from app.harness.events import EventBus
from app.harness.runner import HarnessRequest
from app.redis_state import (
    ConversationLockStore,
    RedisKeyBuilder,
    StreamBufferStore,
    ToolCacheStore,
)
from langchain_core.messages import AIMessageChunk

from tests.redis_state.fake_redis import InMemoryRedisMetadataClient

CONFIG_PATH = Path(__file__).resolve().parents[3] / "config" / "app.yaml"


class SummaryModel:
    def __init__(self, calls: list[int]) -> None:
        self.calls = calls

    async def ainvoke(self, _messages):
        self.calls.append(1)
        return SimpleNamespace(content="当前目标：复习高数；待完成：错题复盘。")


class SummaryFactory:
    def __init__(self) -> None:
        self.calls: list[int] = []

    def create(self, _provider_name: str | None = None) -> SummaryModel:
        return SummaryModel(self.calls)


class CaptureAnswerModel:
    def __init__(self) -> None:
        self.messages = []

    async def astream(self, messages):
        self.messages = messages
        yield AIMessageChunk(content="回答完成。")


class CaptureModelFactory:
    def __init__(self) -> None:
        self.model = CaptureAnswerModel()

    def create(self, _provider_name: str | None = None) -> CaptureAnswerModel:
        return self.model


class ContextCore:
    async def load_chat_context(self, **_kwargs) -> ConversationContextView:
        return ConversationContextView(
            summary="用户正在准备高数考试。",
            messages=(("user", "帮我复习错题"),),
        )


class FailingSummaryFactory:
    def create(self, _provider_name: str | None = None):
        raise RuntimeError("summary provider unavailable")


class CacheToolModel:
    def __init__(self) -> None:
        self.calls = 0

    async def astream(self, _messages):
        self.calls += 1
        if self.calls % 2:
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[
                    {
                        "name": "plan_query",
                        "args": '{"range":"THIS_WEEK"}',
                        "id": f"cache-call-{self.calls}",
                        "index": 0,
                    }
                ],
            )
            return
        yield AIMessageChunk(content="已整理本周计划。")


class CacheBusinessTools:
    def __init__(self) -> None:
        self.calls = 0

    async def execute_async(self, **_kwargs):
        self.calls += 1
        return SimpleNamespace(
            is_error=False,
            error_code="",
            error_message="",
            result_json='{"items":[{"title":"高数复盘"}]}',
        )


def _settings():
    return load_settings(config_path=CONFIG_PATH, profile="local", environ={})


async def _add_messages(
    repository: InMemoryAssistantRepository,
    conversation_id: str,
    count: int,
    *,
    user_id: str = "user-1",
    space_id: str = "space-1",
) -> list[MessageRecord]:
    base = datetime.now(UTC)
    messages: list[MessageRecord] = []
    for index in range(count):
        message = MessageRecord(
            message_id=f"msg-{index:03d}",
            conversation_id=conversation_id,
            user_id=user_id,
            role="user" if index % 2 == 0 else "assistant",
            content=f"第 {index} 条学习记录",
            created_at=base + timedelta(microseconds=index),
        )
        await repository.append_message(message)
        messages.append(message)
    return messages


def test_summary_refresh_persists_memory_and_keeps_recent_messages() -> None:
    async def scenario() -> None:
        repository = InMemoryAssistantRepository()
        core = AssistantHarnessCore(
            repository=repository,
            checkpoints=InMemoryCheckpointStore(),
        )
        record = await core.create_conversation(user_id="user-1", space_id="space-1")
        messages = await _add_messages(repository, record.conversation_id, 25)
        settings = _settings()
        factory = SummaryFactory()
        service = ConversationSummaryService(
            repository,
            factory,
            budget=settings.ai_service.llm.budget,
        )
        context = await service.load_context(
            conversation_id=record.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        updated = await repository.get_conversation(
            record.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        memory = await repository.get_conversation_memory(
            record.conversation_id,
            user_id="user-1",
            space_id="space-1",
            memory_type="CONVERSATION_SUMMARY",
        )
        assert factory.calls
        assert context.summary == "当前目标：复习高数；待完成：错题复盘。"
        assert len(context.messages) == settings.ai_service.llm.budget.summary_keep_recent_messages
        assert context.messages[-1][1] == messages[-1].content
        assert updated is not None
        assert updated.summary_version == 1
        assert updated.last_summarized_message_id == messages[14].message_id
        assert memory is not None
        assert memory.content_json["lastSummarizedMessageId"] == messages[14].message_id

    asyncio.run(scenario())


def test_summary_refreshes_when_input_budget_ratio_is_reached() -> None:
    async def scenario() -> None:
        repository = InMemoryAssistantRepository()
        core = AssistantHarnessCore(
            repository=repository,
            checkpoints=InMemoryCheckpointStore(),
        )
        record = await core.create_conversation(user_id="user-1", space_id="space-1")
        base = datetime.now(UTC)
        for index in range(15):
            await repository.append_message(
                MessageRecord(
                    message_id=f"long-{index:03d}",
                    conversation_id=record.conversation_id,
                    user_id="user-1",
                    role="user" if index % 2 == 0 else "assistant",
                    content="长上下文" * 2000,
                    created_at=base + timedelta(microseconds=index),
                )
            )
        settings = _settings()
        factory = SummaryFactory()
        service = ConversationSummaryService(
            repository,
            factory,
            budget=settings.ai_service.llm.budget,
        )
        await service.load_context(
            conversation_id=record.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        assert factory.calls

    asyncio.run(scenario())


def test_runner_injects_summary_and_records_stream_replay() -> None:
    async def scenario() -> None:
        settings = _settings()
        factory = CaptureModelFactory()
        redis = InMemoryRedisMetadataClient()
        stream_buffer = StreamBufferStore(
            redis,
            RedisKeyBuilder("zhijian:ai:"),
            default_ttl=timedelta(minutes=10),
        )
        runner = AssistantFeatureRunner(
            settings.ai_service,
            factory,
            core=ContextCore(),
            stream_buffer=stream_buffer,
        )
        events = [
            event
            async for event in runner.chat(
                request_id="stream-request",
                run_id="run-stream",
                state_version=1,
                conversation_id="conv-stream",
                user_id="user-1",
                space_id="space-1",
                lease_id="lease-1",
                lease_generation=1,
                content="帮我复习错题",
            )
        ]
        assert "用户正在准备高数考试。" in str(factory.model.messages)
        replay = await runner.replay_events(
            user_id="user-1",
            space_id="space-1",
            conversation_id="conv-stream",
            run_id="run-stream",
        )
        assert [event["seq"] for event in replay] == [event.seq for event in events]
        assert replay[-1]["event"] == "done"

    asyncio.run(scenario())


def test_summary_failure_does_not_block_chat_context() -> None:
    async def scenario() -> None:
        repository = InMemoryAssistantRepository()
        core = AssistantHarnessCore(
            repository=repository,
            checkpoints=InMemoryCheckpointStore(),
        )
        record = await core.create_conversation(user_id="user-1", space_id="space-1")
        await _add_messages(repository, record.conversation_id, 25)
        settings = _settings()
        service = ConversationSummaryService(
            repository,
            FailingSummaryFactory(),
            budget=settings.ai_service.llm.budget,
        )
        context = await service.load_context(
            conversation_id=record.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        assert len(context.messages) == settings.ai_service.llm.budget.summary_keep_recent_messages
        updated = await repository.get_conversation(
            record.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        assert updated is not None
        assert updated.summary_version == 0

    asyncio.run(scenario())


def test_summary_lock_prevents_concurrent_workers() -> None:
    async def scenario() -> None:
        client = InMemoryRedisMetadataClient()
        locks = ConversationLockStore(
            client,
            RedisKeyBuilder("zhijian:ai:"),
            default_ttl=timedelta(seconds=120),
            purpose="summary",
        )
        first = await locks.acquire("conv-1", owner_id="worker-1")
        second = await locks.acquire("conv-1", owner_id="worker-2")
        assert first is not None
        assert second is None
        await locks.release(first)
        assert await locks.acquire("conv-1", owner_id="worker-2") is not None

    asyncio.run(scenario())


def test_tool_cache_avoids_duplicate_read_tool_execution() -> None:
    async def scenario() -> None:
        repository = InMemoryAssistantRepository()
        core = AssistantHarnessCore(
            repository=repository,
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(user_id="user-1", space_id="space-1")
        plan = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="cache-request",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )
        )
        settings = _settings()
        cache = ToolCacheStore(
            InMemoryRedisMetadataClient(),
            RedisKeyBuilder("zhijian:ai:"),
            default_ttl=timedelta(minutes=10),
        )
        business = CacheBusinessTools()
        workflow = AssistantToolWorkflow(
            model=CacheToolModel(),
            core=core,
            business_tools=business,
            registry=default_tool_registry(),
            allowed_tools=("plan_query",),
            max_loops=4,
            tool_cache=cache,
        )
        context = ContextAssemblyInput(
            execution=ExecutionContext(
                user_id="user-1",
                space_id="space-1",
                conversation_id=conversation.conversation_id,
                run_id=plan.run_id or "",
                request_id="cache-request",
                lease_id=plan.lease_id,
                lease_generation=plan.lease_generation,
                state_version=plan.state_version,
            ),
            task=TaskGoal(objective="查询计划"),
            system=SystemContext(
                rules="只使用工具结果。",
                output_protocol="中文回答。",
                current_time=datetime.now(UTC),
            ),
            user=UserProfile(),
            feature=FeatureContext(feature="assistant_qa"),
            tools=ToolContext(),
            budget=ContextBudget.from_settings(settings.ai_service.llm.budget),
        )
        request = HarnessRequest(
            request_id="cache-request",
            run_id=plan.run_id or "",
            context=context,
        )
        await workflow.execute(
            request,
            EventBus(request_id="cache-request-1", run_id=plan.run_id or ""),
        )
        await workflow.execute(
            request,
            EventBus(request_id="cache-request-2", run_id=plan.run_id or ""),
        )
        assert business.calls == 1

    asyncio.run(scenario())


def test_local_now_and_plan_time_slot_models(monkeypatch) -> None:
    from app.assistant.runtime import _local_now
    from app.assistant.tools import PlanGenerateInput, PlanTask

    monkeypatch.setenv("TZ", "Asia/Shanghai")
    now = _local_now()
    assert now.utcoffset() is not None
    assert now.utcoffset().total_seconds() == 8 * 3600

    plan_input = PlanGenerateInput(
        goal="晚上数学复习",
        dateRange="2026-11-28/2026-11-28",
        preferredTimeSlot="19:00-20:00",
    )
    assert plan_input.preferred_time_slot == "19:00-20:00"

    task = PlanTask(
        date="2026-11-28",
        title="错题整理",
        durationMinutes=30,
        startTime="19:00",
        endTime="19:30",
    )
    assert task.start_time == "19:00"
    assert task.end_time == "19:30"
