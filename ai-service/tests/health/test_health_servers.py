from __future__ import annotations

import json
from datetime import timedelta
from urllib.error import HTTPError
from urllib.request import urlopen

import grpc
from app.health import HealthHttpServer, HealthState
from app.transport.grpc import GrpcHealthServer
from grpc_health.v1 import health_pb2, health_pb2_grpc

from zhijian.v1 import (
    assistant_harness_pb2,
    assistant_harness_pb2_grpc,
    inference_pb2,
    inference_pb2_grpc,
)


def _http_get(url: str) -> tuple[int, dict[str, object]]:
    try:
        with urlopen(url, timeout=2) as response:
            return response.status, json.loads(response.read())
    except HTTPError as exc:
        return exc.code, json.loads(exc.read())


def test_http_health_tracks_ready_and_draining_states() -> None:
    state = HealthState()
    server = HealthHttpServer("127.0.0.1:0", state)
    server.start()
    base_url = f"http://{server.address}"

    try:
        live_status, live_payload = _http_get(f"{base_url}/health/live")
        ready_status, ready_payload = _http_get(f"{base_url}/health/ready")

        assert live_status == 200
        assert live_payload["status"] == "ok"
        assert ready_status == 503
        assert ready_payload["status"] == "not_ready"

        state.mark_ready()
        ready_status, ready_payload = _http_get(f"{base_url}/health/ready")
        assert ready_status == 200
        assert ready_payload["checks"] == {"process": "up", "ready": "up"}

        state.begin_shutdown()
        live_status, live_payload = _http_get(f"{base_url}/health/live")
        ready_status, ready_payload = _http_get(f"{base_url}/health")
        assert live_status == 503
        assert live_payload["status"] == "draining"
        assert ready_status == 503
        assert ready_payload["status"] == "not_ready"
    finally:
        server.stop()


def test_http_health_unknown_path_returns_not_found() -> None:
    server = HealthHttpServer("127.0.0.1:0", HealthState())
    server.start()

    try:
        status, payload = _http_get(f"http://{server.address}/missing")
        assert status == 404
        assert payload["status"] == "not_found"
    finally:
        server.stop()


def test_standard_grpc_health_service_reports_serving() -> None:
    server = GrpcHealthServer("127.0.0.1:0", grace_period=timedelta(seconds=1))
    server.start()
    channel = grpc.insecure_channel(f"127.0.0.1:{server.bound_port}")

    try:
        health_stub = health_pb2_grpc.HealthStub(channel)
        for service_name in (
            "",
            "zhijian.v1.AssistantHarnessService",
            "zhijian.v1.InferenceService",
        ):
            response = health_stub.Check(
                health_pb2.HealthCheckRequest(service=service_name),
                timeout=2,
            )
            assert response.status == health_pb2.HealthCheckResponse.SERVING

        assistant_response = assistant_harness_pb2_grpc.AssistantHarnessServiceStub(
            channel
        ).PingAssistantHarness(
            assistant_harness_pb2.PingAssistantHarnessRequest(request_id="python-assistant"),
            timeout=2,
        )
        assert assistant_response.request_id == "python-assistant"
        assert assistant_response.service == "ai-service"
        assert assistant_response.status == "ok"

        inference_response = inference_pb2_grpc.InferenceServiceStub(channel).PingInference(
            inference_pb2.PingInferenceRequest(request_id="python-inference"),
            timeout=2,
        )
        assert inference_response.request_id == "python-inference"
        assert inference_response.service == "ai-service"
        assert inference_response.status == "ok"

        server.set_not_serving()
        response = health_stub.Check(
            health_pb2.HealthCheckRequest(service="zhijian.v1.AssistantHarnessService"),
            timeout=2,
        )
        assert response.status == health_pb2.HealthCheckResponse.NOT_SERVING
    finally:
        channel.close()
        server.stop(timedelta(seconds=0.1))
