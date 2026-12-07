FROM python:3.12-slim

ARG UV_INDEX_URL=https://pypi.tuna.tsinghua.edu.cn/simple
ENV UV_HTTP_TIMEOUT=180

ENV APP_PROFILE=docker \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

RUN addgroup --system app && adduser --system --ingroup app app

RUN sed -i 's|http://deb.debian.org|https://mirrors.tuna.tsinghua.edu.cn|g; s|http://security.debian.org|https://mirrors.tuna.tsinghua.edu.cn|g' /etc/apt/sources.list.d/debian.sources \
    && apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg libgl1 libglib2.0-0 libgomp1 libsndfile1 \
    && rm -rf /var/lib/apt/lists/*

RUN pip install --no-cache-dir ${UV_INDEX_URL:+-i "${UV_INDEX_URL}"} "uv>=0.5,<1.0"

WORKDIR /app

COPY --chown=app:app ai-service/pyproject.toml ai-service/uv.lock ./
COPY api/proto/gen/python /api/proto/gen/python
RUN UV_INDEX_URL="${UV_INDEX_URL}" uv sync --no-dev --extra inference --no-install-project

COPY --chown=app:app ai-service/app ./app
COPY --chown=app:app ai-service/migrations ./migrations

ENV PATH="/app/.venv/bin:$PATH"

USER app

HEALTHCHECK --interval=10s --timeout=5s --start-period=10s --retries=3 \
    CMD ["python", "-m", "app.health.check"]

CMD ["python", "-m", "app.main"]
