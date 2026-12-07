"""Unit tests for RapidOCR, MathOCR, SenseVoice adapters and post-lock deadline checks."""

from __future__ import annotations

import threading
import time
from pathlib import Path
from typing import Any

import numpy as np
import pytest
from app.inference import (
    AsrConfig,
    AsrRequest,
    EngineUnavailableError,
    FormulaBox,
    FormulaRegion,
    InferenceCancelledError,
    InferenceExecutionError,
    InferenceLimits,
    InferenceTimeoutError,
    MathOcrAdapter,
    OcrConfig,
    OcrLine,
    OcrPoint,
    OcrPolygon,
    OcrRequest,
    RapidOcrAdapter,
    SenseVoiceAdapter,
    TaskDeadline,
    build_asr_engine,
    build_ocr_engine,
)
from app.inference.math_layout import assemble_mixed_lines, mask_formula_regions, sanitize_latex

from tests.inference.conftest import make_png_bytes, make_wav_bytes


def test_operator_thread_cap_never_exceeds_configured_max() -> None:
    limits = InferenceLimits(worker_pool_max_workers=2, max_operator_threads=2)
    assert 1 <= limits.operator_threads() <= 2


def test_rapidocr_lazy_load_parses_lines_and_checks_deadline_after_lock() -> None:
    loads = 0
    calls = 0

    def fake_factory() -> Any:
        nonlocal loads
        loads += 1

        def _infer(_img: Any) -> tuple[list[Any], list[float]]:
            nonlocal calls
            calls += 1
            box = [[0, 0], [100, 0], [100, 20], [0, 20]]
            return ([[box, "2x + 3 = 7", 0.96]], [0.01])

        return _infer

    adapter = RapidOcrAdapter(
        cfg=OcrConfig(device="cpu"),
        limits=InferenceLimits(max_operator_threads=3),
        engine_factory=fake_factory,
        image_decoder=lambda raw: np.zeros((32, 64, 3), dtype=np.uint8) if raw else None,
    )
    assert adapter.available() is True
    assert loads == 0  # strictly lazy

    req = OcrRequest(request_id="r-1", image_bytes=make_png_bytes(32, 32), mime_type="image/png")
    res = adapter.recognize(req)
    assert loads == 1
    assert calls == 1
    assert res.text == "2x + 3 = 7"
    assert res.confidence == pytest.approx(0.96)
    assert len(res.lines) == 1

    # Expired deadline caught immediately after acquiring lock — engine NOT invoked.
    expired = TaskDeadline(deadline_monotonic=time.monotonic() - 1.0)
    with pytest.raises(InferenceTimeoutError):
        adapter.recognize(req, deadline=expired)
    assert calls == 1

    # Cancelled event caught immediately after acquiring lock — engine NOT invoked.
    cancel = threading.Event()
    cancel.set()
    with pytest.raises(InferenceCancelledError):
        adapter.recognize(req, deadline=TaskDeadline(cancel_event=cancel))
    assert calls == 1


def test_rapidocr_post_lock_deadline_expiry_while_waiting_on_lock() -> None:
    invoked = 0

    def fake_factory() -> Any:
        def _infer(_img: Any) -> list[Any]:
            nonlocal invoked
            invoked += 1
            return []

        return _infer

    adapter = RapidOcrAdapter(
        engine_factory=fake_factory,
        image_decoder=lambda _raw: np.zeros((16, 16, 3), dtype=np.uint8),
    )
    req = OcrRequest(request_id="r-lock", image_bytes=b"img", mime_type="image/png")
    deadline = TaskDeadline(deadline_monotonic=time.monotonic() + 0.05)

    # Hold adapter lock longer than deadline so worker passes pre-lock check, then fails post-lock.
    caught: list[Exception] = []
    with adapter._lock:

        def _worker() -> None:
            try:
                adapter.recognize(req, deadline=deadline)
            except Exception as exc:  # noqa: BLE001
                caught.append(exc)

        thread = threading.Thread(target=_worker)
        thread.start()
        time.sleep(0.1)
    thread.join(timeout=2.0)

    assert len(caught) == 1
    assert isinstance(caught[0], InferenceTimeoutError)
    assert invoked == 0


def test_rapidocr_rejects_malformed_engine_output() -> None:
    adapter = RapidOcrAdapter(
        engine_factory=lambda: lambda _img: [[None, "ok", 1.5]],
        image_decoder=lambda _raw: np.zeros((8, 8, 3), dtype=np.uint8),
    )
    req = OcrRequest(request_id="r-bad", image_bytes=b"img", mime_type="image/png")
    with pytest.raises(InferenceExecutionError, match="outside"):
        adapter.recognize(req)


