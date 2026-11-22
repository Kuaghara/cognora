from __future__ import annotations

import asyncio
import importlib.util
from pathlib import Path
from typing import Any

import pytest
from app.inference import AsrRequest, EngineUnavailableError, SenseVoiceAdapter
from app.inference.asr import funasr as funasr_module


def _request() -> AsrRequest:
    return AsrRequest(request_id="asr", audio_bytes=b"fake-audio", mime_type="audio/wav")


class _FakeModel:
    def generate(self, **_kwargs: Any) -> list[dict[str, Any]]:
        return [
            {
                "text": "你好",
                "sentence_info": [
                    {"text": "你好", "start": 0, "end": 600, "confidence": 0.82},
                ],
            }
        ]


def test_funasr_reports_missing_optional_dependencies(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
) -> None:
    monkeypatch.setattr(importlib.util, "find_spec", lambda _name: None)
    adapter = SenseVoiceAdapter(model_path=tmp_path)

    assert adapter.available() is False
    with pytest.raises(EngineUnavailableError, match="dependencies are missing"):
        asyncio.run(adapter.transcribe(_request()))


def test_funasr_disables_implicit_model_download(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(importlib.util, "find_spec", lambda _name: object())
    adapter = SenseVoiceAdapter()

    with pytest.raises(EngineUnavailableError, match="automatic downloads are disabled"):
        asyncio.run(adapter.transcribe(_request()))


def test_funasr_maps_fake_model_result(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
) -> None:
    monkeypatch.setattr(funasr_module, "_audio_duration_ms", lambda _path: 600.0)
    adapter = SenseVoiceAdapter(
        model_path=tmp_path,
        model_loader=lambda _path: _FakeModel(),
    )

    response = asyncio.run(adapter.transcribe(_request()))

    assert response.text == "你好"
    assert response.confidence == 0.82
    assert response.segments[0].start_ms == 0
    assert response.segments[0].end_ms == 600
    assert response.empty is False
