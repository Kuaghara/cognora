from __future__ import annotations

import asyncio
from datetime import UTC, datetime, timedelta
from pathlib import Path
from types import SimpleNamespace

import pytest
from app.assistant import (
    ApprovalDecision,
    ApprovalSubmission,
    AssistantHarnessCore,
    InMemoryAssistantRepository,
    InMemoryCheckpointStore,
    InputKind,
    ResolveTurnCommand,
    TurnAction,
)
from app.assistant.errors import CheckpointUnavailableError, ConversationNotFoundError
from app.assistant.models import RunStatus, ToolAccessGrant, ToolRunRequest
from app.assistant.runtime import (
    AssistantFeatureRunner,
    AssistantToolWorkflow,
    _business_idempotency_key,
)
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
from app.harness.runner import HarnessRequest, HarnessRunner
from langchain_core.messages import AIMessageChunk

CONFIG_PATH = Path(__file__).resolve().parents[3] / "config" / "app.yaml"


def test_business_tool_idempotency_key_is_short_and_stable() -> None:
    first = _business_idempotency_key("run-1:plan_update:arguments-hash")
    second = _business_idempotency_key("run-1:plan_update:arguments-hash")
    assert first == second
    assert first.startswith("tool:")
    assert len(first) == 69
    assert first != _business_idempotency_key("run-1:plan_update:other-arguments")
    assert _business_idempotency_key(None) == ""


def test_conversation_lifecycle_and_message_pagination() -> None:
    async def scenario() -> None:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
            title="  线性代数  ",
        )
        assert conversation.title == "线性代数"

        items, cursor = await core.list_conversations(
            user_id="user-1",
            space_id="space-1",
            limit=20,
        )
        assert [item.conversation_id for item in items] == [conversation.conversation_id]
        assert cursor is None

        renamed = await core.rename_conversation(
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            title="错题复习",
        )
        assert renamed.title == "错题复习"

        await core.append_message(
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            role="user",
            content="第一问",
            run_id=None,
        )
        await core.append_message(
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            role="assistant",
            content="第一答",
            run_id=None,
        )
        page, next_cursor = await core.list_messages(
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            limit=1,
        )
        assert len(page) == 1
        assert next_cursor is not None

        assert await core.delete_conversation(
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        with pytest.raises(ConversationNotFoundError):
            await core.get_conversation_record(
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )

    asyncio.run(scenario())


class ToolCallingModel:
    def __init__(self) -> None:
        self.calls = 0

    async def ainvoke(self, _messages):
        raise AssertionError("streaming model must not use ainvoke")

    async def astream(self, _messages):
        self.calls += 1
        if self.calls == 1:
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[
                    {
                        "name": "plan_query",
                        "args": '{"range":"THIS_WEEK"}',
                        "id": "call-1",
                        "index": 0,
                    }
                ],
            )
            return
        yield AIMessageChunk(content="本周计划已整理完成。")


class RepeatingInputModel:
    def __init__(self) -> None:
        self.calls = 0

    def bind_tools(self, _definitions):
        return self

    async def ainvoke(self, _messages):
        raise AssertionError("streaming model must not use ainvoke")

    async def astream(self, _messages):
        self.calls += 1
        yield AIMessageChunk(
            content="",
            tool_call_chunks=[
                {
                    "name": "request_input",
                    "args": '{"prompt":"请补充考试日期","reason":"MISSING_DATE"}',
                    "id": f"input-call-{self.calls}",
                    "index": 0,
                }
            ],
        )


class RepeatingInputFactory:
    def __init__(self) -> None:
        self.model = RepeatingInputModel()

    def create(self, _provider_name: str | None = None):
        return self.model


class FakeBusinessTools:
    def __init__(self) -> None:
        self.calls: list[dict[str, object]] = []

    def execute(self, **kwargs):
        self.calls.append(kwargs)
        return SimpleNamespace(
            is_error=False,
            error_code="",
            error_message="",
            result_json='{"items":[{"title":"高数复盘"}]}',
        )


class StreamingAnswerModel:
    async def ainvoke(self, _messages):
        raise AssertionError("streaming model must not use ainvoke")

    async def astream(self, _messages):
        yield AIMessageChunk(content="真")
        yield AIMessageChunk(content="流")
        yield AIMessageChunk(content="式")


class CorrectionModel:
    async def astream(self, _messages):
        yield AIMessageChunk(
            content=(
                '{"correctedText":"已知 x²+1，求值",'
                '"corrections":[{"from":"x~2","to":"x²","type":"FORMAT"}],'
                '"confidence":0.96,"needsConfirmation":false}'
            )
        )


