package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.example.front.model.SpaceAssistantPersona
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun LearningSpaceAiWorkbenchCard(
    userId: Long,
    currentSpaceId: Long?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentPersona: SpaceAssistantPersona?,
    onOpenAiSettings: () -> Unit,
    onNotify: (String) -> Unit
) {
    val latestOnNotify by rememberUpdatedState(onNotify)
    val viewModel: LearningSpaceAiWorkbenchViewModel = koinViewModel(
        key = "learning-space-ai-workbench-$userId-${currentSpaceId ?: 0L}"
    ) {
        parametersOf(userId)
    }
    val state by viewModel.state.collectAsState()

    LaunchedEffect(
        viewModel,
        userId,
        currentSpaceId,
        currentSpaceGoal,
        currentSpaceTargetDate
    ) {
        viewModel.dispatch(
            LearningSpaceAiWorkbenchIntent.Sync(
                userId = userId,
                currentSpaceId = currentSpaceId,
                currentSpaceGoal = currentSpaceGoal,
                currentSpaceTargetDate = currentSpaceTargetDate
            )
        )
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is LearningSpaceAiWorkbenchEffect.ShowMessage ->
                    latestOnNotify(effect.message)
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "我的AI工作台",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "半自动决策：先生成方案包，再确认执行",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val personaName = currentPersona?.assistantName?.trim().orEmpty().ifBlank { "学习教练" }
                    Text(
                        text = "当前配置：$personaName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onOpenAiSettings,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("AI设定")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        viewModel.dispatch(LearningSpaceAiWorkbenchIntent.Generate)
                    },
                    enabled = !state.isGenerating && !state.isExecuting
                ) {
                    Text(if (state.isGenerating) "生成中..." else "生成方案包")
                }
                if (state.generatedPackage != null) {
                    TextButton(
                        onClick = {
                            viewModel.dispatch(LearningSpaceAiWorkbenchIntent.ToggleExpanded)
                        },
                        enabled = !state.isGenerating && !state.isExecuting
                    ) {
                        Text(if (state.expanded) "收起明细" else "展开明细")
                    }
                }
            }

            val currentPackage = state.generatedPackage
            if (currentPackage != null) {
                AiPackageSummaryCard(
                    packageState = currentPackage,
                    expanded = state.expanded,
                    isExecuting = state.isExecuting,
                    onSelectAll = {
                        viewModel.dispatch(LearningSpaceAiWorkbenchIntent.SelectAll)
                    },
                    onClearSelection = {
                        viewModel.dispatch(LearningSpaceAiWorkbenchIntent.ClearSelection)
                    },
                    onToggleAction = { actionId, enabled ->
                        viewModel.dispatch(
                            LearningSpaceAiWorkbenchIntent.ToggleAction(actionId, enabled)
                        )
                    },
                    onUpdateAction = { actionId, update ->
                        viewModel.dispatch(
                            LearningSpaceAiWorkbenchIntent.UpdateAction(actionId, update)
                        )
                    },
                    onExecuteAll = {
                        viewModel.dispatch(LearningSpaceAiWorkbenchIntent.Execute)
                    }
                )
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Text(
                        text = "点击“生成方案包”，可获得计划/目标日/错题/背诵联动建议并选择性执行。",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.receipts.isNotEmpty()) {
                val successCount = state.receipts.count { it.success }
                val failureCount = state.receipts.size - successCount
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "执行回执：成功 $successCount / 失败 $failureCount",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        state.receipts.forEach { receipt ->
                            AiReceiptRow(receipt = receipt)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiPackageSummaryCard(
    packageState: AiActionPackage,
    expanded: Boolean,
    isExecuting: Boolean,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleAction: (String, Boolean) -> Unit,
    onUpdateAction: (String, (AiPackageAction) -> AiPackageAction) -> Unit,
    onExecuteAll: () -> Unit
) {
    val createCount = packageState.actions.count { it.type == AiPackageActionType.CreatePlan }
    val deleteCount = packageState.actions.count { it.type == AiPackageActionType.DeletePlan }
    val targetCount = packageState.actions.count { it.type == AiPackageActionType.UpdateTargetDate }
    val enabledCount = packageState.actions.count { it.enabled }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "方案包 · ${packageState.createdAtLabel}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "新增 $createCount · 删除 $deleteCount · 目标日 $targetCount · 已勾选 $enabledCount",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val statItems = AiPackageGroup.entries
                .mapNotNull { group ->
                    val count = packageState.actions.count { it.group == group }
                    if (count <= 0) null else group to count
                }
            if (statItems.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(statItems, key = { it.first.name }) { (group, count) ->
                        AiPackageStatChip(group = group, count = count)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onSelectAll,
                    enabled = !isExecuting && enabledCount < packageState.actions.size
                ) {
                    Text("全选")
                }
                TextButton(
                    onClick = onClearSelection,
                    enabled = !isExecuting && enabledCount > 0
                ) {
                    Text("清空勾选")
                }
            }
            OutlinedButton(
                onClick = onExecuteAll,
                enabled = enabledCount > 0 && !isExecuting
            ) {
                Text(if (isExecuting) "执行中..." else "一键确认执行")
            }

            if (expanded) {
                packageState.actions.forEach { action ->
                    AiActionEditorCard(
                        action = action,
                        onToggle = { enabled -> onToggleAction(action.id, enabled) },
                        onUpdate = { transform -> onUpdateAction(action.id, transform) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AiActionEditorCard(
    action: AiPackageAction,
    onToggle: (Boolean) -> Unit,
    onUpdate: ((AiPackageAction) -> AiPackageAction) -> Unit
) {
    val groupTint = action.group.tintColor()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (action.enabled) {
                groupTint.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(
            1.dp,
            if (action.enabled) {
                groupTint.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AiActionBadge(
                    label = action.group.label,
                    color = groupTint
                )
                AiActionBadge(
                    label = action.type.displayLabel(),
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = action.summary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${action.group.label} · ${action.reason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = action.enabled,
                    onCheckedChange = onToggle
                )
            }

            when (action.type) {
                AiPackageActionType.CreatePlan -> {
                    OutlinedTextField(
                        value = action.title,
                        onValueChange = { input ->
                            onUpdate { current -> current.copy(title = input) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("计划标题") }
                    )
                    val startDate = action.startDate
                    val endDate = action.endDate
                    if (startDate != null && endDate != null) {
                        AiDateAdjustRow(
                            label = "起始日期",
                            date = startDate,
                            onPreviousDay = {
                                onUpdate { current ->
                                    val safeStart = (current.startDate ?: startDate).plus(-1, DateTimeUnit.DAY)
                                    val safeEnd = current.endDate ?: endDate
                                    current.copy(
                                        startDate = safeStart,
                                        endDate = if (safeEnd < safeStart) safeStart else safeEnd
                                    )
                                }
                            },
                            onNextDay = {
                                onUpdate { current ->
                                    val safeStart = (current.startDate ?: startDate).plus(1, DateTimeUnit.DAY)
                                    val safeEnd = current.endDate ?: endDate
                                    current.copy(
                                        startDate = safeStart,
                                        endDate = if (safeEnd < safeStart) safeStart else safeEnd
                                    )
                                }
                            }
                        )
                    }
                }

                AiPackageActionType.UpdateTargetDate -> {
                    OutlinedTextField(
                        value = action.goal,
                        onValueChange = { input ->
                            onUpdate { current -> current.copy(goal = input) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("目标") }
                    )
                    val targetDate = action.targetDate
                    if (targetDate != null) {
                        AiDateAdjustRow(
                            label = "目标日期",
                            date = targetDate,
                            onPreviousDay = {
                                onUpdate { current ->
                                    val safeDate = (current.targetDate ?: targetDate).plus(-1, DateTimeUnit.DAY)
                                    current.copy(targetDate = safeDate)
                                }
                            },
                            onNextDay = {
                                onUpdate { current ->
                                    val safeDate = (current.targetDate ?: targetDate).plus(1, DateTimeUnit.DAY)
                                    current.copy(targetDate = safeDate)
                                }
                            }
                        )
                    }
                }

                AiPackageActionType.DeletePlan -> {
                    val planId = action.planId ?: 0L
                    Text(
                        text = "计划ID：$planId（删除动作仅支持启用/禁用）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AiDateAdjustRow(
    label: String,
    date: LocalDate,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label：${date.year}-${date.monthNumberText()}-${date.dayNumberText()}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onPreviousDay) { Text("-1天") }
            TextButton(onClick = onNextDay) { Text("+1天") }
        }
    }
}

@Composable
private fun AiPackageStatChip(
    group: AiPackageGroup,
    count: Int
) {
    val tint = group.tintColor()
    Card(
        shape = RoundedCornerShape(999.dp),
        colors = CardDefaults.cardColors(
            containerColor = tint.copy(alpha = 0.14f)
        )
    ) {
        Text(
            text = "${group.label} × $count",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = tint
        )
    }
}

@Composable
private fun AiActionBadge(
    label: String,
    color: Color
) {
    Card(
        shape = RoundedCornerShape(999.dp),
        colors = CardDefaults.cardColors(
            containerColor = color.copy(alpha = 0.14f)
        )
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

@Composable
private fun AiReceiptRow(receipt: AiActionReceipt) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(9.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (receipt.success) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.52f)
            }
        )
    ) {
        Text(
            text = "${if (receipt.success) "✓" else "✗"} ${receipt.summary} · ${receipt.message}",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (receipt.success) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            }
        )
    }
}

private fun AiPackageActionType.displayLabel(): String = when (this) {
    AiPackageActionType.CreatePlan -> "创建计划"
    AiPackageActionType.DeletePlan -> "删除计划"
    AiPackageActionType.UpdateTargetDate -> "更新目标日"
}

@Composable
private fun AiPackageGroup.tintColor(): Color = when (this) {
    AiPackageGroup.Plan -> MaterialTheme.colorScheme.primary
    AiPackageGroup.TargetDate -> MaterialTheme.colorScheme.tertiary
    AiPackageGroup.WrongBook -> MaterialTheme.colorScheme.secondary
    AiPackageGroup.Recite -> MaterialTheme.colorScheme.inversePrimary
}

private fun LocalDate.monthNumberText(): String = (month.ordinal + 1).toString().padStart(2, '0')

private fun LocalDate.dayNumberText(): String = day.toString().padStart(2, '0')
