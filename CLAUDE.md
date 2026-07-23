# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**知间 (ZhiJian)** — An AI-powered learning app for exam prep (postgrad entrance, CET-4/6). Features template-based learning spaces, multi-agent AI assistant, photo question judging, recitation checking, wrong book, study plans, and streaming analysis feedback.

## Repository Structure

Two independent Gradle projects (not a multi-module build):

- **`backen/`** — Kotlin + Spring Boot backend (JDK 23, Spring Boot 3.5.11, Exposed ORM, MySQL 8)
- **`front/`** — Kotlin Multiplatform + Compose Multiplatform frontend (Android + iOS, Ktor Client)

Each has its own `gradlew.bat` / `gradlew` — always run Gradle commands from within the respective directory.

## Build & Run Commands

### Backend

```powershell
cd backen
.\gradlew.bat bootRun          # Start server on localhost:8080
.\gradlew.bat test             # Run all tests (JUnit 5 + MockK)
.\gradlew.bat test --tests "com.eduapp.backen.service.AnalyzeServiceTest"  # Run single test class
```

Backend requires MySQL 8. Configure via env vars: `MYSQL_HOST`, `MYSQL_PORT`, `MYSQL_DB`, `MYSQL_USER`, `MYSQL_PASSWORD`. See `backen/.env.example`.

Database auto-migrates at startup via `DatabaseConfig` using Exposed's `SchemaUtils.createMissingTablesAndColumns()`. Schema DDL and seed data are in `backen/src/main/resources/sql/`.

### Frontend

```powershell
cd front
.\gradlew.bat :composeApp:installDebug    # Build & install Android debug APK
.\gradlew.bat test                         # Run common tests
```

Frontend needs `local.properties` with `sdk.dir` and `backendBaseUrl`. See `front/local.properties.example`.

## Architecture

### Backend (`backen/src/main/kotlin/com/eduapp/backen/`)

Layered architecture: **Controller → Service → Repository**

- **`controller/`** — 8 REST controllers. All responses wrapped in `ApiResponse<T>` envelope.
- **`service/`** — Business logic. `AnalyzeService` uses a 4-level cascade (AI direct → AI with standard answer → AI solve+judge → rule engine fallback). `AssistantKoogOrchestrator` runs multi-agent orchestration (Coordinator/Solver/Reviewer/Coach) with tool invocation.
- **`repository/`** — Exposed ORM. Tables in `repository/tables/Tables.kt`, row models in `repository/RepositoryModels.kt`. All repos use `transaction {}` blocks.
- **`integration/`** — External AI service clients: `DeepSeekClient` (REST), `DeepSeekStreamingGateway` (SSE streaming via Spring WebClient), `KoogChatClient`/`KoogOrchestrator` (Koog framework).
- **`ai/orchestration/`** — `AssistantKoogOrchestrator` for A2A multi-agent chat with tool calling, intent recognition, and automatic fallback to single-agent mode.
- **`config/`** — Database auto-migration, BCrypt, WebClient, SSE async executor, DeepSeek properties, session token config.
- **`dto/`** — Request/response DTOs. Errors use `AppException` hierarchy → `GlobalExceptionHandler`.
- **`util/`** — `TextCleaner`, `SimilarityUtils`, `JsonListCodec`, `SseEventSender`.

Key design decisions:
- User IDs are manually assigned BIGINT (not auto-increment)
- Session-based auth with custom `SessionTokenService` + BCrypt passwords
- SSE streaming for photo judging, recitation checking, and AI chat (`/stream` endpoints)
- `RequestAccessValidator` enforces per-request user access

### Frontend (`front/composeApp/src/`)

Kotlin Multiplatform with `commonMain`, `androidMain`, `iosMain` source sets.

- **State management**: `*StateHolder` classes (e.g., `AssistantStateHolder`, `SpaceStateHolder`) using Compose `mutableStateOf`.
- **Network**: `EduApiClient` (Ktor) — typed methods for all backend endpoints + SSE stream parsing via `SseEventParser`.
- **Platform abstraction**: `expect`/`actual` declarations in `platform/` for OCR (ML Kit Android, stub iOS), speech (Vosk Android, stub iOS), photo input, settings persistence, secrets.
- **Pages**: Feature-organized in `pages/` — `auth/`, `main/`, `photo/`, `recite/`, `plan/`, `assistant/`, `wrongbook/`, `profile/`, `space/`, `root/`.
- **Models**: `model/ApiModels.kt` mirrors backend DTOs with `@Serializable` + `ApiEnvelope<T>`.
- **Theme**: `EduTheme` with Material3, dark mode support.

### Data Flow for AI Features

Photo/Recite analysis: Frontend → `AnalyzeController` → `AnalyzeService` (cascade) → DeepSeek/Koog → SSE stream back.

AI Assistant chat: Frontend → `AssistantController` → `AssistantService` → `AssistantKoogOrchestrator` (multi-agent with tools) → DeepSeek → SSE stream back.

## Testing

- **Backend**: JUnit 5 + MockK. Unit tests mock repositories; integration tests mock external services. No embedded database.
- **Frontend**: `kotlin-test` in `commonTest`. Covers SSE parsing, state holders, UI logic.
- Run a single backend test: `.\gradlew.bat test --tests "com.eduapp.backen.service.AnalyzeServiceTest"`

## Key Environment

- Windows — use `.\gradlew.bat` (not `./gradlew`)
- Shell is bash, but Gradle commands are Windows batch
- Backend URL for Android emulator: `http://10.0.2.2:8080`
- Demo account: `demo` / `password`
