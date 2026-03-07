package org.example.front.pages.recite

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.ReciteAnalyzeResult
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun RecitePage(
    uiState: ReciteUiState,
    onBack: () -> Unit,
    onSelectArticle: (ReciteArticle) -> Unit,
    onOpenAddArticleDialog: () -> Unit,
    onCloseAddArticleDialog: () -> Unit,
    onDraftArticleTitleChange: (String) -> Unit,
    onDraftArticleContentChange: (String) -> Unit,
    onConfirmAddArticle: () -> Unit,
    onStartRecording: () -> Unit,
    onTogglePause: () -> Unit,
    onStopRecording: () -> Unit,
    onRestartRecording: () -> Unit,
    onToggleHint: () -> Unit,
    onPreviousSegment: () -> Unit,
    onNextSegment: () -> Unit,
    onOpenFullText: () -> Unit,
    onCloseFullText: () -> Unit,
    onRetry: () -> Unit,
    onChooseOther: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HeaderCard(
            step = uiState.step,
            articleTitle = uiState.selectedArticle?.title.orEmpty(),
            onBack = onBack
        )

        if (!uiState.statusMessage.isNullOrBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                )
            ) {
                Text(
                    text = uiState.statusMessage.orEmpty(),
                    modifier = Modifier.padding(10.dp),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (uiState.step) {
                ReciteStep.SelectArticle -> ArticleSelectSection(
                    modifier = Modifier.fillMaxSize(),
                    articles = uiState.articles,
                    onOpenAddArticleDialog = onOpenAddArticleDialog,
                    onSelectArticle = onSelectArticle
                )

                ReciteStep.Prepare -> PrepareSection(
                    modifier = Modifier.fillMaxSize(),
                    article = uiState.selectedArticle,
                    segmentCount = uiState.segments.size,
                    onStartRecording = onStartRecording
                )

                ReciteStep.Recording -> RecordingSection(
                    modifier = Modifier.fillMaxSize(),
                    uiState = uiState,
                    onTogglePause = onTogglePause,
                    onStopRecording = onStopRecording,
                    onRestartRecording = onRestartRecording,
                    onToggleHint = onToggleHint,
                    onPreviousSegment = onPreviousSegment,
                    onNextSegment = onNextSegment,
                    onOpenFullText = onOpenFullText
                )

                ReciteStep.Result -> ResultSection(
                    modifier = Modifier.fillMaxSize(),
                    result = uiState.result,
                    isAnalyzing = uiState.isSubmitting,
                    onRetry = onRetry,
                    onChooseOther = onChooseOther
                )
            }
        }
    }

    if (uiState.showFullTextDialog) {
        AlertDialog(
            onDismissRequest = onCloseFullText,
            confirmButton = {
                TextButton(onClick = onCloseFullText) {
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
            }
        )
    }

    if (uiState.showAddArticleDialog) {
        AlertDialog(
            onDismissRequest = onCloseAddArticleDialog,
            title = { Text("添加自定义文章") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.draftArticleTitle,
                        onValueChange = onDraftArticleTitleChange,
                        label = { Text("文章标题") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 220.dp),
                        value = uiState.draftArticleContent,
                        onValueChange = onDraftArticleContentChange,
                        label = { Text("文章内容") },
                        minLines = 4,
                        maxLines = 8
                    )
                    if (!uiState.addArticleError.isNullOrBlank()) {
                        Text(
                            text = uiState.addArticleError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirmAddArticle) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = onCloseAddArticleDialog) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun HeaderCard(step: ReciteStep, articleTitle: String, onBack: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            OutlinedButton(onClick = onBack, shape = RoundedCornerShape(14.dp)) {
                Text("返回")
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("背诵检查", fontWeight = FontWeight.Bold)
                Text(step.title, style = MaterialTheme.typography.bodySmall)
            }

            Text(
                text = articleTitle.ifBlank { "未选文章" },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ArticleSelectSection(
    modifier: Modifier = Modifier,
    articles: List<ReciteArticle>,
    onOpenAddArticleDialog: () -> Unit,
    onSelectArticle: (ReciteArticle) -> Unit
) {
    Card(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("选择背诵文章", fontWeight = FontWeight.Bold)
            Text(
                "当前流程：选文 -> 录音 -> 分析结果",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenAddArticleDialog,
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("自定义添加文章")
            }
            HorizontalDivider()

            articles.forEach { article ->
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onSelectArticle(article) },
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(article.title, fontWeight = FontWeight.SemiBold)
                        Text(
                            "来源：${article.sourceLabel} · ${article.content.length}字",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrepareSection(
    modifier: Modifier = Modifier,
    article: ReciteArticle?,
    segmentCount: Int,
    onStartRecording: () -> Unit
) {
    Card(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("录音准备", fontWeight = FontWeight.Bold)
            Text("文章：${article?.title.orEmpty()}")
            Text("分段：$segmentCount 段（长文自动分段显示）", style = MaterialTheme.typography.bodySmall)
            Text("说明：不显示实时识别文本，停止后直接分析。", style = MaterialTheme.typography.bodySmall)
            Box(modifier = Modifier.weight(1f))
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = onStartRecording,
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("开始背诵")
            }
        }
    }
}

@Composable
private fun RecordingSection(
    modifier: Modifier = Modifier,
    uiState: ReciteUiState,
    onTogglePause: () -> Unit,
    onStopRecording: () -> Unit,
    onRestartRecording: () -> Unit,
    onToggleHint: () -> Unit,
    onPreviousSegment: () -> Unit,
    onNextSegment: () -> Unit,
    onOpenFullText: () -> Unit
) {
    Card(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("录音中（不显示实时识别文本）", fontWeight = FontWeight.Bold)
            Text(
                "录音时长：${formatElapsed(uiState.elapsedSeconds)} · 状态：${if (uiState.isPaused) "暂停" else "录音中"}",
                style = MaterialTheme.typography.bodySmall
            )

            Text("音量监测", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator(
                progress = { uiState.micLevel },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "原文提示（半透明）",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(onClick = onToggleHint) {
                            Text(if (uiState.showHintText) "隐藏提示" else "显示提示")
                        }
                    }

                    val segmentTitle = "第${uiState.currentSegmentIndex + 1}/${uiState.segments.size.coerceAtLeast(1)} 段"
                    Text(segmentTitle, style = MaterialTheme.typography.bodySmall)

                    if (uiState.showHintText) {
                        Text(
                            text = uiState.currentSegmentText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(10.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.34f)
                        )
                    } else {
                        Text("提示区已隐藏，你可以根据记忆继续背诵。")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        OutlinedButton(onClick = onPreviousSegment, shape = RoundedCornerShape(12.dp)) {
                            Text("上一段")
                        }
                        TextButton(onClick = onOpenFullText) { Text("全文查看") }
                        OutlinedButton(onClick = onNextSegment, shape = RoundedCornerShape(12.dp)) {
                            Text("下一段")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onTogglePause,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(if (uiState.isPaused) "继续" else "暂停")
                }
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = onStopRecording,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("停止并分析")
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onRestartRecording,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("重录")
                }
            }
        }
    }
}

@Composable
private fun ResultSection(
    modifier: Modifier = Modifier,
    result: ReciteAnalyzeResult?,
    isAnalyzing: Boolean,
    onRetry: () -> Unit,
    onChooseOther: () -> Unit
) {
    Card(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("背诵结果", fontWeight = FontWeight.Bold)

            if (isAnalyzing) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("正在分析识别结果，请稍候...")
                }
            } else if (result == null) {
                Text("暂无有效结果，请重新背诵。")
            } else {
                val score = result.accuracy
                Text(
                    text = "正确率：${formatOneDecimal(score)}%",
                    style = MaterialTheme.typography.titleMedium,
                    color = when {
                        score >= 90 -> MaterialTheme.colorScheme.primary
                        score >= 75 -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.error
                    }
                )
                Text("漏词：${result.missingWords.size} · 错词：${result.wrongWords.size}")
                Text(
                    text = "漏词样例：${result.missingWords.take(6).joinToString("、").ifBlank { "无" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "错词样例：${result.wrongWords.take(6).joinToString("、").ifBlank { "无" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("AI建议", fontWeight = FontWeight.SemiBold)
                Text(result.suggestion.ifBlank { "继续保持，建议分段复述并巩固薄弱句。" })
            }

            Box(modifier = Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = onRetry,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("再背一次")
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onChooseOther,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("换一篇")
                }
            }
        }
    }
}

private fun formatElapsed(totalSeconds: Int): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val minute = seconds / 60
    val second = seconds % 60
    return "${minute.toString().padStart(2, '0')}:${second.toString().padStart(2, '0')}"
}

private fun formatOneDecimal(value: Double): String {
    val scaled = (value * 10.0).roundToInt()
    val integer = scaled / 10
    val decimal = abs(scaled % 10)
    return "$integer.$decimal"
}

private val ReciteStep.title: String
    get() = when (this) {
        ReciteStep.SelectArticle -> "文章选择"
        ReciteStep.Prepare -> "录音准备"
        ReciteStep.Recording -> "录音进行中"
        ReciteStep.Result -> "分析结果"
    }
