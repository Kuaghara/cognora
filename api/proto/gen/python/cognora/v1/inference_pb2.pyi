from google.protobuf.internal import containers as _containers
from google.protobuf import descriptor as _descriptor
from google.protobuf import message as _message
from collections.abc import Iterable as _Iterable, Mapping as _Mapping
from typing import ClassVar as _ClassVar, Optional as _Optional, Union as _Union

DESCRIPTOR: _descriptor.FileDescriptor

class PingInferenceRequest(_message.Message):
    __slots__ = ("request_id",)
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    def __init__(self, request_id: _Optional[str] = ...) -> None: ...

class PingInferenceResponse(_message.Message):
    __slots__ = ("request_id", "service", "status")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    SERVICE_FIELD_NUMBER: _ClassVar[int]
    STATUS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    service: str
    status: str
    def __init__(self, request_id: _Optional[str] = ..., service: _Optional[str] = ..., status: _Optional[str] = ...) -> None: ...

class OcrPoint(_message.Message):
    __slots__ = ("x", "y")
    X_FIELD_NUMBER: _ClassVar[int]
    Y_FIELD_NUMBER: _ClassVar[int]
    x: float
    y: float
    def __init__(self, x: _Optional[float] = ..., y: _Optional[float] = ...) -> None: ...

class OcrPolygon(_message.Message):
    __slots__ = ("points",)
    POINTS_FIELD_NUMBER: _ClassVar[int]
    points: _containers.RepeatedCompositeFieldContainer[OcrPoint]
    def __init__(self, points: _Optional[_Iterable[_Union[OcrPoint, _Mapping]]] = ...) -> None: ...

class OcrLine(_message.Message):
    __slots__ = ("text", "confidence", "box")
    TEXT_FIELD_NUMBER: _ClassVar[int]
    CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    BOX_FIELD_NUMBER: _ClassVar[int]
    text: str
    confidence: float
    box: OcrPolygon
    def __init__(self, text: _Optional[str] = ..., confidence: _Optional[float] = ..., box: _Optional[_Union[OcrPolygon, _Mapping]] = ...) -> None: ...

class RecognizeOcrRequest(_message.Message):
    __slots__ = ("request_id", "image_bytes", "mime_type")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    IMAGE_BYTES_FIELD_NUMBER: _ClassVar[int]
    MIME_TYPE_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    image_bytes: bytes
    mime_type: str
    def __init__(self, request_id: _Optional[str] = ..., image_bytes: _Optional[bytes] = ..., mime_type: _Optional[str] = ...) -> None: ...

class RecognizeOcrResponse(_message.Message):
    __slots__ = ("request_id", "engine", "model", "device", "text", "confidence", "min_confidence", "lines", "inference_ms")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    ENGINE_FIELD_NUMBER: _ClassVar[int]
    MODEL_FIELD_NUMBER: _ClassVar[int]
    DEVICE_FIELD_NUMBER: _ClassVar[int]
    TEXT_FIELD_NUMBER: _ClassVar[int]
    CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    MIN_CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    LINES_FIELD_NUMBER: _ClassVar[int]
    INFERENCE_MS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    engine: str
    model: str
    device: str
    text: str
    confidence: float
    min_confidence: float
    lines: _containers.RepeatedCompositeFieldContainer[OcrLine]
    inference_ms: float
    def __init__(self, request_id: _Optional[str] = ..., engine: _Optional[str] = ..., model: _Optional[str] = ..., device: _Optional[str] = ..., text: _Optional[str] = ..., confidence: _Optional[float] = ..., min_confidence: _Optional[float] = ..., lines: _Optional[_Iterable[_Union[OcrLine, _Mapping]]] = ..., inference_ms: _Optional[float] = ...) -> None: ...

class AsrSegment(_message.Message):
    __slots__ = ("text", "confidence", "start_ms", "end_ms")
    TEXT_FIELD_NUMBER: _ClassVar[int]
    CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    START_MS_FIELD_NUMBER: _ClassVar[int]
    END_MS_FIELD_NUMBER: _ClassVar[int]
    text: str
    confidence: float
    start_ms: int
    end_ms: int
    def __init__(self, text: _Optional[str] = ..., confidence: _Optional[float] = ..., start_ms: _Optional[int] = ..., end_ms: _Optional[int] = ...) -> None: ...

