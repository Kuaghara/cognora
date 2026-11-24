from __future__ import annotations

import asyncio

from app.assistant import (
    AssistantHarnessCore,
    InMemoryAssistantRepository,
    InMemoryCheckpointStore,
    InputKind,
    ResolveTurnCommand,
)
from app.assistant.models import ToolAccessGrant, ToolRunRequest


def test_waiting_input_checkpoint_is_recoverable_after_redis_loss() -> None:
    async def scenario() -> None:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(user_id="user-1", space_id="space-1")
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
        await core.pause_for_input(
            run_id=plan.run_id,
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
            expected_state_version=plan.state_version,
            expected_lease_generation=plan.lease_generation,
            prompt="目标院校是什么？",
            payload={
                "objective": "生成考研复习计划",
                "history": [{"role": "user", "content": "帮我安排复习"}],
            },
        )

        checkpoint = await core.load_checkpoint_for_run(
            run_id=plan.run_id,
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )

        assert checkpoint is not None
        assert checkpoint.stage == "WAITING_INPUT"
        assert checkpoint.payload["objective"] == "生成考研复习计划"
        assert checkpoint.payload["history"] == [
            {"role": "user", "content": "帮我安排复习"}
        ]
        assert checkpoint.payload["objective"] == "生成考研复习计划"
        assert checkpoint.payload["nextStep"] == {
            "event": "input_required",
            "stage": "input",
            "prompt": "目标院校是什么？",
            "reason": None,
        }

    asyncio.run(scenario())


def test_approval_checkpoint_contains_exact_pending_arguments() -> None:
    async def scenario() -> None:
        core = AssistantHarnessCore(
            repository=InMemoryAssistantRepository(),
            checkpoints=InMemoryCheckpointStore(),
        )
        conversation = await core.create_conversation(user_id="user-1", space_id="space-1")
        plan = await core.resolve_turn(
            ResolveTurnCommand(
                request_id="request-approval",
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
            )
        )
        assert plan.run_id is not None
        assert plan.lease_id is not None
        arguments = {"planPublicId": "PLAN0001"}
        prepared = await core.prepare_tool_call(
            ToolRunRequest(
                request_id="request-tool",
                run_id=plan.run_id,
                conversation_id=conversation.conversation_id,
                user_id="user-1",
                space_id="space-1",
                expected_state_version=plan.state_version,
                lease_id=plan.lease_id,
                lease_generation=plan.lease_generation,
                access=ToolAccessGrant(
                    allowed_tools=frozenset({"plan_delete_preview"}),
                    permissions=frozenset({"plan:delete"}),
                ),
                tool_name="plan_delete_preview",
                sequence_no=plan.state_version,
                approval_preview={"planPublicId": "PLAN0001", "action": "DELETE_PLAN"},
                arguments=arguments,
            )
        )

        checkpoint = await core.load_checkpoint_for_run(
            run_id=plan.run_id,
            conversation_id=conversation.conversation_id,
            user_id="user-1",
            space_id="space-1",
        )

        assert prepared.pending_action is not None
        assert checkpoint is not None
        assert checkpoint.stage == "WAITING_APPROVAL"
        assert checkpoint.payload["arguments"] == arguments
        assert checkpoint.payload["argumentsHash"] == prepared.pending_action.args_hash
        assert checkpoint.payload["nextStep"] == {
            "event": "await_approval",
            "toolName": "plan_delete_preview",
            "sequenceNo": prepared.pending_action.sequence_no,
        }

    asyncio.run(scenario())
