# Repository Guidelines

## Project Structure & Module Organization

- `business-api/`: Go API/BFF using `Router → Handler → Service → Repository`. Own `business_db`, REST/SSE/WebSocket, and the AI gRPC client.
- `ai-service/`: Python + LangChain/LangGraph. Own Harness, tools, OCR/ASR inference, LLM adapters, `ai_db`, and TTL-only `ai-redis` state.
- `front/composeApp/`: Kotlin Multiplatform client; use `commonMain`, `androidMain`/`iosMain`, and `commonTest`.
- `api/proto/`: versioned contracts. `config/app.yaml`: backend ports, URLs, Redis, timeouts, models, and OCR/ASR settings.
- `docs/spec/`: approved requirements, designs, contracts, roadmap, and UI standard.

`backen-ktor/` and `inference/` are migration baselines. Do not extend the legacy backend. Complete `WP-P0-05` and the UI standard before UI coding.

## Build, Test, and Development Commands

```powershell
cd business-api; go test ./...; go vet ./...; go run ./cmd/business-api
cd ai-service; uv sync; uv run pytest; uv run ruff check .; uv run python -m app.main
cd front; .\gradlew.bat :composeApp:testDebugUnitTest; .\gradlew.bat :composeApp:installDebug
```

Contracts: `buf lint api/proto`. Backend stack: `docker compose up --build`. The client is not containerized.

## Coding Style & Naming Conventions

- Go: `gofmt`, lowercase packages, `snake_case.go`, `*_test.go`; handlers adapt protocols only.
- Python: PEP 8, type hints, Ruff, `snake_case`, `test_*.py`.
- Kotlin: official style, 4 spaces, UTF-8/LF. Use MVI: `Screen → UiIntent → ViewModel → UseCase → Repository`, immutable `UiState`, `StateFlow`, and `UiEffect`.
- Client code calls only `business-api`. Databases stay physically isolated; `ai-service` never accesses `business_db`.

## Testing Guidelines

Use Go `testing`, Python `pytest`, and Kotlin `commonTest`. Cover permissions, transactions, parsers, LangGraph branches, tool loops, Assistant `WAITING_INPUT`/`WAITING_APPROVAL` checkpoint recovery, `input_required` stream semantics, cancellation, and deletion rules. Use fakes and local databases; never require live model APIs, secrets, or production data.

Downscale Android screenshots before inspection, then delete temporary files and clear device logs:

```powershell
$full = Join-Path $env:TEMP "phone-full.png"; $small = Join-Path $env:TEMP "phone-small.png"
adb -s <serial> exec-out screencap -p > $full
ffmpeg -hide_banner -loglevel error -y -i $full -vf "scale=360:-2:flags=lanczos" -frames:v 1 $small
# Inspect $small only, then remove both files.
```

## Commit & Pull Request Guidelines

Use Conventional Commits with service scopes, for example `feat(ai-service): add plan tool`. Keep commits focused.

PRs must link the work package, list changed services and test results, describe API/data impact, and include screenshots for UI changes. Flow changes require event sequences and cancellation behavior.

## Configuration & Security

Never commit secrets, `local.properties`, IDE state, or build output. Read backend settings from `config/app.yaml`; hardcoded endpoints are forbidden. Keep LLM keys in `ai-service` and business DB credentials in `business-api`. Mobile auth uses Bearer JWT; WebSocket auth uses a one-time ticket. Service calls require mTLS, delegated JWT, and a TTL-bounded Run Lease with generation fencing.
