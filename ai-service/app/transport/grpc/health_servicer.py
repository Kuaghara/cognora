"""Async gRPC HealthService servicer."""

from __future__ import annotations

from typing import Any

import grpc
from cognora.v1 import health_pb2, health_pb2_grpc

from app.health.state import HealthState


class HealthServicer(health_pb2_grpc.HealthServiceServicer):
    """Expose lightweight readiness check for Cognora internal gRPC."""

    def __init__(self, state: HealthState) -> None:
        self._state = state

    async def Check(
        self,
        request: health_pb2.CheckRequest,
        context: grpc.aio.ServicerContext[Any, Any],
    ) -> health_pb2.CheckResponse:
        """Return SERVING when HealthState is ready, else NOT_SERVING."""
        _ = context
        status = (
            health_pb2.HEALTH_STATUS_SERVING
            if self._state.ready
            else health_pb2.HEALTH_STATUS_NOT_SERVING
        )
        return health_pb2.CheckResponse(
            status=status,
            service=request.service or self._state.service_name,
        )