class AsrChunk(_message.Message):
    __slots__ = ("sequence", "text", "confidence", "start_ms", "end_ms", "is_final")
    SEQUENCE_FIELD_NUMBER: _ClassVar[int]
    TEXT_FIELD_NUMBER: _ClassVar[int]
    CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    START_MS_FIELD_NUMBER: _ClassVar[int]
    END_MS_FIELD_NUMBER: _ClassVar[int]
    IS_FINAL_FIELD_NUMBER: _ClassVar[int]
    sequence: int
    text: str
    confidence: float
    start_ms: int
    end_ms: int
    is_final: bool
    def __init__(self, sequence: _Optional[int] = ..., text: _Optional[str] = ..., confidence: _Optional[float] = ..., start_ms: _Optional[int] = ..., end_ms: _Optional[int] = ..., is_final: _Optional[bool] = ...) -> None: ...

class TranscribeAsrStreamResponse(_message.Message):
    __slots__ = ("result",)
    RESULT_FIELD_NUMBER: _ClassVar[int]
    result: AsrChunk
    def __init__(self, result: _Optional[_Union[AsrChunk, _Mapping]] = ...) -> None: ...

class TranscribeAsrRequest(_message.Message):
    __slots__ = ("request_id", "audio_bytes", "mime_type", "language", "sample_rate_hz", "channels")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    AUDIO_BYTES_FIELD_NUMBER: _ClassVar[int]
    MIME_TYPE_FIELD_NUMBER: _ClassVar[int]
    LANGUAGE_FIELD_NUMBER: _ClassVar[int]
    SAMPLE_RATE_HZ_FIELD_NUMBER: _ClassVar[int]
    CHANNELS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    audio_bytes: bytes
    mime_type: str
    language: str
    sample_rate_hz: int
    channels: int
    def __init__(self, request_id: _Optional[str] = ..., audio_bytes: _Optional[bytes] = ..., mime_type: _Optional[str] = ..., language: _Optional[str] = ..., sample_rate_hz: _Optional[int] = ..., channels: _Optional[int] = ...) -> None: ...

class TranscribeAsrResponse(_message.Message):
    __slots__ = ("request_id", "engine", "model", "device", "language", "text", "confidence", "segments", "chunk_results", "audio_duration_ms", "inference_ms")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    ENGINE_FIELD_NUMBER: _ClassVar[int]
    MODEL_FIELD_NUMBER: _ClassVar[int]
    DEVICE_FIELD_NUMBER: _ClassVar[int]
    LANGUAGE_FIELD_NUMBER: _ClassVar[int]
    TEXT_FIELD_NUMBER: _ClassVar[int]
    CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    SEGMENTS_FIELD_NUMBER: _ClassVar[int]
    CHUNK_RESULTS_FIELD_NUMBER: _ClassVar[int]
    AUDIO_DURATION_MS_FIELD_NUMBER: _ClassVar[int]
    INFERENCE_MS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    engine: str
    model: str
    device: str
    language: str
    text: str
    confidence: float
    segments: _containers.RepeatedCompositeFieldContainer[AsrSegment]
    chunk_results: _containers.RepeatedCompositeFieldContainer[AsrChunk]
    audio_duration_ms: float
    inference_ms: float
    def __init__(self, request_id: _Optional[str] = ..., engine: _Optional[str] = ..., model: _Optional[str] = ..., device: _Optional[str] = ..., language: _Optional[str] = ..., text: _Optional[str] = ..., confidence: _Optional[float] = ..., segments: _Optional[_Iterable[_Union[AsrSegment, _Mapping]]] = ..., chunk_results: _Optional[_Iterable[_Union[AsrChunk, _Mapping]]] = ..., audio_duration_ms: _Optional[float] = ..., inference_ms: _Optional[float] = ...) -> None: ...

class AsrStreamStart(_message.Message):
    __slots__ = ("mime_type", "language", "sample_rate_hz", "channels")
    MIME_TYPE_FIELD_NUMBER: _ClassVar[int]
    LANGUAGE_FIELD_NUMBER: _ClassVar[int]
    SAMPLE_RATE_HZ_FIELD_NUMBER: _ClassVar[int]
    CHANNELS_FIELD_NUMBER: _ClassVar[int]
    mime_type: str
    language: str
    sample_rate_hz: int
    channels: int
    def __init__(self, mime_type: _Optional[str] = ..., language: _Optional[str] = ..., sample_rate_hz: _Optional[int] = ..., channels: _Optional[int] = ...) -> None: ...

class TranscribeAsrStreamRequest(_message.Message):
    __slots__ = ("request_id", "start", "audio_chunk", "finish")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    START_FIELD_NUMBER: _ClassVar[int]
    AUDIO_CHUNK_FIELD_NUMBER: _ClassVar[int]
    FINISH_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    start: AsrStreamStart
    audio_chunk: bytes
    finish: bool
    def __init__(self, request_id: _Optional[str] = ..., start: _Optional[_Union[AsrStreamStart, _Mapping]] = ..., audio_chunk: _Optional[bytes] = ..., finish: _Optional[bool] = ...) -> None: ...

