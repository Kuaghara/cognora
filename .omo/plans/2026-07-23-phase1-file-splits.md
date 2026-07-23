# Phase 1 File Split Refactoring Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Split 4 oversized god-files into focused, single-responsibility files without changing any behavior.

**Architecture:** Mechanical extraction — move classes/models from monolithic files into domain-specific files within the same package. No logic changes, no new abstractions, no API changes. Each task is a pure structural re-organization.

**Tech Stack:** Kotlin (backend: Spring Boot + Exposed ORM), Kotlin Multiplatform (frontend: Compose + Ktor Client)

## Global Constraints

- Zero behavior changes — this is pure file organization
- Same package for all extracted files (no package relocation)
- All existing imports must be updated to point to new file locations
- IDE build must pass after each task (`.\gradlew.bat build` or `.\gradlew.bat compileKotlin`)
- No test file modifications beyond import updates
- No changes to `@SpringBootApplication` class scanning or component scanning config (package stays same)

---

### Task 1: Split Repositories.kt → Individual Repository Files

**Files:**
- Create: `backen/src/main/kotlin/com/eduapp/backen/repository/UserRepository.kt`
- Create: `backen/src/main/kotlin/com/eduapp/backen/repository/LearningSpaceRepository.kt`
- Create: `backen/src/main/kotlin/com/eduapp/backen/repository/AssistantHistoryRepository.kt`
- Create: `backen/src/main/kotlin/com/eduapp/backen/repository/ProblemRecordRepository.kt`
- Create: `backen/src/main/kotlin/com/eduapp/backen/repository/ReciteRecordRepository.kt`
- Create: `backen/src/main/kotlin/com/eduapp/backen/repository/RecommendationRepository.kt`
- Modify: `backen/src/main/kotlin/com/eduapp/backen/repository/Repositories.kt` → delete after migration

**Interfaces:**
- Consumes: (none — this is the first task)
- Produces: 6 individual repository files in `com.eduapp.backen.repository` package, each containing exactly one `@Repository` class with all its methods

- [ ] **Step 1: Create UserRepository.kt**

Extract lines 1-144 from `Repositories.kt` (package + imports + `UserRepository` class). New file:

```kotlin
package com.eduapp.backen.repository

import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.tables.UsersTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class UserRepository(private val clock: Clock) {
    fun findById(userId: Long): UserAccountRow? = transaction {
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .limit(1)
            .map(::toUserRow)
            .firstOrNull()
    }

    fun findByUsername(username: String): UserAccountRow? = transaction {
        UsersTable.selectAll()
            .where { UsersTable.username eq username }
            .orderBy(
                UsersTable.updatedAt to SortOrder.DESC,
                UsersTable.id to SortOrder.DESC
            )
            .limit(1)
            .map(::toUserRow)
            .firstOrNull()
    }

    fun createUser(
        username: String,
        passwordHash: String,
        displayName: String?,
        avatarKey: String,
        grade: String?
    ): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        val newId = nextUserId()
        UsersTable.insert {
            it[id] = newId
            it[UsersTable.username] = username
            it[UsersTable.passwordHash] = passwordHash
            it[UsersTable.displayName] = displayName
            it[UsersTable.avatarKey] = avatarKey
            it[UsersTable.grade] = grade
            it[UsersTable.createdAt] = now
            it[UsersTable.updatedAt] = now
        }
        UserAccountRow(
            id = newId,
            username = username,
            passwordHash = passwordHash,
            displayName = displayName,
            avatarKey = avatarKey,
            grade = grade,
            createdAt = now,
            updatedAt = now
        )
    }

    fun touchUpdatedAt(userId: Long) {
        transaction {
            UsersTable.update({ UsersTable.id eq userId }) {
                it[updatedAt] = LocalDateTime.now(clock)
            }
        }
    }

    fun updateProfile(
        userId: Long,
        username: String,
        displayName: String?,
        avatarKey: String,
        passwordHash: String?
    ): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        UsersTable.update({ UsersTable.id eq userId }) {
            it[UsersTable.username] = username
            it[UsersTable.displayName] = displayName
            it[UsersTable.avatarKey] = avatarKey
            if (passwordHash != null) {
                it[UsersTable.passwordHash] = passwordHash
            }
            it[UsersTable.updatedAt] = now
        }
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .limit(1)
            .map(::toUserRow)
            .first()
    }

    fun updatePasswordHash(userId: Long, passwordHash: String) {
        transaction {
            UsersTable.update({ UsersTable.id eq userId }) {
                it[UsersTable.passwordHash] = passwordHash
                it[updatedAt] = LocalDateTime.now(clock)
            }
        }
    }

    fun ensureUser(userId: Long) {
        transaction {
            val exists = UsersTable.selectAll()
                .where { UsersTable.id eq userId }
                .limit(1)
                .count() > 0
            if (!exists) {
                throw ResourceNotFoundException("用户不存在：用户编号=$userId")
            }
        }
    }

    private fun nextUserId(): Long {
        val latest = UsersTable.selectAll()
            .orderBy(UsersTable.id to SortOrder.DESC)
            .limit(1)
            .firstOrNull()
            ?.get(UsersTable.id)
            ?: 0L
        return latest + 1L
    }

    private fun toUserRow(row: ResultRow): UserAccountRow {
        return UserAccountRow(
            id = row[UsersTable.id],
            username = row[UsersTable.username],
            passwordHash = row[UsersTable.passwordHash],
            displayName = row[UsersTable.displayName],
            avatarKey = row[UsersTable.avatarKey],
            grade = row[UsersTable.grade],
            createdAt = row[UsersTable.createdAt],
            updatedAt = row[UsersTable.updatedAt]
        )
    }
}
```

