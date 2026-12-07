# Repository Guidelines (知间 · Cognora)

## Project Structure & Module Organization

- `business-api/`: Go API/BFF (`internal/transport` → `internal/<domain>` → `internal/<domain>/mysql_*.go`, plus `internal/apperr`, `internal/ai`, `internal/redis`, `internal/cognorautil`, `internal/database`, `internal/composition`). Sole owner of the single MySQL 8.4 database (`cognora`) and persistent Redis (`cognora:*`).
- `ai-service/`: Stateless Python 3.12+ (`grpc.aio` + LangChain/LangGraph + isolated RapidOCR/MathOCR/FunASR worker pool + DeepSeek V4). **Must NOT connect to MySQL or Redis** (no `pymysql` or `redis` dependencies).
- `front/composeApp/`: Kotlin Multiplatform Compose client (`commonMain`, `androidMain`, `iosMain`, `commonTest`); UI follows frozen v10 design in `docs/06-ui-design-standard.md` and `docs/design/`.
- `api/proto/cognora/v1/`: Single source of truth for internal gRPC contracts (`cognora.v1`, Go module `github.com/Kuaghara/cognora/api/proto/gen/go`).
- `docs/`: Consolidated specifications (`docs/README.md`, `01`–`07`). Reference `codex/rebuild-p1-scaffold` in Git strictly for pure algorithms; execute rewrites per [docs/07-refactor-execution-plan.md](docs/07-refactor-execution-plan.md).

## Build, Test, and Quality Gate Commands

Zero legacy exclusions are permitted in rewritten code:

```powershell
cd api/proto; buf lint; buf generate
cd business-api; go test -race ./...; go vet ./...; golangci-lint run; go run ./cmd/archcheck
cd ai-service; uv sync --dev --extra inference; uv run ruff check .; uv run ruff format --check .; uv run pyright; uv run python scripts/archcheck.py; uv run pytest
cd front; .\gradlew.bat :composeApp:testDebugUnitTest :composeApp:compileIosMainKotlinMetadata
```

Backend stack: `docker compose up --build` (single `mysql`, `redis`, `business-api`, `business-api-healthcheck`, stateless `ai-service`). Client is not containerized.

## Coding Style & AST `archcheck` Rules

- **File & Function Size**: Non-test, non-generated `.go` and `app/**/*.py` files emit a warning at `400–500` lines and **fail above `500` lines**. Keep functions small and single-purpose (`funlen` 100L/45 statements in Go; `<= 60` lines / 45 statements / complexity `<= 12` in Python).
- **Identifier Word Cap (5 warn / 6 err)**: Production functions, methods, package/module globals, and local variables allow **`<= 4` words** (`5` words emit a warning, **`>= 6` words fail**). Exempt `*_test.go`, `tests/**/*.py`, `*.pb.go`, `*_pb2*.py`, and proto-required RPC method names. Standard concise local variable abbreviations (`ctx`, `req`, `resp`, `tx`, `db`, `cfg`, `err`, `id`, `seq`, `msg`, `ch`, `mu`, `wg`, `buf`, `ttl`, etc.) are encouraged.
- **Go**: `gofmt`, `goimports`, `chi/v5`, `sqlx` (`InTx` cross-package single DB tx, no `SELECT *`, explicit `LIMIT`), `apperr`, `TaskGroup`, `12 MB` gRPC cap, structured `*slog.Logger` JSON, fake repos isolated in `internal/<domain>/<domain>fake`. See [docs/04-go-coding-standard.md](docs/04-go-coding-standard.md).
- **Python**: PEP 8, Ruff, Pyright (`standard`), `StrEnum`, Pydantic `BaseModel(extra="forbid")`, `grpc.aio.server()`, bounded `EventBus(maxsize=256)`, reverse-order `_close_resources()`. See [docs/05-python-coding-standard.md](docs/05-python-coding-standard.md).
- **Kotlin**: Official style, 4 spaces, UTF-8/LF, MVI (`Screen → UiIntent → ViewModel → UseCase → Repository`), immutable `UiState`, `StateFlow`, `UiEffect`. Client calls only `business-api`.

## Testing & Verification Guidelines

Cover permissions (missing/expired/cross-user/cross-space), single-transaction approvals, Redis 6 scenarios (AOF persistence, `GETDEL` WS ticket, 30m photo reference, `SET NX EX 60` dedup + Lua release), decoupled `RunStream` `after_seq` resume and `/cancel`, inference semaphore/queue caps, bounded `EventBus` cancellation, and 3-tier live verification (MySQL+Redis, local OCR/ASR, opt-in DeepSeek V4). Automated unit tests use fakes and must never require live LLM keys.

Downscale Android screenshots before inspection, then delete temporary files and clear device logs:

```powershell
$full = Join-Path $env:TEMP "phone-full.png"; $small = Join-Path $env:TEMP "phone-small.png"
adb -s <serial> exec-out screencap -p > $full
ffmpeg -hide_banner -loglevel error -y -i $full -vf "scale=360:-2:flags=lanczos" -frames:v 1 $small
# Inspect $small only, then remove both files.
adb -s <serial> logcat -b main -c; adb -s <serial> logcat -b crash -c
```

## Configuration & Security

Never commit `.env*`, `local.properties`, certificates/keys, IDE state, or build outputs. Read backend ports, URLs, TTLs, heartbeats, and model settings from `config/app.yaml`; hardcoded endpoints are forbidden. Keep LLM keys only in `ai-service` and MySQL/Redis credentials only in `business-api`. Service-to-service gRPC uses mTLS + short-lived delegated JWT.
