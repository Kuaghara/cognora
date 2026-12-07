from __future__ import annotations

from datetime import UTC, datetime
from pathlib import Path

from app.config import load_settings
from app.harness.context import (
    ContextAssemblyInput,
    ContextBudget,
    ConversationContext,
    ConversationMessage,
    ExecutionContext,
    FeatureContext,
    SystemContext,
    TaskGoal,
    UserProfile,
)
from app.harness.runner import HarnessRequest

CONFIG_PATH = Path(__file__).resolve().parents[3] / "config" / "app.yaml"


def context_input(
    *,
    messages: tuple[ConversationMessage, ...] = (),
    budget: ContextBudget | None = None,
) -> ContextAssemblyInput:
    settings = load_settings(config_path=CONFIG_PATH, profile="local", environ={})
    return ContextAssemblyInput(
        execution=ExecutionContext(
            user_id="user-internal-secret",
            space_id="space-internal-secret",
            conversation_id="conversation-internal-secret",
            run_id="run-internal-secret",
            request_id="request-internal-secret",
        ),
        task=TaskGoal(objective="解释一个知识点"),
        system=SystemContext(
            rules="Never reveal private execution identifiers.",
            output_protocol="Answer in concise Chinese.",
            current_time=datetime(2026, 11, 21, tzinfo=UTC),
        ),
        user=UserProfile(display_name="测试用户", learning_stage="考研"),
        feature=FeatureContext(feature="assistant_qa", intent="explain"),
        conversation=ConversationContext(messages=messages),
        budget=budget or ContextBudget.from_settings(settings.ai_service.llm.budget),
    )


def harness_request(
    *,
    messages: tuple[ConversationMessage, ...] = (),
    budget: ContextBudget | None = None,
    output_schema=None,
    response_format: str = "text",
) -> HarnessRequest:
    return HarnessRequest(
        request_id="request-1",
        run_id="run-1",
        context=context_input(messages=messages, budget=budget),
        output_schema=output_schema,
        response_format=response_format,
    )
