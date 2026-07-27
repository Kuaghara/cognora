package org.example.front.pages.space

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceWorkspaceAssistantCard
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.network.EduApiClient
import org.example.front.pages.plan.detectLearningSpacePreset
import org.example.front.pages.plan.DEFAULT_ASSISTANT_AVATAR
import org.example.front.pages.plan.DEFAULT_ASSISTANT_BIO
import org.example.front.pages.plan.DEFAULT_ASSISTANT_NAME
import org.example.front.pages.plan.defaultVisibleSecondaryFeatureCodes
import org.example.front.pages.plan.normalizeSecondaryFeatureCodes
import org.example.front.pages.plan.toApiSecondaryFeatureCodes
import org.example.front.pages.plan.toDisplaySecondaryFeatureCodes
import kotlin.math.absoluteValue
import kotlin.time.Clock

internal const val SPACE_TEMPLATE_POSTGRAD = "POSTGRAD"
internal const val SPACE_TEMPLATE_CET = "CET"
internal const val SPACE_TEMPLATE_CUSTOM = "CUSTOM"

internal fun defaultSpaceTemplateOptions(): List<SpaceTemplateOption> = listOf(
    SpaceTemplateOption(
        code = SPACE_TEMPLATE_POSTGRAD,
        label = "考研冲刺",
        defaultSpaceName = "考研冲刺空间",
        description = "预置考研学习模块和内容入口",
        isPreset = true
    ),
    SpaceTemplateOption(
        code = SPACE_TEMPLATE_CET,
        label = "英语四六级",
        defaultSpaceName = "四六级冲刺空间",
        description = "预置词汇、听力、写作相关学习模块",
        isPreset = true
    ),
    SpaceTemplateOption(
        code = SPACE_TEMPLATE_CUSTOM,
        label = "自定义空间",
        defaultSpaceName = "自定义学习空间",
        description = "手动命名并按你的需求自由配置",
        isPreset = false
    )
)

/** 学习空间页面的完整 UI 状态。 */
data class SpaceUiState(
    val userId: Long? = null,
    val currentSpace: SpaceItem? = null,
    val spaces: List<SpaceItem> = emptyList(),
    val isLoading: Boolean = false,
    val isMutating: Boolean = false,
    val pendingSpaceId: Long? = null,
    val hasSyncedOnce: Boolean = false,
    val requiresOnboarding: Boolean = false,
    val templateOptions: List<SpaceTemplateOption> = defaultSpaceTemplateOptions(),
    val assistantPersonaBySpace: Map<Long, SpaceAssistantPersona> = emptyMap(),
    val workspaceConfigBySpace: Map<Long, SpaceWorkspaceConfig> = emptyMap(),
    val errorMessage: String? = null,
    val spaceChangedToken: Long = 0L
)

/**
 * 学习空间状态管理器，负责空间列表、激活、创建、删除以及助教/工作区配置。
 *
 * ## 职责
 * - 绑定用户并加载空间列表、模板、当前空间等数据
 * - 创建/激活/删除/更新学习空间
 * - 管理空间助教人设和工作区功能配置
 * - 通过 [spaceChangedToken] 向外通知空间切换事件
 */
