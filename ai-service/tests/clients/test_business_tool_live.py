from __future__ import annotations

import os

import pytest
from app.clients import BusinessToolClient


def test_business_tool_client_calls_configured_service() -> None:
    address = os.getenv("BUSINESS_API_GRPC_URL")
    if not address:
        pytest.skip("BUSINESS_API_GRPC_URL is not set")

    client = BusinessToolClient(address)
    try:
        response = client.ping("python-live-business-tool", timeout=3)
        assert response.request_id == "python-live-business-tool"
        assert response.service == "business-api"
        assert response.status == "ok"
    finally:
        client.close()
