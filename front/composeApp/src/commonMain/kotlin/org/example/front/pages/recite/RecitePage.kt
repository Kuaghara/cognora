package org.example.front.pages.recite

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_mic
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_plus
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun RecitePage(
    uiState: ReciteUiState,
    snackbarHostState: SnackbarHostState,
    onIntent: (ReciteUiIntent) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = "背诵检查",
            subtitle = uiState.selectedArticle?.title
                ?: uiState.step.label,
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回",
            onNavigationClick = { onIntent(ReciteUiIntent.Back) },
            actionIcon = if (uiState.step == ReciteStep.SelectArticle) {
                Res.drawable.ic_v10_plus
            } else {
                null
            },
            actionDescription = "新建背诵文章",
            onActionClick = {
                onIntent(ReciteUiIntent.OpenAddArticleDialog)
            },
        )

        Box(modifier = Modifier.fillMaxSize()) {
            when (uiState.step) {
                ReciteStep.SelectArticle -> ArticleList(
                    state = uiState,
                    onIntent = onIntent,
                )

                ReciteStep.Prepare -> PrepareContent(
                    article = uiState.selectedArticle,
                    segmentCount = uiState.segments.size,
                    onStart = { onIntent(ReciteUiIntent.StartRecording) },
                )

                ReciteStep.Recording -> RecordingContent(
                    state = uiState,
                    onIntent = onIntent,
                )

                ReciteStep.Result -> ResultContent(
                    state = uiState,
                    onIntent = onIntent,
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = UiTokens.Spacing.pageHorizontal)
            )
        }
    }

    if (uiState.showFullTextDialog) {
        AlertDialog(
            onDismissRequest = { onIntent(ReciteUiIntent.CloseFullText) },
            confirmButton = {
                TextButton(onClick = { onIntent(ReciteUiIntent.CloseFullText) }) {
                    Text("关闭")
                }
            },
            title = { Text("全文查看") },
            text = {
                Text(
                    text = uiState.selectedArticle?.content.orEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
        )
    }

    if (uiState.showAddArticleDialog) {
        AlertDialog(
            onDismissRequest = { onIntent(ReciteUiIntent.CloseAddArticleDialog) },
            title = { Text("新建背诵文章") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14)) {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.draftArticleTitle,
                        onValueChange = {
                            onIntent(ReciteUiIntent.DraftArticleTitleChanged(it))
                        },
                        label = { Text("文章标题") },
                        singleLine = true,
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                    )
                    OutlinedTextField(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 240.dp),
                        value = uiState.draftArticleContent,
                        onValueChange = {
                            onIntent(ReciteUiIntent.DraftArticleContentChanged(it))
                        },
                        label = { Text("背诵原文") },
                        minLines = 5,
                        maxLines = 9,
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                    )
                    if (!uiState.addArticleError.isNullOrBlank()) {
                        Text(
                            text = uiState.addArticleError.orEmpty(),
                            color = UiTokens.Colors.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onIntent(ReciteUiIntent.ConfirmAddArticle) },
                    enabled = !uiState.isArticleMutating,
                ) {
                    if (uiState.isArticleMutating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("保存")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { onIntent(ReciteUiIntent.CloseAddArticleDialog) },
                    enabled = !uiState.isArticleMutating,
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun ArticleList(
    state: ReciteUiState,
    onIntent: (ReciteUiIntent) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space18,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24,
        ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                Text(
                    text = "选择文章或从阅读资料创建",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = "录音结束后自动比对，结果只保存摘要和评分。",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
            }
        }

        if (!state.statusMessage.isNullOrBlank()) {
            item { NoticeCard(state.statusMessage.orEmpty()) }
        }
        if (state.isArticleLoading) {
            item {
                V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text("正在加载背诵文章…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (!state.isArticleLoading && state.articles.isEmpty()) {
            item {
                EmptyArticleState(
                    onCreate = {
                        onIntent(ReciteUiIntent.OpenAddArticleDialog)
                    }
                )
            }
        }

        items(state.articles, key = { it.id }) { article ->
            ArticleCard(
                article = article,
                deleting = state.deletingArticleId == article.id,
                mutating = state.isArticleMutating,
                onStart = { onIntent(ReciteUiIntent.SelectArticle(article)) },
                onEdit = if (article.isCustom) {
                    { onIntent(ReciteUiIntent.OpenEditArticleDialog(article)) }
                } else {
                    null
                },
                onDelete = if (article.isCustom) {
                    { onIntent(ReciteUiIntent.DeleteArticle(article)) }
                } else {
                    null
                },
            )
        }

        if (state.articles.isNotEmpty()) {
            item {
                V10PrimaryButton(
                    text = "＋ 新建背诵文章",
                    onClick = { onIntent(ReciteUiIntent.OpenAddArticleDialog) },
                    modifier = Modifier.fillMaxWidth(),
                    variant = AppButtonVariant.SECONDARY,
                )
            }
        }
    }
}

@Composable
private fun EmptyArticleState(onCreate: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 520.dp)
            .padding(top = UiTokens.Spacing.space40),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            UiTokens.Spacing.space16,
            Alignment.CenterVertically,
        ),
    ) {
        V10IconBadge(
            icon = Res.drawable.ic_feature_mic,
            contentDescription = null,
            size = 64.dp,
        )
        Text(
            text = "还没有背诵文章",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
        )
        Text(
            text = "手动录入一段原文，或从阅读资料创建。",
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
        V10PrimaryButton(
            text = "新建背诵文章",
            onClick = onCreate,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ArticleCard(
    article: ReciteArticle,
    deleting: Boolean,
    mutating: Boolean,
    onStart: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V10Pill(
                    text = article.sourceLabel,
                    foreground = UiTokens.Colors.info,
                    background = UiTokens.Colors.infoSoft,
                )
                Text(
                    text = "${article.content.length} 字",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
            Text(
                text = article.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = article.content.take(72),
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "开始背诵",
                    onClick = onStart,
                    modifier = Modifier.weight(1f),
                )
                onEdit?.let { edit ->
                    V10PrimaryButton(
                        text = "编辑",
                        onClick = edit,
                        modifier = Modifier.weight(0.45f),
                        enabled = !mutating,
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
                onDelete?.let { delete ->
                    V10PrimaryButton(
                        text = if (deleting) "删除中…" else "删除",
                        onClick = delete,
                        modifier = Modifier.weight(0.45f),
                        enabled = !mutating,
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrepareContent(
    article: ReciteArticle?,
    segmentCount: Int,
    onStart: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiTokens.Spacing.pageHorizontal),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18),
    ) {
        V10Card(
            color = UiTokens.Colors.darkSurface,
            borderColor = UiTokens.Colors.darkSurface,
            contentPadding = PaddingValues(UiTokens.Spacing.space20),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                V10Pill(
                    text = "准备录音",
                    foreground = UiTokens.Colors.accent,
                    background = UiTokens.Colors.darkSurface,
                )
                Text(
                    text = article?.title.orEmpty(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.darkText,
                )
                Text(
                    text = "分段 $segmentCount 段 · 自然语速 · 结束后比对",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.darkMuted,
                )
            }
        }
        V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                Text(
                    text = "背诵原文",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = article?.content.orEmpty(),
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = UiTokens.Typography.readingSerif,
                        lineHeight = UiTokens.Typography.line30,
                    ),
                    color = UiTokens.Colors.readerText,
                )
            }
        }
        Box(modifier = Modifier.weight(1f))
        V10PrimaryButton(
            text = "开始背诵",
            onClick = onStart,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RecordingContent(
    state: ReciteUiState,
    onIntent: (ReciteUiIntent) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space12,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space16,
            ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            V10Pill(
                text = if (state.isPaused) "已暂停" else "正在聆听",
                foreground = if (state.isPaused) {
                    UiTokens.Colors.warning
                } else {
                    UiTokens.Colors.primaryStrong
                },
                background = if (state.isPaused) {
                    UiTokens.Colors.warningSoft
                } else {
                    UiTokens.Colors.primarySoft
                },
            )
            Box(
                modifier = Modifier
                    .padding(top = UiTokens.Spacing.space26)
                    .size(174.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = UiTokens.Colors.primarySoft,
                        radius = size.minDimension / 2f,
                    )
                    drawCircle(
                        color = UiTokens.Colors.primary,
                        radius = size.minDimension * (0.35f + state.micLevel * 0.08f),
                        style = Stroke(width = 12.dp.toPx()),
                    )
                    drawCircle(
                        color = UiTokens.Colors.accent,
                        radius = 10.dp.toPx(),
                        center = Offset(size.width / 2f, size.height * 0.2f),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = formatElapsed(state.elapsedSeconds),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = if (state.isPaused) "已暂停" else "录音中",
                        style = MaterialTheme.typography.labelMedium,
                        color = UiTokens.Colors.hint,
                    )
                }
            }
            Text(
                text = state.selectedArticle?.title.orEmpty(),
                modifier = Modifier.padding(top = UiTokens.Spacing.space18),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            if (state.liveTranscript.isNotBlank()) {
                V10Card(
                    modifier = Modifier.padding(top = UiTokens.Spacing.space12),
                    color = UiTokens.Colors.primarySoft,
                    borderColor = UiTokens.Colors.primary.copy(alpha = 0.25f),
                    contentPadding = PaddingValues(UiTokens.Spacing.space12),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                        Text(
                            text = "实时识别",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.primaryStrong,
                        )
                        Text(
                            text = state.liveTranscript,
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.text,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            V10Card(
                modifier = Modifier.padding(top = UiTokens.Spacing.space18),
                color = UiTokens.Colors.surface,
                contentPadding = PaddingValues(UiTokens.Spacing.space16),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "第 ${state.currentSegmentIndex + 1}/${state.segments.size.coerceAtLeast(1)} 段",
                            style = MaterialTheme.typography.labelMedium,
                            color = UiTokens.Colors.hint,
                        )
                        Text(
                            text = if (state.showHintText) "隐藏提示" else "显示提示",
                            modifier = Modifier
                                .clickable { onIntent(ReciteUiIntent.ToggleHint) }
                                .padding(UiTokens.Spacing.space4),
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.primaryStrong,
                        )
                    }
                    Text(
                        text = if (state.showHintText) {
                            state.currentSegmentText
                        } else {
                            "提示已隐藏，按记忆继续。"
                        },
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = UiTokens.Typography.readingSerif,
                        ),
                        color = if (state.showHintText) {
                            UiTokens.Colors.readerText
                        } else {
                            UiTokens.Colors.hint
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "上一段",
                            modifier = Modifier
                                .clickable { onIntent(ReciteUiIntent.PreviousSegment) }
                                .padding(UiTokens.Spacing.space6),
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.primaryStrong,
                        )
                        Text(
                            text = "全文",
                            modifier = Modifier
                                .clickable { onIntent(ReciteUiIntent.OpenFullText) }
                                .padding(UiTokens.Spacing.space6),
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.hint,
                        )
                        Text(
                            text = "下一段",
                            modifier = Modifier
                                .clickable { onIntent(ReciteUiIntent.NextSegment) }
                                .padding(UiTokens.Spacing.space6),
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.primaryStrong,
                        )
                    }
                }
            }
            V10ProgressBar(
                progress = state.micLevel,
                modifier = Modifier.padding(top = UiTokens.Spacing.space12),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        ) {
            V10PrimaryButton(
                text = if (state.isPaused) "继续" else "暂停",
                onClick = { onIntent(ReciteUiIntent.TogglePause) },
                modifier = Modifier.weight(1f),
                variant = AppButtonVariant.SECONDARY,
            )
            V10PrimaryButton(
                text = "结束并检查",
                onClick = { onIntent(ReciteUiIntent.StopRecording) },
                modifier = Modifier.weight(1.4f),
            )
            V10PrimaryButton(
                text = "重录",
                onClick = { onIntent(ReciteUiIntent.RestartRecording) },
                modifier = Modifier.weight(0.8f),
                variant = AppButtonVariant.TEXT,
            )
        }
    }
}

@Composable
private fun ResultContent(
    state: ReciteUiState,
    onIntent: (ReciteUiIntent) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiTokens.Spacing.pageHorizontal),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
    ) {
        if (state.isSubmitting) {
            V10Card(
                color = UiTokens.Colors.primarySoft,
                contentPadding = PaddingValues(UiTokens.Spacing.space16),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Column {
                        Text(
                            text = "正在分析背诵结果",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = state.streamProgress ?: "正在逐段比对…",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.hint,
                        )
                    }
                }
            }
            if (state.liveTranscript.isNotBlank()) {
                NoticeCard("实时转写：${state.liveTranscript}")
            }
        }
        state.result?.let { result ->
            ScoreResultHero(result)
            V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                    Text(
                        text = "原文与识别",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = "漏词 ${result.missingWords.size} · 错词 ${result.wrongWords.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                    if (result.missingWords.isNotEmpty()) {
                        ResultLine(
                            title = "遗漏",
                            value = result.missingWords.take(8).joinToString("、"),
                            color = UiTokens.Colors.warning,
                        )
                    }
                    if (result.wrongWords.isNotEmpty()) {
                        ResultLine(
                            title = "识别差异",
                            value = result.wrongWords.take(8).joinToString("、"),
                            color = UiTokens.Colors.error,
                        )
                    }
                    if (result.lowConfidenceWords.isNotEmpty()) {
                        ResultLine(
                            title = "低置信词",
                            value = result.lowConfidenceWords.take(8).joinToString("、"),
                            color = UiTokens.Colors.warning,
                        )
                    }
                    ResultLine(
                        title = "准确率判定",
                        value = if (result.lowAccuracy) "低于 90%，建议加强复习" else "达到 90%",
                        color = if (result.lowAccuracy) UiTokens.Colors.warning else UiTokens.Colors.success,
                    )
                    ResultLine(
                        title = "建议来源",
                        value = when (result.suggestionSource) {
                            "RULE" -> "规则"
                            "SERVER_AI" -> "服务端 AI"
                            "HYBRID" -> "规则 + AI"
                            else -> result.suggestionSource.ifBlank { "规则" }
                        },
                        color = UiTokens.Colors.hint,
                    )
                }
            }
            V10Card(
                color = UiTokens.Colors.surface,
                contentPadding = PaddingValues(UiTokens.Spacing.space16),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                    Text(
                        text = "建议",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = result.suggestion.ifBlank {
                            "最后一句停顿较长，建议单独复习后再完整背诵一次。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.textSecondary,
                    )
                }
            }
        } ?: Text(
            text = state.statusMessage ?: "暂无有效结果，请重新背诵。",
            style = MaterialTheme.typography.bodyMedium,
            color = UiTokens.Colors.hint,
        )

        if (state.streamSuggestion.isNotBlank()) {
            NoticeCard(state.streamSuggestion)
        }
        if (state.isConfirmed) {
            CandidateActionsCard(
                state = state,
                onIntent = onIntent,
            )
        }
        Box(modifier = Modifier.weight(1f))
        if (state.result != null && !state.isConfirmed) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "放弃本次",
                    onClick = { onIntent(ReciteUiIntent.CancelResult) },
                    modifier = Modifier.weight(1f),
                    enabled = !state.isConfirming,
                    variant = AppButtonVariant.SECONDARY,
                )
                V10PrimaryButton(
                    text = if (state.isConfirming) "正在保存..." else "确认并保存",
                    onClick = { onIntent(ReciteUiIntent.ConfirmResult) },
                    modifier = Modifier.weight(1f),
                    enabled = !state.isConfirming,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        ) {
            V10PrimaryButton(
                text = "重新背诵",
                onClick = { onIntent(ReciteUiIntent.Retry) },
                modifier = Modifier.weight(1f),
                enabled = !state.isConfirming,
                variant = AppButtonVariant.SECONDARY,
            )
            V10PrimaryButton(
                text = "换一篇",
                onClick = { onIntent(ReciteUiIntent.ChooseOther) },
                modifier = Modifier.weight(1f),
                enabled = !state.isConfirming,
            )
        }
    }
}

