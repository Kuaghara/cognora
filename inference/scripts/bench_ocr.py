from __future__ import annotations

import json
from pathlib import Path

from app.engines import ocr_engine

SAMPLES = Path(__file__).resolve().parents[1] / "samples"
OUTPUT = SAMPLES / "rapidocr_results.json"


def main() -> None:
    results = []
    for path in sorted(SAMPLES.glob("exam_*.png")):
        results.append({"file": path.name, **ocr_engine.recognize(path.read_bytes())})
    OUTPUT.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"wrote {OUTPUT}")
    for item in results:
        print(
            f"{item['file']}: {item['elapsedMs']} ms, "
            f"{item['lineCount']} lines, min={item['minimumScore']}"
        )


if __name__ == "__main__":
    main()
