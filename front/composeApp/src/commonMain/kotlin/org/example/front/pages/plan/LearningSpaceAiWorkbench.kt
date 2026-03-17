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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.PlanCreateRequest
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient
import kotlin.time.Clock

private enum class AiPackageGroup(val label: String) {
    Plan("计划编排"),
    TargetDate("目标日"),
    WrongBook("错题联动"),
    Recite("背诵联动")
}

private enum class AiPackageActionType {
    CreatePlan,
    DeletePlan,
    UpdateTargetDate
}

private data class AiPackageAction(
    val id: String,
    val group: AiPackageGroup,
    val type: AiPackageActionType,
    val summary: String,
    val reason: String,
    val enabled: Boolean = true,
    val planId: Long? = null,
    val planType: PlanType = PlanType.Review,
    val title: String = "",
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val isLongTerm: Boolean = false,
    val goal: String = "",
    val targetDate: LocalDate? = null
)

private data class AiActionPackage(
    val createdAtLabel: String,
    val actions: List<AiPackageAction>
)

private data class AiActionReceipt(
    val summary: String,
    val success: Boolean,
    val message: String
)

@Composable
internal fun LearningSpaceAiWorkbenchCard(
    userId: Long,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentPersona: SpaceAssistantPersona?,
    apiClient: EduApiClient,
    onOpenAiSettings: () -> Unit,
    onUpdateTargetPlan: suspend (goal: String, targetDate: String?) -> Result<Unit>,
    onAfterPackageExecuted: suspend () -> Unit,
    onNotify: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var generatedPackage by remember(userId) { mutableStateOf<AiActionPackage?>(null) }
    var expanded by remember(userId) { mutableStateOf(false) }
    var isGenerating by remember(userId) { mutableStateOf(false) }
    var isExecuting by remember(userId) { mutableStateOf(false) }
    var receipts by remember(userId) { mutableStateOf<List<AiActionReceipt>>(emptyList()) }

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
                        if (isGenerating) return@OutlinedButton
                        isGenerating = true
                        scope.launch {
                            val packageResult = generateAiActionPackage(
                                userId = userId,
                                currentSpaceGoal = currentSpaceGoal,
                                currentSpaceTargetDate = currentSpaceTargetDate,
                                apiClient = apiClient
                            )
                            isGenerating = false
                            if (packageResult.isSuccess) {
                                generatedPackage = packageResult.getOrNull()
                                expanded = false
                                receipts = emptyList()
                                onNotify("AI方案包已生成")
                            } else {
                                onNotify(packageResult.exceptionOrNull()?.message ?: "方案包生成失败")
                            }
                        }
                    },
                    enabled = !isGenerating && !isExecuting
                ) {
                    Text(if (isGenerating) "生成中..." else "生成方案包")
                }
                if (generatedPackage != null) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        enabled = !isGenerating && !isExecuting
                    ) {
                        Text(if (expanded) "收起明细" else "展开明细")
                    }
                }
            }

            val currentPackage = generatedPackage
            if (currentPackage != null) {
                AiPackageSummaryCard(
                    packageState = currentPackage,
                    expanded = expanded,
                    isExecuting = isExecuting,
                    onSelectAll = {
                        generatedPackage = generatedPackage?.copy(
                            actions = generatedPackage?.actions.orEmpty().map { it.copy(enabled = true) }
                        )
                    },
                    onClearSelection = {
                        generatedPackage = generatedPackage?.copy(
                            actions = generatedPackage?.actions.orEmpty().map { it.copy(enabled = false) }
                        )
                    },
                    onToggleAction = { actionId, enabled ->
                        generatedPackage = generatedPackage?.copy(
                            actions = generatedPackage?.actions.orEmpty().map { action ->
                                if (action.id == actionId) action.copy(enabled = enabled) else action
                            }
                        )
                    },
                    onUpdateAction = { actionId, update ->
                        generatedPackage = generatedPackage?.copy(
                            actions = generatedPackage?.actions.orEmpty().map { action ->
                                if (action.id == actionId) update(action) else action
                            }
                        )
                    },
                    onExecuteAll = {
                        if (isExecuting) return@AiPackageSummaryCard
                        val actions = generatedPackage?.actions.orEmpty()
                        if (actions.none { it.enabled }) {
                            onNotify("请至少勾选一条动作")
                            return@AiPackageSummaryCard
                        }
                        isExecuting = true
                        scope.launch {
                            val resultReceipts = executeAiActionPackage(
                                actions = actions,
                                userId = userId,
                                apiClient = apiClient,
                                onUpdateTargetPlan = onUpdateTargetPlan
                            )
                            receipts = resultReceipts
                            val successCount = resultReceipts.count { it.success }
                            val failureCount = resultReceipts.size - successCount
                            onNotify("执行完成：成功 $successCount 条，失败 $failureCount 条")
                            if (successCount > 0) {
                                onAfterPackageExecuted()
                            }
                            isExecuting = false
                        }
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

            if (receipts.isNotEmpty()) {
                val successCount = receipts.count { it.success }
                val failureCount = receipts.size - successCount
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
                        receipts.forEach { receipt ->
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

private suspend fun generateAiActionPackage(
    userId: Long,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    apiClient: EduApiClient
): Result<AiActionPackage> = runCatching {
    val today = Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date
    val weekStart = planRouteStartOfWeek(today)
    val (weekPlans, wrongBook, weeklyReport) = coroutineScope {
        val plansDeferred = async { apiClient.getWeekPlans(userId, weekStart.toString()).getOrNull()?.tasks ?: emptyList() }
        val wrongBookDeferred = async { apiClient.getWrongBook(userId).getOrNull() ?: emptyList() }
        val reportDeferred = async { apiClient.getWeeklyReport(userId).getOrNull() }
        Triple(plansDeferred.await(), wrongBookDeferred.await(), reportDeferred.await())
    }

    val actions = mutableListOf<AiPackageAction>()
    var idSeed = 1
    fun nextId(): String = "ai-action-${idSeed++}"

    val resolvedGoal = currentSpaceGoal?.trim()?.ifBlank { null }
        ?: inferGoalFromWrongBook(wrongBook)
        ?: "阶段冲刺目标"

    if (currentSpaceTargetDate.isNullOrBlank()) {
        val targetDate = today.plus(45, DateTimeUnit.DAY)
        actions += AiPackageAction(
            id = nextId(),
            group = AiPackageGroup.TargetDate,
            type = AiPackageActionType.UpdateTargetDate,
            summary = "更新目标日：$targetDate",
            reason = "当前空间未设置目标日，先建立冲刺基线",
            goal = resolvedGoal,
            targetDate = targetDate
        )
    }

    val hasTodayPlan = weekPlans.any { it.coversDate(today) }
    if (!hasTodayPlan) {
        actions += AiPackageAction(
            id = nextId(),
            group = AiPackageGroup.Plan,
            type = AiPackageActionType.CreatePlan,
            summary = "新增计划：今日主线复习",
            reason = "今日缺少可执行计划，补齐最小任务闭环",
            planType = PlanType.Review,
            title = "AI工作台：今日主线复习",
            startDate = today,
            endDate = today
        )
    }

    val topWrongTags = wrongBook
        .sortedWith(compareBy<WrongBookItem> { it.priority }.thenByDescending { it.errorCount })
        .mapNotNull { item -> item.knowledgeTag.trim().ifBlank { null } }
        .distinct()
        .take(2)
    topWrongTags.forEachIndexed { index, tag ->
        val date = today.plus(index, DateTimeUnit.DAY)
        actions += AiPackageAction(
            id = nextId(),
            group = AiPackageGroup.WrongBook,
            type = AiPackageActionType.CreatePlan,
            summary = "错题联动：$tag",
            reason = "高频错因知识点优先回环",
            planType = PlanType.Review,
            title = "AI工作台：错题专项-$tag",
            startDate = date,
            endDate = date
        )
    }

    val needReciteBoost = weeklyReport?.let { it.avgReciteAccuracy < 85.0 || it.totalRecites < 3 } ?: true
    if (needReciteBoost) {
        actions += AiPackageAction(
            id = nextId(),
            group = AiPackageGroup.Recite,
            type = AiPackageActionType.CreatePlan,
            summary = "背诵联动：巩固训练",
            reason = "背诵达标率不足，补充短时巩固任务",
            planType = PlanType.Recite,
            title = "AI工作台：背诵巩固 20 分钟",
            startDate = today,
            endDate = today
        )
    }

    if (weekPlans.size >= 10) {
        val deletable = weekPlans.firstOrNull { it.title.startsWith("AI工作台：") }
            ?: weekPlans.firstOrNull { it.planType.trim().uppercase() == "REVIEW" && !it.isLongTerm }
        if (deletable != null) {
            actions += AiPackageAction(
                id = nextId(),
                group = AiPackageGroup.Plan,
                type = AiPackageActionType.DeletePlan,
                summary = "删除计划：${deletable.title}",
                reason = "当前周计划较多，回收低优先任务",
                planId = deletable.id
            )
        }
    }

    if (actions.isEmpty()) {
        actions += AiPackageAction(
            id = nextId(),
            group = AiPackageGroup.Plan,
            type = AiPackageActionType.CreatePlan,
            summary = "新增计划：基础巩固",
            reason = "当前学习状态平稳，补一条基础巩固任务",
            planType = PlanType.Review,
            title = "AI工作台：基础巩固 30 分钟",
            startDate = today,
            endDate = today
        )
    }

    AiActionPackage(
        createdAtLabel = "${today.year}-${today.monthNumberText()}-${today.dayNumberText()}",
        actions = actions
    )
}

private suspend fun executeAiActionPackage(
    actions: List<AiPackageAction>,
    userId: Long,
    apiClient: EduApiClient,
    onUpdateTargetPlan: suspend (goal: String, targetDate: String?) -> Result<Unit>
): List<AiActionReceipt> {
    val receipts = mutableListOf<AiActionReceipt>()
    actions.filter { it.enabled }.forEach { action ->
        when (action.type) {
            AiPackageActionType.CreatePlan -> {
                val startDate = action.startDate
                val endDate = action.endDate
                val title = action.title.trim()
                if (startDate == null || endDate == null || title.isBlank()) {
                    receipts += AiActionReceipt(
                        summary = action.summary,
                        success = false,
                        message = "参数不完整"
                    )
                    return@forEach
                }
                val createResult = apiClient.createPlan(
                    PlanCreateRequest(
                        userId = userId,
                        planType = action.planType.toBackendPlanType(),
                        title = title,
                        startDate = startDate.toString(),
                        endDate = endDate.toString(),
                        isLongTerm = action.isLongTerm
                    )
                )
                receipts += if (createResult.isSuccess) {
                    val created = createResult.getOrNull()
                    AiActionReceipt(
                        summary = action.summary,
                        success = true,
                        message = "已创建计划 #${created?.id ?: "-"}"
                    )
                } else {
                    AiActionReceipt(
                        summary = action.summary,
                        success = false,
                        message = createResult.exceptionOrNull()?.message ?: "创建失败"
                    )
                }
            }

            AiPackageActionType.DeletePlan -> {
                val planId = action.planId
                if (planId == null || planId <= 0L) {
                    receipts += AiActionReceipt(
                        summary = action.summary,
                        success = false,
                        message = "计划ID缺失"
                    )
                    return@forEach
                }
                val deleteResult = apiClient.deletePlan(userId = userId, planId = planId)
                receipts += if (deleteResult.isSuccess) {
                    AiActionReceipt(
                        summary = action.summary,
                        success = true,
                        message = "删除成功"
                    )
                } else {
                    AiActionReceipt(
                        summary = action.summary,
                        success = false,
                        message = deleteResult.exceptionOrNull()?.message ?: "删除失败"
                    )
                }
            }

            AiPackageActionType.UpdateTargetDate -> {
                val targetDate = action.targetDate?.toString()
                val goal = action.goal.trim()
                if (targetDate.isNullOrBlank() || goal.isBlank()) {
                    receipts += AiActionReceipt(
                        summary = action.summary,
                        success = false,
                        message = "目标日或目标为空"
                    )
                    return@forEach
                }
                val updateResult = onUpdateTargetPlan(goal, targetDate)
                receipts += if (updateResult.isSuccess) {
                    AiActionReceipt(
                        summary = action.summary,
                        success = true,
                        message = "目标日已更新"
                    )
                } else {
                    AiActionReceipt(
                        summary = action.summary,
                        success = false,
                        message = updateResult.exceptionOrNull()?.message ?: "更新失败"
                    )
                }
            }
        }
    }
    return receipts
}

private fun inferGoalFromWrongBook(wrongBook: List<WrongBookItem>): String? {
    val topTag = wrongBook
        .sortedWith(compareBy<WrongBookItem> { it.priority }.thenByDescending { it.errorCount })
        .firstOrNull()
        ?.knowledgeTag
        ?.trim()
        ?.ifBlank { null }
    return topTag?.let { "$it 提升与回环" }
}

private fun StudyPlanItem.coversDate(date: LocalDate): Boolean {
    val start = parseIsoDate(startDate) ?: return false
    val end = parseIsoDate(endDate) ?: start
    return date >= start && date <= end
}

private fun LocalDate.monthNumberText(): String = (month.ordinal + 1).toString().padStart(2, '0')

private fun LocalDate.dayNumberText(): String = day.toString().padStart(2, '0')
