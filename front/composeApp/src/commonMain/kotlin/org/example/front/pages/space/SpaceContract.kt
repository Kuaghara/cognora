package org.example.front.pages.space

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceWorkspaceConfig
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

enum class SpaceMutation {
    Activate,
    Create,
    Delete,
    UpdateTargetPlan,
    UpdateWorkspaceConfig,
    UpdateAssistantPersona
}

/** 学习空间页面的完整 UI 状态。 */
data class SpaceUiState(
    val userId: Long? = null,
    val currentSpace: SpaceItem? = null,
    val spaces: List<SpaceItem> = emptyList(),
    val isLoading: Boolean = false,
    val isMutating: Boolean = false,
    val pendingSpaceId: Long? = null,
    val activeMutation: SpaceMutation? = null,
    val hasSyncedOnce: Boolean = false,
    val requiresOnboarding: Boolean = false,
    val templateOptions: List<SpaceTemplateOption> = defaultSpaceTemplateOptions(),
    val assistantPersonaBySpace: Map<Long, SpaceAssistantPersona> = emptyMap(),
    val workspaceConfigBySpace: Map<Long, SpaceWorkspaceConfig> = emptyMap(),
    val errorMessage: String? = null,
    val partialErrors: List<String> = emptyList(),
    val spaceChangedToken: Long = 0L
) {
    val visibleErrorText: String?
        get() = errorMessage ?: partialErrors.firstOrNull()
}

sealed interface SpaceUiIntent {
    data class BindUser(val userId: Long?) : SpaceUiIntent
    data object Refresh : SpaceUiIntent
    data class ActivateSpace(
        val spaceId: Long,
        val requestId: Long? = null
    ) : SpaceUiIntent

    data class CreateSpace(
        val templateType: String?,
        val name: String?,
        val activateAfterCreate: Boolean = true,
        val requestId: Long? = null
    ) : SpaceUiIntent

    data class DeleteSpace(
        val spaceId: Long,
        val requestId: Long? = null
    ) : SpaceUiIntent

    data class UpdateTargetPlan(
        val spaceId: Long,
        val goal: String,
        val targetDate: String?,
        val requestId: Long? = null
    ) : SpaceUiIntent

    data class UpdateWorkspaceConfig(
        val spaceId: Long,
        val secondaryCodes: List<String>,
        val requestId: Long? = null
    ) : SpaceUiIntent

    data class UpdateAssistantPersona(
        val spaceId: Long,
        val name: String,
        val avatarKey: String,
        val bio: String,
        val requestId: Long? = null
    ) : SpaceUiIntent

    data object ClearError : SpaceUiIntent
}

sealed interface SpaceUiEffect {
    data class OperationFinished(
        val requestId: Long?,
        val result: Result<Unit>
    ) : SpaceUiEffect

    data object CloseSpacePanels : SpaceUiEffect
    data object CloseAiSettings : SpaceUiEffect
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

internal fun parseSpaceDate(raw: String): LocalDate? {
    val normalized = raw.trim()
    if (normalized.isBlank()) return null
    return runCatching { LocalDate.parse(normalized.take(10)) }.getOrNull()
}

private fun todayLocalDate(): LocalDate {
    return Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date
}
