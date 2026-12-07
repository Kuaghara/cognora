from __future__ import annotations

from app.harness.context import ContextAssembler, ConversationMessage
from app.harness.prompt import PromptBuilder

from .helpers import context_input


def test_context_trims_unbounded_history_and_reports_drops() -> None:
    source = context_input(
        messages=(
            ConversationMessage(role="user", content="old-" + "x" * 300),
            ConversationMessage(role="assistant", content="middle-" + "y" * 300),
            ConversationMessage(role="user", content="newest"),
        ),
    )
    smaller_budget = source.budget.model_copy(
        update={"recent_messages_max_tokens": 4, "input_token_budget": 20_000}
    )
    source = source.model_copy(update={"budget": smaller_budget})

    context = ContextAssembler().assemble(source)

    assert context.conversation is not None
    assert context.meta.dropped_message_count >= 1
    assert context.conversation.messages[-1].content == "newest"
    assert context.meta.estimated_tokens > 0
    assert len(context.meta.context_hash) == 64


def test_prompt_excludes_private_execution_identifiers() -> None:
    context = ContextAssembler().assemble(context_input())
    prompt = PromptBuilder().build(context, output_schema=None, response_format="text")
    rendered = "\n".join(message.content for message in prompt.messages)

    assert "user-internal-secret" not in rendered
    assert "run-internal-secret" not in rendered
    assert "conversation-internal-secret" not in rendered
    assert "解释一个知识点" in rendered
