"""Service composition root with unified reverse-order resource shutdown."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator, Awaitable, Callable, Sequence

from app.assistant.service import AssistantService
from app.assistant.tools import BusinessToolCaller
from app.clients.business_tool import BusinessToolClient
from app.config.models import AppSettings
from app.health.http import HealthHttpServer
from app.health.state import HealthState
from app.inference import (
    AsrConfig,
    AsrEngine,
    EngineUnavailableError,
    InferenceExecutionError,
    InferenceExecutor,
    InferenceLimits,
    InferenceOverloadError,
    InferenceTimeoutError,
    InferenceWorkflows,
    LlmChunk,
    LlmMessage,
    OcrConfig,
    OcrEngine,
    build_asr_engine,
    build_ocr_engine,
)
from app.providers.errors import ProviderConfigError, ProviderError, ProviderRateLimitError
from app.providers.factory import build_provider
from app.providers.types import (
    ChatChunk,
    ChatMsg,
    ChatProvider,
    ChatRequest,
    ChatResponse,
    MessageRole,
)
from app.transport.grpc import (
    AssistantServicer,
    HealthServicer,
    InferenceServicer,
    create_grpc_server,
)
from app.util.logging import configure_logging

_LOG = logging.getLogger(__name__)
CloserFn = Callable[[], Awaitable[None]]


class _UnavailableProvider:
    """Placeholder provider when LLM API key is omitted in local dev."""

    def __init__(self, model: str, reason: str) -> None:
        self._model = model
        self._reason = reason

    @property
    def model_name(self) -> str:
        return self._model

    async def generate(self, req: ChatRequest) -> ChatResponse:
        _ = req
        raise ProviderConfigError(self._reason)

    async def stream(self, req: ChatRequest) -> AsyncIterator[ChatChunk]:
        _ = req
        raise ProviderConfigError(self._reason)
        if False:  # pragma: no cover
            yield ChatChunk()

    async def close(self) -> None:
        return None


class _ProviderLlmBridge:
    """Adapt ChatProvider to app.inference.LlmClient streaming protocol."""

    def __init__(
        self,
        std_provider: ChatProvider,
        pro_provider: ChatProvider,
        *,
        output_max_tokens: int = 4096,
        thinking_max_tokens: int = 8192,
    ) -> None:
        self._std = std_provider
        self._pro = pro_provider
        self._out_tokens = output_max_tokens
        self._think_tokens = thinking_max_tokens

    async def stream_json(
        self,
        messages: Sequence[LlmMessage],
        *,
        req_id: str,
        user_id: str = "",
        use_pro: bool = False,
        thinking: bool | None = None,
        image_bytes: bytes | None = None,
        mime_type: str = "",
    ) -> AsyncIterator[LlmChunk]:
        _ = (req_id, image_bytes, mime_type)
        provider = self._pro if use_pro else self._std
        chat_msgs = tuple(ChatMsg(role=_to_role(m.role), content=m.content) for m in messages)
        max_tok = self._think_tokens if thinking is True else self._out_tokens
        req = ChatRequest(
            messages=chat_msgs,
            max_tokens=max_tok,
            json_mode=True,
            user_id=user_id,
            thinking=thinking,
        )
        try:
            async for chunk in provider.stream(req):
                if chunk.delta:
                    yield LlmChunk(delta=chunk.delta)
        except ProviderConfigError as exc:
            raise EngineUnavailableError("LLM provider is unavailable") from exc
        except ProviderRateLimitError as exc:
            raise InferenceOverloadError("AI service rate limit reached") from exc
        except ProviderError as exc:
            raise _map_provider_err(exc) from exc


def _map_provider_err(exc: ProviderError) -> Exception:
    if exc.code == "5021":
        return InferenceTimeoutError("AI upstream request timed out")
    if exc.code == "5023":
        return EngineUnavailableError("AI upstream service unavailable")
    return InferenceExecutionError("AI upstream call failed")


def _to_role(raw: str) -> MessageRole:
    low = raw.strip().lower()
    if low == "system":
        return MessageRole.SYSTEM
    if low == "assistant":
        return MessageRole.ASSISTANT
    return MessageRole.USER


class ServiceRuntime:
    """Owns all ai-service runtime components and reverse-order cleanup."""

    def __init__(
        self,
        settings: AppSettings,
        *,
        provider: ChatProvider | None = None,
        pro_provider: ChatProvider | None = None,
        tool_caller: BusinessToolCaller | None = None,
        ocr_engine: OcrEngine | None = None,
        asr_engine: AsrEngine | None = None,
    ) -> None:
        self.settings = settings
        self.health_state = HealthState()
        self.grpc_port = 0
        self.health_port = 0
        self._injected_std = provider
        self._injected_pro = pro_provider
        self._injected_tools = tool_caller
        self._injected_ocr = ocr_engine
        self._injected_asr = asr_engine
        self._closers: list[tuple[str, CloserFn]] = []
        self._started = False

    def _register_closer(self, name: str, fn: CloserFn) -> None:
        self._closers.append((name, fn))

    async def start(self) -> None:
        """Assemble and start all services; roll back in reverse order on failure."""
        configure_logging()
        try:
            tool_caller = self._setup_tool_client()
            std_provider, pro_provider = self._setup_providers()
            workflows = self._setup_inference(std_provider, pro_provider)
            assistant_svc = AssistantService(
                std_provider,
                pro_provider=pro_provider,
                tool_caller=tool_caller,
                budget=self.settings.ai_service.llm.budget,
                event_bus_max_size=self.settings.ai_service.harness.event_bus_max_size,
            )
            await self._start_servers(assistant_svc, workflows)
            self.health_state.mark_ready({"grpc": "serving", "profile": self.settings.profile})
            self._started = True
            _LOG.info(
                "cognora ai-service started",
                extra={"grpc_port": self.grpc_port, "health_port": self.health_port},
            )
        except Exception:
            _LOG.exception("ai-service startup failed; rolling back resources")
            await self._close_resources()
            raise

    async def shutdown(self) -> None:
        """Mark service unready and release all resources in reverse creation order."""
        await self._close_resources()

    async def _close_resources(self) -> None:
        """Single unified reverse-order resource closer shared by rollback and stop."""
        self.health_state.mark_not_ready("shutting_down")
        while self._closers:
            name, closer = self._closers.pop()
            try:
                await closer()
            except Exception:  # noqa: BLE001
                _LOG.warning("failed closing runtime resource", exc_info=True, extra={"res": name})
        self._started = False

    def _setup_tool_client(self) -> BusinessToolCaller:
        if self._injected_tools is not None:
            return self._injected_tools
        if self.settings.fake_mode:
            from app.assistant.fake import FakeToolCaller

            return FakeToolCaller()
        ai_cfg = self.settings.ai_service
        sh_cfg = self.settings.shared
        secret = self.settings.internal_auth_secret.encode("utf-8")
        client = BusinessToolClient(
            target=ai_cfg.business_api_grpc_url,
            auth_secret=secret,
            identity=ai_cfg.internal_auth.identity,
            peer_identity=ai_cfg.internal_auth.peer_identity,
            peer_server_name=ai_cfg.internal_auth.peer_server_name,
            delegated_ttl_seconds=sh_cfg.internal_auth.delegated_ttl_seconds,
            timeout_seconds=sh_cfg.request_timeout_seconds,
            max_recv_bytes=sh_cfg.grpc.max_recv_msg_bytes,
            max_send_bytes=sh_cfg.grpc.max_send_msg_bytes,
            mtls_enabled=sh_cfg.internal_auth.mtls_enabled,
            cert_path=sh_cfg.internal_auth.cert_path,
            key_path=sh_cfg.internal_auth.key_path,
            ca_cert_path=sh_cfg.internal_auth.ca_cert_path,
        )
        self._register_closer("tool_client", client.close)
        return client

    def _setup_providers(self) -> tuple[ChatProvider, ChatProvider]:
        if self._injected_std is not None:
            pro = self._injected_pro or self._injected_std
            return self._injected_std, pro
        if self.settings.fake_mode:
            from app.providers.fake import FakeChatProvider

            fake = FakeChatProvider()
            self._register_closer("provider", fake.close)
            return fake, fake
        llm_cfg = self.settings.ai_service.llm
        std = _build_or_degrade(llm_cfg, use_pro=False)
        self._register_closer("std_provider", std.close)
        pro = _build_or_degrade(llm_cfg, use_pro=True)
        self._register_closer("pro_provider", pro.close)
        return std, pro

    def _setup_inference(
        self, std_provider: ChatProvider, pro_provider: ChatProvider
    ) -> InferenceWorkflows:
        ai_cfg = self.settings.ai_service
        limits = InferenceLimits(
            worker_pool_max_workers=ai_cfg.inference.worker_pool_max_workers,
            max_operator_threads=ai_cfg.inference.max_operator_threads,
        )
        ocr_cfg = OcrConfig(
            provider=ai_cfg.ocr.provider,
            device=ai_cfg.ocr.device,
            math_model_dir=ai_cfg.ocr.math_model_dir or None,
            max_image_bytes=ai_cfg.ocr.max_image_bytes,
            max_image_dimension=ai_cfg.ocr.max_image_dimension,
            max_concurrency=ai_cfg.ocr.max_concurrency,
            max_queue_size=ai_cfg.ocr.max_queue_size,
            queue_timeout_seconds=ai_cfg.ocr.queue_timeout_seconds,
        )
        asr_cfg = AsrConfig(
            provider=ai_cfg.asr.provider,
            device=ai_cfg.asr.device,
            model_path=ai_cfg.asr.model_path or None,
            max_audio_bytes=ai_cfg.asr.max_audio_bytes,
            max_audio_seconds=float(ai_cfg.asr.max_audio_seconds),
            max_concurrency=ai_cfg.asr.max_concurrency,
            max_queue_size=ai_cfg.asr.max_queue_size,
            queue_timeout_seconds=ai_cfg.asr.queue_timeout_seconds,
        )
        executor = InferenceExecutor(ocr_cfg=ocr_cfg, asr_cfg=asr_cfg, limits=limits)
        self._register_closer("inference_executor", executor.aclose)
        ocr_eng = self._injected_ocr or build_ocr_engine(ocr_cfg, limits)
        asr_eng = self._injected_asr or build_asr_engine(asr_cfg, limits)
        budget = ai_cfg.llm.budget
        return InferenceWorkflows(
            executor=executor,
            ocr_engine=ocr_eng,
            asr_engine=asr_eng,
            llm_client=_ProviderLlmBridge(
                std_provider,
                pro_provider,
                output_max_tokens=budget.output_token_reserve,
                thinking_max_tokens=budget.thinking_max_tokens,
            ),
        )

    async def _start_servers(
        self, assistant_svc: AssistantService, workflows: InferenceWorkflows
    ) -> None:
        ai_cfg = self.settings.ai_service
        sh_cfg = self.settings.shared
        health_http = HealthHttpServer(ai_cfg.health_addr, self.health_state)
        await health_http.start()
        self.health_port = health_http.bound_port
        self._register_closer("health_http", health_http.close)

        secret_raw = self.settings.internal_auth_secret
        secret = secret_raw.encode("utf-8") if secret_raw else None
        grpc_server, port = create_grpc_server(
            bind_addr=ai_cfg.grpc_addr,
            health_servicer=HealthServicer(self.health_state),
            assistant_servicer=AssistantServicer(assistant_svc),
            inference_servicer=InferenceServicer(workflows),
            auth_secret=secret,
            expected_issuer=ai_cfg.internal_auth.peer_identity,
            expected_audience=ai_cfg.internal_auth.identity,
            peer_identity=ai_cfg.internal_auth.peer_identity,
            clock_skew_seconds=sh_cfg.internal_auth.clock_skew_seconds,
            mtls_enabled=sh_cfg.internal_auth.mtls_enabled and not self.settings.fake_mode,
            cert_path=sh_cfg.internal_auth.cert_path,
            key_path=sh_cfg.internal_auth.key_path,
            ca_cert_path=sh_cfg.internal_auth.ca_cert_path,
            max_recv_bytes=sh_cfg.grpc.max_recv_msg_bytes,
            max_send_bytes=sh_cfg.grpc.max_send_msg_bytes,
        )
        await grpc_server.start()
        self.grpc_port = port

        async def _stop_grpc() -> None:
            await grpc_server.stop(grace=5)

        self._register_closer("grpc_server", _stop_grpc)


def _build_or_degrade(llm_cfg: object, *, use_pro: bool) -> ChatProvider:
    from app.config.models import LlmConfig

    if not isinstance(llm_cfg, LlmConfig):
        raise TypeError("llm_cfg must be LlmConfig")
    try:
        return build_provider(llm_cfg, use_pro=use_pro)
    except ProviderConfigError:
        _LOG.warning("llm provider unconfigured; running in degraded mode", exc_info=True)
        entry = llm_cfg.providers[llm_cfg.active_provider]
        model = entry.pro_model if use_pro and entry.pro_model else entry.model
        return _UnavailableProvider(model, "LLM API key is not configured")
