from __future__ import annotations

import asyncio
import socket
from concurrent import futures

import grpc
import pytest
from app.clients import BusinessToolClient

from zhijian.v1 import business_tool_pb2, business_tool_pb2_grpc, inference_pb2


class _BusinessToolPingServicer(business_tool_pb2_grpc.BusinessToolServiceServicer):
    def __init__(self) -> None:
        self.request = None

    def PingBusinessTool(self, request, context):  # noqa: N802
        return business_tool_pb2.PingBusinessToolResponse(
            request_id=request.request_id,
            service="business-api",
            status="ok",
        )

    def ExecuteBusinessTool(self, request, context):  # noqa: N802
        self.request = request
        return business_tool_pb2.ExecuteBusinessToolResponse(
            request_id=request.request_id,
            result_json='{"ok":true}',
        )


def test_business_tool_client_calls_local_server() -> None:
    server = grpc.server(futures.ThreadPoolExecutor(max_workers=2))
    business_tool_pb2_grpc.add_BusinessToolServiceServicer_to_server(
        _BusinessToolPingServicer(),
        server,
    )
    port = server.add_insecure_port("127.0.0.1:0")
    server.start()
    client = BusinessToolClient(f"127.0.0.1:{port}")

    try:
        response = client.ping("python-business-tool", timeout=2)
        assert response.request_id == "python-business-tool"
        assert response.service == "business-api"
        assert response.status == "ok"
    finally:
        client.close()
        server.stop(0).wait(timeout=2)


def test_business_tool_client_reports_unavailable_service() -> None:
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    sock.close()

    client = BusinessToolClient(f"127.0.0.1:{port}")
    try:
        with pytest.raises(grpc.RpcError) as error:
            client.ping("python-unavailable", timeout=0.2)
    finally:
        client.close()

    assert error.value.code() in {grpc.StatusCode.UNAVAILABLE, grpc.StatusCode.DEADLINE_EXCEEDED}


def test_business_tool_client_propagates_approval_sequence() -> None:
    servicer = _BusinessToolPingServicer()
    server = grpc.server(futures.ThreadPoolExecutor(max_workers=2))
    business_tool_pb2_grpc.add_BusinessToolServiceServicer_to_server(servicer, server)
    port = server.add_insecure_port("127.0.0.1:0")
    server.start()
    client = BusinessToolClient(f"127.0.0.1:{port}")
    try:
        response = client.execute(
            request_id="approved-tool",
            tool_name="plan_create",
            arguments_json='{"draft":{}}',
            lease=inference_pb2.RunLease(
                run_id="run-1",
                lease_id="lease-1",
                lease_generation=1,
                user_id="user-1",
                space_id="space-1",
                conversation_id="conversation-1",
            ),
            approval_sequence=7,
            idempotency_key="tool:" + "a" * 64,
            arguments_hash="b" * 64,
            timeout=2,
        )
        assert response.result_json == '{"ok":true}'
        assert servicer.request is not None
        assert servicer.request.approval_sequence == 7
        assert servicer.request.idempotency_key == "tool:" + "a" * 64
        assert servicer.request.arguments_hash == "b" * 64
    finally:
        client.close()
        server.stop(0).wait(timeout=2)


def test_business_tool_client_async_execute_calls_local_server() -> None:
    servicer = _BusinessToolPingServicer()
    server = grpc.server(futures.ThreadPoolExecutor(max_workers=2))
    business_tool_pb2_grpc.add_BusinessToolServiceServicer_to_server(servicer, server)
    port = server.add_insecure_port("127.0.0.1:0")
    server.start()
    client = BusinessToolClient(f"127.0.0.1:{port}")

    async def scenario():
        return await client.execute_async(
            request_id="async-tool",
            tool_name="plan_query",
            arguments_json='{"range":"THIS_WEEK"}',
            lease=inference_pb2.RunLease(
                run_id="run-1",
                lease_id="lease-1",
                lease_generation=1,
                user_id="user-1",
                space_id="space-1",
                conversation_id="conversation-1",
            ),
            idempotency_key="tool:" + "c" * 64,
            arguments_hash="d" * 64,
            rpc_timeout=2,
        )

    try:
        response = asyncio.run(scenario())
        assert response.result_json == '{"ok":true}'
        assert servicer.request is not None
        assert servicer.request.idempotency_key == "tool:" + "c" * 64
        assert servicer.request.arguments_hash == "d" * 64
    finally:
        client.close()
        server.stop(0).wait(timeout=2)
