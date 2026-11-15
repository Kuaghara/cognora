from __future__ import annotations

import os


OCR_USE_DML = os.getenv("OCR_USE_DML", "false").strip().lower() in {"1", "true", "yes"}
ASR_MODEL_ID = os.getenv("ASR_MODEL_ID", "iic/SenseVoiceSmall")
ASR_MODEL_DIR = os.getenv("ASR_MODEL_DIR", "")
ASR_DEVICE = os.getenv("ASR_DEVICE", "cpu")
ASR_LANGUAGE = os.getenv("ASR_LANGUAGE", "auto")
MAX_UPLOAD_BYTES = int(os.getenv("MAX_UPLOAD_BYTES", str(20 * 1024 * 1024)))
