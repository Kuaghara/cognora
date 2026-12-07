package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_bookmark
import front.composeapp.generated.resources.ic_feature_calendar
import front.composeapp.generated.resources.ic_feature_checklist
import front.composeapp.generated.resources.ic_feature_mic
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_feature_timer
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_spark
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.time.Clock

private const val TASK_REVEAL_THRESHOLD_RATIO = 0.5f
private const val TASK_COMPLETE_THRESHOLD_RATIO = 0.5f

internal enum class PlanTaskSwipeEndAction {
    RevealDelete,
    Complete,
    Collapse
}

internal fun resolvePlanTaskSwipeEndAction(
    dragOffsetPx: Float,
    revealThresholdPx: Float,
    completeThresholdPx: Float
): PlanTaskSwipeEndAction {
    if (dragOffsetPx <= -revealThresholdPx) {
        return PlanTaskSwipeEndAction.RevealDelete
    }
    if (dragOffsetPx >= completeThresholdPx) {
        return PlanTaskSwipeEndAction.Complete
    }
    return PlanTaskSwipeEndAction.Collapse
}

internal fun shouldShowDeleteActionSlot(
    animatedOffsetPx: Float,
    deleting: Boolean
): Boolean = deleting || animatedOffsetPx < -1f

@Composable
internal fun AddPlanActionSheet(
    hasCountdown: Boolean,
    onDismiss: () -> Unit,
    onSelectToday: () -> Unit,
    onSelectLongTerm: () -> Unit,
    onSelectCountdown: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.shadowScrim)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = false, onClick = {}),
                shape = RoundedCornerShape(
                    topStart = UiTokens.Radius.sheet,
                    topEnd = UiTokens.Radius.sheet,
                ),
                color = UiTokens.Colors.background,
                shadowElevation = UiTokens.Elevation.modal,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(
                            start = UiTokens.Spacing.pageHorizontal,
                            top = UiTokens.Spacing.space10,
                            end = UiTokens.Spacing.pageHorizontal,
                            bottom = UiTokens.Spacing.space20,
                        ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = UiTokens.Spacing.space36, height = UiTokens.Spacing.space4)
                            .clip(CircleShape)
                            .background(UiTokens.Colors.borderStrong),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                            Text(
                                text = "新建学习安排",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = UiTokens.Colors.text,
                            )
                            Text(
                                text = "选择计划类型，自动同步至当前空间时间轴",
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                        V10IconButton(
                            icon = Res.drawable.ic_v10_close,
                            contentDescription = "关闭新建菜单",
                            onClick = onDismiss,
                        )
                    }

                    PlanActionSheetOption(
                        icon = Res.drawable.ic_feature_checklist,
                        tint = UiTokens.Colors.primary,
                        iconBackground = UiTokens.Colors.primarySoft,
                        title = AddPlanMode.Today.label,
                        subtitle = "安排单日可执行的小任务，完成后立刻打卡",
                        badgeText = "单日",
                        onClick = onSelectToday,
                    )

                    PlanActionSheetOption(
                        icon = Res.drawable.ic_feature_calendar,
                        tint = UiTokens.Colors.reading,
                        iconBackground = UiTokens.Colors.readingSoft,
                        title = AddPlanMode.LongTerm.label,
                        subtitle = "按起止日期持续推进，每天自动进入清单",
                        badgeText = "周期",
                        onClick = onSelectLongTerm,
                    )

                    PlanActionSheetOption(
                        icon = Res.drawable.ic_feature_timer,
                        tint = UiTokens.Colors.memorize,
                        iconBackground = UiTokens.Colors.memorizeSoft,
                        title = if (hasCountdown) "编辑目标倒数日" else AddPlanMode.Countdown.label,
                        subtitle = "设定考试或里程碑节点，顶部持续追踪剩余天数",
                        badgeText = "D-Day",
                        onClick = onSelectCountdown,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanActionSheetOption(
    icon: DrawableResource,
    tint: Color,
    iconBackground: Color,
    title: String,
    subtitle: String,
    badgeText: String,
    onClick: () -> Unit,
) {
    V10Card(
        color = UiTokens.Colors.surface,
        borderColor = UiTokens.Colors.border,
        onClick = onClick,
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space14,
            vertical = UiTokens.Spacing.space14,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UiTokens.Sizes.touchTarget),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            V10IconBadge(
                icon = icon,
                contentDescription = title,
                tint = tint,
                background = iconBackground,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    V10Pill(
                        text = badgeText,
                        foreground = tint,
                        background = iconBackground,
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = UiTokens.Colors.hint,
            )
        }
    }
}

