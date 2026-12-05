@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.report

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import org.example.front.model.DailyStat
import org.example.front.model.KnowledgeTagStat
import org.example.front.model.WeeklyReport
import org.example.front.pages.assistant.AssistantMarkdownText
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10CardDefaults
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.common.V10SkeletonCard
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlin.math.roundToInt

@Composable
internal fun WeeklyReportRoute(
    userId: Long,
    currentSpaceName: String,
    onBack: () -> Unit,
) {
    val viewModel: WeeklyReportViewModel = koinViewModel(
        key = "weekly-report-$userId-$currentSpaceName",
    ) {
        parametersOf(userId)
    }
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(onBack = onBack)

    LaunchedEffect(viewModel, userId) {
        viewModel.dispatch(WeeklyReportIntent.Load)
    }
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is WeeklyReportEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message)
            }
        }
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.dispatch(WeeklyReportIntent.CancelInterpretation) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        WeeklyReportPage(
            state = state,
            currentSpaceName = currentSpaceName,
            onBack = onBack,
            onRetry = { viewModel.dispatch(WeeklyReportIntent.Retry) },
            onInterpret = { viewModel.dispatch(WeeklyReportIntent.Interpret) },
            onCancelInterpretation = {
                viewModel.dispatch(WeeklyReportIntent.CancelInterpretation)
            },
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(UiTokens.Spacing.space16),
        )
    }
}

@Composable
private fun WeeklyReportPage(
    state: WeeklyReportUiState,
    currentSpaceName: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onInterpret: () -> Unit,
    onCancelInterpretation: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background),
    ) {
        V10AppBar(
            title = "学习周报",
            subtitle = "$currentSpaceName · 近 7 天",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回",
            onNavigationClick = onBack,
        )
        when {
            state.isLoading && state.report == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            horizontal = UiTokens.Spacing.pageHorizontal,
                            vertical = UiTokens.Spacing.space18,
                        ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
                ) {
                    V10SkeletonCard(lineCount = 2)
                    V10SkeletonCard(lineCount = 3)
                    V10SkeletonCard(lineCount = 4)
                }
            }

            state.error != null && state.report == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiTokens.Spacing.pageHorizontal),
                    contentAlignment = Alignment.Center,
                ) {
                    V10Card(
                        color = UiTokens.Colors.errorSoft,
                        borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
                        contentPadding = V10CardDefaults.ContentPadding,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                        ) {
                            Text(
                                text = state.error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = UiTokens.Colors.error,
                                textAlign = TextAlign.Center,
                            )
                            V10PrimaryButton(
                                text = "重新加载",
                                onClick = onRetry,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            else -> {
                state.report?.let { report ->
                    ReportContent(
                        report = report,
                        state = state,
                        onInterpret = onInterpret,
                        onCancelInterpretation = onCancelInterpretation,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReportContent(
    report: WeeklyReport,
    state: WeeklyReportUiState,
    onInterpret: () -> Unit,
    onCancelInterpretation: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space18,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space28,
        ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18),
    ) {
        item {
            Text(
                text = "${report.weekStart} 至 ${report.weekEnd}",
                style = MaterialTheme.typography.labelMedium.tabularNums(),
                color = UiTokens.Colors.hint,
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                MetricCard(
                    label = "做题",
                    value = "${report.totalProblems}",
                    caption = "道",
                    modifier = Modifier.weight(1f),
                )
                MetricCard(
                    label = "正确率",
                    value = percent(report.correctProblems, report.totalProblems),
                    caption = "本周",
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                MetricCard(
                    label = "背诵",
                    value = "${report.totalRecites}",
                    caption = "次",
                    modifier = Modifier.weight(1f),
                )
                MetricCard(
                    label = "背诵准确率",
                    value = if (report.totalRecites <= 0) "--" else "${report.avgReciteAccuracy.roundToInt()}%",
                    caption = "平均",
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            V10SectionTitle(title = "每日趋势", meta = "做题与背诵")
        }
        if (report.dailyStats.isEmpty()) {
            item {
                V10Card(contentPadding = V10CardDefaults.ContentPadding) {
                    Text(
                        text = "本周还没有学习记录。完成一次练习或背诵后，这里会自动汇总。",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                }
            }
        } else {
            item {
                V10Card(contentPadding = V10CardDefaults.ContentPadding) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                        report.dailyStats.forEachIndexed { index, daily ->
                            if (index > 0) {
                                V10HorizontalDivider()
                            }
                            DailyStatRow(daily)
                        }
                    }
                }
            }
        }
        if (report.knowledgeTags.isNotEmpty()) {
            item {
                V10SectionTitle(title = "知识点表现", meta = "按错题数排序")
            }
            item {
                V10Card(contentPadding = V10CardDefaults.ContentPadding) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                        report.knowledgeTags.forEachIndexed { index, tag ->
                            if (index > 0) {
                                V10HorizontalDivider()
                            }
                            KnowledgeTagRow(tag)
                        }
                    }
                }
            }
        }
        item {
            V10SectionTitle(title = "AI 周报解读")
        }
        item {
            V10Card(
                color = UiTokens.Colors.reportSoft,
                borderColor = UiTokens.Colors.report.copy(alpha = 0.25f),
                contentPadding = V10CardDefaults.ContentPadding,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "基于本周学习统计生成",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.text,
                        )
                        state.interpretationSource?.let { source ->
                            val label = when (source.trim().uppercase()) {
                                "SERVER_AI" -> "云端 AI"
                                "EDGE_MODEL" -> "端侧模型兜底"
                                "RULE" -> "本地规则摘要"
                                else -> source
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.report,
                            )
                        }
                    }
                    if (state.interpretation.isNotBlank()) {
                        AssistantMarkdownText(
                            markdown = state.interpretation,
                            textColor = UiTokens.Colors.readerText,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = "生成后会给出本周表现、薄弱知识点和下一步建议。",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.hint,
                        )
                    }
                    state.interpretationError?.let { error ->
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.error,
                        )
                    }
                    V10PrimaryButton(
                        text = if (state.isInterpreting) "停止生成" else {
                            if (state.interpretation.isBlank()) "生成 AI 解读" else "重新生成"
                        },
                        onClick = if (state.isInterpreting) {
                            onCancelInterpretation
                        } else {
                            onInterpret
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier,
) {
    V10Card(
        modifier = modifier,
        contentPadding = PaddingValues(UiTokens.Spacing.space14),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = UiTokens.Colors.hint,
            )
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineMedium.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
        }
    }
}

@Composable
private fun DailyStatRow(daily: DailyStat) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = daily.date,
                style = MaterialTheme.typography.labelLarge.tabularNums(),
                color = UiTokens.Colors.text,
            )
            Text(
                text = "做题 ${daily.problems} · 正确 ${daily.correctProblems} · 背诵 ${daily.recites}",
                style = MaterialTheme.typography.labelSmall.tabularNums(),
                color = UiTokens.Colors.hint,
            )
        }
        V10ProgressBar(progress = daily.problems.takeIf { it > 0 }?.let {
            daily.correctProblems.toFloat() / it
        } ?: 0f)
    }
}

@Composable
private fun KnowledgeTagRow(tag: KnowledgeTagStat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = tag.knowledgeTag,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "练习 ${tag.problemCount} · 错 ${tag.wrongCount}",
            style = MaterialTheme.typography.labelSmall.tabularNums(),
            color = if (tag.wrongCount > 0) UiTokens.Colors.warning else UiTokens.Colors.success,
        )
    }
}

private fun percent(correct: Int, total: Int): String =
    if (total <= 0) "--" else "${(correct.toDouble() / total * 100).roundToInt()}%"