- [ ] **Step 2: Create LearningSpaceRepository.kt**

Extract lines 146-354 from `Repositories.kt`. Package + imports:

```kotlin
package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.LearningSpacesTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime
```

Then the entire `LearningSpaceRepository` class body (lines 147-354 from original).

- [ ] **Step 3: Create AssistantHistoryRepository.kt**

Extract lines 356-417. Package + imports:

```kotlin
package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.AssistantMessagesTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime
```

Then `AssistantHistoryRepository` class body (lines 357-417 from original).

- [ ] **Step 4: Create ProblemRecordRepository.kt**

Extract lines 419-470. Package + imports:

```kotlin
package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.LearningSpacesTable
import com.eduapp.backen.repository.tables.ProblemRecordsTable
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime
```

Then `ProblemRecordRepository` class body. Note: inline the `org.jetbrains.exposed.dao.id.EntityID` usage — replace the full-qualified calls with the import.

- [ ] **Step 5: Create ReciteRecordRepository.kt**

Extract lines 472-544. Package + imports:

```kotlin
package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.LearningSpacesTable
import com.eduapp.backen.repository.tables.ReciteRecordsTable
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime
```

Then `ReciteRecordRepository` class body.

- [ ] **Step 6: Create RecommendationRepository.kt**

Extract lines 546-682. Package + imports:

```kotlin
package com.eduapp.backen.repository

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.repository.tables.LearningSpacesTable
import com.eduapp.backen.repository.tables.RecommendationsTable
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime
```

Then `RecommendationRepository` class body (includes `companion object` with `ANSWER_FALLBACK`).

- [ ] **Step 7: Delete Repositories.kt**

Run: `Remove-Item -LiteralPath "backen\src\main\kotlin\com\eduapp\backen\repository\Repositories.kt"`

- [ ] **Step 8: Verify no references remain to Repositories.kt**

Search for any remaining imports like `import com.eduapp.backen.repository.Repositories` — should return zero results.

Search: `grep "Repositories" backen/src/main/kotlin/` — should find nothing (the file was deleted, no one imports it since classes are imported by name).

- [ ] **Step 9: Build backend and verify**

```powershell
cd backen
.\gradlew.bat compileKotlin
```

Expected: BUILD SUCCESSFUL. If any compilation errors, check that all imports in the new files are correct and that no external file imports the old `Repositories` path.

- [ ] **Step 10: Run backend tests**

```powershell
.\gradlew.bat test
```

Expected: All tests pass (same as before — zero behavioral changes).

---

### Task 2: Split ApiModels.kt → Domain-Specific Model Files

