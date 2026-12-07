"""Tests for gRPC aio server, interceptors, 12 MB limits, health HTTP, and tool client."""

from __future__ import annotations

import json
from typing import Any, override

import grpc
import httpx
import pytest
from app.assistant import AssistantService
from app.auth import (
    METHOD_SCOPES,
    InternalClaims,
    auth_metadata,
    reset_verified_claims,
    set_verified_claims,
)
from app.clients import BusinessToolClient, ToolClientError
from app.config.models import DEFAULT_GRPC_MAX_BYTES
from app.health import HealthHttpServer, HealthState
from app.providers.fake import FakeChatProvider
from app.providers.types import ChatResponse
from app.transport.grpc import (
    AssistantServicer,
    HealthServicer,
    build_server_options,
    create_grpc_server,
)
from cognora.v1 import (
    assistant_harness_pb2,
    assistant_harness_pb2_grpc,
    business_tool_pb2,
    business_tool_pb2_grpc,
    health_pb2,
    health_pb2_grpc,
)

SECRET = b"cognora-grpc-test-secret-32bytes!"


def _client_md(method: str, req_id: str = "req-grpc-1") -> tuple[tuple[str, str], ...]:
    claims = InternalClaims(
        iss="business-api",
        aud="ai-service",
        sub="business-api",
        scope=METHOD_SCOPES[method],
        uid="usr_grpc_1",
        sid="spc_grpc_1",
        cid="conv_1",
        rid="run_1",
    )
    return auth_metadata(SECRET, claims, 60, request_id=req_id)


def test_grpc_12mb_caps_on_server_and_client() -> None:
    srv_opts = dict(build_server_options())
    assert srv_opts["grpc.max_receive_message_length"] == DEFAULT_GRPC_MAX_BYTES == 12 * 1024 * 1024
    assert srv_opts["grpc.max_send_message_length"] == DEFAULT_GRPC_MAX_BYTES == 12 * 1024 * 1024

    client = BusinessToolClient(
        target="127.0.0.1:9092",
        auth_secret=SECRET,
        mtls_enabled=False,
    )
    cli_opts = dict(client.channel_options)
    assert cli_opts["grpc.max_receive_message_length"] == 12 * 1024 * 1024
    assert cli_opts["grpc.max_send_message_length"] == 12 * 1024 * 1024


async def test_grpc_aio_server_auth_health_and_assistant_rpcs() -> None:
    state = HealthState()
    provider = FakeChatProvider(
        responses=[
            ChatResponse(content="你好, 我在。", model="deepseek-flash"),
            ChatResponse(
                content=json.dumps(
                    {
                        "corrected_text": "解方程 x + 1 = 2",
                        "corrections": [],
                        "confidence": 0.99,
                    }
                ),
                model="deepseek-flash",
            ),
            RuntimeError("raw secret internal db password"),
        ]
    )
    svc = AssistantService(provider)
    server, port = create_grpc_server(
        bind_addr="127.0.0.1:0",
        health_servicer=HealthServicer(state),
        assistant_servicer=AssistantServicer(svc),
        auth_secret=SECRET,
        mtls_enabled=False,
    )
    await server.start()
    try:
        async with grpc.aio.insecure_channel(f"127.0.0.1:{port}") as ch:
            h_stub = health_pb2_grpc.HealthServiceStub(ch)
            # HealthService bypasses JWT
            h1 = await h_stub.Check(health_pb2.CheckRequest())
            assert h1.status == health_pb2.HEALTH_STATUS_NOT_SERVING
            state.mark_ready()
            h2 = await h_stub.Check(health_pb2.CheckRequest())
            assert h2.status == health_pb2.HEALTH_STATUS_SERVING

            a_stub = assistant_harness_pb2_grpc.AssistantHarnessServiceStub(ch)
            # Missing JWT rejected
            with pytest.raises(grpc.aio.AioRpcError) as unauth:
                await a_stub.PingAssistantHarness(
                    assistant_harness_pb2.PingAssistantHarnessRequest(request_id="r0")
                )
            assert unauth.value.code() == grpc.StatusCode.UNAUTHENTICATED

            # Valid JWT passes Ping, ExecuteTurn, CorrectText
            ping = await a_stub.PingAssistantHarness(
                assistant_harness_pb2.PingAssistantHarnessRequest(request_id="r1"),
                metadata=_client_md("/cognora.v1.AssistantHarnessService/PingAssistantHarness"),
            )
            assert ping.status == "OK"

            evts = [
                e
                async for e in a_stub.ExecuteTurn(
                    assistant_harness_pb2.ExecuteTurnRequest(
                        request_id="r2",
                        run_id="run-2",
                        turn_mode=assistant_harness_pb2.TURN_MODE_NEW_MESSAGE,
                        user_input="你好",
                    ),
                    metadata=_client_md("/cognora.v1.AssistantHarnessService/ExecuteTurn"),
                )
            ]
            assert evts[-1].event == "done"

            corr = await a_stub.CorrectText(
                assistant_harness_pb2.CorrectTextRequest(
                    request_id="r3",
                    raw_text="解方程 x + 1 = 2",
                    text_kind=assistant_harness_pb2.TEXT_KIND_QUESTION,
                ),
                metadata=_client_md("/cognora.v1.AssistantHarnessService/CorrectText"),
            )
            assert corr.corrected_text == "解方程 x + 1 = 2"

            # Unexpected error masks raw exception text
            with pytest.raises(grpc.aio.AioRpcError) as err_info:
                await a_stub.CorrectText(
                    assistant_harness_pb2.CorrectTextRequest(
                        request_id="r4",
                        raw_text="boom",
                    ),
                    metadata=_client_md("/cognora.v1.AssistantHarnessService/CorrectText"),
                )
            assert err_info.value.code() == grpc.StatusCode.INTERNAL
            assert err_info.value.details() == "internal service error"
    finally:
        await server.stop(grace=1)


