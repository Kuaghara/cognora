package org.example.front.pages.plan

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.example.front.model.PlanCreateRequest
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceCuratedContentPage
import org.example.front.model.SpaceFeatureDataUpdateRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient
import org.example.front.pages.space.SpaceRepository
import org.example.front.pages.space.parseSpaceDate

internal data class LearningSpaceMiniFeaturePayloads(
    val resources: JsonElement? = null,
    val writingTemplates: JsonElement? = null,
    val schoolCard: JsonElement? = null,
    val pastExamCheckins: JsonElement? = null,
    val politicsChecklist: JsonElement? = null
)

internal class LearningSpaceRefreshEvents {
    private val _events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val events: SharedFlow<Unit> = _events.asSharedFlow()

    fun notifyChanged() {
        _events.tryEmit(Unit)
    }
}

internal interface LearningSpaceMutationUseCase {
    suspend fun updateWorkspaceConfig(
        userId: Long,
        spaceId: Long,
        secondaryCodes: List<String>
    ): Result<Unit>

    suspend fun updateTargetPlan(
        userId: Long,
        spaceId: Long,
        goal: String,
        targetDate: String?
    ): Result<Unit>
}

internal class DefaultLearningSpaceMutationUseCase(
    private val spaceRepository: SpaceRepository,
    private val refreshEvents: LearningSpaceRefreshEvents
) : LearningSpaceMutationUseCase {
    override suspend fun updateWorkspaceConfig(
        userId: Long,
        spaceId: Long,
        secondaryCodes: List<String>
    ): Result<Unit> {
        return spaceRepository.updateWorkspaceConfig(
            spaceId = spaceId,
            request = SpaceWorkspaceConfigUpdateRequest(
                userId = userId,
                secondaryFeatures = toApiSecondaryFeatureCodes(secondaryCodes)
            )
        ).map { }
            .onSuccess { refreshEvents.notifyChanged() }
    }

    override suspend fun updateTargetPlan(
        userId: Long,
        spaceId: Long,
        goal: String,
        targetDate: String?
    ): Result<Unit> {
        val normalizedTargetDate = targetDate?.trim()?.ifBlank { null }
        if (normalizedTargetDate != null && parseSpaceDate(normalizedTargetDate) == null) {
            return Result.failure(IllegalStateException("目标日格式错误，请使用 YYYY-MM-DD"))
        }
        val normalizedGoal = goal.trim()
        if (normalizedTargetDate != null && normalizedGoal.isBlank()) {
            return Result.failure(IllegalStateException("设置目标日时请填写目标"))
        }

        return spaceRepository.updateSpace(
            id = spaceId,
            request = SpaceUpdateRequest(
                userId = userId,
                goal = normalizedGoal,
                examDate = normalizedTargetDate
            )
        ).map { }
            .onSuccess { refreshEvents.notifyChanged() }
    }
}

internal interface LearningSpaceRepository {
    suspend fun loadOutcomes(userId: Long): LearningOutcomesUiState

    suspend fun loadCuratedContent(
        spaceId: Long,
        userId: Long,
        page: Int = 1,
        size: Int = 20
    ): Result<SpaceCuratedContentPage>

    suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit>