**Files:**
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/AuthModels.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/SpaceModels.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/AnalyzeModels.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/AssistantModels.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/WrongBookModels.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/PlanModels.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/model/ReportModels.kt`
- Keep: `front/composeApp/src/commonMain/kotlin/org/example/front/model/ApiModels.kt` → replace with only `ApiEnvelope<T>` + `SseStreamEvent` (cross-cutting types)
- Modify: All files that import from `org.example.front.model` (19 files identified)

**Interfaces:**
- Consumes: the content of `ApiModels.kt` (407 lines)
- Produces: 7 domain files + 1 slimmed-down `ApiModels.kt`; all in same package `org.example.front.model`

#### Extraction Plan

**AuthModels.kt** (lines 16-47 from original):
- `RegisterRequest`, `LoginRequest`, `UserProfile`, `ProfileUpdateRequest`

**SpaceModels.kt** (lines 49-164 from original):
- `SpaceItem`, `SpaceTemplateOption`, `SpaceCreateRequest`, `SpaceUpdateRequest`, `SpaceActivateRequest`
- `SpaceAssistantPersona`, `SpaceAssistantPersonaUpdateRequest`
- `SpaceWorkspaceAssistantCard`, `SpaceWorkspaceConfig`, `SpaceWorkspaceConfigUpdateRequest`
- `SpaceFeatureData`, `SpaceFeatureDataUpdateRequest`
- `SpaceCuratedContentItem`

**AnalyzeModels.kt** (lines 166-205 from original):
- `PhotoAnalyzeRequest`, `ReciteAnalyzeRequest`
- `ReciteArticleItem`, `ReciteArticleCreateRequest`, `ReciteArticleUpdateRequest`

**AssistantModels.kt** (lines 207-284 from original):
- `AssistantHistoryItem`, `AssistantChatRequest`
- `AssistantChatResult`, `AssistantAction`, `AgentTraceItem`

**WrongBookModels.kt** (lines 286-318 from original):
- `WrongBookItem`, `WrongBookAddRequest`, `WrongBookUpdateRequest`

**RecommendationModels.kt** (lines 320-337 from original, keeping the naming consistent — the backend uses "Recommendation"):
- `RecommendationItem`, `RecommendationGenerateRequest`

**PlanModels.kt** (lines 339-385 from original):
- `PlanCreateRequest`, `PlanPatchRequest`, `StudyPlanItem`, `WeekPlansResponse`, `DeletePlanResponse`

**ReportModels.kt** (lines 387-406 from original):
- `WeeklyReport`, `DailyStat`

**Keep in ApiModels.kt** (remainder):
- `ApiEnvelope<T>` (cross-cutting, used by ALL API calls)
- `SseStreamEvent` (not `@Serializable`, used by SSE parsing, kept here because it's a network-level type)

- [ ] **Step 1: Create AuthModels.kt**

Content: package + `@Serializable` import + all 4 auth data classes.

```kotlin
package org.example.front.model

import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequest(
    val username: String,
    val password: String,
    val displayName: String? = null,
    val grade: String? = null
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String
)

@Serializable
data class UserProfile(
    val userId: Long,
    val username: String,
    val displayName: String,
    val avatarKey: String = "book",
    val grade: String? = null
)

@Serializable
data class ProfileUpdateRequest(
    val userId: Long,
    val username: String,
    val displayName: String,
    val avatarKey: String,
    val currentPassword: String? = null,
    val newPassword: String? = null
)
```

- [ ] **Step 2: Create SpaceModels.kt**

All 13 space-related data classes (lines 49-164 from original), same package.

- [ ] **Step 3: Create AnalyzeModels.kt**

Photo + recite analysis data classes (lines 166-205), same package. Include:
- `PhotoAnalyzeRequest`, `PhotoAnalyzeResult`, `ReciteAnalyzeRequest`, `ReciteAnalyzeResult`
- `ReciteArticleItem`, `ReciteArticleCreateRequest`, `ReciteArticleUpdateRequest`

- [ ] **Step 4: Create AssistantModels.kt**

Lines 207-284, same package.

- [ ] **Step 5: Create WrongBookModels.kt**

Lines 286-318, same package.

- [ ] **Step 6: Create RecommendationModels.kt**

Lines 320-337, same package. Note: the field `RecommendationItem` will require import for `RecommendationGenerateRequest` which references `RecommendationItem` (same file, no issue).

- [ ] **Step 7: Create PlanModels.kt**

Lines 339-385, same package.

- [ ] **Step 8: Create ReportModels.kt**

Lines 387-406, same package.

- [ ] **Step 9: Update ApiModels.kt**

Remove all extracted classes, keep only:

```kotlin
package org.example.front.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ApiEnvelope<T>(
    val code: Int,
    val message: String,
    val data: T? = null,
    val requestId: String,
    val timestamp: String
)