def test_math_ocr_combines_formulas_and_falls_back_cleanly() -> None:
    base = RapidOcrAdapter(
        engine_factory=lambda: (
            lambda _img: [
                [[[0, 10], [40, 10], [40, 30], [0, 30]], "Solve", 0.95],
            ]
        ),
        image_decoder=lambda _raw: np.full((60, 160, 3), 255, dtype=np.uint8),
    )
    math_adapter = MathOcrAdapter(
        base_ocr=base,
        formula_detector=lambda _img: [FormulaBox(50, 8, 120, 32, "embedding", 0.92)],
        formula_recognizer=lambda _img, _box: (r"\frac{1}{2} x", 0.91),
        image_decoder=lambda _raw: np.full((60, 160, 3), 255, dtype=np.uint8),
        image_encoder=lambda _img: b"masked-png",
    )
    req = OcrRequest(request_id="m-1", image_bytes=b"img", mime_type="image/png")
    res = math_adapter.recognize(req)
    assert res.engine == "rapidocr+pix2text-onnx"
    assert res.text == r"Solve $\frac{1}{2} x$"

    # When math detector raises RuntimeError, falls back gracefully to RapidOCR.
    failing_math = MathOcrAdapter(
        base_ocr=base,
        formula_detector=lambda _img: (_ for _ in ()).throw(RuntimeError("onnx boom")),
        formula_recognizer=lambda _img, _box: ("x", 0.9),
        image_decoder=lambda _raw: np.full((60, 160, 3), 255, dtype=np.uint8),
    )
    fallback_res = failing_math.recognize(req)
    assert fallback_res.engine == "rapidocr"
    assert fallback_res.text == "Solve"


def test_math_layout_sanitizes_latex_masks_and_assembles_rows() -> None:
    assert sanitize_latex(r"$\mathbf{x}$") == "x"
    assert sanitize_latex(r"\frac {1} {2}") == r"\frac{1}{2}"
    assert sanitize_latex(" ".join(["\\frac"] * 20)) == ""

    img = np.full((40, 40, 3), 240, dtype=np.uint8)
    img[10:20, 10:20] = 0
    masked = mask_formula_regions(img, [FormulaBox(10, 10, 20, 20, "embedding", 0.9)])
    assert int(masked[15, 15, 0]) == 240

    text_line = OcrLine(
        text="A.",
        confidence=0.9,
        box=OcrPolygon(
            points=(
                OcrPoint(x=0, y=10),
                OcrPoint(x=20, y=10),
                OcrPoint(x=20, y=30),
                OcrPoint(x=0, y=30),
            )
        ),
    )
    formula = FormulaRegion(
        box=FormulaBox(25, 5, 80, 35, "embedding", 0.95), latex="x^2", confidence=0.95
    )
    joined, lines = assemble_mixed_lines([text_line], [formula])
    assert joined == "A. $x^2$"
    assert len(lines) == 1


def test_sensevoice_adapter_lazy_load_rich_text_postprocess_and_deadline(tmp_path: Path) -> None:
    model_dir = tmp_path / "SenseVoiceSmall"
    model_dir.mkdir()
    loaded_paths: list[str] = []
    generate_calls = 0

    class _FakeModel:
        def generate(self, **kwargs: Any) -> list[dict[str, Any]]:
            nonlocal generate_calls
            generate_calls += 1
            assert kwargs["language"] == "zh"
            return [
                {
                    "text": "<|zh|><|NEUTRAL|><|Speech|>春眠不觉晓",
                    "sentence_info": [
                        {"text": "春眠不觉晓", "start": 0, "end": 1200, "confidence": 0.94}
                    ],
                }
            ]

    def loader(path: str) -> _FakeModel:
        loaded_paths.append(path)
        return _FakeModel()

    adapter = SenseVoiceAdapter(
        cfg=AsrConfig(model_path=str(model_dir), language="zh"),
        limits=InferenceLimits(max_operator_threads=2),
        model_loader=loader,
    )
    assert adapter.available() is True
    assert len(loaded_paths) == 0

    req = AsrRequest(
        request_id="asr-1",
        audio_bytes=make_wav_bytes(1.2, sample_rate=16000),
        mime_type="audio/wav",
        language="zh",
    )
    res = adapter.transcribe(req)
    assert len(loaded_paths) == 1
    assert generate_calls == 1
    assert res.text == "春眠不觉晓"
    assert res.confidence == pytest.approx(0.94)
    assert len(res.segments) == 1

    # Expired deadline skips model.generate after lock.
    with pytest.raises(InferenceTimeoutError):
        adapter.transcribe(req, deadline=TaskDeadline(deadline_monotonic=time.monotonic() - 1.0))
    assert generate_calls == 1

    # Missing local model directory fails cleanly with UNAVAILABLE (never downloads).
    missing_adapter = SenseVoiceAdapter(cfg=AsrConfig(model_path=str(tmp_path / "nonexistent")))
    assert missing_adapter.available() is False
    with pytest.raises(EngineUnavailableError):
        missing_adapter.transcribe(req)


