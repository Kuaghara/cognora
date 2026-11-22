package org.example.front.pages.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max
import kotlin.math.round
import kotlin.time.Clock

internal object MainPageDimensions {
    val SectionGap = 14.dp
    val CardPadding = 18.dp
    val LargeRadius = RoundedCornerShape(20.dp)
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
internal fun MainPageSuccessComponent(
    dashboard: MainPageDashboard,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    onRefresh: () -> Unit,
    onOpenSpaceSwitcher: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlan: () -> Unit,
    partialErrors: List<String>,
    onRetry: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MainPageDimensions.SectionGap),
        contentPadding = PaddingValues(bottom = 108.dp)
    ) {
        item {
            MainSummaryStrip(
                dashboard = dashboard,
                currentSpaceName = currentSpaceName,
                currentSpaceDday = currentSpaceDday,
                onRefresh = onRefresh,
                onOpenSpaceSwitcher = onOpenSpaceSwitcher
            )
        }
        item {
            QuickEntryGrid(
                onGoPhoto = onOpenPhoto,
                onGoRecite = onOpenRecite,
                onGoWrongBook = onOpenWrongBook,
                onGoPlan = onOpenPlan
            )
        }
        if (partialErrors.isNotEmpty()) {
            item {
                PartialDataNotice(
                    messages = partialErrors,
                    onRetry = onRetry
                )
            }
        }
        item { LearningHeroCard(dashboard = dashboard) }
        item {
            MixedSizeCards(
                dashboard = dashboard,
                currentSpaceGoal = currentSpaceGoal,
                currentSpaceTargetDate = currentSpaceTargetDate,
                currentSpaceDday = currentSpaceDday
            )
        }
        item {
            WeakPointsCard(
                weakPoints = dashboard.weakPoints,
                available = dashboard.wrongBookAvailable,
                onRetry = onRetry
            )
        }
        item { Text("今日推荐", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }

        if (!dashboard.recommendationsAvailable) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = MainPageDimensions.MediumRadius) {
                    Column(
                        modifier = Modifier.padding(MainPageDimensions.CardPadding),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("推荐暂不可用", color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = onRetry) { Text("重试") }
                    }
                }
            }
        } else if (dashboard.recommendationFeed.isEmpty()) {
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
private fun PartialDataNotice(messages: List<String>, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MainPageDimensions.MediumRadius,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.42f)
        )
    ) {
        Column(
            modifier = Modifier.padding(MainPageDimensions.CardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("部分数据未同步", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            messages.forEach { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = onRetry) { Text("重新同步") }
        }
    }
}

@Composable
private fun MainSummaryStrip(
    dashboard: MainPageDashboard,
    currentSpaceName: String,
    currentSpaceDday: String?,
    onRefresh: () -> Unit,
    onOpenSpaceSwitcher: () -> Unit
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.68f),
                shape = MainPageDimensions.LargeRadius
            ),
        shape = MainPageDimensions.LargeRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.86f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MainPageDimensions.CardPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "学习驾驶舱",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )

                Text(
                    text = dashboard.greeting,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )

                DashboardMetaPill(
                    text = "${today.year}年${today.month.ordinal + 1}月${today.day}日"
                )
                DashboardMetaPill(
                    text = "本周 ${dashboard.weekRange}"
                )
            }

            Card(
                modifier = Modifier.weight(0.92f),
                shape = MainPageDimensions.MediumRadius,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.64f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "当前空间",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = currentSpaceName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = currentSpaceDday?.let { "倒计时 $it" } ?: "未设置倒计时",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenSpaceSwitcher,
                        shape = MainPageDimensions.SmallRadius,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("切换空间")
                    }
                    Button(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                        onClick = onRefresh,
                        shape = MainPageDimensions.SmallRadius
                    ) {
                        Text("刷新")
                    }
                }
            }
        }
    }
}

@Composable
private fun LearningHeroCard(
    dashboard: MainPageDashboard
) {
    val todayPlanSummary = dashboard.todayPlanSection
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 234.dp),
        shape = MainPageDimensions.LargeRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.58f)
        )
    ) {
        Column(
            modifier = Modifier.padding(MainPageDimensions.CardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("今日计划", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                DashboardMetaPill(text = "稳定推进")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SummaryMetric(
                    modifier = Modifier.weight(1f),
                    label = "今日任务",
                    value = if (dashboard.plansAvailable) {
                        "${todayPlanSummary.todayTaskCount} 项"
                    } else {
                        "--"
                    }
                )
                SummaryMetric(
                    modifier = Modifier.weight(1f),
                    label = "长期进行中",
                    value = if (dashboard.plansAvailable) {
                        "${todayPlanSummary.activeLongTermCount} 项"
                    } else {
                        "--"
                    }
                )
            }

            TodayTaskTicker(
                tasks = todayPlanSummary.tasks,
                emptyHint = if (dashboard.plansAvailable) {
                    "今日暂无任务，去计划页编排任务"
                } else {
                    "计划数据暂不可用，请稍后重试"
                },
                metaText = if (dashboard.plansAvailable) {
                    "本周排期 ${todayPlanSummary.weekPlannedCount} 项 · 今日新增 ${todayPlanSummary.todayCreatedCount} 项"
                } else {
                    "今日任务与本周排期暂时无法确认"
                }
            )
        }
    }
}