class CorrectionModelFactory:
    def create(self, _provider_name: str | None = None):
        return CorrectionModel()


class UnavailableCheckpointStore:
    async def save(self, _scope, _checkpoint) -> None:
        raise CheckpointUnavailableError("redis unavailable")

    async def load(self, _scope):
        raise CheckpointUnavailableError("redis unavailable")

    async def load_required(self, _scope):
        raise CheckpointUnavailableError("redis unavailable")

    async def delete(self, _scope) -> bool:
        raise CheckpointUnavailableError("redis unavailable")


def test_tool_loop_executes_auto_tool_and_emits_audit_events() -> None:
    async def scenario() -> tuple[
        list[str],
        list[dict[str, object]],
        tuple[object, ...],
    ]:
        repository = InMemoryAssistantRepository()
        checkpoints = InMemoryCheckpointStore()
        core = AssistantHarnessCore(repository=repository, checkpoints=checkpoints)
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        plan = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-1",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                input_kind=InputKind.MESSAGE,
            )
        )
        settings = load_settings(config_path=CONFIG_PATH, profile="local", environ={})
        business_tools = FakeBusinessTools()
        workflow = AssistantToolWorkflow(
            model=ToolCallingModel(),
            core=core,
            business_tools=business_tools,
            registry=default_tool_registry(),
            allowed_tools=("plan_query",),
            max_loops=4,
        )
        context = ContextAssemblyInput(
            execution=ExecutionContext(
                user_id="user-1",
                space_id="space-1",
                conversation_id=conversation.conversation_id,
                run_id=plan.run_id or "",
                request_id="request-1",
                lease_id=plan.lease_id,
                lease_generation=1,
                expires_at=datetime.now(UTC) + timedelta(minutes=5),
                state_version=1,
            ),
            task=TaskGoal(objective="查看本周计划"),
            system=SystemContext(
                rules="只能调用允许的工具。",
                output_protocol="使用中文回答。",
                current_time=datetime.now(UTC),
            ),
            user=UserProfile(),
            feature=FeatureContext(feature="assistant_qa"),
            tools=ToolContext(),
            budget=ContextBudget.from_settings(settings.ai_service.llm.budget),
        )
        runner = HarnessRunner(workflow, timeout_seconds=2)
        events = [
            item
            async for item in runner.stream(
                HarnessRequest(
                    request_id="request-1",
                    run_id=plan.run_id or "",
                    context=context,
                )
            )
        ]
        return (
            [item.event for item in events],
            business_tools.calls,
            repository.tool_invocations(),
        )

    event_types, tool_calls, invocations = asyncio.run(scenario())
    assert event_types == [
        "start",
        "stage",
        "tool_call",
        "tool_result",
        "stage",
        "delta",
        "final",
        "done",
    ]
    assert len(tool_calls) == 1
    lease = tool_calls[0]["lease"]
    assert lease.expires_at_unix > 0
    assert tool_calls[0]["arguments_hash"]
    assert tool_calls[0]["idempotency_key"] == ""
    assert len(invocations) == 1
    invocation = invocations[0]
    assert invocation.status == "SUCCEEDED"
    assert invocation.tool_name == "plan_query"
    assert invocation.result_json == {"items": [{"title": "高数复盘"}]}
    assert invocation.duration_ms is not None


def test_tool_workflow_emits_provider_chunks_as_stream_deltas() -> None:
    async def scenario() -> tuple[list[str], list[str]]:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        settings = load_settings(config_path=CONFIG_PATH, profile="local", environ={})
        workflow = AssistantToolWorkflow(
            model=StreamingAnswerModel(),
            core=core,
            business_tools=FakeBusinessTools(),
            registry=default_tool_registry(),
            allowed_tools=(),
            max_loops=4,
        )
        context = ContextAssemblyInput(
            execution=ExecutionContext(
                user_id="user-1",
                space_id="space-1",
                conversation_id=conversation.conversation_id,
                run_id="run-stream",
                request_id="request-stream",
                lease_generation=1,
                state_version=1,
            ),
            task=TaskGoal(objective="流式回答"),
            system=SystemContext(
                rules="直接回答。",
                output_protocol="使用中文回答。",
                current_time=datetime.now(UTC),
            ),
            user=UserProfile(),
            feature=FeatureContext(feature="assistant_qa"),
            tools=ToolContext(),
            budget=ContextBudget.from_settings(settings.ai_service.llm.budget),
        )
        runner = HarnessRunner(workflow, timeout_seconds=2)
        events = [
            item
            async for item in runner.stream(
                HarnessRequest(
                    request_id="request-stream",
                    run_id="run-stream",
                    context=context,
                )
            )
        ]
        return (
            [event.event for event in events],
            [event.delta for event in events if event.event == "delta"],
        )

    event_types, deltas = asyncio.run(scenario())
    assert deltas == ["真", "流", "式"]
    assert event_types == ["start", "stage", "delta", "delta", "delta", "final", "done"]


