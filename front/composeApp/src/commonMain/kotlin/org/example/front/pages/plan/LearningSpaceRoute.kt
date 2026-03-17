package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient
import org.example.front.pages.common.LearningUiStyle
import kotlin.math.roundToInt
import kotlin.time.Clock

@Composable
fun LearningSpaceRoute(
    userId: Long,
    currentSpaceId: Long?,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentPersona: SpaceAssistantPersona?,
    workspaceConfig: SpaceWorkspaceConfig?,
    apiClient: EduApiClient,
    externalRefreshToken: Long = 0L,
    openTargetDateEditorSignal: Long = 0L,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenWrongBookRecommendations: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenSpaceManage: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onUpdateTargetPlan: suspend (goal: String, targetDate: String?) -> Result<Unit>
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var outcomes by remember(userId, currentSpaceId) {
        mutableStateOf(LearningOutcomesUiState(isLoading = true))
    }
    var showMoreSecondary by remember(currentSpaceId) { mutableStateOf(false) }
    var showTargetDateDialog by remember(currentSpaceId) { mutableStateOf(false) }
    var targetDateDraft by remember(currentSpaceId, currentSpaceTargetDate) {
        mutableStateOf(currentSpaceTargetDate.orEmpty())
    }
    var targetGoalDraft by remember(currentSpaceId, currentSpaceGoal) {
        mutableStateOf(currentSpaceGoal.orEmpty())
    }
    var savingTargetDate by remember(currentSpaceId) { mutableStateOf(false) }

    val secondaryCodes = remember(workspaceConfig?.secondaryFeatures) {
        normalizeSecondaryFeatureCodes(
            workspaceConfig?.secondaryFeatures ?: defaultVisibleSecondaryFeatureCodes()
        )
    }
    val topSecondaryCodes = remember(secondaryCodes) {
        visibleTopSecondaryFeatureCodes(secondaryCodes, topCount = 4)
    }
    val moreSecondaryCodes = remember(secondaryCodes, topSecondaryCodes) {
        secondaryCodes.drop(topSecondaryCodes.size)
    }

    LaunchedEffect(userId, currentSpaceId, externalRefreshToken) {
        outcomes = loadLearningOutcomes(
            userId = userId,
            apiClient = apiClient
        )
    }

    LaunchedEffect(currentSpaceId, openTargetDateEditorSignal) {
        if (openTargetDateEditorSignal <= 0L || currentSpaceId == null) return@LaunchedEffect
        targetDateDraft = currentSpaceTargetDate.orEmpty()
        targetGoalDraft = currentSpaceGoal.orEmpty()
        showTargetDateDialog = true
    }

    fun onSecondaryFeatureClick(code: String) {
        when (code) {
            SecondaryFeaturePhotoSolve -> onOpenPhoto()
            SecondaryFeatureReciteImageCheck -> onOpenRecite()
            SecondaryFeatureWrongbookQuick -> onOpenPlan()
            SecondaryFeatureReservedSlot -> showTargetDateDialog = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing),
            contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp)
        ) {
            item {
                LearningOutcomesHeaderCard(
                    currentSpaceName = currentSpaceName,
                    currentSpaceDday = currentSpaceDday,
                    currentSpaceGoal = currentSpaceGoal,
                    currentSpaceTargetDate = currentSpaceTargetDate,
                    onOpenSpaceManage = onOpenSpaceManage
                )
            }

            item {
                LearningOutcomesSection(
                    state = outcomes
                )
            }

            item {
                PrimaryFeatureSection(
                    onOpenWrongBook = onOpenWrongBook,
                    onOpenWrongBookRecommendations = onOpenWrongBookRecommendations
                )
            }

            item {
                SecondaryFeatureSection(
                    topSecondaryCodes = topSecondaryCodes,
                    moreSecondaryCodes = moreSecondaryCodes,
                    onFeatureClick = ::onSecondaryFeatureClick,
                    onOpenMore = { showMoreSecondary = true }
                )
            }

            item {
                LearningSpaceAiWorkbenchCard(
                    userId = userId,
                    currentSpaceGoal = currentSpaceGoal,
                    currentSpaceTargetDate = currentSpaceTargetDate,
                    currentPersona = currentPersona,
                    apiClient = apiClient,
                    onOpenAiSettings = onOpenAiSettings,
                    onUpdateTargetPlan = onUpdateTargetPlan,
                    onAfterPackageExecuted = {
                        outcomes = loadLearningOutcomes(
                            userId = userId,
                            apiClient = apiClient
                        )
                    },
                    onNotify = { message ->
                        scope.launch {
                            snackbarHostState.showSnackbar(message)
                        }
                    }
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = LearningUiStyle.pageBottomSafePadding + 8.dp)
        )
    }

    if (showMoreSecondary && moreSecondaryCodes.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showMoreSecondary = false },
            title = {
                Text(
                    text = "更多小功能",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    moreSecondaryCodes.forEach { code ->
                        val meta = secondaryFeatureMetaByCode(code) ?: return@forEach
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showMoreSecondary = false
                                    onSecondaryFeatureClick(code)
                                },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = meta.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = meta.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoreSecondary = false }) {
                    Text("关闭")
                }
            }
        )
    }

    if (showTargetDateDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!savingTargetDate) {
                    showTargetDateDialog = false
                }
            },
            title = { Text("设置目标日") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "填写格式：YYYY-MM-DD。留空可清空目标日。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = targetGoalDraft,
                        onValueChange = { targetGoalDraft = it },
                        singleLine = true,
                        enabled = !savingTargetDate,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：数学提分到 95 分") }
                    )
                    OutlinedTextField(
                        value = targetDateDraft,
                        onValueChange = { targetDateDraft = it },
                        singleLine = true,
                        enabled = !savingTargetDate,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：2026-06-20") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (savingTargetDate) return@TextButton
                        val normalizedGoal = targetGoalDraft.trim()
                        val normalizedDate = targetDateDraft.trim().ifBlank { null }
                        if (normalizedDate != null && normalizedGoal.isBlank()) {
                            scope.launch {
                                snackbarHostState.showSnackbar("设置目标日时请先填写目标")
                            }
                            return@TextButton
                        }
                        savingTargetDate = true
                        scope.launch {
                            val result = onUpdateTargetPlan(
                                normalizedGoal,
                                normalizedDate
                            )
                            savingTargetDate = false
                            if (result.isSuccess) {
                                showTargetDateDialog = false
                                snackbarHostState.showSnackbar("目标日已更新")
                            } else {
                                snackbarHostState.showSnackbar(
                                    result.exceptionOrNull()?.message ?: "目标日更新失败"
                                )
                            }
                        }
                    },
                    enabled = !savingTargetDate
                ) {
                    Text(if (savingTargetDate) "保存中..." else "保存")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showTargetDateDialog = false },
                    enabled = !savingTargetDate
                ) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun LearningOutcomesHeaderCard(
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    onOpenSpaceManage: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.84f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "学习成果空间",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            val ddayText = currentSpaceDday?.let { " · $it" }.orEmpty()
            Text(
                text = "当前空间：$currentSpaceName$ddayText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = "目标日：${currentSpaceTargetDate?.ifBlank { null } ?: "未设置"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = "目标：${currentSpaceGoal?.ifBlank { null } ?: "未设置"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = "倒计时：${currentSpaceDday ?: "--"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )

            OutlinedButton(
                onClick = onOpenSpaceManage,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("空间设置（助教与小功能）")
            }
        }
    }
}