@Composable
internal fun AddPlanDialog(
    mode: AddPlanMode,
    selectedDate: LocalDate,
    initialTask: PlanUiTask? = null,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, PlanType, LocalDate, LocalDate, Boolean) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val isEditing = initialTask != null
    val today = remember { currentPlanDate() }
    val editorKey = "${mode.name}:${selectedDate.toEpochDays()}:${initialTask?.id ?: "new"}"

    var activeMode by rememberSaveable(editorKey) {
        mutableStateOf(
            if (mode == AddPlanMode.LongTerm) AddPlanMode.LongTerm else AddPlanMode.Today
        )
    }
    var title by rememberSaveable(editorKey) {
        mutableStateOf(initialTask?.title.orEmpty())
    }
    var type by rememberSaveable(editorKey) {
        mutableStateOf(initialTask?.type ?: PlanType.Recite)
    }
    var startEpoch by rememberSaveable(editorKey) {
        mutableIntStateOf((initialTask?.startDate ?: selectedDate).toEpochDays().toInt())
    }
    var endEpoch by rememberSaveable(editorKey) {
        mutableIntStateOf(
            (initialTask?.endDate ?: selectedDate.plus(6, DateTimeUnit.DAY)).toEpochDays().toInt()
        )
    }

    val isLongTerm = activeMode == AddPlanMode.LongTerm
    val startDate = LocalDate.fromEpochDays(startEpoch)
    val endDate = LocalDate.fromEpochDays(if (isLongTerm) endEpoch.coerceAtLeast(startEpoch) else startEpoch)
    val durationDays = (endDate.toEpochDays() - startDate.toEpochDays() + 1).toInt().coerceAtLeast(1)
    val normalizedTitle = title.trim()
    val canSubmit = normalizedTitle.isNotBlank() && !isSubmitting

    val templateSuggestions = remember(type) {
        when (type) {
            PlanType.Recite -> listOf("英语核心词 30 个", "必背古诗文 1 篇", "专业课核心概念默写")
            PlanType.Photo -> listOf("高数错题 6 道复盘", "真题专题精练 3 题", "计算易错题专项训练")
            PlanType.Review -> listOf("复盘本周薄弱知识点", "整理错题本 20 分钟", "回顾课堂重点笔记")
        }
    }

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            V10AppBar(
                title = when {
                    isEditing -> "计划详情与编辑"
                    isLongTerm -> "新建长期计划"
                    else -> "新建今日计划"
                },
                subtitle = if (isEditing) initialTask.title else "绑定当前学习空间",
                navigationIcon = Res.drawable.ic_v10_back,
                navigationDescription = "返回",
                onNavigationClick = { if (!isSubmitting) onDismiss() },
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space16,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
            ) {
                item {
                    if (isEditing) {
                        PlanEditHeroCard(
                            startDate = startDate,
                            endDate = endDate,
                            isLongTerm = isLongTerm,
                            durationDays = durationDays,
                            type = type,
                            completed = isCompletedPlanStatus(initialTask.status),
                        )
                    } else {
                        PlanModeSegmentedBar(
                            isLongTerm = isLongTerm,
                            enabled = !isSubmitting,
                            onSelectLongTerm = { selectLong ->
                                activeMode = if (selectLong) AddPlanMode.LongTerm else AddPlanMode.Today
                                if (selectLong && endEpoch <= startEpoch) {
                                    endEpoch = startEpoch + 6
                                }
                            },
                        )
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "任务名称",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                V10Pill(
                                    text = "必填",
                                    foreground = UiTokens.Colors.primaryStrong,
                                    background = UiTokens.Colors.primarySoft,
                                )
                            }

                            OutlinedTextField(
                                value = title,
                                onValueChange = { if (it.length <= 60) title = it },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isSubmitting,
                                singleLine = true,
                                label = { Text("要完成的具体学习任务") },
                                placeholder = { Text("例如：完成级数部分 6 道错题") },
                                trailingIcon = if (title.isNotEmpty() && !isSubmitting) {
                                    {
                                        V10IconButton(
                                            icon = Res.drawable.ic_v10_close,
                                            contentDescription = "清空任务名称",
                                            onClick = { title = "" },
                                        )
                                    }
                                } else {
                                    null
                                },
                                supportingText = {
                                    Text("${title.length} / 60")
                                },
                                shape = RoundedCornerShape(UiTokens.Radius.input),
                                colors = v10PlanInputColors(),
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                                Text(
                                    text = "快捷灵感",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                ) {
                                    items(templateSuggestions) { sample ->
                                        PlanQuickChip(
                                            text = sample,
                                            selected = normalizedTitle == sample,
                                            enabled = !isSubmitting,
                                            onClick = { title = sample },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "任务类型",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = "用于时间轴分类",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                            ) {
                                PlanType.entries.forEach { item ->
                                    PlanTypeSelectableCard(
                                        type = item,
                                        selected = item == type,
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { type = item },
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (isLongTerm) "计划周期" else "执行日期",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                V10Pill(
                                    text = if (isLongTerm) "共 $durationDays 天" else relativeDayBadge(startDate, today),
                                    foreground = UiTokens.Colors.primaryStrong,
                                    background = UiTokens.Colors.primarySoft,
                                )
                            }

                            if (!isLongTerm) {
                                PlanDateDisplayTile(
                                    label = "安排日期",
                                    date = startDate,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                ) {
                                    val todayEpoch = today.toEpochDays().toInt()
                                    listOf(
                                        "今天" to todayEpoch,
                                        "明天" to todayEpoch + 1,
                                        "后天" to todayEpoch + 2,
                                        "+3 天" to todayEpoch + 3,
                                    ).forEach { (label, epoch) ->
                                        PlanQuickChip(
                                            text = label,
                                            selected = startEpoch == epoch,
                                            enabled = !isSubmitting,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                startEpoch = epoch
                                                endEpoch = epoch
                                            },
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                ) {
                                    PlanStepButton(
                                        text = "‹ 前一天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            startEpoch -= 1
                                            endEpoch = startEpoch
                                        },
                                    )
                                    PlanStepButton(
                                        text = "后一天 ›",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            startEpoch += 1
                                            endEpoch = startEpoch
                                        },
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlanDateDisplayTile(
                                        label = "起始日期",
                                        date = startDate,
                                        compact = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "→",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = UiTokens.Colors.hint,
                                    )
                                    PlanDateDisplayTile(
                                        label = "结束日期",
                                        date = endDate,
                                        compact = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                                    Text(
                                        text = "快捷周期",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = UiTokens.Colors.hint,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                    ) {
                                        listOf(7, 14, 21, 30).forEach { days ->
                                            PlanQuickChip(
                                                text = "${days} 天",
                                                selected = durationDays == days,
                                                enabled = !isSubmitting,
                                                modifier = Modifier.weight(1f),
                                                onClick = { endEpoch = startEpoch + days - 1 },
                                            )
                                        }
                                    }
                                }

                                DateAdjustRow(
                                    label = "起始日期",
                                    date = startDate,
                                    enabled = !isSubmitting,
                                    onAdjust = { delta ->
                                        startEpoch += delta
                                        if (endEpoch < startEpoch) endEpoch = startEpoch
                                    },
                                )
                                DateAdjustRow(
                                    label = "结束日期",
                                    date = endDate,
                                    enabled = !isSubmitting,
                                    onAdjust = { delta ->
                                        endEpoch = (endEpoch + delta).coerceAtLeast(startEpoch)
                                    },
                                )
                            }
                        }
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.infoSoft,
                        borderColor = UiTokens.Colors.info.copy(alpha = 0.24f),
                        contentPadding = PaddingValues(UiTokens.Spacing.space14),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_v10_spark),
                                contentDescription = null,
                                tint = UiTokens.Colors.info,
                                modifier = Modifier.size(UiTokens.Spacing.space18),
                            )
                            Text(
                                text = if (isLongTerm) {
                                    "长期计划会在周期内每天自动出现在今日清单，也可随时在 AI 助学团中智能调整。"
                                } else {
                                    "保存后会立即同步到对应日期的时间轴，可在列表一键标记完成。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.info,
                            )
                        }
                    }
                }
            }

            FooterDock {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                ) {
                    if (onDelete != null) {
                        V10PrimaryButton(
                            text = "删除",
                            onClick = onDelete,
                            enabled = !isSubmitting,
                            variant = AppButtonVariant.DANGER,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        V10PrimaryButton(
                            text = "取消",
                            onClick = onDismiss,
                            enabled = !isSubmitting,
                            variant = AppButtonVariant.SECONDARY,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    V10PrimaryButton(
                        text = when {
                            isSubmitting -> "保存中…"
                            isEditing -> "保存修改"
                            else -> "创建计划"
                        },
                        onClick = {
                            if (!canSubmit) return@V10PrimaryButton
                            if (isLongTerm) {
                                onConfirm(normalizedTitle, type, startDate, endDate, true)
                            } else {
                                onConfirm(normalizedTitle, type, startDate, startDate, false)
                            }
                        },
                        enabled = canSubmit,
                        variant = AppButtonVariant.PRIMARY,
                        modifier = Modifier.weight(1.6f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AddCountdownDialog(
    initialTargetDate: LocalDate? = null,
    initialGoal: String = "",
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, String) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    var targetEpoch by rememberSaveable(initialTargetDate?.toString()) {
        mutableIntStateOf(
            (initialTargetDate ?: today.plus(30, DateTimeUnit.DAY))
                .toEpochDays()
                .toInt()
        )
    }
    var goalInput by rememberSaveable(initialGoal) { mutableStateOf(initialGoal) }

    val targetDate = LocalDate.fromEpochDays(targetEpoch)
    val daysRemaining = (targetDate.toEpochDays() - today.toEpochDays()).toInt()
    val targetDateValid = daysRemaining >= 0
    val normalizedGoal = goalInput.trim()
    val goalValid = normalizedGoal.isNotBlank()
    val canSubmit = !isSubmitting && targetDateValid && goalValid
    val hasExisting = initialTargetDate != null

    val goalPresets = remember {
        listOf("考研初试", "英语四六级", "期末考试", "阶段模拟考")
    }

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            V10AppBar(
                title = if (hasExisting) "编辑目标倒数日" else "设置目标倒数日",
                subtitle = "在首页与计划页顶部同步展示倒计时",
                navigationIcon = Res.drawable.ic_v10_back,
                navigationDescription = "返回",
                onNavigationClick = { if (!isSubmitting) onDismiss() },
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space16,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
            ) {
                item {
                    CountdownPreviewHeroCard(
                        goal = normalizedGoal.ifBlank { "未命名学习目标" },
                        targetDate = targetDate,
                        daysRemaining = daysRemaining,
                    )
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "目标名称",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                V10Pill(
                                    text = "必填",
                                    foreground = UiTokens.Colors.memorize,
                                    background = UiTokens.Colors.memorizeSoft,
                                )
                            }

                            OutlinedTextField(
                                value = goalInput,
                                onValueChange = { if (it.length <= 40) goalInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isSubmitting,
                                singleLine = true,
                                label = { Text("学习目标或考试名称") },
                                placeholder = { Text("例如：考研数学冲刺 / 期末考试") },
                                trailingIcon = if (goalInput.isNotEmpty() && !isSubmitting) {
                                    {
                                        V10IconButton(
                                            icon = Res.drawable.ic_v10_close,
                                            contentDescription = "清空目标名称",
                                            onClick = { goalInput = "" },
                                        )
                                    }
                                } else {
                                    null
                                },
                                supportingText = { Text("${goalInput.length} / 40") },
                                shape = RoundedCornerShape(UiTokens.Radius.input),
                                colors = v10PlanInputColors(),
                            )

                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                            ) {
                                items(goalPresets) { preset ->
                                    PlanQuickChip(
                                        text = preset,
                                        selected = normalizedGoal == preset,
                                        enabled = !isSubmitting,
                                        onClick = { goalInput = preset },
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "目标日期",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = formatFullPlanDate(targetDate),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                Text(
                                    text = "快捷距离（从今天起）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                                val todayEpoch = today.toEpochDays().toInt()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                ) {
                                    listOf(7, 14, 30).forEach { offset ->
                                        PlanQuickChip(
                                            text = "+${offset} 天",
                                            selected = daysRemaining == offset,
                                            enabled = !isSubmitting,
                                            modifier = Modifier.weight(1f),
                                            onClick = { targetEpoch = todayEpoch + offset },
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                ) {
                                    listOf(60, 90, 180).forEach { offset ->
                                        PlanQuickChip(
                                            text = "+${offset} 天",
                                            selected = daysRemaining == offset,
                                            enabled = !isSubmitting,
                                            modifier = Modifier.weight(1f),
                                            onClick = { targetEpoch = todayEpoch + offset },
                                        )
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                Text(
                                    text = "精细微调",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                                ) {
                                    PlanStepButton(
                                        text = "-30天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { targetEpoch -= 30 },
                                    )
                                    PlanStepButton(
                                        text = "-7天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { targetEpoch -= 7 },
                                    )
                                    PlanStepButton(
                                        text = "-1天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { targetEpoch -= 1 },
                                    )
                                    PlanStepButton(
                                        text = "+1天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { targetEpoch += 1 },
                                    )
                                    PlanStepButton(
                                        text = "+7天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { targetEpoch += 7 },
                                    )
                                    PlanStepButton(
                                        text = "+30天",
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { targetEpoch += 30 },
                                    )
                                }
                            }

                            if (!targetDateValid) {
                                V10Card(
                                    color = UiTokens.Colors.errorSoft,
                                    borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
                                    contentPadding = PaddingValues(UiTokens.Spacing.space12),
                                ) {
                                    Text(
                                        text = "目标日期不能早于今天，请选择今天或之后的日期。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiTokens.Colors.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            FooterDock {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                ) {
                    if (hasExisting && onDelete != null) {
                        V10PrimaryButton(
                            text = "删除",
                            onClick = onDelete,
                            enabled = !isSubmitting,
                            variant = AppButtonVariant.DANGER,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        V10PrimaryButton(
                            text = "取消",
                            onClick = onDismiss,
                            enabled = !isSubmitting,
                            variant = AppButtonVariant.SECONDARY,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    V10PrimaryButton(
                        text = if (isSubmitting) "保存中…" else "保存目标日",
                        onClick = {
                            if (!canSubmit) return@V10PrimaryButton
                            onConfirm(targetDate, normalizedGoal)
                        },
                        enabled = canSubmit,
                        variant = AppButtonVariant.PRIMARY,
                        modifier = Modifier.weight(1.6f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanModeSegmentedBar(
    isLongTerm: Boolean,
    enabled: Boolean,
    onSelectLongTerm: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(UiTokens.Radius.radius16))
            .background(UiTokens.Colors.surfaceMuted)
            .padding(UiTokens.Spacing.space4),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
    ) {
        PlanSegmentItem(
            label = "单次今日任务",
            selected = !isLongTerm,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            onClick = { onSelectLongTerm(false) },
        )
        PlanSegmentItem(
            label = "长期习惯计划",
            selected = isLongTerm,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            onClick = { onSelectLongTerm(true) },
        )
    }
}

@Composable
private fun PlanSegmentItem(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.touchTarget)
            .clip(RoundedCornerShape(UiTokens.Radius.radius12))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.radius12),
        color = if (selected) UiTokens.Colors.background else Color.Transparent,
        border = if (selected) {
            BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border)
        } else {
            null
        },
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space12,
                vertical = UiTokens.Spacing.space10,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlanEditHeroCard(
    startDate: LocalDate,
    endDate: LocalDate,
    isLongTerm: Boolean,
    durationDays: Int,
    type: PlanType,
    completed: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.form),
        color = UiTokens.Colors.darkSurface,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space18,
                vertical = UiTokens.Spacing.space18,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isLongTerm) "长期习惯 · 共 $durationDays 天" else "单日任务",
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.darkMuted,
                )
                V10Pill(
                    text = if (completed) "已完成" else "待开始",
                    foreground = if (completed) UiTokens.Colors.darkSurface else UiTokens.Colors.onDark,
                    background = if (completed) UiTokens.Colors.accent else UiTokens.Colors.onDarkBorder,
                )
            }
            Text(
                text = if (isLongTerm) {
                    "${formatDate(startDate)} — ${formatDate(endDate)}"
                } else {
                    formatFullPlanDate(startDate)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = UiTokens.Colors.onDark,
            )
            Text(
                text = "类型：${type.label} · 修改后将同步更新本周时间轴",
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.darkMuted,
            )
        }
    }
}

@Composable
private fun CountdownPreviewHeroCard(
    goal: String,
    targetDate: LocalDate,
    daysRemaining: Int,
) {
    val badgeText = when {
        daysRemaining < 0 -> "已过期"
        daysRemaining == 0 -> "D-Day"
        else -> "D-$daysRemaining"
    }
    val subtitleText = when {
        daysRemaining < 0 -> "所选日期早于今天，请向后调整"
        daysRemaining == 0 -> "目标就在今天，稳住节奏全力冲刺"
        else -> "距离目标日还有 $daysRemaining 天"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.form),
        color = UiTokens.Colors.darkSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = UiTokens.Spacing.space18,
                    vertical = UiTokens.Spacing.space20,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
            ) {
                Text(
                    text = formatFullPlanDate(targetDate),
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.darkMuted,
                )
                Text(
                    text = goal,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = UiTokens.Colors.onDark,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (daysRemaining < 0) UiTokens.Colors.errorSoft else UiTokens.Colors.onDarkSoft,
                )
            }
            Spacer(modifier = Modifier.width(UiTokens.Spacing.space12))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (daysRemaining < 0) UiTokens.Colors.errorSoft else UiTokens.Colors.accent,
                )
                Text(
                    text = "目标倒计时",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.darkMuted,
                )
            }
        }
    }
}

@Composable
private fun PlanTypeSelectableCard(
    type: PlanType,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val (icon, tint, softBg) = when (type) {
        PlanType.Recite -> Triple(
            Res.drawable.ic_feature_mic,
            UiTokens.Colors.memorize,
            UiTokens.Colors.memorizeSoft,
        )
        PlanType.Photo -> Triple(
            Res.drawable.ic_feature_photo,
            UiTokens.Colors.math,
            UiTokens.Colors.mathSoft,
        )
        PlanType.Review -> Triple(
            Res.drawable.ic_feature_bookmark,
            UiTokens.Colors.review,
            UiTokens.Colors.reviewSoft,
        )
    }

    val containerColor = if (selected) UiTokens.Colors.primarySoft else UiTokens.Colors.background
    val borderColor = if (selected) UiTokens.Colors.primary else UiTokens.Colors.border
    val borderWidth = if (selected) 1.5.dp else UiTokens.Sizes.hairline

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(UiTokens.Radius.radius14))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.radius14),
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space10,
                vertical = UiTokens.Spacing.space12,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        ) {
            V10IconBadge(
                icon = icon,
                contentDescription = type.label,
                tint = tint,
                background = if (selected) UiTokens.Colors.background else softBg,
                size = UiTokens.Spacing.space40,
            )
            Text(
                text = type.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.text,
                maxLines = 1,
            )
            Text(
                text = if (selected) "✓ 已选" else "点击选择",
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.hint,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlanDateDisplayTile(
    label: String,
    date: LocalDate,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(UiTokens.Radius.control))
            .background(UiTokens.Colors.background)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, RoundedCornerShape(UiTokens.Radius.control))
            .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space10),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = UiTokens.Colors.hint,
        )
        if (compact) {
            Text(
                text = "${date.month.ordinal + 1} 月 ${date.day} 日",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
                maxLines = 1,
            )
            Text(
                text = "${date.year} · 周${dayLabel(date.dayOfWeek)}",
                style = MaterialTheme.typography.labelSmall,
                color = UiTokens.Colors.hint,
                maxLines = 1,
            )
        } else {
            Text(
                text = formatFullPlanDate(date),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlanQuickChip(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.chipHeight)
            .clip(RoundedCornerShape(UiTokens.Radius.pill))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.pill),
        color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.background,
        border = BorderStroke(
            width = UiTokens.Sizes.hairline,
            color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.borderStrong,
        ),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space12,
                vertical = UiTokens.Spacing.space8,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) UiTokens.Colors.onPrimary else UiTokens.Colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PlanStepButton(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.chipHeight)
            .clip(RoundedCornerShape(UiTokens.Radius.radius10))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.radius10),
        color = UiTokens.Colors.background,
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space6,
                vertical = UiTokens.Spacing.space8,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) UiTokens.Colors.primaryStrong else UiTokens.Colors.hint,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DateAdjustRow(
    label: String,
    date: LocalDate,
    enabled: Boolean,
    onAdjust: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.textSecondary,
            )
            Text(
                text = formatFullPlanDate(date),
                style = MaterialTheme.typography.labelMedium,
                color = UiTokens.Colors.primaryStrong,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
        ) {
            PlanStepButton(
                text = "-7天",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onAdjust(-7) },
            )
            PlanStepButton(
                text = "-1天",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onAdjust(-1) },
            )
            PlanStepButton(
                text = "+1天",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onAdjust(1) },
            )
            PlanStepButton(
                text = "+7天",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onAdjust(7) },
            )
        }
    }
}

@Composable
private fun v10PlanInputColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = UiTokens.Colors.background,
    unfocusedContainerColor = UiTokens.Colors.background,
    disabledContainerColor = UiTokens.Colors.surfaceMuted,
    focusedBorderColor = UiTokens.Colors.primary,
    unfocusedBorderColor = UiTokens.Colors.borderInput,
    focusedLabelColor = UiTokens.Colors.primaryStrong,
    unfocusedLabelColor = UiTokens.Colors.hint,
    cursorColor = UiTokens.Colors.primary,
)

private fun formatFullPlanDate(date: LocalDate): String {
    val month = date.month.ordinal + 1
    return "${date.year} 年 $month 月 ${date.day} 日 · 周${dayLabel(date.dayOfWeek)}"
}

private fun relativeDayBadge(date: LocalDate, today: LocalDate): String {
    val diff = (date.toEpochDays() - today.toEpochDays()).toInt()
    return when (diff) {
        0 -> "今天"
        1 -> "明天"
        2 -> "后天"
        -1 -> "昨天"
        else -> if (diff > 0) "${diff} 天后" else "${-diff} 天前"
    }
}