@Composable
private fun CandidateActionsCard(
    state: ReciteUiState,
    onIntent: (ReciteUiIntent) -> Unit,
) {
    val result = state.result ?: return
    if (!result.lowAccuracy) return
    val busy = state.isAddingWrongBook || state.isGeneratingRecommendation
    V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Text(
                text = "继续巩固",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            Text(
                text = "本次准确率低于 90%，可把这条结果加入错题本，或按当前知识点生成练习。",
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = when {
                        state.wrongBookActionDone -> "已加入错题本"
                        state.isAddingWrongBook -> "正在加入..."
                        else -> "加入错题本"
                    },
                    onClick = { onIntent(ReciteUiIntent.AddToWrongBook) },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && !state.wrongBookActionDone,
                    variant = AppButtonVariant.SOFT,
                )
                V10PrimaryButton(
                    text = when {
                        state.recommendationActionDone -> "已生成推荐"
                        state.isGeneratingRecommendation -> "正在生成..."
                        else -> "生成推荐"
                    },
                    onClick = { onIntent(ReciteUiIntent.GenerateRecommendation) },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && !state.recommendationActionDone,
                )
            }
            state.candidateActionMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (message.contains("失败") || message.contains("缺少")) {
                        UiTokens.Colors.error
                    } else {
                        UiTokens.Colors.success
                    },
                )
            }
        }
    }
}