@Composable
private fun LearningOutcomesSection(
    state: LearningOutcomesUiState
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "近 7 天成果",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (state.isLoading) {
                Text(
                    text = "正在加载空间成果...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutcomeMetricCard(
                    modifier = Modifier.weight(1f),
                    title = "计划完成率",
                    value = state.planCompletionRate,
                    subtitle = "近7天计划"
                )
                OutcomeMetricCard(
                    modifier = Modifier.weight(1f),
                    title = "错题攻克数",
                    value = state.wrongbookConqueredCount.toString(),
                    subtitle = "近7天攻克"
                )
                OutcomeMetricCard(
                    modifier = Modifier.weight(1f),
                    title = "背诵达标率",
                    value = state.reciteReachRate,
                    subtitle = "阈值 ≥ 85%"
                )
            }

            if (!state.notice.isNullOrBlank()) {
                Text(
                    text = state.notice.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun OutcomeMetricCard(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    subtitle: String
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PrimaryFeatureSection(
    onOpenWrongBook: () -> Unit,
    onOpenWrongBookRecommendations: () -> Unit
) {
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
            Text(
                text = "主功能",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            FeatureCard(
                title = "错题本（归档与攻克）",
                subtitle = "查看并管理错题记录",
                onClick = onOpenWrongBook
            )
            FeatureCard(
                title = "推荐题（精准强化）",
                subtitle = "进入推荐题训练流",
                onClick = onOpenWrongBookRecommendations
            )
        }
    }
}

@Composable
private fun SecondaryFeatureSection(
    topSecondaryCodes: List<String>,
    moreSecondaryCodes: List<String>,
    onFeatureClick: (String) -> Unit,
    onOpenMore: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "小功能",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(topSecondaryCodes) { code ->
                    val meta = secondaryFeatureMetaByCode(code) ?: return@items
                    SmallFeatureCard(
                        title = meta.title,
                        subtitle = meta.subtitle,
                        onClick = { onFeatureClick(code) }
                    )
                }
                if (moreSecondaryCodes.isNotEmpty()) {
                    item {
                        SmallFeatureCard(
                            title = "更多",
                            subtitle = "还有 ${moreSecondaryCodes.size} 项",
                            onClick = onOpenMore
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallFeatureCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth(0.64f)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FeatureCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AssistantPersonaReadonlyCard(
    persona: SpaceAssistantPersona?,
    assistantCard: org.example.front.model.SpaceWorkspaceAssistantCard?,
    onOpenSpaceManage: () -> Unit
) {
    val assistantName = persona?.assistantName?.trim().orEmpty()
        .ifBlank { assistantCard?.assistantName?.trim().orEmpty() }
        .ifBlank { "学习教练" }
    val tone = persona?.tone?.trim().orEmpty().ifBlank { "鼓励型" }
    val responseStyle = persona?.responseStyle?.trim().orEmpty().ifBlank { "步骤清晰" }
    val proactivePlan = persona?.proactivePlan ?: assistantCard?.quickAskEnabled ?: true

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.68f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = "助教名片",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "名称：$assistantName",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "语气：$tone · 风格：$responseStyle",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (proactivePlan) "主动规划：开启" else "主动规划：关闭",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onOpenSpaceManage,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("编辑助教")
            }
        }
    }
}

private data class LearningOutcomesUiState(
    val isLoading: Boolean = false,
    val planCompletionRate: String = "--",
    val wrongbookConqueredCount: Int = 0,
    val reciteReachRate: String = "--",
    val notice: String? = null
)

private suspend fun loadLearningOutcomes(
    userId: Long,
    apiClient: EduApiClient
): LearningOutcomesUiState = coroutineScope {
    if (userId <= 0L) {
        return@coroutineScope LearningOutcomesUiState(
            notice = "当前为演示数据模式"
        )
    }

    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val weekStart = planRouteStartOfWeek(today)
    val sevenDaysAgo = today.plus(-6, DateTimeUnit.DAY)

    val weekPlansDeferred = async { apiClient.getWeekPlans(userId = userId, weekStart = weekStart.toString()) }
    val weeklyReportDeferred = async { apiClient.getWeeklyReport(userId = userId) }
    val wrongBookDeferred = async { apiClient.getWrongBook(userId = userId) }

    val weekPlansResult = weekPlansDeferred.await()
    val weeklyReportResult = weeklyReportDeferred.await()
    val wrongBookResult = wrongBookDeferred.await()

    val plans = weekPlansResult.getOrNull()?.tasks ?: emptyList()
    val weeklyReport = weeklyReportResult.getOrNull()
    val wrongBook = wrongBookResult.getOrNull() ?: emptyList()

    val planCompletionRate = calculatePlanCompletionRate(plans)
    val wrongbookConqueredCount = calculateConqueredWrongbookCount(
        wrongBook = wrongBook,
        startDate = sevenDaysAgo,
        endDate = today
    )
    val reciteReachRate = calculateReciteReachRate(weeklyReport)

    val notice = if (weekPlansResult.isFailure || weeklyReportResult.isFailure || wrongBookResult.isFailure) {
        "空间口径升级中，当前展示用户近7天统计"
    } else {
        "空间口径升级中，当前展示用户近7天统计"
    }

    LearningOutcomesUiState(
        isLoading = false,
        planCompletionRate = planCompletionRate,
        wrongbookConqueredCount = wrongbookConqueredCount,
        reciteReachRate = reciteReachRate,
        notice = notice
    )
}

private fun calculatePlanCompletionRate(plans: List<StudyPlanItem>): String {
    if (plans.isEmpty()) return "--"
    val completed = plans.count { item ->
        val normalizedStatus = item.status.trim().uppercase()
        normalizedStatus == "DONE" ||
            normalizedStatus == "COMPLETED" ||
            normalizedStatus == "FINISHED"
    }
    val rate = completed.toDouble() / plans.size.toDouble() * 100.0
    return "${rate.roundToInt()}%"
}

private fun calculateConqueredWrongbookCount(
    wrongBook: List<WrongBookItem>,
    startDate: LocalDate,
    endDate: LocalDate
): Int {
    return wrongBook.count { item ->
        val date = parseIsoDate(item.updatedAt)
        date != null &&
            date >= startDate &&
            date <= endDate &&
            (item.priority <= 2 || item.errorCount <= 1)
    }
}

private fun calculateReciteReachRate(report: WeeklyReport?): String {
    val safeReport = report ?: return "--"
    if (safeReport.totalRecites <= 0) return "--"
    return "${safeReport.avgReciteAccuracy.roundToInt()}%"
}
