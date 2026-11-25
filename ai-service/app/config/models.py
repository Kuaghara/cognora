"""Validated settings owned by ai-service."""

from __future__ import annotations

from datetime import timedelta
from typing import Annotated, Literal
from urllib.parse import urlsplit

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from pydantic.functional_validators import AfterValidator, BeforeValidator

from app.util.address import split_host_port
from app.util.duration import parse_duration
from app.util.env import env_reference_name, validate_env_name

Duration = Annotated[timedelta, BeforeValidator(parse_duration)]
EnvName = Annotated[str, BeforeValidator(validate_env_name)]
EnvReference = Annotated[str, BeforeValidator(env_reference_name)]
OptionalEnvReference = Annotated[
    str | None,
    BeforeValidator(lambda value: None if value is None else env_reference_name(value)),
]


def _validate_host_port(value: str) -> str:
    split_host_port(value)
    return value


def _validate_http_url(value: str) -> str:
    parsed = urlsplit(value)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        raise ValueError("URL must use http or https and include a host")
    if parsed.username is not None or parsed.password is not None:
        raise ValueError(
            "URL must not contain credentials; inject secrets through environment variables"
        )
    return value


def _validate_redis_url(value: str) -> str:
    parsed = urlsplit(value)
    if parsed.scheme not in {"redis", "rediss"} or not parsed.netloc:
        raise ValueError("Redis URL must use redis:// or rediss:// and include a host")
    return value


HostPort = Annotated[str, AfterValidator(_validate_host_port)]
HttpUrl = Annotated[str, AfterValidator(_validate_http_url)]
RedisUrl = Annotated[str, AfterValidator(_validate_redis_url)]
NonEmptyString = Annotated[str, Field(min_length=1)]
PositiveInt = Annotated[int, Field(gt=0)]


class StrictModel(BaseModel):
    model_config = ConfigDict(
        extra="forbid",
        frozen=True,
        populate_by_name=True,
        str_strip_whitespace=True,
    )


class LlmProviderSettings(StrictModel):
    protocol: Literal["openai_compatible", "anthropic"]
    base_url: HttpUrl
    api_key_env: EnvReference = Field(alias="api_key")
    model: NonEmptyString


class LlmBudgetSettings(StrictModel):
    context_window_tokens: PositiveInt
    input_token_budget: PositiveInt
    output_token_reserve: PositiveInt
    safety_headroom: PositiveInt
    tool_result_single_max_tokens: PositiveInt
    tool_results_total_max_tokens: PositiveInt
    recent_messages_max_tokens: PositiveInt
    summary_max_tokens: PositiveInt
    summary_trigger_message_count: PositiveInt
    summary_trigger_input_ratio: Annotated[float, Field(gt=0, le=1)]
    summary_keep_recent_messages: PositiveInt
    max_tool_loops: Annotated[int, Field(ge=1, le=16)]
    system_rules_tokens: PositiveInt
    task_tokens: PositiveInt
    remaining_tokens: PositiveInt

    @model_validator(mode="after")
    def validate_context_budget(self) -> LlmBudgetSettings:
        reserved = self.input_token_budget + self.output_token_reserve + self.safety_headroom
        if reserved > self.context_window_tokens:
            raise ValueError("input, output and safety token budgets exceed the context window")
        if self.summary_keep_recent_messages >= self.summary_trigger_message_count:
            raise ValueError("summary_keep_recent_messages must be below the trigger count")
        if self.tool_result_single_max_tokens > self.tool_results_total_max_tokens:
            raise ValueError("single tool result budget cannot exceed the total tool result budget")
        return self


class LlmSettings(StrictModel):
    active_provider: NonEmptyString
    timeout: Duration
    budget: LlmBudgetSettings
    providers: Annotated[dict[str, LlmProviderSettings], Field(min_length=1)]

    @model_validator(mode="after")
    def validate_active_provider(self) -> LlmSettings:
        if self.active_provider not in self.providers:
            raise ValueError("llm.active_provider is not present in llm.providers")
        return self


