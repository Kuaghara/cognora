package org.example.front.pages.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.round

internal object MainPageDimensions {
    val SectionGap = 12.dp
    val CardPadding = 16.dp
    val LargeRadius = RoundedCornerShape(22.dp)
    val MediumRadius = RoundedCornerShape(16.dp)
    val SmallRadius = RoundedCornerShape(12.dp)
}

@Preview
@Composable
internal fun MainPageLoadingComponent() {
    val pulse = rememberInfiniteTransition(label = "loading")
    val alpha by pulse.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "loading-alpha"
    )

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Card(shape = MainPageDimensions.LargeRadius) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "正在加载学习主页",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.alpha(alpha)
                )
                Text("正在同步周报、错题和推荐数据")
            }
        }
    }
}

@Composable
internal fun MainPageErrorComponent(message: String, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MainPageDimensions.LargeRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.58f))
    ) {
        Column(
            modifier = Modifier.padding(MainPageDimensions.CardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("数据加载失败", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(message, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
internal fun MainPageEmptyComponent(onRefresh: () -> Unit, onGoPhoto: () -> Unit, onGoRecite: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MainPageDimensions.SectionGap),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MainPageDimensions.LargeRadius,
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
                                )
                            )
                        )
                        .padding(MainPageDimensions.CardPadding)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("开始今天的学习", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("你还没有新的学习记录，先完成一次拍题或背诵。")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onGoPhoto, modifier = Modifier.weight(1f)) { Text("去拍题") }
                            OutlinedButton(onClick = onGoRecite, modifier = Modifier.weight(1f)) { Text("去背诵") }
                            OutlinedButton(onClick = onRefresh, modifier = Modifier.weight(1f)) { Text("刷新") }
                        }
                    }
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MiniEntryCard(modifier = Modifier.weight(1f), title = "拍题解析", desc = "识别 + 判题")
                MiniEntryCard(modifier = Modifier.weight(1f), title = "背诵检查", desc = "语音评估")
            }
        }
    }
}

@Composable
internal fun MainPageSuccessComponent(
    dashboard: MainPageDashboard,
    onRefresh: () -> Unit,
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit,
    onAskAssistant: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MainPageDimensions.SectionGap),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item { MainSummaryStrip(dashboard, onRefresh) }
        item { LearningHeroCard(dashboard, onGoPhoto, onGoRecite) }
        item { MixedSizeCards(dashboard, onAskAssistant) }
        item { QuickEntryGrid(onGoPhoto, onGoRecite, onAskAssistant) }
        item { WeakPointsCard(dashboard.weakPoints) }
        item { Text("今日推荐", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }

        if (dashboard.recommendationFeed.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = MainPageDimensions.MediumRadius) {
                    Text(
                        text = "暂无推荐内容",
                        modifier = Modifier.padding(MainPageDimensions.CardPadding),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(dashboard.recommendationFeed, key = { it.id }) { item ->
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(tween(220)) + slideInVertically(initialOffsetY = { it / 4 }),
                    exit = fadeOut(tween(120))
                ) {
                    RecommendationFlowCard(item)
                }
            }
        }
    }
}

@Composable
private fun MainSummaryStrip(dashboard: MainPageDashboard, onRefresh: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MainPageDimensions.LargeRadius,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f)
                        )
                    )
                )
                .padding(MainPageDimensions.CardPadding)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(dashboard.greeting, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("本周 ${dashboard.weekRange}", color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                OutlinedButton(onClick = onRefresh) { Text("刷新") }
            }
        }
    }
}