class SpaceStateHolder(
    private val apiClient: EduApiClient
) {
    private data class SpaceDetailsSnapshot(
        val space: SpaceItem,
        val persona: SpaceAssistantPersona?,
        val workspaceConfig: SpaceWorkspaceConfig?
    )

    private var boundUserId: Long? = null
    private val refreshMutex = Mutex()

    var uiState by mutableStateOf(SpaceUiState())
        private set

    /** 绑定当前用户 ID，首次绑定时自动加载空间数据。 */
    suspend fun bindUser(userId: Long?) {
        if (userId == null || userId <= 0L) {
            boundUserId = null
            uiState = SpaceUiState()
            return
        }
        if (boundUserId == userId && uiState.hasSyncedOnce) return

        boundUserId = userId
        uiState = SpaceUiState(
            userId = userId,
            isLoading = true
        )
        refreshInternal(emitSpaceChanged = false)
    }

    /** 刷新空间列表（不发射空间切换事件）。 */
    suspend fun refreshSpaces() {
        refreshInternal(emitSpaceChanged = false)
    }

    /** 激活指定空间（切换当前空间）。 */
    suspend fun activateSpace(spaceId: Long): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = spaceId,
            errorMessage = null
        )

        val activateResult = apiClient.activateSpace(spaceId, userId)
        if (activateResult.isFailure) {
            val message = activateResult.exceptionOrNull()?.message ?: "切换空间失败"
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                errorMessage = message
            )
            return Result.failure(IllegalStateException(message))
        }

        val refreshed = refreshInternal(emitSpaceChanged = true)
        uiState = uiState.copy(
            isMutating = false,
            pendingSpaceId = null
        )
        return refreshed
    }

    /** 创建学习空间，可选择创建后立即激活。 */
    suspend fun createSpace(
        name: String?,
        templateType: String? = null,
        goal: String? = null,
        targetDate: String? = null,
        activateAfterCreate: Boolean = false
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val normalizedTemplateType = templateType
            ?.trim()
            ?.uppercase()
            .orEmpty()
            .ifBlank { SPACE_TEMPLATE_CUSTOM }
        val safeName = name?.trim()?.ifBlank { null }
        if (normalizedTemplateType == SPACE_TEMPLATE_CUSTOM && safeName.isNullOrBlank()) {
            return Result.failure(IllegalStateException("空间名称不能为空"))
        }

        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = null,
            errorMessage = null
        )
        val createResult = apiClient.createSpace(
            userId = userId,
            name = safeName,
            templateType = normalizedTemplateType,
            goal = goal?.trim()?.ifBlank { null },
            targetDate = targetDate?.trim()?.ifBlank { null }
        )
        if (createResult.isFailure) {
            val message = createResult.exceptionOrNull()?.message ?: "创建空间失败"
            uiState = uiState.copy(
                isMutating = false,
                errorMessage = message
            )
            return Result.failure(IllegalStateException(message))
        }

        val created = createResult.getOrNull()
        val nextResult = if (activateAfterCreate && created != null) {
            apiClient.activateSpace(created.id, userId)
                .fold(
                    onSuccess = { refreshInternal(emitSpaceChanged = true) },
                    onFailure = { error -> Result.failure(error) }
                )
        } else {
            refreshInternal(emitSpaceChanged = false)
        }

        uiState = uiState.copy(
            isMutating = false,
            pendingSpaceId = null
        )
        return nextResult
    }

    /** 更新学习空间的目标日期。 */
    suspend fun updateSpaceTargetDate(
        id: Long,
        targetDate: String?
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val normalizedTargetDate = targetDate?.trim()?.ifBlank { null }
        if (normalizedTargetDate != null && parseSpaceDate(normalizedTargetDate) == null) {
            return Result.failure(IllegalStateException("目标日格式错误，请使用 YYYY-MM-DD"))
        }

        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = id,
            errorMessage = null
        )
        val updateResult = apiClient.updateSpace(
            id = id,
            userId = userId,
            targetDate = normalizedTargetDate
        )

        if (updateResult.isFailure) {
            val message = updateResult.exceptionOrNull()?.message ?: "更新目标日失败"
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                errorMessage = message
            )
            return Result.failure(IllegalStateException(message))
        }

        val emitChange = uiState.currentSpace?.id == id
        val refreshed = refreshInternal(emitSpaceChanged = emitChange)
        uiState = uiState.copy(
            isMutating = false,
            pendingSpaceId = null
        )
        return refreshed
    }

    /** 同时更新学习空间的目标和考试日期。 */
    suspend fun updateSpaceGoalAndTargetDate(
        id: Long,
        goal: String,
        targetDate: String?
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val normalizedTargetDate = targetDate?.trim()?.ifBlank { null }
        if (normalizedTargetDate != null && parseSpaceDate(normalizedTargetDate) == null) {
            return Result.failure(IllegalStateException("目标日格式错误，请使用 YYYY-MM-DD"))
        }
        val normalizedGoal = goal.trim()
        if (normalizedTargetDate != null && normalizedGoal.isBlank()) {
            return Result.failure(IllegalStateException("设置目标日时请填写目标"))
        }

        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = id,
            errorMessage = null
        )

        val updateResult = apiClient.updateSpace(
            id = id,
            userId = userId,
            goal = normalizedGoal,
            targetDate = normalizedTargetDate
        )

        if (updateResult.isFailure) {
            val message = updateResult.exceptionOrNull()?.message ?: "更新目标信息失败"
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                errorMessage = message
            )
            return Result.failure(IllegalStateException(message))
        }

        val emitChange = uiState.currentSpace?.id == id
        val refreshed = refreshInternal(emitSpaceChanged = emitChange)
        uiState = uiState.copy(
            isMutating = false,
            pendingSpaceId = null
        )
        return refreshed
    }

    /** 删除学习空间，若删除的是当前空间则自动切换到第一个可用空间。 */
    suspend fun deleteSpace(id: Long): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val deletingCurrent = uiState.currentSpace?.id == id
        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = id,
            errorMessage = null
        )

        val deleteResult = apiClient.deleteSpace(id = id, userId = userId)
        if (deleteResult.isFailure) {
            val message = deleteResult.exceptionOrNull()?.message ?: "删除空间失败"
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                errorMessage = message
            )
            return Result.failure(IllegalStateException(message))
        }

        var refreshed = refreshInternal(emitSpaceChanged = deletingCurrent)
        if (uiState.requiresOnboarding && uiState.spaces.isNotEmpty()) {
            val fallbackId = uiState.spaces.first().id
            val activateResult = apiClient.activateSpace(fallbackId, userId)
            refreshed = if (activateResult.isSuccess) {
                refreshInternal(emitSpaceChanged = true)
            } else {
                Result.failure(
                    IllegalStateException(
                        activateResult.exceptionOrNull()?.message ?: "删除后自动切换空间失败"
                    )
                )
            }
        }

        uiState = uiState.copy(
            isMutating = false,
            pendingSpaceId = null
        )
        return refreshed
    }

    /** 更新指定空间的助教人设。 */
    suspend fun updateAssistantPersona(
        spaceId: Long,
        assistantName: String,
        assistantAvatarKey: String,
        assistantBio: String
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = spaceId,
            errorMessage = null
        )

        val result = apiClient.updateSpaceAssistantPersona(
            spaceId = spaceId,
            request = SpaceAssistantPersonaUpdateRequest(
                userId = userId,
                assistantName = assistantName.trim().ifBlank { DEFAULT_ASSISTANT_NAME },
                assistantAvatarKey = assistantAvatarKey.trim().ifBlank { DEFAULT_ASSISTANT_AVATAR },
                assistantBio = assistantBio
                    .replace("\r\n", "\n")
                    .trim()
                    .ifBlank { DEFAULT_ASSISTANT_BIO }
            )
        )

        return if (result.isSuccess) {
            val saved = result.getOrNull()
            val currentWorkspace = uiState.workspaceConfigBySpace[spaceId]
            val updatedWorkspace = if (saved != null && currentWorkspace != null) {
                currentWorkspace.copy(
                    assistantCard = currentWorkspace.assistantCard.copy(
                        assistantName = saved.assistantName,
                        personaDescription = buildPersonaDescription(saved.assistantBio),
                        quickAskEnabled = true
                    )
                )
            } else {
                null
            }
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                assistantPersonaBySpace = if (saved == null) {
                    uiState.assistantPersonaBySpace
                } else {
                    uiState.assistantPersonaBySpace + (spaceId to saved)
                },
                workspaceConfigBySpace = if (updatedWorkspace == null) {
                    uiState.workspaceConfigBySpace
                } else {
                    uiState.workspaceConfigBySpace + (spaceId to updatedWorkspace)
                }
            )
            Result.success(Unit)
        } else {
            val message = result.exceptionOrNull()?.message ?: "保存助教名片失败"
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                errorMessage = message
            )
            Result.failure(IllegalStateException(message))
        }
    }

    /** 更新指定空间的工作区功能配置。 */
    suspend fun updateWorkspaceConfig(
        spaceId: Long,
        secondaryFeatureCodes: List<String>
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val targetSpace = uiState.spaces.firstOrNull { it.id == spaceId }
        val preset = detectLearningSpacePreset(targetSpace?.displayNameText().orEmpty())
        val normalizedDisplayCodes = normalizeSecondaryFeatureCodes(
            codes = secondaryFeatureCodes,
            preset = preset
        )

        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = spaceId,
            errorMessage = null
        )

        val result = apiClient.updateSpaceWorkspaceConfig(
            spaceId = spaceId,
            request = SpaceWorkspaceConfigUpdateRequest(
                userId = userId,
                secondaryFeatures = toApiSecondaryFeatureCodes(normalizedDisplayCodes)
            )
        )

        return if (result.isSuccess) {
            val persona = uiState.assistantPersonaBySpace[spaceId]
            val savedConfig = normalizeWorkspaceConfig(
                spaceId = spaceId,
                spaceName = targetSpace?.displayNameText().orEmpty(),
                config = result.getOrNull(),
                persona = persona
            )
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                workspaceConfigBySpace = uiState.workspaceConfigBySpace + (spaceId to savedConfig)
            )
            Result.success(Unit)
        } else {
            val message = result.exceptionOrNull()?.message ?: "保存小功能配置失败"
            uiState = uiState.copy(
                isMutating = false,
                pendingSpaceId = null,
                errorMessage = message
            )
            Result.failure(IllegalStateException(message))
        }
    }

    private suspend fun refreshInternal(emitSpaceChanged: Boolean): Result<Unit> = refreshMutex.withLock {
        val userId = boundUserId ?: return@withLock Result.failure(IllegalStateException("用户未登录"))
        val beforeSpaceId = uiState.currentSpace?.id
        val keepExisting = uiState.hasSyncedOnce && uiState.spaces.isNotEmpty()
        uiState = uiState.copy(
            isLoading = !keepExisting,
            errorMessage = null
        )

        coroutineScope {
        val spacesDeferred = async { apiClient.getSpaces(userId) }
        val currentDeferred = async { apiClient.getCurrentSpace(userId) }
        val templatesDeferred = async { apiClient.getSpaceTemplates(userId) }

        val spacesResult = spacesDeferred.await()
        val currentResult = currentDeferred.await()
        val templatesResult = templatesDeferred.await()
        val currentError = currentResult.exceptionOrNull()
        val noActiveSpace = apiClient.isNoActiveSpaceError(currentError)

        val fetchedSpaces = spacesResult.getOrElse { uiState.spaces }
        val activeFromList = fetchedSpaces.firstOrNull { it.isActive == true }
        val currentSpace = currentResult.getOrNull() ?: activeFromList
        val spaces = when {
            fetchedSpaces.isNotEmpty() -> fetchedSpaces
            currentSpace != null -> listOf(currentSpace)
            else -> fetchedSpaces
        }

        val personaDeferredBySpaceId = spaces.associate { space ->
            space.id to async {
                apiClient.getSpaceAssistantPersona(spaceId = space.id, userId = userId).getOrNull()
            }
        }
        val workspaceConfigDeferredBySpaceId = spaces.associate { space ->
            space.id to async {
                apiClient.getSpaceWorkspaceConfig(spaceId = space.id, userId = userId).getOrNull()
            }
        }
        val snapshots = spaces.map { space ->
            SpaceDetailsSnapshot(
                space = space,
                persona = personaDeferredBySpaceId.getValue(space.id).await(),
                workspaceConfig = workspaceConfigDeferredBySpaceId.getValue(space.id).await()
            )
        }

        val personaMap = snapshots.mapNotNull { snapshot ->
            snapshot.persona?.let { persona -> snapshot.space.id to persona }
        }.toMap()

        val workspaceConfigMap = snapshots.associate { snapshot ->
            snapshot.space.id to normalizeWorkspaceConfig(
                spaceId = snapshot.space.id,
                spaceName = snapshot.space.displayNameText(),
                config = snapshot.workspaceConfig,
                persona = snapshot.persona
            )
        }

        val templateOptions = templatesResult
            .getOrNull()
            ?.ifEmpty { defaultSpaceTemplateOptions() }
            ?: uiState.templateOptions.ifEmpty { defaultSpaceTemplateOptions() }

        val errorMessage = when {
            noActiveSpace -> null
            currentResult.isFailure -> currentError?.message
            spacesResult.isFailure -> spacesResult.exceptionOrNull()?.message
            else -> null
        }

        val nowRequiresOnboarding = noActiveSpace && currentSpace == null && spaces.isEmpty()
        val changed = beforeSpaceId != currentSpace?.id
        val nextToken = if (emitSpaceChanged && changed) {
            uiState.spaceChangedToken + 1L
        } else {
            uiState.spaceChangedToken
        }

        uiState = uiState.copy(
            userId = userId,
            currentSpace = currentSpace,
            spaces = spaces,
            isLoading = false,
            hasSyncedOnce = true,
            requiresOnboarding = nowRequiresOnboarding,
            templateOptions = templateOptions,
            assistantPersonaBySpace = personaMap,
            workspaceConfigBySpace = workspaceConfigMap,
            errorMessage = errorMessage,
            spaceChangedToken = nextToken
        )

        if (errorMessage.isNullOrBlank()) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(errorMessage))
        }
        }
    }

    private fun normalizeWorkspaceConfig(
        spaceId: Long,
        spaceName: String,
        config: SpaceWorkspaceConfig?,
        persona: SpaceAssistantPersona?
    ): SpaceWorkspaceConfig {
        if (config == null) {
            return buildFallbackWorkspaceConfig(
                spaceId = spaceId,
                spaceName = spaceName,
                persona = persona
            )
        }
        val preset = detectLearningSpacePreset(spaceName)
        val normalizedSecondary = normalizeSecondaryFeatureCodes(
            codes = toDisplaySecondaryFeatureCodes(config.secondaryFeatures, preset),
            preset = preset
        )
        val assistantName = config.assistantCard.assistantName.trim()
            .ifBlank { persona?.assistantName?.trim().orEmpty() }
            .ifBlank { DEFAULT_ASSISTANT_NAME }
        val assistantBio = persona?.assistantBio
            ?.replace("\r\n", "\n")
            ?.trim()
            .orEmpty()
            .ifBlank { config.assistantCard.personaDescription.trim() }
            .ifBlank { DEFAULT_ASSISTANT_BIO }
        return config.copy(
            secondaryFeatures = normalizedSecondary,
            assistantCard = config.assistantCard.copy(
                assistantName = assistantName,
                personaDescription = buildPersonaDescription(assistantBio),
                quickAskEnabled = true
            )
        )
    }

    private fun buildFallbackWorkspaceConfig(
        spaceId: Long,
        spaceName: String,
        persona: SpaceAssistantPersona?
    ): SpaceWorkspaceConfig {
        val safePersona = persona ?: SpaceAssistantPersona(
            spaceId = spaceId,
            assistantName = DEFAULT_ASSISTANT_NAME,
            assistantAvatarKey = DEFAULT_ASSISTANT_AVATAR,
            assistantBio = DEFAULT_ASSISTANT_BIO
        )
        val preset = detectLearningSpacePreset(spaceName)
        return SpaceWorkspaceConfig(
            spaceId = spaceId,
            primaryFeatures = listOf("plan", "wrongbook"),
            secondaryFeatures = defaultVisibleSecondaryFeatureCodes(preset),
            assistantCard = SpaceWorkspaceAssistantCard(
                title = DEFAULT_ASSISTANT_NAME,
                assistantName = safePersona.assistantName,
                personaDescription = buildPersonaDescription(safePersona.assistantBio),
                quickAskEnabled = true
            )
        )
    }
    private fun buildPersonaDescription(assistantBio: String): String {
        return assistantBio
            .replace("\r\n", "\n")
            .trim()
            .ifBlank { DEFAULT_ASSISTANT_BIO }
    }
}

