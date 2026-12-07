"""Strongly typed Pydantic v2 configuration models for ai-service."""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, ConfigDict, Field, model_validator

from app.util.clock import parse_duration

DEFAULT_GRPC_MAX_BYTES = 12 * 1024 * 1024


class ProviderProtocol(StrEnum):
    """Supported upstream LLM wire protocols."""

    OPENAI_COMPATIBLE = "openai_compatible"
    ANTHROPIC = "anthropic"


class ReasoningEffort(StrEnum):
    """Supported DeepSeek thinking reasoning_effort levels."""

    NONE = "none"
    LOW = "low"
    MEDIUM = "medium"
    HIGH = "high"
    MAX = "max"


class InternalAuthPeer(BaseModel):
    """Service-to-service identity expectations for ai-service."""

    model_config = ConfigDict(extra="forbid")

    identity: str = Field(min_length=1)
    peer_identity: str = Field(min_length=1)
    peer_server_name: str = Field(min_length=1)


class HarnessConfig(BaseModel):
    """Harness runtime limits."""

    model_config = ConfigDict(extra="forbid")

    event_bus_max_size: int = Field(default=256, ge=16, le=4096)


class LlmBudgetConfig(BaseModel):
    """Token budgeting and tool-loop constraints for ContextAssembler."""

    model_config = ConfigDict(extra="forbid")

    context_window_tokens: int = Field(default=32768, ge=1024)
    input_token_budget: int = Field(default=24576, ge=512)
    output_token_reserve: int = Field(default=4096, ge=256)
    thinking_max_tokens: int = Field(default=8192, ge=256)
    safety_headroom: int = Field(default=4096, ge=0)
    tool_result_single_max_tokens: int = Field(default=2048, ge=128)
    tool_results_total_max_tokens: int = Field(default=7168, ge=256)
    recent_messages_max_tokens: int = Field(default=4800, ge=256)
    summary_max_tokens: int = Field(default=1024, ge=128)
    summary_trigger_message_count: int = Field(default=20, ge=2)
    summary_trigger_input_ratio: float = Field(default=0.60, gt=0.0, lt=1.0)
    summary_keep_recent_messages: int = Field(default=10, ge=1)
    max_tool_loops: int = Field(default=4, ge=1, le=8)
    system_rules_tokens: int = Field(default=3600, ge=256)
    task_tokens: int = Field(default=4800, ge=256)
    remaining_tokens: int = Field(default=3184, ge=0)


class ProviderConfig(BaseModel):
    """Configuration for a single LLM provider."""

    model_config = ConfigDict(extra="forbid")

    protocol: ProviderProtocol
    base_url: str = Field(min_length=1)
    api_key: str = ""
    model: str = Field(min_length=1)
    pro_model: str | None = None
    reasoning_effort: ReasoningEffort | None = None


class LlmConfig(BaseModel):
    """LLM selection, timeout, budget, and provider registry."""

    model_config = ConfigDict(extra="forbid")

    active_provider: str = Field(min_length=1)
    timeout: str = "60s"
    budget: LlmBudgetConfig = Field(default_factory=LlmBudgetConfig)
    providers: dict[str, ProviderConfig]

    @property
    def timeout_seconds(self) -> float:
        """Return parsed timeout in seconds."""
        return parse_duration(self.timeout)

    @model_validator(mode="after")
    def _validate_provider(self) -> LlmConfig:
        if self.active_provider not in self.providers:
            raise ValueError(f"active_provider '{self.active_provider}' is not defined")
        parse_duration(self.timeout)
        return self


class InferencePoolConfig(BaseModel):
    """Dedicated local inference thread pool and operator thread caps."""

    model_config = ConfigDict(extra="forbid")

    worker_pool_max_workers: int = Field(default=2, ge=1, le=8)
    max_operator_threads: int = Field(default=4, ge=1, le=16)


