from __future__ import annotations

import importlib.util
from pathlib import Path

from fastapi import FastAPI, File, HTTPException, UploadFile
from fastapi.concurrency import run_in_threadpool

from .engines import EngineUnavailableError, asr_engine, ocr_engine
from .settings import MAX_UPLOAD_BYTES, OCR_USE_DML

app = FastAPI(title="ZhiJian Inference POC", version="0.1.0")


async def _read_limited(file: UploadFile, limit: int = MAX_UPLOAD_BYTES) -> bytes:
    data = await file.read()
    if len(data) > limit:
        raise HTTPException(status_code=413, detail=f"file exceeds {limit} bytes")
    return data


@app.get("/health")
async def health() -> dict:
    return {
        "status": "ok",
        "ocr": {
            "available": ocr_engine.available(),
            "loaded": ocr_engine.loaded(),
            "engine": "rapidocr_onnxruntime",
            "directMlRequested": OCR_USE_DML,
        },
        "asr": {
            "available": asr_engine.available(),
            "loaded": asr_engine.loaded(),
            "engine": "funasr",
            "model": "iic/SenseVoiceSmall",
        },
    }


@app.post("/v1/ocr")
async def ocr(file: UploadFile = File(...)) -> dict:
    data = await _read_limited(file)
    try:
        return await run_in_threadpool(ocr_engine.recognize, data)
    except EngineUnavailableError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.post("/v1/asr")
async def asr(file: UploadFile = File(...)) -> dict:
    data = await _read_limited(file)
    suffix = Path(file.filename or "audio.wav").suffix
    try:
        return await run_in_threadpool(asr_engine.transcribe, data, suffix)
    except EngineUnavailableError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"ASR failed: {exc}") from exc