@Composable
private fun ScoreResultHero(result: ReciteAnalyzeResult) {
    val score = result.accuracy
    V10Card(
        color = UiTokens.Colors.darkSurface,
        borderColor = UiTokens.Colors.darkSurface,
        contentPadding = PaddingValues(UiTokens.Spacing.space20),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "背诵结果",
                    style = MaterialTheme.typography.labelLarge,
                    color = UiTokens.Colors.darkMuted,
                )
                V10Pill(
                    text = result.comparisonVersion.ifBlank { "音素感知比对" },
                    foreground = UiTokens.Colors.accent,
                    background = UiTokens.Colors.darkSurface,
                )
            }
            Text(
                text = "${formatOneDecimal(score)}%",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = UiTokens.Colors.darkText,
            )
            Text(
                text = if (score >= 90) {
                    "整体掌握良好，继续保持。"
                } else if (score >= 75) {
                    "整体不错，个别句子需要再复习。"
                } else {
                    "建议分段复习后再完整背诵一次。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.darkMuted,
            )
        }
    }
}

@Composable
private fun ResultLine(title: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.textSecondary,
        )
    }
}

@Composable
private fun NoticeCard(text: String) {
    V10Card(
        color = UiTokens.Colors.infoSoft,
        borderColor = UiTokens.Colors.info.copy(alpha = 0.2f),
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space14,
            vertical = UiTokens.Spacing.space10,
        ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.info,
        )
    }
}

private val ReciteStep.label: String
    get() = when (this) {
        ReciteStep.SelectArticle -> "选择文章"
        ReciteStep.Prepare -> "录音准备"
        ReciteStep.Recording -> "实时背诵"
        ReciteStep.Result -> "检查结果"
    }

private fun formatElapsed(totalSeconds: Int): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    return "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
}

private fun formatOneDecimal(value: Double): String {
    val scaled = (value * 10.0).roundToInt()
    return "${scaled / 10}.${abs(scaled % 10)}"
}
