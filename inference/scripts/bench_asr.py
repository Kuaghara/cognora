from __future__ import annotations

import argparse
import json
from pathlib import Path

from app.engines import asr_engine

ROOT = Path(__file__).resolve().parents[1]
SAMPLES = ROOT / "samples"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("audio", nargs="?", default=str(SAMPLES / "recite_zh.wav"))
    parser.add_argument("--output", default=str(SAMPLES / "sensevoice_result.json"))
    args = parser.parse_args()
    audio = Path(args.audio)
    result = asr_engine.transcribe(audio.read_bytes(), audio.suffix)
    output = Path(args.output)
    output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
