"""Minimal AI service runtime: configuration, health, and graceful shutdown."""

from __future__ import annotations

import logging
import os
from pathlib import Path
from threading import Event, Lock

import grpc

from app.assistant import AssistantHarnessCore, InMemoryAssistantRepository, RedisCheckpointStore
from app.assistant.mysql_repository import MySQLAssistantRepository
from app.assistant.runtime import AssistantFeatureRunner
from app.assistant.summary import ConversationSummaryService
from app.async_runtime import run_async
from app.auth import (
    InternalTokenAuthInterceptor,
    PeerIdentityInterceptor,
    validate_local_certificate_identity,
)
from app.clients import BusinessToolClient
from app.config import Settings
from app.database.migrations import apply_migrations, parse_mysql_dsn
from app.health import HealthHttpServer, HealthState
from app.inference import MathOcrAdapter, ParaformerAdapter, RapidOcrAdapter, SenseVoiceAdapter
from app.providers import ProviderFactory
from app.redis_state import (
    ConversationLockStore,
    PhotoJudgeReferenceStore,
    QuickReaderSessionStore,
    RedisKeyBuilder,
    RedisMetadataClient,
    RunStateStore,
    StreamBufferStore,
    ToolCacheStore,
)
from app.transport.grpc import GrpcHealthServer
from app.transport.grpc.assistant_service import AssistantHarnessServicer
from app.transport.grpc.inference_service import (
    InferenceServiceDependencies,
    InferenceServiceServicer,
)
from app.util.env import (
    require_environment_variable,
    resolve_optional_environment_reference,
)

logger = logging.getLogger(__name__)


