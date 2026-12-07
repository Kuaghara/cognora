from __future__ import annotations

import pytest
from app.harness.errors import HarnessExecutionError
from app.harness.events import DuplicateTerminalEventError, EventBus
from app.harness.schema import TextOutput, validate_model_output
from pydantic import BaseModel


class Answer(BaseModel):
    answer: str
    tags: list[str]


def test_event_bus_enforces_monotonic_seq_and_single_terminal() -> None:
    bus = EventBus(request_id="r", run_id="run")
    first = bus.emit("start")
    terminal = bus.emit("done")

    assert (first.seq, terminal.seq) == (1, 2)
    assert bus.terminal_event == "done"
    with pytest.raises(DuplicateTerminalEventError):
        bus.emit("error")


def test_text_output_is_validated() -> None:
    assert validate_model_output("hello", schema=None, response_format="text") == TextOutput(
        content="hello"
    )


def test_structured_output_accepts_json_fence_and_rejects_schema_mismatch() -> None:
    valid = validate_model_output(
        '```json\n{"answer":"ok","tags":["a"]}\n```',
        schema=Answer,
        response_format="json",
    )
    assert valid == Answer(answer="ok", tags=["a"])

    with pytest.raises(HarnessExecutionError, match="required schema"):
        validate_model_output('{"answer": 1}', schema=Answer, response_format="json")
