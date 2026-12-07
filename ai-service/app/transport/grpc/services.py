"""Minimal Ping servicers for the M1-06 gRPC scaffold."""

from __future__ import annotations

from uuid import uuid4

import grpc

from zhijian.v1 import (
    assistant_harness_pb2,
    assistant_harness_pb2_grpc,
    inference_pb2,
    inference_pb2_grpc,
)


def _request_id(request_id: str, context: grpc.ServicerContext) -> str:
    if request_id:
        return request_id
    metadata = dict(context.invocation_metadata())
    return metadata.get("x-request-id") or uuid4().hex


class AssistantHarnessPingServicer(assistant_harness_pb2_grpc.AssistantHarnessServiceServicer):
    def PingAssistantHarness(self, request, context):  # noqa: N802
        return assistant_harness_pb2.PingAssistantHarnessResponse(
            request_id=_request_id(request.request_id, context),
            service="ai-service",
            status="ok",
        )


class InferencePingServicer(inference_pb2_grpc.InferenceServiceServicer):
    def PingInference(self, request, context):  # noqa: N802
        return inference_pb2.PingInferenceResponse(
            request_id=_request_id(request.request_id, context),
            service="ai-service",
            status="ok",
        )
