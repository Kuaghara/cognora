"""Tests for ServiceRuntime reverse-order shutdown and InferenceServicer wiring."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any, cast

import grpc
import httpx
import pytest
from app.auth import METHOD_SCOPES, InternalClaims, MtlsError, auth_metadata
from app.config import load_settings
from app.inference import (
    AsrRequest,
    AsrResult,
    EngineUnavailableError,
    InferenceExecutor,
    InferenceOverloadError,
    InferenceTimeoutError,
    LlmMessage,
    OcrRequest,
    OcrResult,
    TaskDeadline,
)
from app.providers.errors import (
    ProviderConfigError,
    ProviderRateLimitError,
    ProviderUpstreamError,
)
from app.providers.fake import FakeChatProvider
from app.providers.types import ChatResponse
from app.runtime import ServiceRuntime, _ProviderLlmBridge
from app.transport.grpc.inference_servicer import _timeout
from cognora.v1 import (
    assistant_harness_pb2,
    assistant_harness_pb2_grpc,
    health_pb2,
    health_pb2_grpc,
    inference_pb2,
    inference_pb2_grpc,
)

REPO_ROOT = Path(__file__).resolve().parents[2]
APP_YAML = REPO_ROOT / "config" / "app.yaml"
TEST_KEY = "k" * 32


class _StubOcr:
    def available(self) -> bool:
        return True

    def recognize(self, req: OcrRequest, *, deadline: TaskDeadline | None = None) -> OcrResult:
        if deadline is not None:
            deadline.check()
        return OcrResult(
            request_id=req.request_id,
            engine="stub-ocr",
            text="x + 2 = 5",
            confidence=0.98,
            min_confidence=0.95,
        )


class _StubAsr:
    def available(self) -> bool:
        return True

    def transcribe(self, req: AsrRequest, *, deadline: TaskDeadline | None = None) -> AsrResult:
        if deadline is not None:
            deadline.check()
        return AsrResult(
            request_id=req.request_id,
            engine="stub-asr",
            language="zh",
            text="床前明月光",
            confidence=0.94,
        )


def _md(method: str, req_id: str = "req-rt") -> tuple[tuple[str, str], ...]:
    claims = InternalClaims(
        iss="business-api",
        aud="ai-service",
        sub="business-api",
        scope=METHOD_SCOPES[method],
        uid="usr_rt",
    )
    return auth_metadata(TEST_KEY.encode("utf-8"), claims, 60, request_id=req_id)


async def test_runtime_end_to_end_boot_and_inference_rpcs() -> None:
    settings = load_settings(
        APP_YAML,
        profile="local",
        env={"INTERNAL_AUTH_SIGNING_KEY": TEST_KEY, "COGNORA_FAKE_MODE": "1"},
        require_auth_secret=True,
    )
    settings.ai_service.grpc_addr = "127.0.0.1:0"
    settings.ai_service.health_addr = "127.0.0.1:0"
    settings.shared.internal_auth.mtls_enabled = False

    fake_llm = FakeChatProvider(
        responses=[
            ChatResponse(
                content=json.dumps(
                    {
                        "isCorrect": True,
                        "score": 100.0,
                        "errorType": "NONE",
                        "explanation": "解答完全正确。",
                        "analysis": "步骤清晰。",
                        "knowledgeTags": ["一元一次方程"],
                    },
                    ensure_ascii=False,
                ),
                model="fake-flash",
            )
        ]
    )
    rt = ServiceRuntime(
        settings,
        provider=fake_llm,
        ocr_engine=_StubOcr(),
        asr_engine=_StubAsr(),
    )
    await rt.start()
    try:
        async with httpx.AsyncClient() as http_cli:
            resp = await http_cli.get(f"http://127.0.0.1:{rt.health_port}/health/ready")
            assert resp.status_code == 200

        async with grpc.aio.insecure_channel(f"127.0.0.1:{rt.grpc_port}") as ch:
            h_resp = await health_pb2_grpc.HealthServiceStub(ch).Check(health_pb2.CheckRequest())
            assert h_resp.status == health_pb2.HEALTH_STATUS_SERVING

            a_ping = await assistant_harness_pb2_grpc.AssistantHarnessServiceStub(
                ch
            ).PingAssistantHarness(
                assistant_harness_pb2.PingAssistantHarnessRequest(request_id="r-a"),
                metadata=_md("/cognora.v1.AssistantHarnessService/PingAssistantHarness"),
            )
            assert a_ping.status == "OK"

            inf = inference_pb2_grpc.InferenceServiceStub(ch)
            i_ping = await inf.PingInference(
                inference_pb2.PingInferenceRequest(request_id="r-i"),
                metadata=_md("/cognora.v1.InferenceService/PingInference"),
            )
            assert i_ping.status == "OK"

            judge_evts = [
                e
                async for e in inf.PhotoJudge(
                    inference_pb2.PhotoJudgeRequest(
                        request_id="r-j",
                        problem_record_id="pr-1",
                        judge_session_id="js-1",
                        client_ocr_text="x = 3",
                        question_text="x + 2 = 5",
                        reference_answer="x = 3",
                        reference_analysis="移项得 x = 5 - 2 = 3",
                        reference_knowledge_tags=["一元一次方程"],
                    ),
                    metadata=_md("/cognora.v1.InferenceService/PhotoJudge"),
                )
            ]
            assert judge_evts[-1].event == "done"
            final_evt = next(e for e in judge_evts if e.event == "final")
            assert json.loads(final_evt.result_json)["isCorrect"] is True
            assert fake_llm.requests[0].thinking is True
            assert fake_llm.requests[0].max_tokens == 8192
            assert fake_llm.requests[0].user_id == "usr_rt"
    finally:
        await rt.shutdown()
    assert rt.health_state.ready is False


async def test_runtime_reverse_order_close_and_startup_rollback() -> None:
    settings = load_settings(
        APP_YAML,
        profile="local",
        env={"INTERNAL_AUTH_SIGNING_KEY": TEST_KEY, "COGNORA_FAKE_MODE": "1"},
        require_auth_secret=True,
    )
    settings.ai_service.grpc_addr = "127.0.0.1:0"
    settings.ai_service.health_addr = "127.0.0.1:0"
    settings.shared.internal_auth.mtls_enabled = False

    rt = ServiceRuntime(settings, ocr_engine=_StubOcr(), asr_engine=_StubAsr())
    closed: list[str] = []

    async def _rec(name: str) -> None:
        closed.append(name)

    rt._register_closer("first_tool_client", lambda: _rec("first_tool_client"))
    rt._register_closer("second_provider", lambda: _rec("second_provider"))
    rt._register_closer("third_executor", lambda: _rec("third_executor"))
    rt._register_closer("fourth_health", lambda: _rec("fourth_health"))
    rt._register_closer("fifth_grpc", lambda: _rec("fifth_grpc"))
    await rt.shutdown()
    assert closed == [
        "fifth_grpc",
        "fourth_health",
        "third_executor",
        "second_provider",
        "first_tool_client",
    ]

    # Verify startup rollback cleans up earlier resources when server bind fails
    bad = load_settings(
        APP_YAML,
        profile="local",
        env={"INTERNAL_AUTH_SIGNING_KEY": TEST_KEY, "COGNORA_FAKE_MODE": "0"},
        require_auth_secret=True,
    )
    bad.ai_service.health_addr = "127.0.0.1:0"
    bad.ai_service.grpc_addr = "127.0.0.1:0"
    bad.shared.internal_auth.mtls_enabled = True
    bad.shared.internal_auth.cert_path = "/nonexistent/cert.pem"
    bad_rt = ServiceRuntime(bad, ocr_engine=_StubOcr(), asr_engine=_StubAsr())
    with pytest.raises(MtlsError):
        await bad_rt.start()
    assert bad_rt.health_state.ready is False
    assert bad_rt._closers == []


class _FakeCtx:
    def __init__(self, remaining: float | None) -> None:
        self._rem = remaining

    def time_remaining(self) -> float | None:
        return self._rem


async def test_expired_grpc_deadline_and_provider_llm_bridge_error_mapping() -> None:
    assert _timeout(cast(Any, _FakeCtx(-0.25))) == 0.0
    assert _timeout(cast(Any, _FakeCtx(0.0))) == 0.0
    assert _timeout(cast(Any, _FakeCtx(5.0))) == 5.0
    assert _timeout(cast(Any, _FakeCtx(None))) is None
    assert _timeout(cast(Any, _FakeCtx(7200.0))) is None

    executor = InferenceExecutor()
    try:
        with pytest.raises(InferenceTimeoutError):
            await executor.recognize(
                _StubOcr(),
                OcrRequest(request_id="req-exp", image_bytes=b"img", mime_type="image/jpeg"),
                timeout_s=0.0,
            )
    finally:
        await executor.aclose()

    msg = [LlmMessage(role="user", content="solve")]
    ok_std = FakeChatProvider(
        responses=[
            ChatResponse(content="{}", model="deepseek-flash"),
            ChatResponse(content="{}", model="deepseek-flash"),
        ]
    )
    bridge_ok = _ProviderLlmBridge(ok_std, ok_std, output_max_tokens=4096, thinking_max_tokens=8192)
    _ = [
        c
        async for c in bridge_ok.stream_json(
            msg, req_id="r-think", user_id="usr_inf_1", thinking=True
        )
    ]
    _ = [
        c
        async for c in bridge_ok.stream_json(
            msg, req_id="r-fast", user_id="usr_inf_2", thinking=False
        )
    ]
    assert ok_std.requests[0].thinking is True
    assert ok_std.requests[0].max_tokens == 8192
    assert ok_std.requests[0].user_id == "usr_inf_1"
    assert ok_std.requests[1].thinking is False
    assert ok_std.requests[1].max_tokens == 4096
    assert ok_std.requests[1].user_id == "usr_inf_2"

    bridge_cfg = _ProviderLlmBridge(
        FakeChatProvider(responses=[ProviderConfigError("missing key")]),
        FakeChatProvider(),
    )
    with pytest.raises(EngineUnavailableError):
        _ = [c async for c in bridge_cfg.stream_json(msg, req_id="r1")]

    bridge_rl = _ProviderLlmBridge(
        FakeChatProvider(responses=[ProviderRateLimitError("429")]),
        FakeChatProvider(),
    )
    with pytest.raises(InferenceOverloadError):
        _ = [c async for c in bridge_rl.stream_json(msg, req_id="r2")]

    bridge_to = _ProviderLlmBridge(
        FakeChatProvider(responses=[ProviderUpstreamError("timeout", code="5021")]),
        FakeChatProvider(),
    )
    with pytest.raises(InferenceTimeoutError):
        _ = [c async for c in bridge_to.stream_json(msg, req_id="r3")]

    # End-to-end PhotoJudge with unconfigured provider emits UNAVAILABLE (not INTERNAL)
    settings = load_settings(
        APP_YAML,
        profile="local",
        env={"INTERNAL_AUTH_SIGNING_KEY": TEST_KEY, "COGNORA_FAKE_MODE": "0"},
        require_auth_secret=True,
    )
    settings.ai_service.grpc_addr = "127.0.0.1:0"
    settings.ai_service.health_addr = "127.0.0.1:0"
    settings.shared.internal_auth.mtls_enabled = False
    rt = ServiceRuntime(settings, ocr_engine=_StubOcr(), asr_engine=_StubAsr())
    await rt.start()
    try:
        async with grpc.aio.insecure_channel(f"127.0.0.1:{rt.grpc_port}") as ch:
            inf = inference_pb2_grpc.InferenceServiceStub(ch)
            evts = [
                e
                async for e in inf.PhotoJudge(
                    inference_pb2.PhotoJudgeRequest(
                        request_id="r-deg",
                        problem_record_id="pr-1",
                        judge_session_id="js-1",
                        client_ocr_text="x = 3",
                        question_text="x + 2 = 5",
                        reference_answer="x = 3",
                    ),
                    metadata=_md("/cognora.v1.InferenceService/PhotoJudge"),
                )
            ]
            assert evts[-1].event == "error"
            assert evts[-1].error_code == "UNAVAILABLE"
    finally:
        await rt.shutdown()