    suspend fun streamQuickReaderChat(
        materialId: Long,
        quickSessionId: String,
        selectedText: String,
        contextBefore: String,
        contextAfter: String,
        anchor: String,
        question: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>

    suspend fun saveQuickReaderConversation(
        quickSessionId: String,
        title: String?
    ): Result<String>

    suspend fun loadSummary(
        userId: Long,
        preset: LearningSpacePreset,
        persona: SpaceAssistantPersona?
    ): Result<RecentSummaryUi>

    suspend fun loadMiniFeaturePayloads(
        spaceId: Long,
        userId: Long
    ): LearningSpaceMiniFeaturePayloads

    suspend fun updateFeatureData(
        spaceId: Long,
        userId: Long,
        featureCode: String,
        payload: JsonElement
    ): Result<Unit>
}

internal class DefaultLearningSpaceRepository(
    private val apiClient: EduApiClient
) : LearningSpaceRepository {
    override suspend fun loadOutcomes(userId: Long): LearningOutcomesUiState {
        return loadLearningOutcomes(userId = userId, apiClient = apiClient)
    }

    override suspend fun loadCuratedContent(
        spaceId: Long,
        userId: Long,
        page: Int,
        size: Int
    ): Result<SpaceCuratedContentPage> {
        return apiClient.getSpaceCuratedContent(spaceId = spaceId, userId = userId, page = page, size = size)
    }

    override suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit> {
        return apiClient.saveReadingProgress(
            materialId = materialId,
            anchor = anchor,
            percent = percent
        )
    }

    override suspend fun streamQuickReaderChat(
        materialId: Long,
        quickSessionId: String,
        selectedText: String,
        contextBefore: String,
        contextAfter: String,
        anchor: String,
        question: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return apiClient.streamQuickReaderChat(
            materialId = materialId,
            quickSessionId = quickSessionId,
            selectedText = selectedText,
            anchor = anchor,
            contextBefore = contextBefore,
            contextAfter = contextAfter,
            question = question,
            onEvent = onEvent
        )
    }

    override suspend fun saveQuickReaderConversation(
        quickSessionId: String,
        title: String?
    ): Result<String> {
        return apiClient.saveQuickReaderConversation(
            quickSessionId = quickSessionId,
            title = title
        )
    }

    override suspend fun loadSummary(
        userId: Long,
        preset: LearningSpacePreset,
        persona: SpaceAssistantPersona?
    ): Result<RecentSummaryUi> {
        return generateRecentSummary(
            userId = userId,
            preset = preset,
            currentPersona = persona,
            apiClient = apiClient
        )
    }

    override suspend fun loadMiniFeaturePayloads(
        spaceId: Long,
        userId: Long
    ): LearningSpaceMiniFeaturePayloads = coroutineScope {
        val resourcesDeferred = async {
            apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeatureCommonResourceList)
        }
        val templatesDeferred = async {
            apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeatureCetWritingTemplates)
        }
        val schoolCardDeferred = async {
            apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeaturePostgradSchoolCard)
        }
        val pastExamDeferred = async {
            apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeaturePostgradPastExamCheckin)
        }
        val politicsDeferred = async {
            apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeaturePostgradPoliticsChecklist)
        }

        LearningSpaceMiniFeaturePayloads(
            resources = resourcesDeferred.await().getOrNull()?.payload,
            writingTemplates = templatesDeferred.await().getOrNull()?.payload,
            schoolCard = schoolCardDeferred.await().getOrNull()?.payload,
            pastExamCheckins = pastExamDeferred.await().getOrNull()?.payload,
            politicsChecklist = politicsDeferred.await().getOrNull()?.payload
        )
    }

    override suspend fun updateFeatureData(
        spaceId: Long,
        userId: Long,
        featureCode: String,
        payload: JsonElement
    ): Result<Unit> {
        return apiClient.updateSpaceFeatureData(
            spaceId = spaceId,
            featureCode = featureCode,
            request = SpaceFeatureDataUpdateRequest(
                userId = userId,
                payload = payload
            )
        ).map { }
    }
}

