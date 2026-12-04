"""Pure geometry, masking, LaTeX sanitization, and row-assembly helpers for MathOCR."""

from __future__ import annotations

import itertools
import math
import re
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any

from .models import OcrLine, OcrPoint, OcrPolygon

_MASK_BORDER_PX = 2
_PLAIN_TOKEN_RE = re.compile(r"^[A-Za-z0-9.,:;=+\-()\uff08\uff09\s]{1,12}$")
_LATEX_CMD_RE = re.compile(r"\\|[\\^_{}]")
_FONT_WRAP_RE = re.compile(r"^\\(?:mathbf|mathrm|mathit|text|boldsymbol|rm|bf)\{([^{}]+)\}$")


@dataclass(frozen=True, slots=True)
class FormulaBox:
    """Detected formula bounding box from MFD."""

    x1: float
    y1: float
    x2: float
    y2: float
    kind: str
    confidence: float


@dataclass(frozen=True, slots=True)
class FormulaRegion:
    """Recognized LaTeX formula anchored to its source bounding box."""

    box: FormulaBox
    latex: str
    confidence: float


@dataclass(frozen=True, slots=True)
class _LayoutSpan:
    x1: float
    y1: float
    x2: float
    y2: float
    text: str
    confidence: float
    kind: str

    @property
    def height(self) -> float:
        return max(1.0, self.y2 - self.y1)

    @property
    def y_center(self) -> float:
        return (self.y1 + self.y2) * 0.5


def mask_formula_regions(image: Any, boxes: Sequence[FormulaBox]) -> Any:
    """Paint formula boxes with the median color of each box's outer 2px border."""
    masked = image.copy()
    img_h, img_w = masked.shape[:2]
    for box in boxes:
        x1 = max(0, min(img_w - 1, math.floor(box.x1)))
        y1 = max(0, min(img_h - 1, math.floor(box.y1)))
        x2 = max(x1 + 1, min(img_w, math.ceil(box.x2)))
        y2 = max(y1 + 1, min(img_h, math.ceil(box.y2)))
        fill = _ring_fill_color(masked, (x1, y1, x2, y2), (img_w, img_h))
        masked[y1:y2, x1:x2] = fill
    return masked


def _ring_fill_color(
    img: Any,
    rect: tuple[int, int, int, int],
    dims: tuple[int, int],
) -> Any:
    import numpy as np

    x1, y1, x2, y2 = rect
    img_w, img_h = dims
    bx1 = max(0, x1 - _MASK_BORDER_PX)
    by1 = max(0, y1 - _MASK_BORDER_PX)
    bx2 = min(img_w, x2 + _MASK_BORDER_PX)
    by2 = min(img_h, y2 + _MASK_BORDER_PX)
    ch = img.shape[2]
    rings = []
    if by1 < y1:
        rings.append(img[by1:y1, bx1:bx2].reshape(-1, ch))
    if y2 < by2:
        rings.append(img[y2:by2, bx1:bx2].reshape(-1, ch))
    if bx1 < x1:
        rings.append(img[y1:y2, bx1:x1].reshape(-1, ch))
    if x2 < bx2:
        rings.append(img[y1:y2, x2:bx2].reshape(-1, ch))
    if rings:
        return np.median(np.concatenate(rings, axis=0), axis=0).astype(img.dtype)
    return np.full((ch,), 255, dtype=img.dtype)


def sanitize_latex(raw: str) -> str:
    """Normalize recognized LaTeX and reject autoregressive repetition hallucinations."""
    text = raw.strip().strip("$").strip().replace("~", " ")
    if not text:
        return ""
    text = re.sub(r"\s+", " ", text)
    text = re.sub(r"\\[,;:!]\s*", "", text)
    text = re.sub(r"\\([A-Za-z]+)\s+\{", r"\\\1{", text)
    text = re.sub(r"\}\s+\{", "}{", text)
    text = re.sub(r"\{\s+", "{", text)
    text = re.sub(r"\s+\}", "}", text)
    while True:
        unwrapped = _FONT_WRAP_RE.sub(r"\1", text)
        if unwrapped == text:
            break
        text = unwrapped.strip()
    if not text or len(text) > 512 or _has_repeat_loop(text):
        return ""
    return text


def _has_repeat_loop(text: str) -> bool:
    tokens = text.split(" ")
    if len(tokens) < 16:
        return False
    for win in (1, 2, 3, 4):
        repeats = 1
        for idx in range(win, len(tokens), win):
            if tokens[idx : idx + win] == tokens[idx - win : idx]:
                repeats += 1
                if repeats >= 5:
                    return True
            else:
                repeats = 1
    return False


def format_formula_span(latex: str, kind: str) -> str:
    """Wrap math expressions in LaTeX delimiters while leaving plain tokens bare."""
    if _PLAIN_TOKEN_RE.match(latex) and not _LATEX_CMD_RE.search(latex):
        return latex
    return f"$${latex}$$" if kind == "isolated" else f"${latex}$"


def assemble_mixed_lines(
    text_lines: Sequence[OcrLine],
    formulas: Sequence[FormulaRegion],
) -> tuple[str, list[OcrLine]]:
    """Merge text and formula spans into reading-order rows via vertical overlap."""
    spans = _collect_spans(text_lines, formulas)
    if not spans:
        return "", []
    spans.sort(key=lambda item: (item.y_center, item.x1))
    rows = _cluster_rows(spans)
    rows.sort(key=lambda row: sum(item.y_center for item in row) / len(row))
    merged = [_merge_row(row) for row in rows]
    return "\n".join(line.text for line in merged), merged


