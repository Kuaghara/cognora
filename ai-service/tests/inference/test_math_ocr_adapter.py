from __future__ import annotations

import numpy as np
import pytest
from app.inference.ocr.math_ocr import (
    FormulaBox,
    FormulaRegion,
    MathOcrAdapter,
    assemble_mixed_ocr_lines,
    format_formula_span,
    mask_formula_regions,
    sanitize_latex,
)
from app.inference.ocr.rapidocr import RapidOcrAdapter
from app.inference.schemas import OcrLine, OcrPoint, OcrPolygon, OcrRequest


def _poly(x1: float, y1: float, x2: float, y2: float) -> OcrPolygon:
    return OcrPolygon(
        points=(
            OcrPoint(x=x1, y=y1),
            OcrPoint(x=x2, y=y1),
            OcrPoint(x=x2, y=y2),
            OcrPoint(x=x1, y=y2),
        )
    )


def test_assemble_mixed_ocr_lines_clusters_tall_fraction_with_short_option() -> None:
    text_lines = [
        OcrLine(text="下列实数中，属于无理数的是()", confidence=0.98, box=_poly(10, 10, 320, 40)),
        OcrLine(text="A. 0", confidence=0.99, box=_poly(10, 62, 70, 90)),
        OcrLine(text="B.", confidence=0.97, box=_poly(100, 62, 128, 90)),
        OcrLine(text="C.", confidence=0.97, box=_poly(10, 130, 38, 158)),
        OcrLine(text="D. -3.14", confidence=0.99, box=_poly(110, 130, 210, 158)),
    ]
    formulas = [
        FormulaRegion(
            box=FormulaBox(x1=132, y1=46, x2=168, y2=106, kind="embedding", confidence=0.94),
            latex=r"\frac{1}{3}",
            confidence=0.94,
        ),
        FormulaRegion(
            box=FormulaBox(x1=44, y1=122, x2=90, y2=162, kind="embedding", confidence=0.95),
            latex=r"\sqrt{2}",
            confidence=0.95,
        ),
    ]

    full_text, merged = assemble_mixed_ocr_lines(text_lines, formulas)
    assert len(merged) == 3
    assert merged[0].text == "下列实数中，属于无理数的是()"
    assert merged[1].text == r"A. 0 B. $\frac{1}{3}$"
    assert merged[2].text == r"C. $\sqrt{2}$ D. -3.14"
    assert full_text == "\n".join(line.text for line in merged)


def test_mask_formula_regions_uses_outer_border_median_color() -> None:
    image = np.full((60, 80, 3), 220, dtype=np.uint8)
    image[20:40, 30:50] = 10  # dark formula pixels inside box
    masked = mask_formula_regions(
        image,
        [FormulaBox(x1=30, y1=20, x2=50, y2=40, kind="embedding", confidence=0.9)],
    )
    assert np.all(masked[20:40, 30:50] == 220)
    # Original image must remain untouched.
    assert np.all(image[20:40, 30:50] == 10)


def test_sanitize_and_format_formula_span() -> None:
    assert sanitize_latex(r"  $\frac{1}{3}$  ") == r"\frac{1}{3}"
    assert sanitize_latex(r"\mathbf{c}") == "c"
    assert sanitize_latex(r"\sqrt{2 ~}") == r"\sqrt{2}"
    # Repetition hallucination rejected.
    assert sanitize_latex(" ".join([r"\frac"] * 20)) == ""
    assert format_formula_span("c", "isolated") == "c"
    assert format_formula_span("-3.14", "embedding") == "-3.14"
    assert format_formula_span(r"\frac{1}{3}", "embedding") == r"$\frac{1}{3}$"
    assert format_formula_span("x^2 + 1 = 0", "isolated") == "$$x^2 + 1 = 0$$"


@pytest.mark.anyio
async def test_math_ocr_adapter_masks_and_merges_with_rapidocr() -> None:
    captured_masked: list[np.ndarray] = []

    def fake_rapidocr(image: np.ndarray):
        captured_masked.append(image)
        return (
            [
                ([[10, 20], [50, 20], [50, 44], [10, 44]], "若", 0.99),
                ([[130, 20], [240, 20], [240, 44], [130, 44]], "，则值为()", 0.98),
            ],
            0.01,
        )

    base = RapidOcrAdapter(
        engine_factory=lambda: fake_rapidocr,
        image_decoder=lambda raw: np.frombuffer(raw, dtype=np.uint8).reshape((60, 260, 3)).copy(),
    )
    source = np.full((60, 260, 3), 240, dtype=np.uint8)
    source[16:48, 56:124] = 0

    adapter = MathOcrAdapter(
        base_ocr=base,
        formula_detector=lambda _img: [
            FormulaBox(x1=56, y1=16, x2=124, y2=48, kind="embedding", confidence=0.93)
        ],
        formula_recognizer=lambda _img, _box: (r"x^2 + 1 = 0", 0.91),
        image_decoder=lambda _raw: source.copy(),
        image_encoder=lambda img: img.tobytes(),
    )

    response = await adapter.recognize(
        OcrRequest(request_id="req-math-1", image_bytes=b"fake", mime_type="image/png")
    )

    assert response.engine == "rapidocr+pix2text-onnx"
    assert response.text == "若 $x^2 + 1 = 0$ ，则值为()"
    assert len(captured_masked) == 1
    assert np.all(captured_masked[0][16:48, 56:124] == 240)


@pytest.mark.anyio
async def test_math_ocr_adapter_falls_back_to_rapidocr_without_models() -> None:
    fake_rows = ([[[[0, 0], [10, 0], [10, 10], [0, 10]], "纯文本", 0.95]], 0.01)
    base = RapidOcrAdapter(
        engine_factory=lambda: (lambda _img: fake_rows),
        image_decoder=lambda _raw: np.zeros((20, 20, 3), dtype=np.uint8),
    )
    adapter = MathOcrAdapter(base_ocr=base, model_dir=None)
    response = await adapter.recognize(
        OcrRequest(request_id="req-plain-1", image_bytes=b"fake", mime_type="image/png")
    )
    assert response.engine == "rapidocr"
    assert response.text == "纯文本"
