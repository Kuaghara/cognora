package org.example.front.pages.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.ui.theme.UiTokens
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
internal fun AddPlanDialog(
    mode: AddPlanMode,
    selectedDate: LocalDate,
    initialTask: PlanUiTask? = null,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, PlanType, LocalDate, LocalDate) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val editorKey = "${mode.name}:${selectedDate.toEpochDays()}:${initialTask?.id ?: "new"}"
    var title by rememberSaveable(editorKey) {
        mutableStateOf(initialTask?.title.orEmpty())
    }
    var type by rememberSaveable(editorKey) {
        mutableStateOf(initialTask?.type ?: PlanType.Recite)
    }
    var startEpoch by rememberSaveable(editorKey) {
        mutableStateOf((initialTask?.startDate ?: selectedDate).toEpochDays())
    }
    var endEpoch by rememberSaveable(editorKey) {
        mutableStateOf(
            (initialTask?.endDate ?: selectedDate.plus(6, DateTimeUnit.DAY)).toEpochDays()
        )
    }

    val startDate = LocalDate.fromEpochDays(startEpoch)
    val endDate = LocalDate.fromEpochDays(endEpoch)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "绑定当前空间",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                if (mode == AddPlanMode.Today && initialTask == null) {
                    Text(
                        text = "日期：${formatDate(selectedDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                } else if (mode == AddPlanMode.Today) {
                    DateAdjustRow(
                        label = "计划日期",
                        date = startDate,
                        onPreviousDay = {
                            startEpoch -= 1
                            endEpoch = startEpoch
                        },
                        onNextDay = {
                            startEpoch += 1
                            endEpoch = startEpoch
                        },
                    )
                } else {
                    DateAdjustRow(
                        label = "起始日期",
                        date = startDate,
                        onPreviousDay = {
                            startEpoch -= 1
                            if (endEpoch < startEpoch) endEpoch = startEpoch
                        },
                        onNextDay = {
                            startEpoch += 1
                            if (endEpoch < startEpoch) endEpoch = startEpoch
                        },
                    )
                    DateAdjustRow(
                        label = "结束日期",
                        date = endDate,
                        onPreviousDay = {
                            endEpoch = (endEpoch - 1).coerceAtLeast(startEpoch)
                        },
                        onNextDay = { endEpoch += 1 },
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("任务名称") },
                    placeholder = { Text("例如：完成级数部分 6 道错题") },
                    shape = RoundedCornerShape(UiTokens.Radius.control),
                )
                Text(
                    text = "任务类型",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                    PlanType.entries.forEach { item ->
                        FilterChip(
                            selected = item == type,
                            onClick = { type = item },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val safeTitle = title.trim()
                    if (safeTitle.isBlank()) return@TextButton
                    if (mode == AddPlanMode.Today) {
                        onConfirm(safeTitle, type, startDate, startDate)
                    } else {
                        onConfirm(safeTitle, type, startDate, endDate)
                    }
                },
                enabled = title.isNotBlank() && !isSubmitting,
            ) {
                Text(if (isSubmitting) "保存中…" else "保存")
            }
        },
        dismissButton = {
            Row {
                onDelete?.let { delete ->
                    TextButton(
                        onClick = delete,
                        enabled = !isSubmitting,
                    ) {
                        Text("删除", color = UiTokens.Colors.error)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !isSubmitting,
                ) {
                    Text("取消")
                }
            }
        },
    )
}

@Composable
internal fun AddCountdownDialog(
    initialTargetDate: LocalDate? = null,
    initialGoal: String = "",
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, String) -> Unit,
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
    val targetDateValid = targetDate >= today
    val normalizedGoal = goalInput.trim()
    val goalValid = normalizedGoal.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加目标日", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                DateAdjustRow(
                    label = "目标日期",
                    date = targetDate,
                    onPreviousDay = { targetEpoch -= 1 },
                    onNextDay = { targetEpoch += 1 },
                )
                if (!targetDateValid) {
                    Text(
                        text = "目标日期不能早于今天",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.error,
                    )
                }
                OutlinedTextField(
                    value = goalInput,
                    onValueChange = { goalInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("学习目标") },
                    placeholder = { Text("例如：数学提分与错题回环") },
                    shape = RoundedCornerShape(UiTokens.Radius.control),
                )
                if (!goalValid && goalInput.isNotBlank()) {
                    Text(
                        text = "请填写目标",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!targetDateValid || !goalValid) return@TextButton
                    onConfirm(targetDate, normalizedGoal)
                },
                enabled = !isSubmitting && targetDateValid && goalValid,
            ) {
                Text(if (isSubmitting) "保存中…" else "保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun DateAdjustRow(
    label: String,
    date: LocalDate,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label：${formatDate(date)}",
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
            TextButton(onClick = onPreviousDay) { Text("-1 天") }
            TextButton(onClick = onNextDay) { Text("+1 天") }
        }
    }
}
