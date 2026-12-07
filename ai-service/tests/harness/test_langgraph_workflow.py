from __future__ import annotations

import asyncio

import pytest

pytest.importorskip("langchain_core")
pytest.importorskip("langgraph")

from app.harness.graph import LangGraphWorkflow  # noqa: E402
from app.harness.runner import HarnessRunner  # noqa: E402
from app.providers.fake import FakeChatModel  # noqa: E402
from pydantic import BaseModel  # noqa: E402

from .helpers import harness_request  # noqa: E402


class Answer(BaseModel):
    answer: str
    tags: list[str]


def test_fake_model_runs_through_minimal_graph() -> None:
    async def scenario():
        workflow = LangGraphWorkflow(FakeChatModel(['{"answer":"ok",', '"tags":["algebra"]}']))
        runner = HarnessRunner(workflow, timeout_seconds=1)
        return [
            event
            async for event in runner.stream(
                harness_request(output_schema=Answer, response_format="json")
            )
        ]

    events = asyncio.run(scenario())

    assert [event.event for event in events] == [
        "start",
        "stage",
        "stage",
        "stage",
        "delta",
        "delta",
        "stage",
        "final",
        "done",
    ]
    assert '"answer":"ok"' in events[-2].result_json


def test_graph_schema_failure_is_terminal_error() -> None:
    async def scenario():
        workflow = LangGraphWorkflow(FakeChatModel(['{"answer":"ok"}']))
        runner = HarnessRunner(workflow, timeout_seconds=1)
        return [
            event
            async for event in runner.stream(
                harness_request(output_schema=Answer, response_format="json")
            )
        ]

    events = asyncio.run(scenario())

    assert events[-1].event == "error"
    assert events[-1].error_code == "OUTPUT_SCHEMA_INVALID"
    assert sum(event.event in {"done", "error", "cancelled"} for event in events) == 1
