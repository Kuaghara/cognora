"""gRPC server with health and M1-06 scaffold services enabled."""

from __future__ import annotations

import logging
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta

import grpc
from grpc_health.v1 import health, health_pb2, health_pb2_grpc

from app.transport.grpc.assistant_service import AssistantHarnessServicer
from app.transport.grpc.inference_service import InferenceServiceServicer
from app.transport.grpc.services import AssistantHarnessPingServicer
from zhijian.v1 import (
    assistant_harness_pb2_grpc,
    inference_pb2_grpc,
)

logger = logging.getLogger(__name__)
_GRPC_WORKERS = 32
_ASSISTANT_SERVICE_NAME = "zhijian.v1.AssistantHarnessService"
_INFERENCE_SERVICE_NAME = "zhijian.v1.InferenceService"


class GrpcHealthServer:
    def __init__(
        self,
        address: str,
        *,
        grace_period: timedelta,
        server_credentials: grpc.ServerCredentials | None = None,
        interceptors: tuple[grpc.ServerInterceptor, ...] = (),
        inference_servicer: InferenceServiceServicer | None = None,
        assistant_servicer: AssistantHarnessServicer | None = None,
    ) -> None:
        if grace_period.total_seconds() <= 0:
            raise ValueError("gRPC grace period must be greater than zero")
        self._address = address
        self._grace_period = grace_period
        self._server_credentials = server_credentials
        self._executor = ThreadPoolExecutor(
            max_workers=_GRPC_WORKERS,
            thread_name_prefix="ai-service-grpc",
        )
        self._server = grpc.server(self._executor, interceptors=interceptors)
        self._health = health.HealthServicer()
        health_pb2_grpc.add_HealthServicer_to_server(self._health, self._server)
        assistant_harness_pb2_grpc.add_AssistantHarnessServiceServicer_to_server(
            assistant_servicer or AssistantHarnessPingServicer(),
            self._server,
        )
        inference_pb2_grpc.add_InferenceServiceServicer_to_server(
            inference_servicer or InferenceServiceServicer(),
            self._server,
        )
        self._set_serving_status(health_pb2.HealthCheckResponse.NOT_SERVING)
        self._bound_port: int | None = None
        self._started = False

    @property
    def address(self) -> str:
        return self._address

    @property
    def bound_port(self) -> int:
        if self._bound_port is None:
            raise RuntimeError("gRPC server has not been started")
        return self._bound_port

    def start(self) -> None:
        if self._started:
            raise RuntimeError("gRPC server is already running")

        self._bound_port = (
            self._server.add_secure_port(self._address, self._server_credentials)
            if self._server_credentials is not None
            else self._server.add_insecure_port(self._address)
        )
        if self._bound_port == 0:
            raise RuntimeError(f"cannot bind gRPC server to {self._address}")

        self._server.start()
        self._started = True
        self._set_serving_status(health_pb2.HealthCheckResponse.SERVING)
        logger.info("grpc_started address=%s port=%s", self._address, self._bound_port)

    def set_not_serving(self) -> None:
        self._set_serving_status(health_pb2.HealthCheckResponse.NOT_SERVING)

    def _set_serving_status(self, status: int) -> None:
        for service_name in ("", _ASSISTANT_SERVICE_NAME, _INFERENCE_SERVICE_NAME):
            self._health.set(service_name, status)

    def stop(self, grace_period: timedelta | None = None) -> None:
        grace = self._grace_period if grace_period is None else grace_period
        if grace.total_seconds() < 0:
            raise ValueError("gRPC grace period cannot be negative")

        if self._started:
            self.set_not_serving()
            stopped = self._server.stop(grace.total_seconds())
            stopped.wait(timeout=grace.total_seconds() + 5)
            self._started = False
            logger.info("grpc_stopped")
        self._executor.shutdown(wait=True, cancel_futures=True)