def test_engine_factories_select_expected_adapters(tmp_path: Path) -> None:
    limits = InferenceLimits(max_operator_threads=2)
    plain = build_ocr_engine(OcrConfig(math_model_dir=None), limits)
    assert isinstance(plain, RapidOcrAdapter)

    wrapped = build_ocr_engine(OcrConfig(math_model_dir=str(tmp_path)), limits)
    assert isinstance(wrapped, MathOcrAdapter)

    asr = build_asr_engine(AsrConfig(model_path=str(tmp_path)), limits)
    assert isinstance(asr, SenseVoiceAdapter)


def test_apply_torch_threads_caps_pytorch_runtime(monkeypatch: pytest.MonkeyPatch) -> None:
    import sys
    import types

    from app.inference.asr import _apply_torch_threads

    recorded: list[int] = []
    fake_torch = types.ModuleType("torch")
    fake_torch.set_num_threads = recorded.append  # type: ignore[attr-defined]
    monkeypatch.setitem(sys.modules, "torch", fake_torch)
    _apply_torch_threads(3)
    assert recorded == [3]


def test_sensevoice_post_lock_deadline_expiry_while_waiting_on_lock(tmp_path: Path) -> None:
    model_dir = tmp_path / "SenseVoiceSmall"
    model_dir.mkdir()
    invoked = 0

    class _FakeModel:
        def generate(self, **_kwargs: Any) -> list[dict[str, Any]]:
            nonlocal invoked
            invoked += 1
            return [{"text": "should not run"}]

    adapter = SenseVoiceAdapter(
        cfg=AsrConfig(model_path=str(model_dir)),
        model_loader=lambda _path: _FakeModel(),
    )
    req = AsrRequest(
        request_id="asr-lock",
        audio_bytes=make_wav_bytes(0.5, sample_rate=16000),
        mime_type="audio/wav",
    )
    deadline = TaskDeadline(deadline_monotonic=time.monotonic() + 0.05)
    caught: list[Exception] = []
    with adapter._lock:

        def _worker() -> None:
            try:
                adapter.transcribe(req, deadline=deadline)
            except Exception as exc:  # noqa: BLE001
                caught.append(exc)

        thread = threading.Thread(target=_worker)
        thread.start()
        time.sleep(0.1)
    thread.join(timeout=2.0)

    assert len(caught) == 1
    assert isinstance(caught[0], InferenceTimeoutError)
    assert invoked == 0


def test_sensevoice_available_is_cached_and_rich_postprocess_logs_warning(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
) -> None:
    import logging
    import sys
    import types

    from app.inference.asr import _clean_rich_text

    model_dir = tmp_path / "SenseVoiceSmall"
    model_dir.mkdir()
    adapter = SenseVoiceAdapter(
        cfg=AsrConfig(model_path=str(model_dir)),
        model_loader=lambda _path: object(),
    )

    def _forbid_fs(_self: Path) -> bool:
        raise AssertionError("available() must not hit filesystem after init")

    monkeypatch.setattr(Path, "is_dir", _forbid_fs)
    assert adapter.available() is True

    fake_funasr = types.ModuleType("funasr")
    fake_utils = types.ModuleType("funasr.utils")
    fake_post = types.ModuleType("funasr.utils.postprocess_utils")

    def _boom(_text: str) -> str:
        raise RuntimeError("postprocess failed")

    fake_post.rich_transcription_postprocess = _boom  # type: ignore[attr-defined]
    monkeypatch.setitem(sys.modules, "funasr", fake_funasr)
    monkeypatch.setitem(sys.modules, "funasr.utils", fake_utils)
    monkeypatch.setitem(sys.modules, "funasr.utils.postprocess_utils", fake_post)
    with caplog.at_level(logging.WARNING, logger="app.inference.asr"):
        cleaned = _clean_rich_text("<|zh|><|Speech|>静夜思")
    assert cleaned == "静夜思"
    assert any("funasr_rich_postprocess_failed" in rec.message for rec in caplog.records)