/** 获取学习空间的显示名称。 */
fun SpaceItem.displayNameText(): String {
    return name.trim()
        .ifBlank { title.orEmpty().trim() }
        .ifBlank { "未命名空间" }
}

/** 获取学习空间的目标文本。 */
fun SpaceItem.goalText(): String? {
    return goal?.trim()?.ifBlank { null }
        ?: description?.trim()?.ifBlank { null }
}

/** 获取学习空间的考试日期文本。 */
fun SpaceItem.targetExamDateText(): String? {
    return targetExamDate?.trim()?.ifBlank { null }
        ?: targetDate?.trim()?.ifBlank { null }
        ?: examDate?.trim()?.ifBlank { null }
}

/** 获取考试日期的人友好标签（如"考试日：2026年7月27日"）。 */
fun SpaceItem.targetExamDateLabel(): String {
    val targetRaw = targetExamDateText() ?: return "考试日未设置"
    val targetDate = parseSpaceDate(targetRaw) ?: return "考试日：$targetRaw"
    return "考试日：${targetDate.year}年${targetDate.month.ordinal + 1}月${targetDate.day}日"
}

/** 获取考试日倒计时标签（如"D-30"、"D-Day"、"D+5"）。 */
fun SpaceItem.dDayLabel(now: LocalDate = todayLocalDate()): String? {
    val targetRaw = targetExamDateText() ?: return null
    val targetDate = parseSpaceDate(targetRaw) ?: return null
    val diff = now.daysUntil(targetDate)
    return when {
        diff > 0 -> "D-$diff"
        diff == 0 -> "D-Day"
        else -> "D+${diff.absoluteValue}"
    }
}

private fun parseSpaceDate(raw: String): LocalDate? {
    val normalized = raw.trim()
    if (normalized.isBlank()) return null
    val datePart = normalized.take(10)
    return runCatching { LocalDate.parse(datePart) }.getOrNull()
}

private fun todayLocalDate(): LocalDate {
    return Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date
}