def test_waiting_input_recovers_from_durable_checkpoint_when_redis_is_down() -> None:
    async def scenario() -> TurnAction:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=UnavailableCheckpointStore(),
        )
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        plan = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-1",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                input_kind=InputKind.MESSAGE,
            )
        )
        assert plan.run_id is not None
        paused = await core.pause_for_input(
            run_id=plan.run_id,
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            expected_state_version=plan.state_version,
            expected_lease_generation=plan.lease_generation,
            prompt="请补充目标院校",
        )
        resumed = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-2",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                input_kind=InputKind.MESSAGE,
            )
        )
        assert paused.status.value == "WAITING_INPUT"
        return resumed.action

    assert asyncio.run(scenario()) is TurnAction.RESUME_INPUT


def test_approval_decision_rebases_durable_checkpoint_before_resume() -> None:
    async def scenario() -> RunStatus:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        created = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-approval-1",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )
        )
        assert created.run_id is not None
        assert created.lease_id is not None

        prepared = await core.prepare_tool_call(
            ToolRunRequest(
                request_id="request-tool-1",
                run_id=created.run_id,
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                expected_state_version=created.state_version,
                lease_id=created.lease_id,
                lease_generation=created.lease_generation,
                access=ToolAccessGrant(
                    allowed_tools=frozenset({"plan_generate"}),
                    permissions=frozenset({"plan:write"}),
                ),
                tool_name="plan_generate",
                sequence_no=created.state_version,
                approval_preview={"goal": "完成高数复习"},
                arguments={
                    "goal": "完成高数复习",
                    "dateRange": "2026-11-22/2026-12-06",
                    "taskCountPerDay": 3,
                    "durationMinutes": 90,
                    "knowledgeTags": ["高等数学"],
                },
            )
        )
        assert prepared.pending_action is not None

        decided = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-approval-2",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                input_kind=InputKind.APPROVAL,
                run_id=created.run_id,
                sequence_no=prepared.pending_action.sequence_no,
                approval=ApprovalSubmission(
                    decision=ApprovalDecision.APPROVE,
                    sequence_no=prepared.pending_action.sequence_no,
                ),
            )
        )
        assert decided.lease_id is not None

        resumed = await core.resume_approval(
            run_id=created.run_id,
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            expected_state_version=decided.state_version,
            expected_lease_generation=decided.lease_generation,
            lease_id=decided.lease_id,
        )
        return resumed.status

    assert asyncio.run(scenario()) is RunStatus.RUNNING


def test_startup_recovery_fails_running_run_without_checkpoint() -> None:
    async def scenario() -> RunStatus:
        repository = InMemoryAssistantRepository()
        core = AssistantHarnessCore(
            repository=repository,
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        created = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-stale-1",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )
        )
        assert created.run_id is not None

        recovered = await core.recover_stale_runs()
        assert recovered == 1
        run = await repository.get_run(
            created.run_id,
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )
        assert run is not None
        return run.status

    assert asyncio.run(scenario()) is RunStatus.FAILED


def test_quick_reader_source_mapping_returns_existing_conversation() -> None:
    async def scenario() -> tuple[str, str | None, int]:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=InMemoryCheckpointStore(),
        )
        created = await core.save_quick_reader_conversation(
            user_id="user-1",
            space_id="space-1",
            quick_session_id="quick-session-1",
            title="资料阅读",
            messages=(
                ("user", "解释这一段"),
                ("assistant", "这一段在讲学习方法。"),
            ),
        )
        duplicate = await core.save_quick_reader_conversation(
            user_id="user-1",
            space_id="space-1",
            quick_session_id="quick-session-1",
            title="不会覆盖",
            messages=(("user", "重复"),),
        )
        messages, _ = await core.list_messages(
            conversation_id=created.conversation_id,
            user_id="user-1",
            space_id="space-1",
            limit=20,
        )
        return created.conversation_id, duplicate.conversation_id, len(messages)

    created_id, duplicate_id, message_count = asyncio.run(scenario())
    assert created_id.startswith("conv_")
    assert duplicate_id == created_id
    assert message_count == 2