class PhotoSolveRequest(_message.Message):
    __slots__ = ("request_id", "problem_record_id", "image_bytes", "mime_type", "client_ocr_text", "judge_session_id")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    PROBLEM_RECORD_ID_FIELD_NUMBER: _ClassVar[int]
    IMAGE_BYTES_FIELD_NUMBER: _ClassVar[int]
    MIME_TYPE_FIELD_NUMBER: _ClassVar[int]
    CLIENT_OCR_TEXT_FIELD_NUMBER: _ClassVar[int]
    JUDGE_SESSION_ID_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    problem_record_id: str
    image_bytes: bytes
    mime_type: str
    client_ocr_text: str
    judge_session_id: str
    def __init__(self, request_id: _Optional[str] = ..., problem_record_id: _Optional[str] = ..., image_bytes: _Optional[bytes] = ..., mime_type: _Optional[str] = ..., client_ocr_text: _Optional[str] = ..., judge_session_id: _Optional[str] = ...) -> None: ...

class PhotoJudgeRequest(_message.Message):
    __slots__ = ("request_id", "problem_record_id", "judge_session_id", "image_bytes", "mime_type", "client_ocr_text", "question_text", "reference_answer", "reference_analysis", "reference_knowledge_tags")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    PROBLEM_RECORD_ID_FIELD_NUMBER: _ClassVar[int]
    JUDGE_SESSION_ID_FIELD_NUMBER: _ClassVar[int]
    IMAGE_BYTES_FIELD_NUMBER: _ClassVar[int]
    MIME_TYPE_FIELD_NUMBER: _ClassVar[int]
    CLIENT_OCR_TEXT_FIELD_NUMBER: _ClassVar[int]
    QUESTION_TEXT_FIELD_NUMBER: _ClassVar[int]
    REFERENCE_ANSWER_FIELD_NUMBER: _ClassVar[int]
    REFERENCE_ANALYSIS_FIELD_NUMBER: _ClassVar[int]
    REFERENCE_KNOWLEDGE_TAGS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    problem_record_id: str
    judge_session_id: str
    image_bytes: bytes
    mime_type: str
    client_ocr_text: str
    question_text: str
    reference_answer: str
    reference_analysis: str
    reference_knowledge_tags: _containers.RepeatedScalarFieldContainer[str]
    def __init__(self, request_id: _Optional[str] = ..., problem_record_id: _Optional[str] = ..., judge_session_id: _Optional[str] = ..., image_bytes: _Optional[bytes] = ..., mime_type: _Optional[str] = ..., client_ocr_text: _Optional[str] = ..., question_text: _Optional[str] = ..., reference_answer: _Optional[str] = ..., reference_analysis: _Optional[str] = ..., reference_knowledge_tags: _Optional[_Iterable[str]] = ...) -> None: ...

class PhotoSolveResult(_message.Message):
    __slots__ = ("question_text", "answer", "analysis", "knowledge_tags", "judge_session_id", "expires_at", "result_source")
    QUESTION_TEXT_FIELD_NUMBER: _ClassVar[int]
    ANSWER_FIELD_NUMBER: _ClassVar[int]
    ANALYSIS_FIELD_NUMBER: _ClassVar[int]
    KNOWLEDGE_TAGS_FIELD_NUMBER: _ClassVar[int]
    JUDGE_SESSION_ID_FIELD_NUMBER: _ClassVar[int]
    EXPIRES_AT_FIELD_NUMBER: _ClassVar[int]
    RESULT_SOURCE_FIELD_NUMBER: _ClassVar[int]
    question_text: str
    answer: str
    analysis: str
    knowledge_tags: _containers.RepeatedScalarFieldContainer[str]
    judge_session_id: str
    expires_at: str
    result_source: str
    def __init__(self, question_text: _Optional[str] = ..., answer: _Optional[str] = ..., analysis: _Optional[str] = ..., knowledge_tags: _Optional[_Iterable[str]] = ..., judge_session_id: _Optional[str] = ..., expires_at: _Optional[str] = ..., result_source: _Optional[str] = ...) -> None: ...

