FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1
ENV PYTHONUNBUFFERED=1
ENV MODELSCOPE_CACHE=/models/modelscope
ENV HF_HOME=/models/huggingface
ENV ASR_MODEL_ID=iic/SenseVoiceSmall
ENV ASR_DEVICE=cpu

WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg libsndfile1 \
    && rm -rf /var/lib/apt/lists/*

COPY requirements-base.txt requirements-ocr.txt requirements-asr.txt ./
RUN pip install --no-cache-dir --index-url https://download.pytorch.org/whl/cpu torch==2.9.1 torchaudio==2.9.1 \
    && pip install --no-cache-dir -r requirements-ocr.txt -r requirements-asr.txt

COPY app ./app
COPY scripts ./scripts
COPY samples/.gitkeep ./samples/.gitkeep

EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