class _MockToolServicer(business_tool_pb2_grpc.BusinessToolServiceServicer):
    def __init__(self) -> None:
        self.seen_meta: list[dict[str, str]] = []

    @override
    async def PingBusinessTool(
        self,
        request: business_tool_pb2.PingBusinessToolRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> business_tool_pb2.PingBusinessToolResponse:
        self.seen_meta.append({str(k): str(v) for k, v in (context.invocation_metadata() or ())})
        return business_tool_pb2.PingBusinessToolResponse(
            request_id=request.request_id, service="business-api", status="OK"
        )

    @override
    async def ExecuteBusinessTool(
        self,
        request: business_tool_pb2.ExecuteBusinessToolRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> business_tool_pb2.ExecuteBusinessToolResponse:
        self.seen_meta.append({str(k): str(v) for k, v in (context.invocation_metadata() or ())})
        return business_tool_pb2.ExecuteBusinessToolResponse(
            request_id=request.request_id,
            result_json='{"plans":[]}',
            is_error=False,
        )


async def test_business_tool_client_forwards_jwt_and_blocks_high_risk_tools() -> None:
    mock = _MockToolServicer()
    srv = grpc.aio.server()
    business_tool_pb2_grpc.add_BusinessToolServiceServicer_to_server(mock, srv)
    port = srv.add_insecure_port("127.0.0.1:0")
    await srv.start()
    client = BusinessToolClient(
        target=f"127.0.0.1:{port}",
        auth_secret=SECRET,
        mtls_enabled=False,
    )
    tok = set_verified_claims(
        InternalClaims(
            iss="business-api",
            aud="ai-service",
            sub="business-api",
            scope="assistant:execute-turn",
            uid="usr_9",
            sid="spc_9",
        )
    )
    try:
        assert await client.ping("req-ping") is True
        res = await client.execute(
            request_id="req-tool",
            run_id="run-9",
            tool_name="plan_query",
            arguments_json='{"range":"THIS_WEEK"}',
            idempotency_key="run-9:plan_query:abc",
            arguments_hash="abc",
        )
        assert res.result_json == '{"plans":[]}'
        assert mock.seen_meta[-1]["x-request-id"] == "req-tool"
        assert mock.seen_meta[-1]["authorization"].startswith("Bearer ")

        with pytest.raises(ToolClientError):
            await client.execute(
                request_id="req-bad",
                run_id="run-9",
                tool_name="plan_create",
                arguments_json="{}",
                idempotency_key="k",
                arguments_hash="h",
            )
    finally:
        reset_verified_claims(tok)
        await client.close()
        await srv.stop(grace=1)


async def test_health_http_server_live_and_ready_transitions() -> None:
    state = HealthState()
    srv = HealthHttpServer("127.0.0.1:0", state)
    await srv.start()
    try:
        base = f"http://127.0.0.1:{srv.bound_port}"
        async with httpx.AsyncClient() as client:
            live = await client.get(f"{base}/health/live")
            assert live.status_code == 200
            not_ready = await client.get(f"{base}/health/ready")
            assert not_ready.status_code == 503
            state.mark_ready({"grpc": "serving"})
            ready = await client.get(f"{base}/health/ready")
            assert ready.status_code == 200
            assert ready.json()["checks"]["grpc"] == "serving"
    finally:
        await srv.close()