data class SseStreamEvent(
    val event: String,
    val seq: Long? = null,
    val channel: String? = null,
    val field: String? = null,
    val agentId: String? = null,
    val agentName: String? = null,
    val stage: String? = null,
    val progress: String? = null,
    val delta: String? = null,
    val error: String? = null,
    val message: String? = null,
    val done: Boolean = false,
    val isError: Boolean = false,
    val payload: JsonElement? = null,
    val rawData: String = ""
)
```

- [ ] **Step 10: Update EduApiClient.kt imports**

The monolithic import list (lines 34-72) currently imports 38 model classes. Replace:

```kotlin
import org.example.front.model.ApiEnvelope
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.DeletePlanResponse
import org.example.front.model.LoginRequest
import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.RecommendationItem
import org.example.front.model.ReciteArticleCreateRequest
import org.example.front.model.ReciteArticleItem
import org.example.front.model.ReciteArticleUpdateRequest
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.model.RegisterRequest
import org.example.front.model.SpaceActivateRequest
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceFeatureData
import org.example.front.model.SpaceFeatureDataUpdateRequest
import org.example.front.model.SpaceCreateRequest
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.StudyPlanItem
import org.example.front.model.UserProfile
import org.example.front.model.WeekPlansResponse
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookAddRequest
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookUpdateRequest
```

With the domain-specific imports. Since they all stay in the same package `org.example.front.model`, the import paths do NOT change. The file names change but Kotlin resolves by package + class name, not by file name. **This means NO import changes needed for any consumer.** The imports remain identical.

- [ ] **Step 11: Verify frontend compilation**

```powershell
cd front
.\gradlew.bat :composeApp:compileKotlinJvm
```

Expected: BUILD SUCCESSFUL. All imports are unchanged (same package).

- [ ] **Step 12: Run frontend tests**

```powershell
.\gradlew.bat :composeApp:test
```

Expected: All tests pass.

---

### Task 3: Split DeepSeekClient.kt → Models + Client

**Files:**
- Create: `backen/src/main/kotlin/com/eduapp/backen/integration/deepseek/DeepSeekModels.kt`
- Modify: `backen/src/main/kotlin/com/eduapp/backen/integration/deepseek/DeepSeekClient.kt` → remove extracted models, keep only client class + private helpers

**Interfaces:**
- Consumes: `DeepSeekClient.kt` (703 lines)
- Produces: `DeepSeekModels.kt` (all public data classes + enum) + `DeepSeekClient.kt` (only the `@Component` class with its private helpers)

- [ ] **Step 1: Create DeepSeekModels.kt**

Extract all public data classes + enum (lines 29-98):

```kotlin
package com.eduapp.backen.integration.deepseek

data class DeepSeekRequest(
    val model: String,
    val messages: List<DeepSeekMessage>,
    val stream: Boolean = false,
    val temperature: Double? = null,
    val max_tokens: Int? = null,
    val response_format: DeepSeekResponseFormat? = null,
    val thinking: DeepSeekThinking? = null
)

data class DeepSeekThinking(
    val type: String = "enabled"
)

data class DeepSeekResponseFormat(
    val type: String
)

data class DeepSeekMessage(
    val role: String,
    val content: String
)

data class DeepSeekResponse(
    val choices: List<DeepSeekChoice> = emptyList()
)

data class DeepSeekChoice(
    val message: DeepSeekMessageContent = DeepSeekMessageContent()
)

data class DeepSeekMessageContent(
    val content: String = "",
    val reasoning_content: String? = null
)

enum class DeepSeekErrorType {
    TIMEOUT,
    AUTH,
    NETWORK,
    SERVICE_UNAVAILABLE,
    UNKNOWN
}

data class DeepSeekCallResult(
    val content: String?,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val errorType: DeepSeekErrorType? = null,
    val errorMessage: String? = null
) {
    val isSuccess: Boolean
        get() = !content.isNullOrBlank()
}

data class DeepSeekStreamChunk(
    val seq: Long,
    val content: String? = null,
    val reasoningContent: String? = null
)