@Composable
private fun LearningHeroCard(
    dashboard: MainPageDashboard,
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit
) {
    val animatedPhotoProgress by animateFloatAsState(targetValue = dashboard.photoProgress, label = "photo-progress")
    val animatedReciteProgress by animateFloatAsState(targetValue = dashboard.reciteProgress, label = "recite-progress")

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 234.dp),
        shape = MainPageDimensions.LargeRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f))
    ) {
        Column(
            modifier = Modifier.padding(MainPageDimensions.CardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("今日计划", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SummaryMetric(modifier = Modifier.weight(1f), label = "学习量", value = "${dashboard.totalLearningLoad}")
                SummaryMetric(modifier = Modifier.weight(1f), label = "正确率", value = "${dashboard.summaryAccuracy.pretty1()}%")
            }

            ProgressBlock(
                title = "拍题进度",
                subtitle = "${dashboard.correctProblems}/${dashboard.totalProblems}",
                progress = animatedPhotoProgress
            )
            ProgressBlock(
                title = "背诵达成",
                subtitle = "${dashboard.totalRecites} 次 · ${dashboard.reciteProgress.times(100).toDouble().pretty1()}%",
                progress = animatedReciteProgress
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onGoPhoto, modifier = Modifier.weight(1f)) { Text("学习") }
                OutlinedButton(onClick = onGoRecite, modifier = Modifier.weight(1f)) { Text("复习") }
            }
        }
    }
}

@Composable
private fun ProgressBlock(title: String, subtitle: String, progress: Float) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MainPageDimensions.SmallRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.56f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = { progress.coerceIn(0f, 1f) })
        }
    }
}

@Composable
private fun SummaryMetric(modifier: Modifier = Modifier, label: String, value: String) {
    Card(
        modifier = modifier,
        shape = MainPageDimensions.SmallRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.58f))
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun MixedSizeCards(dashboard: MainPageDashboard, onAskAssistant: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            modifier = Modifier
                .weight(1.25f)
                .heightIn(min = 202.dp),
            shape = MainPageDimensions.MediumRadius,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.76f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("高优先任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                StatLine("待复习错题", "${dashboard.pendingWrongCount} 道")
                StatLine("AI 推荐题", "${dashboard.aiRecommendationCount} 道")
                OutlinedButton(onClick = onAskAssistant) { Text("让助教帮我排计划") }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatSmallCard(title = "拍题", value = "${dashboard.totalProblems}", desc = "本周提交")
            StatSmallCard(title = "背诵", value = "${dashboard.totalRecites}", desc = "本周次数")
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatSmallCard(title: String, value: String, desc: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp),
        shape = MainPageDimensions.MediumRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(desc, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun QuickEntryGrid(onGoPhoto: () -> Unit, onGoRecite: () -> Unit, onAskAssistant: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MiniEntryCard(modifier = Modifier.weight(1f), title = "拍题解析", desc = "拍照识别", onClick = onGoPhoto)
        MiniEntryCard(modifier = Modifier.weight(1f), title = "背诵检查", desc = "语音评估", onClick = onGoRecite)
        MiniEntryCard(modifier = Modifier.weight(1f), title = "错题本", desc = "错因回顾")
        MiniEntryCard(modifier = Modifier.weight(1f), title = "助教", desc = "智能答疑", onClick = onAskAssistant)
    }
}

@Composable
private fun MiniEntryCard(
    modifier: Modifier,
    title: String,
    desc: String,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.height(102.dp),
        shape = MainPageDimensions.MediumRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (onClick != null) {
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onClick,
                    contentPadding = PaddingValues(vertical = 0.dp, horizontal = 8.dp)
                ) {
                    Text("进入")
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().height(32.dp))
            }
        }
    }
}

@Composable
private fun WeakPointsCard(weakPoints: List<WeakPoint>) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 138.dp),
        shape = MainPageDimensions.MediumRadius
    ) {
        Column(
            modifier = Modifier.padding(MainPageDimensions.CardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("薄弱知识点", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (weakPoints.isEmpty()) {
                Text("暂无数据，系统会在你完成练习后自动标注。")
            } else {
                val maxCount = weakPoints.maxOfOrNull { it.count } ?: 1
                weakPoints.forEachIndexed { index, weakPoint ->
                    val ratio = (weakPoint.count.toFloat() / max(1, maxCount).toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${index + 1}. ${weakPoint.knowledgeTag}")
                            Text("${weakPoint.count} 次", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = { ratio })
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendationFlowCard(item: MainRecommendation) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MainPageDimensions.MediumRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(60.dp)
                    .align(Alignment.CenterVertically)
                    .background(MaterialTheme.colorScheme.primary, MainPageDimensions.SmallRadius)
            )

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    "优先级 P${item.priority} · ${item.knowledgeTag}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(item.questionText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(item.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun Double.pretty1(): String = (round(this * 10) / 10).toString()
