package org.example.front.pages.plan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.example.front.model.QuickReaderMessage
import org.example.front.model.ReadingSectionContent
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

    suspend fun loadReadingSection(
        materialId: Long,
        sectionIndex: Int
    ): Result<ReadingSectionContent>

    suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit>

    suspend fun streamQuickReaderChat(
        materialId: Long,
        selectedText: String,
        anchor: String,
        question: String,
        action: String = "EXPLAIN",
        messages: List<QuickReaderMessage> = emptyList(),
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>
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

    override suspend fun loadReadingSection(
        materialId: Long,
        sectionIndex: Int
    ): Result<ReadingSectionContent> {
        return apiClient.getReadingMaterialContent(
            materialId = materialId,
            sectionIndex = sectionIndex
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
        selectedText: String,
        anchor: String,
        question: String,
        action: String,
        messages: List<QuickReaderMessage>,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return apiClient.streamQuickReaderChat(
            materialId = materialId,
            selectedText = selectedText,
            anchor = anchor,
            question = question,
            action = action,
            messages = messages,
            onEvent = onEvent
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

    suspend fun loadReadingSection(
        materialId: Long,
        sectionIndex: Int
    ): Result<ReadingSectionContent> =
        repository.loadReadingSection(materialId, sectionIndex)

    suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit> =
        repository.saveReadingProgress(materialId, anchor, percent)

    suspend fun streamQuickReaderChat(
        materialId: Long,
        selectedText: String,
        anchor: String,
        question: String,
        action: String = "EXPLAIN",
        messages: List<QuickReaderMessage> = emptyList(),
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> =
        repository.streamQuickReaderChat(
            materialId = materialId,
            selectedText = selectedText,
            anchor = anchor,
            question = question,
            action = action,
            messages = messages,
            onEvent = onEvent
        )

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
