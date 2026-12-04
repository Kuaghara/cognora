from google.protobuf.internal import containers as _containers
from google.protobuf.internal import enum_type_wrapper as _enum_type_wrapper
from google.protobuf import descriptor as _descriptor
from google.protobuf import message as _message
from collections.abc import Iterable as _Iterable, Mapping as _Mapping
from typing import ClassVar as _ClassVar, Optional as _Optional, Union as _Union

DESCRIPTOR: _descriptor.FileDescriptor

class TurnMode(int, metaclass=_enum_type_wrapper.EnumTypeWrapper):
    __slots__ = ()
    TURN_MODE_UNSPECIFIED: _ClassVar[TurnMode]
    TURN_MODE_NEW_MESSAGE: _ClassVar[TurnMode]
    TURN_MODE_RESUME_INPUT: _ClassVar[TurnMode]
    TURN_MODE_APPROVAL_SUMMARY: _ClassVar[TurnMode]

class ApprovalDecision(int, metaclass=_enum_type_wrapper.EnumTypeWrapper):
    __slots__ = ()
    APPROVAL_DECISION_UNSPECIFIED: _ClassVar[ApprovalDecision]
    APPROVAL_DECISION_APPROVED: _ClassVar[ApprovalDecision]
    APPROVAL_DECISION_REJECTED: _ClassVar[ApprovalDecision]

class TextKind(int, metaclass=_enum_type_wrapper.EnumTypeWrapper):
    __slots__ = ()
    TEXT_KIND_UNSPECIFIED: _ClassVar[TextKind]
    TEXT_KIND_QUESTION: _ClassVar[TextKind]
    TEXT_KIND_ANSWER: _ClassVar[TextKind]
    TEXT_KIND_NOTE: _ClassVar[TextKind]

class CorrectionType(int, metaclass=_enum_type_wrapper.EnumTypeWrapper):
    __slots__ = ()
    CORRECTION_TYPE_UNSPECIFIED: _ClassVar[CorrectionType]
    CORRECTION_TYPE_TYPO: _ClassVar[CorrectionType]
    CORRECTION_TYPE_PUNCTUATION: _ClassVar[CorrectionType]
    CORRECTION_TYPE_FORMAT: _ClassVar[CorrectionType]

class CorrectionSource(int, metaclass=_enum_type_wrapper.EnumTypeWrapper):
    __slots__ = ()
    CORRECTION_SOURCE_UNSPECIFIED: _ClassVar[CorrectionSource]
    CORRECTION_SOURCE_SERVER_HARNESS: _ClassVar[CorrectionSource]
TURN_MODE_UNSPECIFIED: TurnMode
TURN_MODE_NEW_MESSAGE: TurnMode
TURN_MODE_RESUME_INPUT: TurnMode
TURN_MODE_APPROVAL_SUMMARY: TurnMode
APPROVAL_DECISION_UNSPECIFIED: ApprovalDecision
APPROVAL_DECISION_APPROVED: ApprovalDecision
APPROVAL_DECISION_REJECTED: ApprovalDecision
TEXT_KIND_UNSPECIFIED: TextKind
TEXT_KIND_QUESTION: TextKind
TEXT_KIND_ANSWER: TextKind
TEXT_KIND_NOTE: TextKind
CORRECTION_TYPE_UNSPECIFIED: CorrectionType
CORRECTION_TYPE_TYPO: CorrectionType
CORRECTION_TYPE_PUNCTUATION: CorrectionType
CORRECTION_TYPE_FORMAT: CorrectionType
CORRECTION_SOURCE_UNSPECIFIED: CorrectionSource
CORRECTION_SOURCE_SERVER_HARNESS: CorrectionSource

class PingAssistantHarnessRequest(_message.Message):
    __slots__ = ("request_id",)
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    def __init__(self, request_id: _Optional[str] = ...) -> None: ...

class PingAssistantHarnessResponse(_message.Message):
    __slots__ = ("request_id", "service", "status")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    SERVICE_FIELD_NUMBER: _ClassVar[int]
    STATUS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    service: str
    status: str
    def __init__(self, request_id: _Optional[str] = ..., service: _Optional[str] = ..., status: _Optional[str] = ...) -> None: ...

