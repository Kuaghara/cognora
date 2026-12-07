from google.protobuf import descriptor as _descriptor
from google.protobuf import message as _message
from typing import ClassVar as _ClassVar, Optional as _Optional

DESCRIPTOR: _descriptor.FileDescriptor

class PingBusinessToolRequest(_message.Message):
    __slots__ = ("request_id",)
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    def __init__(self, request_id: _Optional[str] = ...) -> None: ...

class PingBusinessToolResponse(_message.Message):
    __slots__ = ("request_id", "service", "status")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    SERVICE_FIELD_NUMBER: _ClassVar[int]
    STATUS_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    service: str
    status: str
    def __init__(self, request_id: _Optional[str] = ..., service: _Optional[str] = ..., status: _Optional[str] = ...) -> None: ...

class ExecuteBusinessToolRequest(_message.Message):
    __slots__ = ("request_id", "run_id", "tool_name", "arguments_json", "idempotency_key", "arguments_hash")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    RUN_ID_FIELD_NUMBER: _ClassVar[int]
    TOOL_NAME_FIELD_NUMBER: _ClassVar[int]
    ARGUMENTS_JSON_FIELD_NUMBER: _ClassVar[int]
    IDEMPOTENCY_KEY_FIELD_NUMBER: _ClassVar[int]
    ARGUMENTS_HASH_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    run_id: str
    tool_name: str
    arguments_json: str
    idempotency_key: str
    arguments_hash: str
    def __init__(self, request_id: _Optional[str] = ..., run_id: _Optional[str] = ..., tool_name: _Optional[str] = ..., arguments_json: _Optional[str] = ..., idempotency_key: _Optional[str] = ..., arguments_hash: _Optional[str] = ...) -> None: ...

class ExecuteBusinessToolResponse(_message.Message):
    __slots__ = ("request_id", "result_json", "is_error", "error_code", "error_message")
    REQUEST_ID_FIELD_NUMBER: _ClassVar[int]
    RESULT_JSON_FIELD_NUMBER: _ClassVar[int]
    IS_ERROR_FIELD_NUMBER: _ClassVar[int]
    ERROR_CODE_FIELD_NUMBER: _ClassVar[int]
    ERROR_MESSAGE_FIELD_NUMBER: _ClassVar[int]
    request_id: str
    result_json: str
    is_error: bool
    error_code: str
    error_message: str
    def __init__(self, request_id: _Optional[str] = ..., result_json: _Optional[str] = ..., is_error: _Optional[bool] = ..., error_code: _Optional[str] = ..., error_message: _Optional[str] = ...) -> None: ...