data class DeepSeekTokenStreamResult(
    val content: String,
    val reasoningContent: String,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val firstDeltaMs: Long?
)
```

- [ ] **Step 2: Update DeepSeekClient.kt**

Remove the extracted model definitions (lines 29-98). The `@Component class DeepSeekClient` and all its private methods/helpers remain. The private `ClassifiedFailure` and `DeltaParts` data classes stay in this file.

Replace lines 1-28 (package + imports) — imports remain largely the same since models are in the same package. The key change: the `import` list for models is now unnecessary (same package). However, the import for `DeepSeekProperties` and external deps (Jackson, Spring, etc.) must remain.

- [ ] **Step 3: Update files that import DeepSeek models**

Search for all files importing deepseek types and verify they still compile.

Files importing from `com.eduapp.backen.integration.deepseek`:
- `DeepSeekStreamingGateway.kt` (main)
- `DeepSeekStreamingGatewayTest.kt` (test)
- `ReciteArticleService.kt` (main)
- `ReciteArticleServiceTest.kt` (test)
- `AssistantKoogOrchestrator.kt` (main)
- `AssistantKoogOrchestratorTest.kt` (test)
- `RecommendationService.kt` (main)
- `RecommendationServiceTest.kt` (test)
- `AssistantService.kt` (main)
- `AssistantServiceTest.kt` (test)
- `WrongBookTextCleanerService.kt` (main)

Since all types stay in the same package, imports like `import com.eduapp.backen.integration.deepseek.DeepSeekMessage` remain valid regardless of which file defines them. **No import changes needed.**

- [ ] **Step 4: Build backend**

```powershell
cd backen
.\gradlew.bat compileKotlin
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Run backend tests**

```powershell
.\gradlew.bat test
```

Expected: All tests pass.

---

### Task 4: Split EduApiClient.kt → Base HTTP Client + Domain API Files

**Files:**
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/EduHttpClient.kt` — shared HTTP infrastructure
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/AuthApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/SpaceApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/AnalyzeApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/ReciteArticleApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/AssistantApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/WrongBookApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/PlanApi.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/network/ReportApi.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/network/EduApiClient.kt` → replace with typealias or keep as delegation facade
- Modify: ALL 19 consumer files that instantiate or reference `EduApiClient`

**Interfaces:**
- Consumes: `EduApiClient.kt` (562 lines, 40+ endpoint methods)
- Produces: `EduHttpClient` (shared HTTP methods) + 8 domain API classes + `EduApiClient` convenience facade

**Architecture Decision:** Each domain API class takes `EduHttpClient` as a constructor parameter, keeping the shared HTTP configuration and error handling centralized.

- [ ] **Step 1: Create EduHttpClient.kt**

Extract the shared HTTP infrastructure (not domain endpoints):

```kotlin
package org.example.front.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.network.sockets.SocketTimeoutException as KtorSocketTimeoutException
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.*
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.example.front.model.ApiEnvelope
import org.example.front.model.SseStreamEvent

class EduHttpClient(baseUrl: String) {
    val json = Json { ignoreUnknownKeys = true }

    val client = HttpClient {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            requestTimeoutMillis = 35_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 35_000
        }
        install(Logging) {
            level = LogLevel.INFO
            logger = object : Logger {
                override fun log(message: String) { println("[Ktor] $message") }
            }
        }
        defaultRequest { url(baseUrl) }
    }

    // ... all private helper methods: post, patch, put, delete, get,
    // streamPostEvents, postWithoutData, requestWithData, envelopeError,
    // applyTimeout, mapErrorMessage, isNoActiveSpaceError
    // (lines 347-561 from original EduApiClient.kt, adjusted for member access)
}
```

The `EduHttpClient` exposes the private HTTP methods as `internal` so domain API classes in the same package can use them.

- [ ] **Step 2: Create AuthApi.kt**

```kotlin
package org.example.front.network

import org.example.front.model.*

class AuthApi(private val http: EduHttpClient) {
    suspend fun register(request: RegisterRequest): Result<UserProfile> =
        http.post("/api/auth/register", request)

    suspend fun login(request: LoginRequest): Result<UserProfile> =
        http.post("/api/auth/login", request)

    suspend fun updateProfile(request: ProfileUpdateRequest): Result<UserProfile> =
        http.patch("/api/auth/profile", request)
}
```

- [ ] **Step 3: Create SpaceApi.kt**

All space-related methods from EduApiClient (lines 192-292): `getSpaces`, `getCurrentSpace`, `getSpaceTemplates`, `getSpaceAssistantPersona`, `updateSpaceAssistantPersona`, `getSpaceCuratedContent`, `getSpaceWorkspaceConfig`, `updateSpaceWorkspaceConfig`, `getSpaceFeatureData`, `updateSpaceFeatureData`, `createSpace` (both overloads), `updateSpace` (both overloads), `deleteSpace`, `clearSpaceCountdown`, `activateSpace`.

