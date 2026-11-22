"""Minimal bounded LangGraph: assemble, prompt, model, validate, return."""

from __future__ import annotations

from collections.abc import AsyncIterator, Sequence
from typing import Any, Protocol, TypedDict

from langchain_core.messages import HumanMessage, SystemMessage
from langchain_core.runnables import RunnableConfig
from langgraph.graph import END, START, StateGraph
from pydantic import BaseModel

from app.harness.context import ContextAssembler, HarnessContext
from app.harness.events import EventBus
from app.harness.prompt import PromptBuilder, PromptBundle, PromptMessage
from app.harness.runner import HarnessRequest
from app.harness.schema import validate_model_output


class ChatModel(Protocol):
    def astream(
        self, messages: Sequence[Any], **kwargs: Any
    ) -> AsyncIterator[Any]:  # pragma: no cover - structural protocol
        ...


class HarnessGraphState(TypedDict, total=False):
    request: HarnessRequest
    context: HarnessContext
    prompt: PromptBundle
    raw_output: str
    result: BaseModel


class LangGraphWorkflow:
    """One model call, no tools, no unbounded loops, no hidden retries."""

    def __init__(
        self,
        chat_model: ChatModel,
        *,
        assembler: ContextAssembler | None = None,
        prompt_builder: PromptBuilder | None = None,
    ) -> None:
        self._chat_model = chat_model
        self._assembler = assembler or ContextAssembler()
        self._prompt_builder = prompt_builder or PromptBuilder()
        builder = StateGraph(HarnessGraphState)
        builder.add_node("assemble_context", self._assemble_context)
        builder.add_node("build_prompt", self._build_prompt)
        builder.add_node("call_model", self._call_model)
        builder.add_node("validate_output", self._validate_output)
        builder.add_edge(START, "assemble_context")
        builder.add_edge("assemble_context", "build_prompt")
        builder.add_edge("build_prompt", "call_model")
        builder.add_edge("call_model", "validate_output")
        builder.add_edge("validate_output", END)
        self._graph = builder.compile()

    async def execute(self, request: HarnessRequest, events: EventBus) -> BaseModel:
        result = await self._graph.ainvoke(
            {"request": request},
            config={"configurable": {"event_bus": events}},
        )
        output = result.get("result")
        if not isinstance(output, BaseModel):
            raise RuntimeError("LangGraph did not return a validated result")
        return output

    async def _assemble_context(
        self,
        state: HarnessGraphState,
        config: RunnableConfig,
    ) -> HarnessGraphState:
        events = _event_bus(config)
        events.emit("stage", stage="assemble_context")
        return {"context": self._assembler.assemble(state["request"].context)}

    async def _build_prompt(
        self,
        state: HarnessGraphState,
        config: RunnableConfig,
    ) -> HarnessGraphState:
        events = _event_bus(config)
        events.emit("stage", stage="build_prompt")
        request = state["request"]
        return {
            "prompt": self._prompt_builder.build(
                state["context"],
                output_schema=request.output_schema,
                response_format=request.response_format,
            )
        }

    async def _call_model(
        self,
        state: HarnessGraphState,
        config: RunnableConfig,
    ) -> HarnessGraphState:
        events = _event_bus(config)
        events.emit("stage", stage="model")
        prompt = state["prompt"]
        chunks: list[str] = []
        async for chunk in self._chat_model.astream(_to_langchain_messages(prompt.messages)):
            text = _chunk_text(chunk)
            if text:
                chunks.append(text)
                events.emit("delta", field="content", delta=text)
        return {"raw_output": "".join(chunks)}

    async def _validate_output(
        self,
        state: HarnessGraphState,
        config: RunnableConfig,
    ) -> HarnessGraphState:
        events = _event_bus(config)
        events.emit("stage", stage="validate_output")
        request = state["request"]
        result = validate_model_output(
            state["raw_output"],
            schema=request.output_schema,
            response_format=request.response_format,
        )
        return {"result": result}


def _event_bus(config: RunnableConfig) -> EventBus:
    configurable = config.get("configurable")
    if not isinstance(configurable, dict):
        raise RuntimeError("Harness event bus is not configured")
    events = configurable.get("event_bus")
    if not isinstance(events, EventBus):
        raise RuntimeError("Harness event bus is not configured")
    return events


def _to_langchain_messages(messages: tuple[PromptMessage, ...]) -> list[Any]:
    converted: list[Any] = []
    for message in messages:
        if message.role == "system":
            converted.append(SystemMessage(content=message.content))
        else:
            converted.append(HumanMessage(content=message.content))
    return converted


def _chunk_text(chunk: Any) -> str:
    content = getattr(chunk, "content", "")
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        parts: list[str] = []
        for block in content:
            if isinstance(block, str):
                parts.append(block)
            elif isinstance(block, dict):
                text = block.get("text")
                if isinstance(text, str):
                    parts.append(text)
        return "".join(parts)
    return ""
