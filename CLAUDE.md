# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**知间 (ZhiJian)** — An AI-powered learning app for exam prep (postgrad entrance, CET-4/6). Features template-based learning spaces, multi-agent AI assistant, photo question judging, recitation checking, wrong book, study plans, and streaming analysis feedback.

## Repository Structure

Two independent Gradle projects (not a multi-module build):

- **`backen/`** — Original Spring Boot backend (legacy, no longer maintained)
- **`backen-ktor/`** — **Current backend**: Kotlin + Ktor + Koin + Exposed (JDK 21, Gradle 9.6.1, MySQL 8). Clean/hexagonal architecture.
- **`front/`** — Kotlin Multiplatform + Compose Multiplatform frontend (Android + iOS, Ktor Client)

Each has its own `gradlew.bat` / `gradlew` — always run Gradle commands from within the respective directory.

## Build & Run Commands

### Backend (backen-ktor)

```powershell
cd backen-ktor
.\gradlew.bat compileKotlin     # Compile
.\gradlew.bat build -x test     # Build jar + dist (skip tests)
.\gradlew.bat run               # Start server on localhost:8080
```

Environment variables for running (see `application.conf` for defaults):
- `DEEPSEEK_API_KEY` (required for AI features; unset → graceful fallback)
- `DEEPSEEK_BASE_URL` (default: `https://api.deepseek.com`)
- `MYSQL_URL`, `MYSQL_USER`, `MYSQL_PASSWORD` (database)
- `SERVER_PORT` (default: 8080)

A local run script `backen-ktor/run-local.sh` sets these for development (git-ignored, contains secrets).

### Frontend

```powershell
cd front
.\gradlew.bat :composeApp:installDebug    # Build & install Android debug APK
.\gradlew.bat test                         # Run common tests
```

Frontend needs `local.properties` with `sdk.dir` and `backendBaseUrl`.

## Architecture (backen-ktor)

Clean/hexagonal architecture with dependency inversion:

```
api/dto/            — Request/Response DTOs (@Serializable, presentation layer)
domain/model/       — Domain entities (pure data, no framework dependencies)
domain/repository/  — Repository interfaces (ports that use cases depend on)
domain/usecase/     — Business logic (depends only on repository interfaces, not on data layer)
domain/service/     — Pure algorithm engines (TextCleaner, PhotoRuleEngine, ReciteComparisonEngine)
domain/exception/   — AppException hierarchy
data/repository/    — Repository implementations (Exposed ORM, implementing domain interfaces)
data/database/      — Exposed Table definitions + DatabaseFactory (auto-migration)
integration/ai/     — AI ports + adapters (DeepSeek HTTP client, gateways, orchestrator)
plugin/             — Ktor plugins (RequestId, SessionAuth, ExceptionHandler)
routing/            — HTTP route definitions (thin handlers, call.di<T>() for DI)
config/             — AppConfig (reads application.conf), DeepSeekConfig, SessionConfig
di/                 — Koin modules (wires interfaces → implementations)
```

Key design decisions:
- **Repository interfaces in domain, implementations in data** — use cases never import data layer
- **`call.di<T>()`** reified helper replaces verbose `call.application.getKoin().get<T>()` in routes
- **`respondOk<T>(data)`** reified helper (in `routing/ApiResponses.kt`) preserves generic type for serialization
- **SSE streaming** via hand-rolled `SseSession` in `routing/Sse.kt` (no external SSE dependency)
- User IDs are manually assigned BIGINT (not auto-increment)
- Session-based auth with `SessionTokenService` (in-memory) + BCrypt passwords
- `DeepSeekChatAdapter` implements `ChatCompletionPort` / `JsonCompletionPort` / `StreamingCompletionPort`
- AI key only via `DEEPSEEK_API_KEY` env var (never in code or tracked config)

### Data Flow for AI Features

Photo analysis: Route → `AnalyzeService` (4-level cascade: AI-with-standard → AI-direct → AI-solve-then-judge → rule engine fallback) → DeepSeek HTTP → SSE stream back.

Recite check: Route → `AnalyzeService` → `ReciteComparisonEngine` (LCS) + `DeepSeekReciteAdviceGateway` (AI suggestion).

AI Assistant: Route → `AssistantOrchestrator` (4-role: Solver+Reviewer parallel → Coach) → `DeepSeekChatAdapter` streaming SSE. 8 keyword tools execute before LLM; direct-reply tools skip LLM.

## Testing

- No tests yet — test infrastructure to be added

## Key Environment

- Windows — use `.\gradlew.bat` (not `./gradlew`)
- Shell is bash, but Gradle commands are Windows batch
- Gradle wrapper 9.6.1, JDK 21 at `D:\jdk`
- Backend URL for Android emulator: `http://10.0.2.2:8080`
