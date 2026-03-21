package org.example.front.pages.space

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

class SpaceStateHolder(
    private val apiClient: EduApiClient
) {
    private var boundUserId: Long? = null

    var uiState by mutableStateOf(SpaceUiState())
        private set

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

    suspend fun refreshSpaces() {
        refreshInternal(emitSpaceChanged = false)
    }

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

    suspend fun updateSpace(
        id: Long,
        name: String
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val safeName = name.trim()
        if (safeName.isBlank()) {
            return Result.failure(IllegalStateException("空间名称不能为空"))
        }

        uiState = uiState.copy(
            isMutating = true,
            pendingSpaceId = id,
            errorMessage = null
        )
        val updateResult = apiClient.updateSpace(
            id = id,
            userId = userId,
            name = safeName
        )

        if (updateResult.isFailure) {
            val message = updateResult.exceptionOrNull()?.message ?: "更新空间失败"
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
                assistantName = assistantName.trim().ifBlank { "学习教练" },
                assistantAvatarKey = assistantAvatarKey.trim().ifBlank { "coach" },
                assistantBio = assistantBio
                    .replace("\r\n", "\n")
                    .trim()
                    .ifBlank { "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。" }
            )
        )

        return if (result.isSuccess) {
            val saved = result.getOrNull()
            val updatedWorkspace = saved?.let { persona ->
                uiState.workspaceConfigBySpace[spaceId]?.copy(
                    assistantCard = uiState.workspaceConfigBySpace[spaceId]!!.assistantCard.copy(
                        assistantName = persona.assistantName,
                        personaDescription = buildPersonaDescription(persona.assistantBio),
                        quickAskEnabled = true
                    )
                )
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

    suspend fun updateAssistantPersona(
        spaceId: Long,
        assistantName: String,
        assistantAvatarKey: String,
        tone: String,
        responseStyle: String,
        proactivePlan: Boolean
    ): Result<Unit> {
        val legacyBio = buildLegacyAssistantBio(
            tone = tone,
            responseStyle = responseStyle,
            proactivePlan = proactivePlan
        )
        return updateAssistantPersona(
            spaceId = spaceId,
            assistantName = assistantName,
            assistantAvatarKey = assistantAvatarKey,
            assistantBio = legacyBio
        )
    }

    suspend fun updateWorkspaceConfig(
        spaceId: Long,
        secondaryFeatureCodes: List<String>
    ): Result<Unit> {
        val userId = boundUserId ?: return Result.failure(IllegalStateException("用户未登录"))
        val normalizedDisplayCodes = normalizeSecondaryFeatureCodes(secondaryFeatureCodes)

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

    private suspend fun refreshInternal(emitSpaceChanged: Boolean): Result<Unit> = coroutineScope {
        val userId = boundUserId ?: return@coroutineScope Result.failure(IllegalStateException("用户未登录"))
        val beforeSpaceId = uiState.currentSpace?.id
        val keepExisting = uiState.hasSyncedOnce && uiState.spaces.isNotEmpty()
        uiState = uiState.copy(
            isLoading = !keepExisting,
            errorMessage = null
        )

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

        val personaMap = spaces.mapNotNull { space ->
            apiClient.getSpaceAssistantPersona(spaceId = space.id, userId = userId)
                .getOrNull()
                ?.let { persona -> space.id to persona }
        }.toMap()

        val workspaceConfigMap = spaces.associate { space ->
            val config = apiClient.getSpaceWorkspaceConfig(spaceId = space.id, userId = userId).getOrNull()
            val persona = personaMap[space.id]
            space.id to normalizeWorkspaceConfig(
                spaceId = space.id,
                config = config,
                persona = persona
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

    private fun normalizeWorkspaceConfig(
        spaceId: Long,
        config: SpaceWorkspaceConfig?,
        persona: SpaceAssistantPersona?
    ): SpaceWorkspaceConfig {
        if (config == null) {
            return buildFallbackWorkspaceConfig(spaceId = spaceId, persona = persona)
        }
        val normalizedSecondary = normalizeSecondaryFeatureCodes(
            toDisplaySecondaryFeatureCodes(config.secondaryFeatures)
        )
        val assistantName = config.assistantCard.assistantName.trim()
            .ifBlank { persona?.assistantName?.trim().orEmpty() }
            .ifBlank { "学习教练" }
        /*
            .ifBlank { "学习教练" }
        val tone = persona?.tone?.trim().orEmpty().ifBlank { "鼓励型" }
        val responseStyle = persona?.responseStyle?.trim().orEmpty().ifBlank { "步骤清晰" }
        val proactivePlan = persona?.proactivePlan ?: config.assistantCard.quickAskEnabled
        */
        val assistantBio = persona?.assistantBio
            ?.replace("\r\n", "\n")
            ?.trim()
            .orEmpty()
            .ifBlank { config.assistantCard.personaDescription.trim() }
            .ifBlank { defaultAssistantBio() }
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
        persona: SpaceAssistantPersona?
    ): SpaceWorkspaceConfig {
        val safePersona = persona ?: SpaceAssistantPersona(
            spaceId = spaceId,
            assistantName = "学习教练",
            assistantAvatarKey = "coach",
            assistantBio = defaultAssistantBio()
            /*
            tone = "鼓励型",
            responseStyle = "步骤清晰",
            proactivePlan = true
            */
        )
        return SpaceWorkspaceConfig(
            spaceId = spaceId,
            primaryFeatures = listOf("plan", "wrongbook"),
            secondaryFeatures = defaultVisibleSecondaryFeatureCodes(),
            assistantCard = SpaceWorkspaceAssistantCard(
                title = "学习教练",
                assistantName = safePersona.assistantName,
                personaDescription = buildPersonaDescription(safePersona.assistantBio),
                quickAskEnabled = true
                /*
                personaDescription = buildPersonaDescription(
                    tone = safePersona.tone,
                    responseStyle = safePersona.responseStyle
                ),
                quickAskEnabled = safePersona.proactivePlan
                */
            )
        )
    }

    private fun buildPersonaDescription(
        tone: String,
        responseStyle: String
    ): String {
        return "语气：$tone；风格：$responseStyle"
    }
    private fun buildLegacyAssistantBio(
        tone: String,
        responseStyle: String,
        proactivePlan: Boolean
    ): String {
        val proactiveText = if (proactivePlan) "主动提醒并给出下一步安排。" else "按需响应。"
        return "语气：${tone.trim().ifBlank { "鼓励型" }}；风格：${responseStyle.trim().ifBlank { "步骤清晰" }}；$proactiveText"
    }

    private fun buildPersonaDescription(assistantBio: String): String {
        return assistantBio
            .replace("\r\n", "\n")
            .trim()
            .ifBlank { defaultAssistantBio() }
    }

    private fun defaultAssistantBio(): String {
        return "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }
}

fun SpaceItem.displayNameText(): String {
    return name.trim()
        .ifBlank { title.orEmpty().trim() }
        .ifBlank { "未命名空间" }
}

fun SpaceItem.goalText(): String? {
    return goal?.trim()?.ifBlank { null }
        ?: description?.trim()?.ifBlank { null }
}

fun SpaceItem.targetExamDateText(): String? {
    return targetExamDate?.trim()?.ifBlank { null }
        ?: targetDate?.trim()?.ifBlank { null }
        ?: examDate?.trim()?.ifBlank { null }
}

fun SpaceItem.targetExamDateLabel(): String {
    val targetRaw = targetExamDateText() ?: return "考试日未设置"
    val targetDate = parseSpaceDate(targetRaw) ?: return "考试日：$targetRaw"
    return "考试日：${targetDate.year}年${targetDate.month.ordinal + 1}月${targetDate.day}日"
}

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
