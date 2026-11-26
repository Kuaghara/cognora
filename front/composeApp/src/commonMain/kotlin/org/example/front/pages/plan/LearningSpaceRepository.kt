package org.example.front.pages.plan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.example.front.model.SpaceCuratedContentPage
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient
import org.example.front.pages.space.SpaceRepository
import org.example.front.pages.space.parseSpaceDate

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
        action: String = "EXPLAIN",
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>

    suspend fun saveQuickReaderConversation(
        quickSessionId: String,
        title: String?
    ): Result<String>
}

internal class DefaultLearningSpaceRepository(
    private val apiClient: EduApiClient
) : LearningSpaceRepository {
    override suspend fun loadCuratedContent(
        spaceId: Long,
        userId: Long,
        page: Int,
        size: Int
    ): Result<SpaceCuratedContentPage> {
        return apiClient.getSpaceCuratedContent(
            spaceId = spaceId,
            userId = userId,
            page = page,
            size = size
        )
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
        action: String,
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
            action = action,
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
}

internal class LearningSpaceUseCases(
    private val repository: LearningSpaceRepository,
    private val mutationUseCase: LearningSpaceMutationUseCase
) {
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
        action: String = "EXPLAIN",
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
            action = action,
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
}