@Composable
private fun TodayTaskTicker(
    tasks: List<MainTodayPlanTask>,
    emptyHint: String,
    metaText: String
) {
    var currentIndex by remember(tasks.map { it.id }) { mutableIntStateOf(0) }

    LaunchedEffect(tasks.map { it.id }) {
        currentIndex = 0
        if (tasks.size > 1) {
            while (true) {
                delay(2000)
                currentIndex = (currentIndex + 1) % tasks.size
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MainPageDimensions.SmallRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.62f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (tasks.isEmpty()) {
                Text(
                    text = emptyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val task = tasks[currentIndex % tasks.size]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("今日任务轮播", fontWeight = FontWeight.SemiBold)
                    Text(
                        "${currentIndex + 1}/${tasks.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AnimatedContent(
                    targetState = task,
                    transitionSpec = {
                        (slideInVertically(initialOffsetY = { -it }) + fadeIn(tween(180))) togetherWith
                            (slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(180)))
                    },
                    label = "today-task-ticker"
                ) { animatedTask ->
                    val animatedTypeLabel = when (animatedTask.type) {
                        "RECITE" -> "背诵"
                        "PHOTO" -> "拍题"
                        "REVIEW" -> "复习"
                        else -> "任务"
                    }
                    Text(
                        text = "[$animatedTypeLabel] ${animatedTask.title}",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = metaText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.56f)
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DashboardMetaPill(
    text: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                shape = MainPageDimensions.SmallRadius
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                shape = MainPageDimensions.SmallRadius
            )
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MixedSizeCards(
    dashboard: MainPageDashboard,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentSpaceDday: String?
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            modifier = Modifier
                .weight(1.25f)
                .heightIn(min = 202.dp),
            shape = MainPageDimensions.MediumRadius,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.86f)),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.58f)
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val countdownLabel = currentSpaceGoal?.trim()?.ifBlank { null } ?: "目标考试"
                val countdownValue = resolveCountdownDaysLabel(currentSpaceDday)
                val prefixText = if (currentSpaceDday?.startsWith("D+") == true) {
                    "$countdownLabel 已过去"
                } else {
                    "距离${countdownLabel}还有"
                }
                Text(
                    text = prefixText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = countdownValue,
                        style = MaterialTheme.typography.displayMedium,
                        fontSize = 78.sp,
                        lineHeight = 78.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = "天",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }
                Text(
                    text = currentSpaceTargetDate?.let { "目标日：$it" } ?: "请到学习空间 > 小功能 > 目标日设置 中添加",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatSmallCard(
                title = "拍题",
                value = if (dashboard.weeklyAvailable) "${dashboard.totalProblems}" else "--",
                desc = "本周提交",
                accent = MaterialTheme.colorScheme.primary
            )
            StatSmallCard(
                title = "背诵",
                value = if (dashboard.weeklyAvailable) "${dashboard.totalRecites}" else "--",
                desc = "本周次数",
                accent = MaterialTheme.colorScheme.tertiary
            )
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
private fun StatSmallCard(title: String, value: String, desc: String, accent: Color) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(98.dp),
        shape = MainPageDimensions.MediumRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(accent, RoundedCornerShape(999.dp))
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(desc, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun QuickEntryGrid(
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit,
    onGoWrongBook: () -> Unit,
    onGoPlan: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        homeQuickEntries().chunked(2).forEach { rowEntries ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowEntries.forEach { entry ->
                    val onClick = when (entry.id) {
                        HomeQuickEntryId.Photo -> onGoPhoto
                        HomeQuickEntryId.Recite -> onGoRecite
                        HomeQuickEntryId.WrongBook -> onGoWrongBook
                        HomeQuickEntryId.Plan -> onGoPlan
                    }
                    MiniEntryCard(
                        modifier = Modifier.weight(1f),
                        title = entry.title,
                        desc = entry.description,
                        onClick = onClick
                    )
                }
                if (rowEntries.size == 1) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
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
private fun WeakPointsCard(
    weakPoints: List<WeakPoint>,
    available: Boolean,
    onRetry: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 138.dp),
        shape = MainPageDimensions.MediumRadius,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(MainPageDimensions.CardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("薄弱知识点", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (!available) {
                Text("错题数据暂不可用，当前没有足够信息判断薄弱知识点。", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("重试") }
            } else if (weakPoints.isEmpty()) {
                Text("暂无数据，系统会在你完成练习后自动标注。")
            } else {
                val maxCount = weakPoints.maxOfOrNull { it.count } ?: 1
                weakPoints.forEachIndexed { index, weakPoint ->
                    val ratio = (weakPoint.count.toFloat() / max(1, maxCount).toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${index + 1}. ${weakPoint.knowledgeTag}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text("${weakPoint.count} 次", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            progress = { ratio },
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.54f)
        )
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
                    .height(64.dp)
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