class SpaceContext(_message.Message):
    __slots__ = ("public_id", "template_type", "display_name", "assistant_name", "assistant_bio", "target_date", "goal")
    PUBLIC_ID_FIELD_NUMBER: _ClassVar[int]
    TEMPLATE_TYPE_FIELD_NUMBER: _ClassVar[int]
    DISPLAY_NAME_FIELD_NUMBER: _ClassVar[int]
    ASSISTANT_NAME_FIELD_NUMBER: _ClassVar[int]
    ASSISTANT_BIO_FIELD_NUMBER: _ClassVar[int]
    TARGET_DATE_FIELD_NUMBER: _ClassVar[int]
    GOAL_FIELD_NUMBER: _ClassVar[int]
    public_id: str
    template_type: str
    display_name: str
    assistant_name: str
    assistant_bio: str
    target_date: str
    goal: str
    def __init__(self, public_id: _Optional[str] = ..., template_type: _Optional[str] = ..., display_name: _Optional[str] = ..., assistant_name: _Optional[str] = ..., assistant_bio: _Optional[str] = ..., target_date: _Optional[str] = ..., goal: _Optional[str] = ...) -> None: ...

class ChatMessage(_message.Message):
    __slots__ = ("role", "content")
    ROLE_FIELD_NUMBER: _ClassVar[int]
    CONTENT_FIELD_NUMBER: _ClassVar[int]
    role: str
    content: str
    def __init__(self, role: _Optional[str] = ..., content: _Optional[str] = ...) -> None: ...

class ApprovalOutcome(_message.Message):
    __slots__ = ("sequence_no", "tool_name", "decision", "result_json", "preview_json")
    SEQUENCE_NO_FIELD_NUMBER: _ClassVar[int]
    TOOL_NAME_FIELD_NUMBER: _ClassVar[int]
    DECISION_FIELD_NUMBER: _ClassVar[int]
    RESULT_JSON_FIELD_NUMBER: _ClassVar[int]
    PREVIEW_JSON_FIELD_NUMBER: _ClassVar[int]
    sequence_no: int
    tool_name: str
    decision: ApprovalDecision
    result_json: str
    preview_json: str
    def __init__(self, sequence_no: _Optional[int] = ..., tool_name: _Optional[str] = ..., decision: _Optional[_Union[ApprovalDecision, str]] = ..., result_json: _Optional[str] = ..., preview_json: _Optional[str] = ...) -> None: ...

class ExecuteTurnRequest(_message.Message):
    __slots__ = ("request_id", "conversation_id", "run_id", "turn_mode", "space_context", "summary", "recent_messages", "user_input", "pending_input_prompt", "approval_outcome")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    CONVERSATION_ID_FIELD_NUMBER: _ClassVar[int]
    RUN_ID_FIELD_NUMBER: _ClassVar[int]
    TURN_MODE_FIELD_NUMBER: _ClassVar[int]
    SPACE_CONTEXT_FIELD_NUMBER: _ClassVar[int]
    SUMMARY_FIELD_NUMBER: _ClassVar[int]
    RECENT_MESSAGES_FIELD_NUMBER: _ClassVar[int]
    USER_INPUT_FIELD_NUMBER: _ClassVar[int]
    PENDING_INPUT_PROMPT_FIELD_NUMBER: _ClassVar[int]
    APPROVAL_OUTCOME_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    conversation_id: str
    run_id: str
    turn_mode: TurnMode
    space_context: SpaceContext
    summary: str
    recent_messages: _containers.RepeatedCompositeFieldContainer[ChatMessage]
    user_input: str
    pending_input_prompt: str
    approval_outcome: ApprovalOutcome
    def __init__(self, request_id: _Optional[str] = ..., conversation_id: _Optional[str] = ..., run_id: _Optional[str] = ..., turn_mode: _Optional[_Union[TurnMode, str]] = ..., space_context: _Optional[_Union[SpaceContext, _Mapping]] = ..., summary: _Optional[str] = ..., recent_messages: _Optional[_Iterable[_Union[ChatMessage, _Mapping]]] = ..., user_input: _Optional[str] = ..., pending_input_prompt: _Optional[str] = ..., approval_outcome: _Optional[_Union[ApprovalOutcome, _Mapping]] = ...) -> None: ...