class PhotoJudgeResult(_message.Message):
    __slots__ = ("is_correct", "score", "error_type", "explanation", "analysis", "knowledge_tags", "result_source")
    IS_CORRECT_FIELD_NUMBER: _ClassVar[int]
    SCORE_FIELD_NUMBER: _ClassVar[int]
    ERROR_TYPE_FIELD_NUMBER: _ClassVar[int]
    EXPLANATION_FIELD_NUMBER: _ClassVar[int]
    ANALYSIS_FIELD_NUMBER: _ClassVar[int]
    KNOWLEDGE_TAGS_FIELD_NUMBER: _ClassVar[int]
    RESULT_SOURCE_FIELD_NUMBER: _ClassVar[int]
    is_correct: bool
    score: float
    error_type: str
    explanation: str
    analysis: str
    knowledge_tags: _containers.RepeatedScalarFieldContainer[str]
    result_source: str
    def __init__(self, is_correct: _Optional[bool] = ..., score: _Optional[float] = ..., error_type: _Optional[str] = ..., explanation: _Optional[str] = ..., analysis: _Optional[str] = ..., knowledge_tags: _Optional[_Iterable[str]] = ..., result_source: _Optional[str] = ...) -> None: ...

class ReciteReviewRequest(_message.Message):
    __slots__ = ("request_id", "recite_record_id", "target_text", "asr_text", "asr_confidence", "deterministic_score", "comparison_json")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    RECITE_RECORD_ID_FIELD_NUMBER: _ClassVar[int]
    TARGET_TEXT_FIELD_NUMBER: _ClassVar[int]
    ASR_TEXT_FIELD_NUMBER: _ClassVar[int]
    ASR_CONFIDENCE_FIELD_NUMBER: _ClassVar[int]
    DETERMINISTIC_SCORE_FIELD_NUMBER: _ClassVar[int]
    COMPARISON_JSON_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    recite_record_id: str
    target_text: str
    asr_text: str
    asr_confidence: float
    deterministic_score: float
    comparison_json: str
    def __init__(self, request_id: _Optional[str] = ..., recite_record_id: _Optional[str] = ..., target_text: _Optional[str] = ..., asr_text: _Optional[str] = ..., asr_confidence: _Optional[float] = ..., deterministic_score: _Optional[float] = ..., comparison_json: _Optional[str] = ...) -> None: ...

class ReciteReviewResult(_message.Message):
    __slots__ = ("suggestion", "suggestion_source", "missing_words", "wrong_words", "low_confidence_words")
    SUGGESTION_FIELD_NUMBER: _ClassVar[int]
    SUGGESTION_SOURCE_FIELD_NUMBER: _ClassVar[int]
    MISSING_WORDS_FIELD_NUMBER: _ClassVar[int]
    WRONG_WORDS_FIELD_NUMBER: _ClassVar[int]
    LOW_CONFIDENCE_WORDS_FIELD_NUMBER: _ClassVar[int]
    suggestion: str
    suggestion_source: str
    missing_words: _containers.RepeatedScalarFieldContainer[str]
    wrong_words: _containers.RepeatedScalarFieldContainer[str]
    low_confidence_words: _containers.RepeatedScalarFieldContainer[str]
    def __init__(self, suggestion: _Optional[str] = ..., suggestion_source: _Optional[str] = ..., missing_words: _Optional[_Iterable[str]] = ..., wrong_words: _Optional[_Iterable[str]] = ..., low_confidence_words: _Optional[_Iterable[str]] = ...) -> None: ...

class FeatureEvent(_message.Message):
    __slots__ = ("event", "request_id", "seq", "stage", "field", "delta", "result_json", "error_code", "error_message")
    EVENT_FIELD_NUMBER: _ClassVar[int]
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    SEQ_FIELD_NUMBER: _ClassVar[int]
    STAGE_FIELD_NUMBER: _ClassVar[int]
    FIELD_FIELD_NUMBER: _ClassVar[int]
    DELTA_FIELD_NUMBER: _ClassVar[int]
    RESULT_JSON_FIELD_NUMBER: _ClassVar[int]
    ERROR_CODE_FIELD_NUMBER: _ClassVar[int]
    ERROR_MESSAGE_FIELD_NUMBER: _ClassVar[int]
    event: str
    request_id: str
    seq: int
    stage: str
    field: str
    delta: str
    result_json: str
    error_code: str
    error_message: str
    def __init__(self, event: _Optional[str] = ..., request_id: _Optional[str] = ..., seq: _Optional[int] = ..., stage: _Optional[str] = ..., field: _Optional[str] = ..., delta: _Optional[str] = ..., result_json: _Optional[str] = ..., error_code: _Optional[str] = ..., error_message: _Optional[str] = ...) -> None: ...
