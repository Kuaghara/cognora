# Repository Guidelines

## Project Structure & Module Organization

Target architecture:

- `business-api/`: Go API and BFF. Organize as `Router → Handler → Service → Repository`; own `business_db`; own OCR/ASR business orchestration; expose REST/SSE/WebSocket; call AI over gRPC.
- `ai-service/`: Python + LangChain/LangGraph. Own Harness, Tool Registry, context assembly, OCR/ASR model inference, LLM adapters, `ai_db`, and TTL-only `ai-redis` state.
- `front/composeApp/`: Kotlin Multiplatform client. Shared UI/state/networking in `commonMain`, platform code in `androidMain`/`iosMain`, tests in `commonTest`; optional end-side multimodal model management stays in `front`.
- `api/proto/`: versioned internal protobuf contracts shared by both backend services.
- `config/app.yaml`: single backend source for ports, service URLs, Redis, heartbeat, timeouts, limits, model and OCR/ASR settings; local/docker profiles live in the same file.
- `docs/spec/`: approved requirements, functional design, technical design, API/data contracts, Harness, roadmap, and the pending UI design standard.

Current migration baseline:

- `backen-ktor/`: legacy Kotlin/Ktor backend.
- `inference/`: OCR/ASR POC that will move into `ai-service/app/inference/`.

Do not extend the legacy backend unless the active work package explicitly targets migration. Complete `WP-P0-05` and `docs/spec/10-ui-design-standard.md` before UI implementation.

## Build, Test, and Development Commands

Backend target commands:

```powershell
cd business-api
go test ./...
go vet ./...
go run ./cmd/business-api

cd ai-service
uv sync
uv run pytest
uv run ruff check .
uv run python -m app.main
```

Frontend:

```powershell
cd front
.\gradlew.bat :composeApp:testDebugUnitTest
.\gradlew.bat :composeApp:installDebug
```

Contract checks: `buf lint api/proto`. Local backend orchestration: `docker compose up --build`. The client does not use Docker.

## Coding Style & Naming Conventions

- Go: `gofmt`, short lowercase package names, `snake_case.go`, `*_test.go`; handlers only adapt protocols. Put stateless helpers in `internal/util`, not business logic.
- Python: PEP 8, type hints, Ruff formatting/linting, `snake_case` modules and `test_*.py`.
- Kotlin: official style, 4 spaces, UTF-8/LF. Use KMP MVI: `Screen → UiIntent → ViewModel → UseCase → Repository`, with immutable `UiState`, `StateFlow`, and `UiEffect`.
- Keep service boundaries strict: client only calls `business-api`; `business_db` and `ai_db` run on separate MySQL instances; `ai-service` never connects directly to `business_db`; `ai-redis` stores only TTL temporary state.

## Testing Guidelines

Use Go `testing`, Python `pytest`, and Kotlin `commonTest`. Cover permissions, transactions, parsers, reducers, LangGraph branches, tool loops, streaming cancellation, and soft/hard deletion rules. Tests must not require live DeepSeek, private credentials, or production databases; use fakes and local test databases.

For Android visual checks, never pass a full-resolution phone screenshot directly to `view_image`. Capture it, downscale it to at most `360x800`, inspect only the small PNG, then delete temporary images and clear device logs:

```powershell
$full = Join-Path $env:TEMP "phone-full.png"
$small = Join-Path $env:TEMP "phone-small.png"
adb -s <serial> exec-out screencap -p > $full
ffmpeg -hide_banner -loglevel error -y -i $full -vf "scale=360:-2:flags=lanczos" -frames:v 1 $small
# Inspect $small only, then remove $full and $small.
```

## Commit & Pull Request Guidelines

Use Conventional Commits with service scopes, for example `feat(ai-service): add langgraph plan tool`. Keep commits focused.

PRs should include the linked requirement/work package, changed services, test commands/results, API/protobuf/data impact, and screenshots or recordings for UI changes. Flow changes must include event sequences and cancellation behavior.

## Configuration & Security

Never commit `.env*`, `local.properties`, JWT/model/internal-service keys, IDE state, or build outputs. Read ports, URLs, Redis, heartbeat and model provider settings from `config/app.yaml`; hardcoded endpoints are not allowed. Keep `business_db` and `ai_db` on separate MySQL instances with separate accounts and migrations. Keep all LLM provider keys only in `ai-service` and business DB credentials only in `business-api`. Update requirements, contracts, protobuf, both services, frontend, and documentation together when a cross-service contract changes.