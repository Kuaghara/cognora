"""Stateless AssistantService facade wiring LangGraph, features, and HarnessRunner."""

from __future__ import annotations

from collections.abc import AsyncIterator

from app.assistant.features import (
    run_correct_text,
    run_generate_recommendations,
    stream_interpret_report,
    stream_quick_reader,
)
from app.assistant.graph import ExecuteTurnGraph
from app.assistant.models import (
    CorrectTextIn,
    CorrectTextOut,
    ExecuteTurnIn,
    InterpretReportIn,
    QuickReaderIn,
    RecommendIn,
    RecommendOut,
)
from app.assistant.tools import BusinessToolCaller
from app.config.models import LlmBudgetConfig
from app.harness.events import DEFAULT_BUS_SIZE, EventBus, HarnessEvent
from app.harness.runner import HarnessRunner
from app.providers.types import ChatProvider


class AssistantService:
    """Stateless AI orchestration service invoked by AssistantServicer."""

    def __init__(
        self,
        provider: ChatProvider,
        *,
        pro_provider: ChatProvider | None = None,
        tool_caller: BusinessToolCaller | None = None,
        budget: LlmBudgetConfig | None = None,
        event_bus_max_size: int = DEFAULT_BUS_SIZE,
    ) -> None:
        self._provider = provider
        self._pro_provider = pro_provider or provider
        self._budget = budget or LlmBudgetConfig()
        self._runner = HarnessRunner(event_bus_max_size=event_bus_max_size)
        self._turn_graph = ExecuteTurnGraph(
            provider,
            tool_caller=tool_caller,
            budget=self._budget,
        )

    def execute_turn(
        self,
        req: ExecuteTurnIn,
        *,
        user_id: str = "",
        allowed_tools: tuple[str, ...] | None = None,
    ) -> AsyncIterator[HarnessEvent]:
        """Run stateless LangGraph ExecuteTurn over bounded EventBus."""

        async def _produce(bus: EventBus) -> None:
            await self._turn_graph.execute(
                req,
                bus,
                user_id=user_id,
                allowed_tools=allowed_tools,
            )

        return self._runner.run(_produce, request_id=req.request_id, run_id=req.run_id)

    def interpret_report(
        self,
        req: InterpretReportIn,
        *,
        user_id: str = "",
    ) -> AsyncIterator[HarnessEvent]:
        """Stream 7-day study report interpretation via pro_model tier."""

        async def _produce(bus: EventBus) -> None:
            await stream_interpret_report(
                req,
                self._pro_provider,
                bus,
                budget=self._budget,
                user_id=user_id,
            )

        return self._runner.run(_produce, request_id=req.request_id)

    async def generate_recommendations(
        self,
        req: RecommendIn,
        *,
        user_id: str = "",
    ) -> RecommendOut:
        """Generate structured practice recommendations (max 5 items)."""
        return await run_generate_recommendations(
            req,
            self._provider,
            budget=self._budget,
            user_id=user_id,
        )

    def quick_reader_chat(
        self,
        req: QuickReaderIn,
        *,
        user_id: str = "",
    ) -> AsyncIterator[HarnessEvent]:
        """Stream stateless quick-reader chat using client history_messages."""

        async def _produce(bus: EventBus) -> None:
            await stream_quick_reader(
                req,
                self._provider,
                bus,
                budget=self._budget,
                user_id=user_id,
            )

        return self._runner.run(_produce, request_id=req.request_id)

    async def correct_text(
        self,
        req: CorrectTextIn,
        *,
        user_id: str = "",
    ) -> CorrectTextOut:
        """Clean up OCR text via structured JSON model output."""
        return await run_correct_text(
            req,
            self._provider,
            budget=self._budget,
            user_id=user_id,
        )
