package org.example.front.pages.main

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.example.front.pages.common.LearningUiStyle
import kotlin.math.max

private object OptionOneTheme {
    val deepBlue = Color(0xFF1F4E7A)
    val marineBlue = Color(0xFF2D73A8)
    val cyanMint = Color(0xFF1FB3A4)
    val paperBlue = Color(0xFFF4F8FE)
    val panelBlue = Color(0xFFEAF2FC)
    val inkBlue = Color(0xFF173148)
    val softText = Color(0xFF52708A)
    val chartLine = Color(0xFF0F4F83)
    val chartBar = Color(0xFF5BB8B0)
    val heroStart = Color(0xFFE9F2FF)
    val heroEnd = Color(0xFFDDF3F4)
    val heroStroke = Color(0xFFBFD5EB)
}

@Composable
internal fun MainPageOptionOneDemo(
    dashboard: MainPageDashboard,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    onRefresh: () -> Unit,
    onOpenSpaceSwitcher: () -> Unit,
    onBackToClassic: () -> Unit
) {
    val chartData = remember(
        dashboard.totalProblems,
        dashboard.totalRecites,
        dashboard.pendingWrongCount,
        dashboard.aiRecommendationCount
    ) {
        val base = max(3, dashboard.totalLearningLoad / 7)
        List(7) { index ->
            max(1, base + (index % 3) * 2 + index / 2)
        }
    }

    val barData = remember(
        dashboard.totalProblems,
        dashboard.totalRecites,
        dashboard.pendingWrongCount
    ) {
        listOf(
            max(1, dashboard.totalProblems),
            max(1, dashboard.totalRecites),
            max(1, dashboard.pendingWrongCount)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        OptionOneTheme.paperBlue,
                        Color(0xFFF8FBFF)
                    )
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                HeroPanel(
                    dashboard = dashboard,
                    currentSpaceName = currentSpaceName,
                    currentSpaceDday = currentSpaceDday,
                    onOpenSpaceSwitcher = onOpenSpaceSwitcher,
                    onRefresh = onRefresh,
                    onBackToClassic = onBackToClassic
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ValuePanel(
                        modifier = Modifier.weight(1f),
                        label = "拍题数",
                        value = dashboard.totalProblems.toString(),
                        remark = "近7天累计",
                        accent = OptionOneTheme.chartLine
                    )
                    ValuePanel(
                        modifier = Modifier.weight(1f),
                        label = "背诵数",
                        value = dashboard.totalRecites.toString(),
                        remark = "近7天累计",
                        accent = OptionOneTheme.cyanMint
                    )
                    ValuePanel(
                        modifier = Modifier.weight(1f),
                        label = "错题库存",
                        value = dashboard.pendingWrongCount.toString(),
                        remark = "待攻克",
                        accent = OptionOneTheme.deepBlue
                    )
                }
            }

            item {
                DataStoryPanel(
                    chartData = chartData,
                    barData = barData
                )
            }

            item {
                NarrativePanel(
                    currentSpaceGoal = currentSpaceGoal,
                    currentSpaceTargetDate = currentSpaceTargetDate
                )
            }

            if (dashboard.recommendationFeed.isNotEmpty()) {
                item {
                    Text(
                        text = "AI 推荐练习（样式预览）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = OptionOneTheme.inkBlue
                    )
                }
                items(dashboard.recommendationFeed, key = { it.id }) { recommendation ->
                    RecommendationCard(recommendation = recommendation)
                }
            }
        }
    }
}

@Composable
private fun HeroPanel(
    dashboard: MainPageDashboard,
    currentSpaceName: String,
    currentSpaceDday: String?,
    onOpenSpaceSwitcher: () -> Unit,
    onRefresh: () -> Unit,
    onBackToClassic: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            modifier = Modifier
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(OptionOneTheme.heroStart, OptionOneTheme.heroEnd)
                    )
                )
                .border(
                    width = 1.dp,
                    color = OptionOneTheme.heroStroke.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(24.dp)
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "方案1 · 学院数据叙事",
                        style = MaterialTheme.typography.labelLarge,
                        color = OptionOneTheme.marineBlue.copy(alpha = 0.88f)
                    )
                    Text(
                        text = dashboard.greeting,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = OptionOneTheme.inkBlue
                    )
                    Text(
                        text = "本周 ${dashboard.weekRange}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OptionOneTheme.softText
                    )
                }
                Button(
                    onClick = onBackToClassic,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OptionOneTheme.deepBlue.copy(alpha = 0.9f),
                        contentColor = Color.White
                    )
                ) {
                    Text("返回旧版")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onOpenSpaceSwitcher,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    val dday = currentSpaceDday?.let { " · $it" }.orEmpty()
                    Text(
                        text = "空间：$currentSpaceName$dday",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("刷新数据")
                }
            }
        }
    }
}