def _collect_spans(
    text_lines: Sequence[OcrLine],
    formulas: Sequence[FormulaRegion],
) -> list[_LayoutSpan]:
    spans: list[_LayoutSpan] = []
    for line in text_lines:
        clean = line.text.strip()
        if not clean:
            continue
        x1, y1, x2, y2 = _bbox_from_poly(line.box)
        spans.append(_LayoutSpan(x1, y1, x2, y2, clean, line.confidence, "text"))
    for region in formulas:
        formatted = format_formula_span(region.latex, region.box.kind)
        box = region.box
        spans.append(
            _LayoutSpan(box.x1, box.y1, box.x2, box.y2, formatted, region.confidence, box.kind)
        )
    return spans


def _cluster_rows(spans: Sequence[_LayoutSpan]) -> list[list[_LayoutSpan]]:
    rows: list[list[_LayoutSpan]] = []
    for span in spans:
        if span.kind == "isolated":
            rows.append([span])
            continue
        best_row: list[_LayoutSpan] | None = None
        best_score = 0.0
        for row in rows:
            if any(member.kind == "isolated" for member in row):
                continue
            score = _row_affinity(row, span)
            if score > best_score:
                best_score = score
                best_row = row
        if best_row is not None:
            best_row.append(span)
        else:
            rows.append([span])
    return rows


def _merge_row(row: list[_LayoutSpan]) -> OcrLine:
    row.sort(key=lambda item: item.x1)
    joined = _join_spans(row)
    avg_conf = sum(item.confidence for item in row) / len(row)
    rx1 = min(item.x1 for item in row)
    ry1 = min(item.y1 for item in row)
    rx2 = max(item.x2 for item in row)
    ry2 = max(item.y2 for item in row)
    poly = OcrPolygon(
        points=(
            OcrPoint(x=rx1, y=ry1),
            OcrPoint(x=rx2, y=ry1),
            OcrPoint(x=rx2, y=ry2),
            OcrPoint(x=rx1, y=ry2),
        )
    )
    return OcrLine(text=joined, confidence=max(0.0, min(1.0, avg_conf)), box=poly)


def _row_affinity(row: Sequence[_LayoutSpan], cand: _LayoutSpan) -> float:
    ry1 = min(item.y1 for item in row)
    ry2 = max(item.y2 for item in row)
    row_h = max(1.0, ry2 - ry1)
    overlap = max(0.0, min(ry2, cand.y2) - max(ry1, cand.y1))
    ratio = overlap / min(row_h, cand.height)
    if ratio >= 0.45:
        return ratio
    row_mid = (ry1 + ry2) * 0.5
    if overlap > 0 and (ry1 <= cand.y_center <= ry2 or cand.y1 <= row_mid <= cand.y2):
        return max(ratio, 0.45)
    return 0.0


def _join_spans(row: Sequence[_LayoutSpan]) -> str:
    if not row:
        return ""
    parts = [row[0].text]
    for prev, curr in itertools.pairwise(row):
        gap = curr.x1 - prev.x2
        avg_h = (prev.height + curr.height) * 0.5
        ascii_adj = _ends_ascii(prev.text) and _starts_ascii(curr.text)
        if gap > avg_h * 0.45 or prev.kind != curr.kind or ascii_adj:
            parts.append(" ")
        parts.append(curr.text)
    return "".join(parts).strip()


def _ends_ascii(text: str) -> bool:
    return bool(text) and text[-1].isascii() and not text[-1].isspace()


def _starts_ascii(text: str) -> bool:
    return bool(text) and text[0].isascii() and not text[0].isspace()


def _bbox_from_poly(poly: OcrPolygon | None) -> tuple[float, float, float, float]:
    if poly is None or not poly.points:
        return (0.0, 0.0, 1.0, 1.0)
    xs = [pt.x for pt in poly.points]
    ys = [pt.y for pt in poly.points]
    return (min(xs), min(ys), max(xs), max(ys))


def nms_boxes(boxes: list[FormulaBox], iou_limit: float) -> list[FormulaBox]:
    """Suppress overlapping formula detections with greedy NMS."""
    if len(boxes) <= 1:
        return boxes
    ordered = sorted(boxes, key=lambda b: b.confidence, reverse=True)
    kept: list[FormulaBox] = []
    for cand in ordered:
        if all(_box_iou(cand, existing) < iou_limit for existing in kept):
            kept.append(cand)
    return kept


def _box_iou(box_a: FormulaBox, box_b: FormulaBox) -> float:
    iw = max(0.0, min(box_a.x2, box_b.x2) - max(box_a.x1, box_b.x1))
    ih = max(0.0, min(box_a.y2, box_b.y2) - max(box_a.y1, box_b.y1))
    inter = iw * ih
    if inter <= 0.0:
        return 0.0
    area_a = max(0.0, (box_a.x2 - box_a.x1) * (box_a.y2 - box_a.y1))
    area_b = max(0.0, (box_b.x2 - box_b.x1) * (box_b.y2 - box_b.y1))
    union = area_a + area_b - inter
    return inter / union if union > 0.0 else 0.0