class InterpretReportRequest(_message.Message):
    __slots__ = ("request_id", "report_json")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    REPORT_JSON_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    report_json: str
    def __init__(self, request_id: _Optional[str] = ..., report_json: _Optional[str] = ...) -> None: ...

class GenerateRecommendationsRequest(_message.Message):
    __slots__ = ("request_id", "knowledge_tags", "count", "source")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    KNOWLEDGE_TAGS_FIELD_NUMBER: _ClassVar[int]
    COUNT_FIELD_NUMBER: _ClassVar[int]
    SOURCE_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    knowledge_tags: _containers.RepeatedScalarFieldContainer[str]
    count: int
    source: str
    def __init__(self, request_id: _Optional[str] = ..., knowledge_tags: _Optional[_Iterable[str]] = ..., count: _Optional[int] = ..., source: _Optional[str] = ...) -> None: ...

class RecommendationDraft(_message.Message):
    __slots__ = ("question", "answer_text", "knowledge_tags", "reason", "priority")
    QUESTION_FIELD_NUMBER: _ClassVar[int]
    ANSWER_TEXT_FIELD_NUMBER: _ClassVar[int]
    KNOWLEDGE_TAGS_FIELD_NUMBER: _ClassVar[int]
    REASON_FIELD_NUMBER: _ClassVar[int]
    PRIORITY_FIELD_NUMBER: _ClassVar[int]
    question: str
    answer_text: str
    knowledge_tags: _containers.RepeatedScalarFieldContainer[str]
    reason: str
    priority: int
    def __init__(self, question: _Optional[str] = ..., answer_text: _Optional[str] = ..., knowledge_tags: _Optional[_Iterable[str]] = ..., reason: _Optional[str] = ..., priority: _Optional[int] = ...) -> None: ...

class GenerateRecommendationsResponse(_message.Message):
    __slots__ = ("request_id", "items", "source", "model")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    ITEMS_FIELD_NUMBER: _ClassVar[int]
    SOURCE_FIELD_NUMBER: _ClassVar[int]
    MODEL_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    items: _containers.RepeatedCompositeFieldContainer[RecommendationDraft]
    source: str
    model: str
    def __init__(self, request_id: _Optional[str] = ..., items: _Optional[_Iterable[_Union[RecommendationDraft, _Mapping]]] = ..., source: _Optional[str] = ..., model: _Optional[str] = ...) -> None: ...

class QuickReaderChatRequest(_message.Message):
    __slots__ = ("request_id", "material_id", "material_title", "selected_text", "context_before", "context_after", "action", "question", "history_messages")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    MATERIAL_ID_FIELD_NUMBER: _ClassVar[int]
    MATERIAL_TITLE_FIELD_NUMBER: _ClassVar[int]
    SELECTED_TEXT_FIELD_NUMBER: _ClassVar[int]
    CONTEXT_BEFORE_FIELD_NUMBER: _ClassVar[int]
    CONTEXT_AFTER_FIELD_NUMBER: _ClassVar[int]
    ACTION_FIELD_NUMBER: _ClassVar[int]
    QUESTION_FIELD_NUMBER: _ClassVar[int]
    HISTORY_MESSAGES_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    material_id: str
    material_title: str
    selected_text: str
    context_before: str
    context_after: str
    action: str
    question: str
    history_messages: _containers.RepeatedCompositeFieldContainer[ChatMessage]
    def __init__(self, request_id: _Optional[str] = ..., material_id: _Optional[str] = ..., material_title: _Optional[str] = ..., selected_text: _Optional[str] = ..., context_before: _Optional[str] = ..., context_after: _Optional[str] = ..., action: _Optional[str] = ..., question: _Optional[str] = ..., history_messages: _Optional[_Iterable[_Union[ChatMessage, _Mapping]]] = ...) -> None: ...

class TextCorrection(_message.Message):
    __slots__ = ("to", "type")
    FROM_FIELD_NUMBER: _ClassVar[int]
    TO_FIELD_NUMBER: _ClassVar[int]
    TYPE_FIELD_NUMBER: _ClassVar[int]
    to: str
    type: CorrectionType
    def __init__(self, to: _Optional[str] = ..., type: _Optional[_Union[CorrectionType, str]] = ..., **kwargs) -> None: ...