internal class LearningSpaceUseCases(
    private val repository: LearningSpaceRepository,
    private val mutationUseCase: LearningSpaceMutationUseCase
) {
    suspend fun loadOutcomes(userId: Long): LearningOutcomesUiState =
        repository.loadOutcomes(userId)

    suspend fun loadCuratedContent(
        spaceId: Long,
        userId: Long,
        page: Int = 1,
        size: Int = 20
    ): Result<SpaceCuratedContentPage> =
        repository.loadCuratedContent(spaceId, userId, page, size)

    suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit> =
        repository.saveReadingProgress(materialId, anchor, percent)

    suspend fun streamQuickReaderChat(
        materialId: Long,
        quickSessionId: String,
        selectedText: String,
        contextBefore: String,
        contextAfter: String,
        anchor: String,
        question: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> =
        repository.streamQuickReaderChat(
            materialId = materialId,
            quickSessionId = quickSessionId,
            selectedText = selectedText,
            contextBefore = contextBefore,
            contextAfter = contextAfter,
            anchor = anchor,
            question = question,
            onEvent = onEvent
        )

    suspend fun saveQuickReaderConversation(
        quickSessionId: String,
        title: String?
    ): Result<String> =
        repository.saveQuickReaderConversation(quickSessionId, title)

    suspend fun updateWorkspaceConfig(
        userId: Long,
        spaceId: Long,
        secondaryCodes: List<String>
    ): Result<Unit> =
        mutationUseCase.updateWorkspaceConfig(
            userId = userId,
            spaceId = spaceId,
            secondaryCodes = secondaryCodes
        )

    suspend fun updateTargetPlan(
        userId: Long,
        spaceId: Long,
        goal: String,
        targetDate: String?
    ): Result<Unit> =
        mutationUseCase.updateTargetPlan(
            userId = userId,
            spaceId = spaceId,
            goal = goal,
            targetDate = targetDate
        )

    suspend fun loadSummary(
        userId: Long,
        preset: LearningSpacePreset,
        persona: SpaceAssistantPersona?
    ): Result<RecentSummaryUi> =
        repository.loadSummary(userId, preset, persona)

    suspend fun loadMiniFeaturePayloads(
        spaceId: Long,
        userId: Long
    ): LearningSpaceMiniFeaturePayloads =
        repository.loadMiniFeaturePayloads(spaceId, userId)

    suspend fun updateFeatureData(
        spaceId: Long,
        userId: Long,
        featureCode: String,
        payload: JsonElement
    ): Result<Unit> =
        repository.updateFeatureData(spaceId, userId, featureCode, payload)
}

internal interface LearningSpaceAiWorkbenchRepository {
    suspend fun loadWeekPlans(userId: Long, weekStart: String): List<StudyPlanItem>
    suspend fun loadWrongBook(userId: Long): List<WrongBookItem>
    suspend fun loadWeeklyReport(userId: Long): WeeklyReport?
    suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem>
    suspend fun deletePlan(userId: Long, planId: Long): Result<Unit>
}

internal class DefaultLearningSpaceAiWorkbenchRepository(
    private val apiClient: EduApiClient
) : LearningSpaceAiWorkbenchRepository {
    override suspend fun loadWeekPlans(userId: Long, weekStart: String): List<StudyPlanItem> {
        return apiClient.getWeekPlans(userId = userId, weekStart = weekStart)
            .getOrNull()
            ?.tasks
            .orEmpty()
    }

    override suspend fun loadWrongBook(userId: Long): List<WrongBookItem> {
        return apiClient.getWrongBook(userId).getOrNull().orEmpty()
    }

    override suspend fun loadWeeklyReport(userId: Long): WeeklyReport? {
        return apiClient.getWeeklyReport(userId).getOrNull()
    }

    override suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem> {
        return apiClient.createPlan(request)
    }

    override suspend fun deletePlan(userId: Long, planId: Long): Result<Unit> {
        return apiClient.deletePlan(userId = userId, planId = planId).map { }
    }
}

internal val learningSpacePayloadJson = Json { ignoreUnknownKeys = true }

internal inline fun <reified T> decodeLearningSpacePayload(
    payload: JsonElement,
    fallback: T
): T {
    return runCatching {
        learningSpacePayloadJson.decodeFromJsonElement<T>(payload)
    }.getOrDefault(fallback)
}

internal inline fun <reified T> encodeLearningSpacePayload(value: T): JsonElement {
    return learningSpacePayloadJson.encodeToJsonElement(value)
}