def test_correct_text_returns_structured_harness_result() -> None:
    async def scenario():
        settings = load_settings(config_path=CONFIG_PATH, profile="local", environ={})
        runner = AssistantFeatureRunner(settings.ai_service, CorrectionModelFactory())
        return await runner.correct_text(
            request_id="request-correction",
            run_id="run-correction",
            user_id="user-1",
            space_id="space-1",
            lease_id="lease-1",
            lease_generation=1,
            expires_at_unix=int((datetime.now(UTC) + timedelta(minutes=5)).timestamp()),
            raw_text="已知 x~2+1，求值",
            source_record_id="photo-1",
            text_kind="QUESTION",
        )

    corrected = asyncio.run(scenario())
    assert corrected.corrected_text == "已知 x²+1，求值"
    assert corrected.confidence == 0.96
    assert corrected.corrections[0].type == "FORMAT"


def test_duplicate_client_message_replays_without_new_run() -> None:
    async def scenario() -> None:
        repository = InMemoryAssistantRepository()
        core = AssistantHarnessCore(
            repository=repository,
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        command = ResolveTurnCommand(
            request_id="request-1",
            conversation_id=conversation.conversation_id,
            client_message_id="client-message-1",
            user_id="user-1",
            space_id="space-1",
            input_kind=InputKind.MESSAGE,
        )
        first = await core.resolve_turn(command)
        duplicate_running = await core.resolve_turn(
            command.model_copy(update={"request_id": "request-retry-while-running"})
        )
        assert first.action is TurnAction.NEW_RUN
        assert duplicate_running.action is TurnAction.RUNNING_CONFLICT

        await core.append_message(
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            role="assistant",
            content="原始回答",
            run_id=first.run_id,
        )
        await core.complete(
            run_id=first.run_id or "",
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            expected_state_version=first.state_version,
            expected_lease_generation=first.lease_generation,
        )
        turns = repository.run_turns()
        assert len(turns) == 1
        assert turns[0].request_id == "request-1"
        assert turns[0].status == "COMPLETED"
        assert turns[0].finished_at is not None
        replay = await core.resolve_turn(
            command.model_copy(update={"request_id": "request-retry-after-done"})
        )
        assert replay.action is TurnAction.REPLAY
        assert replay.replay_content == "原始回答"
        assert replay.run_id == first.run_id

    asyncio.run(scenario())


def test_waiting_input_resume_does_not_duplicate_pending_action() -> None:
    async def scenario() -> tuple[list[str], tuple[object, ...]]:
        repository = InMemoryAssistantRepository()
        checkpoints = InMemoryCheckpointStore()
        core = AssistantHarnessCore(repository=repository, checkpoints=checkpoints)
        conversation = await core.create_conversation(
            user_id="user-1",
            space_id="space-1",
        )
        created = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-input-1",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )
        )
        assert created.run_id is not None
        assert created.lease_id is not None
        factory = RepeatingInputFactory()
        features = AssistantFeatureRunner(
            load_settings(config_path=CONFIG_PATH, profile="local", environ={}).ai_service,
            factory,
            core=core,
            business_tools=FakeBusinessTools(),
            tools=default_tool_registry(),
        )
        events = [
            event
            async for event in features.chat(
                request_id="request-input-1",
                run_id=created.run_id,
                state_version=created.state_version,
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                lease_id=created.lease_id,
                lease_generation=created.lease_generation,
                content="帮我安排复习",
                allowed_tools=("request_input",),
            )
        ]
        assert events[-1].event == "input_required"
        waiting = await repository.get_run_record(created.run_id)
        assert waiting is not None
        assert waiting.status is RunStatus.WAITING_INPUT

        resumed = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-input-2",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )
        )
        assert resumed.action is TurnAction.RESUME_INPUT
        assert resumed.lease_id is not None
        resumed_events = [
            event
            async for event in features.resume(
                request_id="request-input-2",
                run_id=created.run_id,
                state_version=resumed.state_version,
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                lease_id=resumed.lease_id,
                lease_generation=resumed.lease_generation,
                content="2026-12-20",
                decision="",
                allowed_tools=("request_input",),
                resume_input="2026-12-20",
            )
        ]
        return [event.event for event in resumed_events], repository.tool_invocations()

    event_names, _ = asyncio.run(scenario())
    assert event_names.count("input_required") == 1