class CorrectTextRequest(_message.Message):
    __slots__ = ("request_id", "raw_text", "source_record_id", "text_kind")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    RAW_TEXT_FIELD_NUMBER: _ClassVar[int]
    SOURCE_RECORD_ID_FIELD_NUMBER: _ClassVar[int]
    TEXT_KIND_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    raw_text: str
    source_record_id: str
    text_kind: TextKind
    def __init__(self, request_id: _Optional[str] = ..., raw_text: _Optional[str] = ..., source_record_id: _Optional[str] = ..., text_kind: _Optional[_Union[TextKind, str]] = ...) -> None: ...

class CorrectTextResponse(_message.Message):
    __slots__ = ("raw_text", "corrected_text", "corrections", "confidence", "source", "needs_confirmation")
    RAW_TEXT_FIELD_NUMBER: _ClassVar[int]
    CORRECTED_TEXT_FIELD_NUMBER: _ClassVar[int]
    CORRECTIONS_FIELD_NUMBER: _ClassVar[int]
    CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    SOURCE_FIELD_NUMBER: _ClassVar[int]
    NEEDS_CONFIRMATION_FIELD_NUMBER: _ClassVar[int]
    raw_text: str
    corrected_text: str
    corrections: _containers.RepeatedCompositeFieldContainer[TextCorrection]
    confidence: float
    source: CorrectionSource
    needs_confirmation: bool
    def __init__(self, raw_text: _Optional[str] = ..., corrected_text: _Optional[str] = ..., corrections: _Optional[_Iterable[_Union[TextCorrection, _Mapping]]] = ..., confidence: _Optional[float] = ..., source: _Optional[_Union[CorrectionSource, str]] = ..., needs_confirmation: _Optional[bool] = ...) -> None: ...

class HarnessEvent(_message.Message):
    __slots__ = ("event", "request_id", "run_id", "stage", "field", "delta", "seq", "error_code", "error_message", "result_json", "resource_id", "state_version", "input_tokens", "output_tokens", "cache_hit_tokens")
    EVENT_FIELD_NUMBER: _ClassVar[int]
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    RUN_ID_FIELD_NUMBER: _ClassVar[int]
    STAGE_FIELD_NUMBER: _ClassVar[int]
    FIELD_FIELD_NUMBER: _ClassVar[int]
    DELTA_FIELD_NUMBER: _ClassVar[int]
    SEQ_FIELD_NUMBER: _ClassVar[int]
    ERROR_CODE_FIELD_NUMBER: _ClassVar[int]
    ERROR_MESSAGE_FIELD_NUMBER: _ClassVar[int]
    RESULT_JSON_FIELD_NUMBER: _ClassVar[int]
    RESOURCE_ID_FIELD_NUMBER: _ClassVar[int]
    STATE_VERSION_FIELD_NUMBER: _ClassVar[int]
    INPUT_TOKENS_FIELD_NUMBER: _ClassVar[int]
    OUTPUT_TOKENS_FIELD_NUMBER: _ClassVar[int]
    CACHE_HIT_TOKENS_FIELD_NUMBER: _ClassVar[int]
    event: str
    request_id: str
    run_id: str
    stage: str
    field: str
    delta: str
    seq: int
    error_code: str
    error_message: str
    result_json: str
    resource_id: str
    state_version: int
    input_tokens: int
    output_tokens: int
    cache_hit_tokens: int
    def __init__(self, event: _Optional[str] = ..., request_id: _Optional[str] = ..., run_id: _Optional[str] = ..., stage: _Optional[str] = ..., field: _Optional[str] = ..., delta: _Optional[str] = ..., seq: _Optional[int] = ..., error_code: _Optional[str] = ..., error_message: _Optional[str] = ..., result_json: _Optional[str] = ..., resource_id: _Optional[str] = ..., state_version: _Optional[int] = ..., input_tokens: _Optional[int] = ..., output_tokens: _Optional[int] = ..., cache_hit_tokens: _Optional[int] = ...) -> None: ...
