from __future__ import annotations

from datetime import timedelta
from pathlib import Path

from app.config import load_settings
from app.runtime import ServiceRuntime

REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
CONFIG_PATH = REPOSITORY_ROOT / "config" / "app.yaml"


def test_runtime_starts_health_services_and_stops_cleanly() -> None:
    settings = load_settings(config_path=CONFIG_PATH, profile="local", environ={})
    ai_service = settings.ai_service.model_copy(
        update={
            "grpc_addr": "127.0.0.1:0",
            "health_addr": "127.0.0.1:0",
        }
    )
    runtime_settings = settings.model_copy(
        update={
            "ai_service": ai_service,
            "shared": settings.shared.model_copy(
                update={
                    "request_timeout": timedelta(seconds=1),
                    "internal_auth": settings.shared.internal_auth.model_copy(
                        update={"mtls_enabled": False}
                    ),
                }
            ),
        }
    )
    runtime = ServiceRuntime(runtime_settings)

    runtime.start()
    assert runtime.business_tool_client.address == "127.0.0.1:9092"
    runtime.stop()
