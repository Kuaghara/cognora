"""Strongly typed Pydantic v2 models for AssistantHarnessService."""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, ConfigDict, Field


class TurnMode(StrEnum):
    """Stateless execution modes for AssistantHarnessService.ExecuteTurn."""

    NEW_MESSAGE = "NEW_MESSAGE"
    RESUME_INPUT = "RESUME_INPUT"
    APPROVAL_SUMMARY = "APPROVAL_SUMMARY"


class ApprovalDecision(StrEnum):
    """User approval decision already committed by business-api."""

    APPROVED = "APPROVED"
    REJECTED = "REJECTED"


class TextKind(StrEnum):
    """OCR text kind passed to CorrectText."""

    QUESTION = "QUESTION"
    ANSWER = "ANSWER"
    NOTE = "NOTE"


class CorrectionType(StrEnum):
    """Categorization for a single OCR text correction."""

    TYPO = "TYPO"
    PUNCTUATION = "PUNCTUATION"
    FORMAT = "FORMAT"


class CorrectionSource(StrEnum):
    """Origin of text correction result."""

    SERVER_HARNESS = "SERVER_HARNESS"


class SpaceInput(BaseModel):
    """Learning space and persona context supplied by business-api."""

    model_config = ConfigDict(extra="forbid")

    public_id: str = ""
    template_type: str = ""
    display_name: str = ""
    assistant_name: str = ""
    assistant_bio: str = ""
    target_date: str = ""
    goal: str = ""


class ChatTurnMsg(BaseModel):
    """Single stateless history turn."""

    model_config = ConfigDict(extra="forbid")

    role: str = Field(min_length=1)
    content: str = ""


class ApprovalOutcomeIn(BaseModel):
    """Locally committed approval result supplied for APPROVAL_SUMMARY mode."""

    model_config = ConfigDict(extra="forbid")

    sequence_no: int = Field(ge=1)
    tool_name: str = Field(min_length=1)
    decision: ApprovalDecision
    result_json: str = ""
    preview_json: str = ""


class ExecuteTurnIn(BaseModel):
    """Validated input for stateless AssistantHarnessService.ExecuteTurn."""

    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=1)
    conversation_id: str = ""
    run_id: str = Field(min_length=1)
    turn_mode: TurnMode
    space_context: SpaceInput | None = None
    summary: str = ""
    recent_messages: list[ChatTurnMsg] = Field(default_factory=list)
    user_input: str = ""
    pending_input_prompt: str = ""
    approval_outcome: ApprovalOutcomeIn | None = None


class InterpretReportIn(BaseModel):
    """Validated input for AssistantHarnessService.InterpretReport."""

    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=1)
    report_json: str = Field(min_length=2)


class RecommendIn(BaseModel):
    """Validated input for AssistantHarnessService.GenerateRecommendations."""

    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=1)
    knowledge_tags: list[str] = Field(min_length=1, max_length=10)
    count: int = Field(default=3, ge=1, le=5)
    source: str = "AI"


class RecommendItem(BaseModel):
    """Single generated recommendation draft."""

    model_config = ConfigDict(extra="forbid")

    question: str = Field(min_length=1)
    answer_text: str = Field(min_length=1)
    knowledge_tags: list[str] = Field(min_length=1)
    reason: str = Field(min_length=1)
    priority: int = Field(default=3, ge=1, le=5)


class RecommendOut(BaseModel):
    """Validated output for GenerateRecommendations."""

    model_config = ConfigDict(extra="forbid")

    request_id: str = ""
    items: list[RecommendItem] = Field(default_factory=list, max_length=5)
    source: str = "AI"
    model: str = ""


class QuickReaderIn(BaseModel):
    """Stateless QuickReaderChat input carrying client local history_messages."""

    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=1)
    material_id: str = ""
    material_title: str = ""
    selected_text: str = Field(min_length=1)
    context_before: str = ""
    context_after: str = ""
    action: str = "EXPLAIN"
    question: str = ""
    history_messages: list[ChatTurnMsg] = Field(default_factory=list)


class CorrectTextIn(BaseModel):
    """Validated input for AssistantHarnessService.CorrectText."""

    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=1)
    raw_text: str = Field(min_length=1)
    source_record_id: str = ""
    text_kind: TextKind = TextKind.QUESTION


class CorrectionItem(BaseModel):
    """Single replacement pair returned by CorrectText."""

    model_config = ConfigDict(extra="forbid")

    source_text: str = Field(alias="from", min_length=1)
    target_text: str = Field(alias="to")
    type: CorrectionType = CorrectionType.TYPO


class CorrectTextOut(BaseModel):
    """Validated output for CorrectText."""

    model_config = ConfigDict(extra="forbid")

    raw_text: str = ""
    corrected_text: str = Field(min_length=1)
    corrections: list[CorrectionItem] = Field(default_factory=list)
    confidence: float = Field(default=0.9, ge=0.0, le=1.0)
    source: CorrectionSource = CorrectionSource.SERVER_HARNESS
    needs_confirmation: bool = False