- [ ] **Step 4: Create AnalyzeApi.kt**

Photo and recite analysis methods (lines 108-146): `analyzePhoto`, `analyzeRecite`, `streamPhotoAnalyze`, `streamReciteAnalyze`.

- [ ] **Step 5: Create ReciteArticleApi.kt**

Recite article CRUD (lines 148-181): `getReciteArticles`, `createReciteArticle` (both overloads), `updateReciteArticle` (both overloads), `deleteReciteArticle`.

- [ ] **Step 6: Create AssistantApi.kt**

Assistant chat (lines 118-298): `streamAssistantChat`, `assistantChat`, `getAssistantHistory`.

- [ ] **Step 7: Create WrongBookApi.kt**

Wrong book (lines 300-317): `getWrongBook`, `getKnowledgeTags`, `addWrongBookFromPhoto`, `updateWrongBookItem`, `deleteWrongBookItem`.

- [ ] **Step 8: Create PlanApi.kt**

Plans (lines 332-342): `getWeekPlans`, `createPlan`, `patchPlan`, `deletePlan`.

- [ ] **Step 9: Create ReportApi.kt**

Reports (lines 344-345): `getWeeklyReport`.

- [ ] **Step 10: Update EduApiClient.kt → thin facade**

Replace with a convenience typealias or thin delegation class:

```kotlin
package org.example.front.network

class EduApiClient(baseUrl: String) {
    private val http = EduHttpClient(baseUrl)

    val auth = AuthApi(http)
    val space = SpaceApi(http)
    val analyze = AnalyzeApi(http)
    val reciteArticle = ReciteArticleApi(http)
    val assistant = AssistantApi(http)
    val wrongBook = WrongBookApi(http)
    val recommendations = org.example.front.network.RecommendationApi(http)
    val plans = PlanApi(http)
    val reports = ReportApi(http)

    // Backward-compatible delegation methods for existing callers
    // (only if needed — alternative: update all callers to use the .domain pattern)
}
```

**CRITICAL DECISION POINT:** The 19 consumer files currently call methods directly like `eduApiClient.getSpaces(userId)`. After this split, they would call `eduApiClient.space.getSpaces(userId)`. This requires updating ALL 19 files.

**Alternative (lower risk):** Keep `EduApiClient` as-is with delegation methods:

```kotlin
class EduApiClient(baseUrl: String) {
    private val http = EduHttpClient(baseUrl)
    private val spaceApi = SpaceApi(http)

    // Backward-compatible: existing callers don't change
    suspend fun getSpaces(userId: Long): Result<List<SpaceItem>> =
        spaceApi.getSpaces(userId)
}
```

This approach: internal structure is cleaned up, but the public API surface stays identical. **Recommend using this approach for Phase 1** to minimize risk and consumer changes.

- [ ] **Step 11: Verify all imports and consumer files**

Search for `import org.example.front.network.EduApiClient` across the project (19 files found). Since the public API surface does not change (backward-compatible delegation), no consumer file requires modification.

- [ ] **Step 12: Build frontend**

```powershell
cd front
.\gradlew.bat :composeApp:compileKotlinJvm
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 13: Run frontend tests**

```powershell
.\gradlew.bat :composeApp:test
```

Expected: All tests pass.

---

## Execution Order & Dependencies

```
Task 1 (Repositories.kt)  ──┐
                            ├── Parallel (backend-only, no shared deps)
Task 3 (DeepSeekClient.kt) ─┘

Task 2 (ApiModels.kt)  ──┐
                          ├── Parallel (frontend-only, no shared deps)
Task 4 (EduApiClient.kt) ─┘
```

Tasks 1+3 and 2+4 can be executed in parallel since they operate on different projects.

## Verification Checklist (After ALL Tasks)

- [ ] `cd backen && .\gradlew.bat build` passes
- [ ] `cd front && .\gradlew.bat :composeApp:build` passes
- [ ] All existing tests pass (zero behavioral regressions)
- [ ] No remaining references to deleted `Repositories.kt`
- [ ] `ApiModels.kt` file size reduced from 407 → ~50 lines
- [ ] `DeepSeekClient.kt` file size reduced from 703 → ~600 lines
- [ ] `EduApiClient.kt` file size reduced from 562 → ~100 lines (facade)
- [ ] All new files follow same code style as existing codebase