@Composable
private fun ValuePanel(
    modifier: Modifier,
    label: String,
    value: String,
    remark: String,
    accent: Color
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = OptionOneTheme.panelBlue)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = OptionOneTheme.softText)
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(remark, style = MaterialTheme.typography.labelSmall, color = OptionOneTheme.softText)
        }
    }
}

@Composable
private fun DataStoryPanel(
    chartData: List<Int>,
    barData: List<Int>
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "学习趋势图（树状 + 折线）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OptionOneTheme.inkBlue
            )

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
            ) {
                val maxBar = barData.maxOrNull()?.coerceAtLeast(1) ?: 1
                val maxLine = chartData.maxOrNull()?.coerceAtLeast(1) ?: 1
                val chartHeight = size.height - 20f
                val width = size.width

                repeat(4) { idx ->
                    val y = chartHeight * idx / 3f
                    drawLine(
                        color = OptionOneTheme.inkBlue.copy(alpha = 0.08f),
                        start = Offset(0f, y),
                        end = Offset(width, y),
                        strokeWidth = 1f
                    )
                }

                val barWidth = width / 14f
                barData.forEachIndexed { index, value ->
                    val ratio = value.toFloat() / maxBar.toFloat()
                    val barHeight = chartHeight * ratio * 0.68f
                    val x = width * (0.12f + index * 0.16f)
                    val y = chartHeight - barHeight
                    drawRoundRect(
                        color = OptionOneTheme.chartBar.copy(alpha = 0.82f),
                        topLeft = Offset(x, y),
                        size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                    )
                }

                val path = Path()
                chartData.forEachIndexed { index, value ->
                    val x = index * (width / (chartData.size - 1).coerceAtLeast(1))
                    val y = chartHeight - (value.toFloat() / maxLine.toFloat()) * (chartHeight * 0.95f)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = OptionOneTheme.chartLine,
                    style = Stroke(width = 4f, cap = StrokeCap.Round)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LegendDot(color = OptionOneTheme.chartBar, text = "树状图：拍题/背诵/错题")
                LegendDot(color = OptionOneTheme.chartLine, text = "折线图：近7天趋势")
            }
        }
    }
}

@Composable
private fun LegendDot(
    color: Color,
    text: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color = color, shape = RoundedCornerShape(99.dp))
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = OptionOneTheme.softText
        )
    }
}

@Composable
private fun NarrativePanel(
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = OptionOneTheme.panelBlue.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "叙事区（数据结论模板）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = OptionOneTheme.inkBlue
            )
            Text(
                text = "本阶段你处于稳定推进区间，建议继续保持“输入-输出-复盘”三段式节奏。",
                style = MaterialTheme.typography.bodyMedium,
                color = OptionOneTheme.inkBlue
            )
            Text(
                text = "目标：${currentSpaceGoal?.ifBlank { "暂未设置" } ?: "暂未设置"}",
                style = MaterialTheme.typography.bodySmall,
                color = OptionOneTheme.softText
            )
            Text(
                text = "考试日期：${currentSpaceTargetDate?.ifBlank { "暂未设置" } ?: "暂未设置"}",
                style = MaterialTheme.typography.bodySmall,
                color = OptionOneTheme.softText
            )
        }
    }
}

@Composable
private fun RecommendationCard(recommendation: MainRecommendation) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = recommendation.questionText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = OptionOneTheme.inkBlue
            )
            Text(
                text = "标签：${recommendation.knowledgeTag} · 优先级 ${recommendation.priority}",
                style = MaterialTheme.typography.labelSmall,
                color = OptionOneTheme.softText
            )
            Text(
                text = recommendation.reason,
                style = MaterialTheme.typography.bodySmall,
                color = OptionOneTheme.softText
            )
        }
    }
}