class OcrSettings(BaseModel):
    """OCR engine and concurrency guard settings."""

    model_config = ConfigDict(extra="forbid")

    provider: str = "rapidocr"
    device: str = "auto"
    math_model_dir: str = ""
    max_image_bytes: int = Field(default=5 * 1024 * 1024, ge=1024)
    max_image_dimension: int = Field(default=2048, ge=128)
    max_concurrency: int = Field(default=2, ge=1, le=4)
    max_queue_size: int = Field(default=4, ge=1, le=32)
    queue_timeout: str = "5s"

    @property
    def queue_timeout_seconds(self) -> float:
        """Return queue wait timeout in seconds."""
        return parse_duration(self.queue_timeout)


class AsrSettings(BaseModel):
    """ASR engine and concurrency guard settings."""

    model_config = ConfigDict(extra="forbid")

    provider: str = "sensevoice"
    device: str = "cpu"
    model_path: str = ""
    max_audio_bytes: int = Field(default=10 * 1024 * 1024, ge=1024)
    max_audio_seconds: int = Field(default=120, ge=1)
    max_concurrency: int = Field(default=1, ge=1, le=4)
    max_queue_size: int = Field(default=4, ge=1, le=32)
    queue_timeout: str = "5s"

    @property
    def queue_timeout_seconds(self) -> float:
        """Return queue wait timeout in seconds."""
        return parse_duration(self.queue_timeout)


class AiServiceConfig(BaseModel):
    """Profile-scoped ai_service configuration section."""

    model_config = ConfigDict(extra="forbid")

    grpc_addr: str = Field(min_length=1)
    health_addr: str = Field(min_length=1)
    business_api_grpc_url: str = Field(min_length=1)
    internal_auth: InternalAuthPeer
    harness: HarnessConfig = Field(default_factory=HarnessConfig)
    llm: LlmConfig
    inference: InferencePoolConfig = Field(default_factory=InferencePoolConfig)
    ocr: OcrSettings = Field(default_factory=OcrSettings)
    asr: AsrSettings = Field(default_factory=AsrSettings)


class SharedGrpcConfig(BaseModel):
    """Shared gRPC message limits."""

    model_config = ConfigDict(extra="forbid")

    max_recv_msg_bytes: int = Field(default=DEFAULT_GRPC_MAX_BYTES, ge=DEFAULT_GRPC_MAX_BYTES)
    max_send_msg_bytes: int = Field(default=DEFAULT_GRPC_MAX_BYTES, ge=DEFAULT_GRPC_MAX_BYTES)


class SharedInternalAuth(BaseModel):
    """Shared mTLS and delegated JWT settings."""

    model_config = ConfigDict(extra="forbid")

    mtls_enabled: bool = True
    delegated_token_ttl: str = Field(default="5m")
    clock_skew: str = "30s"
    cert_path: str = ""
    key_path: str = ""
    ca_cert_path: str = ""

    @property
    def delegated_ttl_seconds(self) -> int:
        """Return delegated JWT TTL in whole seconds."""
        return max(1, int(parse_duration(self.delegated_token_ttl)))

    @property
    def clock_skew_seconds(self) -> int:
        """Return JWT clock skew tolerance in whole seconds."""
        return max(0, int(parse_duration(self.clock_skew)))


class SharedConfig(BaseModel):
    """Subset of shared app.yaml settings consumed by ai-service."""

    model_config = ConfigDict(extra="forbid")

    request_timeout: str = "30s"
    stream_idle_timeout: str = "45s"
    grpc: SharedGrpcConfig = Field(default_factory=SharedGrpcConfig)
    internal_auth: SharedInternalAuth = Field(default_factory=SharedInternalAuth)

    @property
    def request_timeout_seconds(self) -> float:
        """Return default RPC request timeout in seconds."""
        return parse_duration(self.request_timeout)


class AppSettings(BaseModel):
    """Resolved runtime configuration for stateless Cognora ai-service."""

    model_config = ConfigDict(extra="forbid")

    profile: str = Field(min_length=1)
    ai_service: AiServiceConfig
    shared: SharedConfig
    internal_auth_secret: str = ""
    fake_mode: bool = False
