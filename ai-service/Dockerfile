FROM python:3.12-slim

ENV APP_PROFILE=docker \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

RUN addgroup --system app && adduser --system --ingroup app app

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg libgl1 libglib2.0-0 libgomp1 libsndfile1 \
    && rm -rf /var/lib/apt/lists/*

RUN pip install --no-cache-dir "uv>=0.5,<1.0"

WORKDIR /app

COPY --chown=app:app ai-service/pyproject.toml ai-service/uv.lock ./
COPY api/proto/gen/python /api/proto/gen/python
RUN uv sync --no-dev --extra inference --no-install-project

COPY --chown=app:app ai-service/app ./app
COPY --chown=app:app ai-service/migrations ./migrations

ENV PATH="/app/.venv/bin:$PATH"

USER app

HEALTHCHECK --interval=10s --timeout=5s --start-period=10s --retries=3 \
    CMD ["python", "-m", "app.health.check"]

CMD ["python", "-m", "app.main"]
