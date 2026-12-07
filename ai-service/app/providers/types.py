"""Strongly typed chat message, tool, usage, and provider protocol models."""

from __future__ import annotations

from collections.abc import AsyncIterator
from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any, Protocol, runtime_checkable


class MessageRole(StrEnum):
    """Normalized LLM conversation message role."""

    SYSTEM = "system"
    USER = "user"
    ASSISTANT = "assistant"
    TOOL = "tool"


@dataclass(frozen=True, slots=True)
class ToolCall:
    """Structured tool invocation emitted by an LLM turn."""

    call_id: str
    name: str
    arguments_json: str


@dataclass(frozen=True, slots=True)
class ChatMsg:
    """Single message in an LLM chat prompt or multi-turn tool history."""

    role: MessageRole
    content: str = ""
    tool_calls: tuple[ToolCall, ...] = ()
    tool_call_id: str | None = None
    tool_name: str | None = None
    reasoning_content: str | None = None


@dataclass(frozen=True, slots=True)
class ToolSpec:
    """JSON Schema declaration for a single tool exposed to the model."""

    name: str
    description: str
    parameters: dict[str, Any]


@dataclass(frozen=True, slots=True)
class TokenUsage:
    """Normalized token accounting including prompt prefix cache stats."""

    input_tokens: int = 0
    output_tokens: int = 0
    cache_hit_tokens: int = 0
    cache_miss_tokens: int = 0

    def add(self, other: TokenUsage) -> TokenUsage:
        """Return summed token usage across multiple model steps."""
        return TokenUsage(
            input_tokens=self.input_tokens + other.input_tokens,
            output_tokens=self.output_tokens + other.output_tokens,
            cache_hit_tokens=self.cache_hit_tokens + other.cache_hit_tokens,
            cache_miss_tokens=self.cache_miss_tokens + other.cache_miss_tokens,
        )


@dataclass(frozen=True, slots=True)
class ChatChunk:
    """Incremental streaming token, reasoning, tool-call, or usage update."""

    delta: str = ""
    reasoning_delta: str = ""
    tool_calls: tuple[ToolCall, ...] = ()
    usage: TokenUsage | None = None
    finish_reason: str | None = None


@dataclass(frozen=True, slots=True)
class ChatRequest:
    """Typed request payload for ChatProvider.generate and stream."""

    messages: tuple[ChatMsg, ...]
    tools: tuple[ToolSpec, ...] = ()
    model: str | None = None
    temperature: float = 0.2
    max_tokens: int = 2048
    json_mode: bool = False
    user_id: str = ""
    thinking: bool | None = None
    reasoning_effort: str | None = None


@dataclass(frozen=True, slots=True)
class ChatResponse:
    """Completed non-streaming model turn result."""

    content: str
    model: str
    tool_calls: tuple[ToolCall, ...] = ()
    reasoning_content: str | None = None
    usage: TokenUsage = field(default_factory=TokenUsage)
    finish_reason: str = "stop"


@runtime_checkable
class ChatProvider(Protocol):
    """Async chat completion and streaming contract."""

    @property
    def model_name(self) -> str:
        """Return default configured model identifier."""
        ...

    async def generate(self, req: ChatRequest) -> ChatResponse:
        """Execute a non-streaming completion turn."""
        ...

    def stream(self, req: ChatRequest) -> AsyncIterator[ChatChunk]:
        """Stream incremental deltas and final usage for a completion turn."""
        ...

    async def close(self) -> None:
        """Release underlying HTTP connections."""
        ...