class ServiceRuntime:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings
        self._state = HealthState()
        self._http = HealthHttpServer(settings.ai_service.health_addr, self._state)
        self._redis_client = RedisMetadataClient(settings.ai_service.redis_url)
        redis_keys = RedisKeyBuilder(settings.ai_service.redis.key_prefix)
        reference_store = PhotoJudgeReferenceStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.ai_service.redis.judge_session_ttl,
        )
        quick_reader_sessions = QuickReaderSessionStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.ai_service.redis.quick_reader_session_ttl,
        )
        base_ocr = RapidOcrAdapter(device=settings.ai_service.ocr.device)
        math_model_dir = resolve_optional_environment_reference(
            settings.ai_service.ocr.math_model_dir
        )
        ocr_engine = MathOcrAdapter(
            base_ocr=base_ocr,
            model_dir=math_model_dir,
        )
        asr_provider = settings.ai_service.asr.provider.strip().lower()
        asr_model_path = resolve_optional_environment_reference(settings.ai_service.asr.model_path)
        asr_engine = (
            ParaformerAdapter(
                device=settings.ai_service.asr.device,
                model_path=asr_model_path,
            )
            if asr_provider == "paraformer"
            else SenseVoiceAdapter(
                device=settings.ai_service.asr.device,
                model_path=asr_model_path,
            )
        )
        database_dsn = os.environ.get(settings.ai_service.database_dsn_env, "").strip()
        if not database_dsn and settings.profile not in {"local", "test"}:
            raise RuntimeError(
                f"{settings.ai_service.database_dsn_env} is required for "
                f"profile {settings.profile!r}"
            )
        self._database_dsn = database_dsn or None
        assistant_repository = (
            MySQLAssistantRepository(parse_mysql_dsn(database_dsn))
            if database_dsn
            else InMemoryAssistantRepository()
        )
        run_state_store = RunStateStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.ai_service.redis.run_ttl,
        )
        conversation_locks = ConversationLockStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.shared.locks.conversation_run_ttl,
        )
        summary_locks = ConversationLockStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.shared.locks.summary_ttl,
            purpose="summary",
        )
        stream_buffer = StreamBufferStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.ai_service.redis.stream_buffer_ttl,
        )
        tool_cache = ToolCacheStore(
            self._redis_client,
            redis_keys,
            default_ttl=settings.ai_service.redis.tool_cache_ttl,
        )
        provider_factory = ProviderFactory(settings.ai_service.llm)
        summary_service = ConversationSummaryService(
            assistant_repository,
            provider_factory,
            budget=settings.ai_service.llm.budget,
            lock_store=summary_locks,
            timeout_seconds=settings.ai_service.llm.timeout.total_seconds(),
        )
        assistant_core = AssistantHarnessCore(
            repository=assistant_repository,
            checkpoints=RedisCheckpointStore(run_state_store),
            conversation_locks=conversation_locks,
            summaries=summary_service,
        )
        self._assistant_core = assistant_core
        server_credentials = None
        business_channel_credentials = None
        business_channel_options: tuple[tuple[str, object], ...] = ()
        internal_auth_secret = b""
        grpc_interceptors: tuple[grpc.ServerInterceptor, ...] = ()
        if settings.shared.internal_auth.mtls_enabled:
            cert_path = require_environment_variable(
                settings.shared.internal_auth.cert_path_env or ""
            )
            key_path = require_environment_variable(
                settings.shared.internal_auth.key_path_env or ""
            )
            ca_path = require_environment_variable(
                settings.shared.internal_auth.ca_cert_path_env or ""
            )
            cert_chain = Path(cert_path).read_bytes()
            private_key = Path(key_path).read_bytes()
            ca_certificate = Path(ca_path).read_bytes()
            validate_local_certificate_identity(
                cert_chain,
                settings.ai_service.internal_auth.identity,
            )
            server_credentials = grpc.ssl_server_credentials(
                [(private_key, cert_chain)],
                root_certificates=ca_certificate,
                require_client_auth=True,
            )
            business_channel_credentials = grpc.ssl_channel_credentials(
                root_certificates=ca_certificate,
                private_key=private_key,
                certificate_chain=cert_chain,
            )
            internal_auth_secret = require_environment_variable("INTERNAL_AUTH_SIGNING_KEY").encode(
                "utf-8"
            )
            business_channel_options = (
                (
                    "grpc.ssl_target_name_override",
                    settings.ai_service.internal_auth.peer_server_name,
                ),
            )
            grpc_interceptors = (
                PeerIdentityInterceptor(settings.ai_service.internal_auth.peer_identity),
                InternalTokenAuthInterceptor(
                    internal_auth_secret,
                    clock_skew_seconds=int(
                        settings.shared.internal_auth.clock_skew.total_seconds()
                    ),
                ),
            )
        self._business_tool_client = BusinessToolClient(
            settings.ai_service.business_api_grpc_url,
            channel_credentials=business_channel_credentials,
            options=business_channel_options,
            internal_auth_secret=internal_auth_secret,
            internal_auth_ttl_seconds=int(
                settings.shared.internal_auth.run_lease_ttl.total_seconds()
            ),
        )
        assistant_servicer = AssistantHarnessServicer(
            assistant_core,
            AssistantFeatureRunner(
                settings.ai_service,
                provider_factory,
                core=assistant_core,
                business_tools=self._business_tool_client,
                stream_buffer=stream_buffer,
                tool_cache=tool_cache,
                waiting_input_ttl_seconds=int(
                    settings.shared.assistant.waiting_input_ttl.total_seconds()
                ),
                waiting_approval_ttl_seconds=int(
                    settings.shared.assistant.waiting_approval_ttl.total_seconds()
                ),
            ),
            quick_reader_sessions=quick_reader_sessions,
        )
        inference_servicer = InferenceServiceServicer(
            InferenceServiceDependencies(
                settings=settings.ai_service,
                ocr_engine=ocr_engine,
                asr_engine=asr_engine,
                provider_factory=provider_factory,
                reference_store=reference_store,
            )
        )
        self._grpc = GrpcHealthServer(
            settings.ai_service.grpc_addr,
            grace_period=settings.shared.request_timeout,
            server_credentials=server_credentials,
            interceptors=grpc_interceptors,
            inference_servicer=inference_servicer,
            assistant_servicer=assistant_servicer,
        )
        self._lifecycle_lock = Lock()
        self._started = False
        self._stopped = False

    def start(self) -> None:
        with self._lifecycle_lock:
            if self._started or self._stopped:
                raise RuntimeError("runtime can only be started once")
            try:
                if self._database_dsn is not None:
                    apply_migrations(dsn=self._database_dsn)
                    recovered = run_async(self._assistant_core.recover_stale_runs())
                    if recovered:
                        logger.warning(
                            "assistant_stale_runs_recovered count=%s",
                            recovered,
                        )
                self._http.start()
                self._grpc.start()
                self._state.mark_ready()
            except Exception:
                self._state.begin_shutdown()
                self._http.stop()
                self._grpc.stop()
                self._business_tool_client.close()
                raise
            self._started = True
            logger.info("ai_service_ready profile=%s", self._settings.profile)

    @property
    def business_tool_client(self) -> BusinessToolClient:
        return self._business_tool_client

    def wait(self, stop_event: Event) -> None:
        while not stop_event.wait(1):
            pass

    def stop(self) -> None:
        with self._lifecycle_lock:
            if self._stopped or not self._started:
                return
            self._stopped = True
            logger.info("ai_service_shutdown_started")
            self._state.begin_shutdown()
            self._grpc.set_not_serving()
            self._http.stop()
            self._grpc.stop()
            self._business_tool_client.close()
            try:
                run_async(self._redis_client.aclose())
            except Exception:
                logger.warning("redis_state_close_failed", exc_info=True)
            logger.info("ai_service_shutdown_completed")