class RedisSettings(StrictModel):
    key_prefix: NonEmptyString
    run_ttl: Duration
    judge_session_ttl: Duration
    stream_buffer_ttl: Duration
    quick_reader_session_ttl: Duration
    tool_cache_ttl: Duration


class OcrSettings(StrictModel):
    provider: NonEmptyString
    device: NonEmptyString
    math_model_dir: str | None = None


class AsrSettings(StrictModel):
    provider: NonEmptyString
    device: NonEmptyString
    model_path: str | None = None


class ServiceMTLSIdentitySettings(StrictModel):
    identity: NonEmptyString
    peer_identity: NonEmptyString
    peer_server_name: NonEmptyString

    @model_validator(mode="after")
    def validate_identity_pair(self) -> ServiceMTLSIdentitySettings:
        if self.identity == self.peer_identity:
            raise ValueError("identity and peer_identity must differ")
        for field_name, value in (
            ("identity", self.identity),
            ("peer_identity", self.peer_identity),
            ("peer_server_name", self.peer_server_name),
        ):
            if any(character.isspace() or character in "/:" for character in value):
                raise ValueError(f"{field_name} must be a single identity or DNS name")
        return self


class AiServiceSettings(StrictModel):
    grpc_addr: HostPort
    health_addr: HostPort
    business_api_grpc_url: HostPort
    database_dsn_env: EnvName
    internal_auth: ServiceMTLSIdentitySettings
    redis_url: RedisUrl
    redis: RedisSettings
    llm: LlmSettings
    ocr: OcrSettings
    asr: AsrSettings

    @model_validator(mode="after")
    def validate_listener_ports(self) -> AiServiceSettings:
        grpc = split_host_port(self.grpc_addr)
        health = split_host_port(self.health_addr)
        if grpc.port == health.port:
            raise ValueError("grpc_addr and health_addr must use different ports")
        return self


class AuthSettings(StrictModel):
    access_token_ttl: Duration
    refresh_token_ttl: Duration
    websocket_ticket_ttl: Duration
    websocket_ticket_max_uses: Annotated[int, Field(ge=1, le=1)]
    rate_limit_rps: PositiveInt


class InternalAuthSettings(StrictModel):
    mtls_enabled: bool
    run_lease_ttl: Duration
    clock_skew: Duration
    cert_path_env: OptionalEnvReference = Field(default=None, alias="cert_path")
    key_path_env: OptionalEnvReference = Field(default=None, alias="key_path")
    ca_cert_path_env: OptionalEnvReference = Field(default=None, alias="ca_cert_path")

    @model_validator(mode="after")
    def validate_mtls_material(self) -> InternalAuthSettings:
        if self.mtls_enabled and not all(
            (self.cert_path_env, self.key_path_env, self.ca_cert_path_env)
        ):
            raise ValueError("mTLS requires cert_path, key_path and ca_cert_path references")
        return self


class LockSettings(StrictModel):
    conversation_run_ttl: Duration
    summary_ttl: Duration


class PendingActionsSettings(StrictModel):
    ttl: Duration


class AssistantSettings(StrictModel):
    waiting_input_ttl: Duration
    waiting_approval_ttl: Duration
    transition_retention: Duration


class SharedSettings(StrictModel):
    request_timeout: Duration
    stream_idle_timeout: Duration
    rate_limit_rps: PositiveInt
    auth: AuthSettings
    internal_auth: InternalAuthSettings
    locks: LockSettings
    pending_actions: PendingActionsSettings
    assistant: AssistantSettings


class Settings(StrictModel):
    profile: NonEmptyString
    ai_service: AiServiceSettings
    shared: SharedSettings

    @field_validator("profile")
    @classmethod
    def validate_profile(cls, value: str) -> str:
        if value != value.strip() or any(character.isspace() for character in value):
            raise ValueError("profile must not contain whitespace")
        return value
