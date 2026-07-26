package org.example.front.pages.plan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val SummaryPhotoColor = Color(0xFF4C8DFF)
internal val SummaryReciteColor = Color(0xFF2FAE7E)
internal val SummaryTaskColor = Color(0xFF6F89D9)

internal data class SummaryLineSeries(
    val label: String,
    val color: Color,
    val values: List<Int>
)

@Composable
internal fun SummaryTreeBarChart(totals: List<SummaryMetricTotal>) {
    if (totals.isEmpty()) {
        Text("暂无图表数据", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val maxValue = remember(totals) { totals.maxOfOrNull { it.value }?.coerceAtLeast(1) ?: 1 }
    val barColors = remember {
        mapOf(
            "拍题数" to SummaryPhotoColor,
            "背诵数" to SummaryReciteColor,
            "完成任务数" to SummaryTaskColor
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        totals.forEach { item ->
            val barColor = barColors[item.label] ?: MaterialTheme.colorScheme.primary
            val barBackgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.24f)
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRoundRect(
                            color = barBackgroundColor,
                            cornerRadius = CornerRadius(12f, 12f)
                        )
                        val ratio = (item.value.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
                        val barWidth = size.width * 0.44f
                        val left = (size.width - barWidth) / 2f
                        val barHeight = size.height * ratio
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(left, size.height - barHeight),
                            size = Size(barWidth, barHeight),
                            cornerRadius = CornerRadius(10f, 10f)
                        )
                    }
                }
                Text(item.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(item.value.toString(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun SummaryTrendLineChart(dailyMetrics: List<SummaryV1DailyMetric>) {
    if (dailyMetrics.isEmpty()) {
        Text("暂无趋势数据", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val series = remember(dailyMetrics) {
        listOf(
            SummaryLineSeries("拍题", SummaryPhotoColor, dailyMetrics.map { it.photoWrongbookAddedCount }),
            SummaryLineSeries("背诵", SummaryReciteColor, dailyMetrics.map { it.reciteCount }),
            SummaryLineSeries("任务", SummaryTaskColor, dailyMetrics.map { it.completedTaskCount })
        )
    }
    val maxValue = remember(series) {
        series.flatMap { it.values }.maxOrNull()?.coerceAtLeast(1) ?: 1
    }
    val dayLabels = remember(dailyMetrics) { dailyMetrics.map { formatDate(it.date) } }
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryLegendChip(SummaryPhotoColor, "拍题")
            SummaryLegendChip(SummaryReciteColor, "背诵")
            SummaryLegendChip(SummaryTaskColor, "任务")
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
        ) {
            val topPadding = 10f
            val bottomPadding = 20f
            val leftPadding = 6f
            val rightPadding = 6f
            val chartHeight = (size.height - topPadding - bottomPadding).coerceAtLeast(1f)
            val chartWidth = (size.width - leftPadding - rightPadding).coerceAtLeast(1f)
            val stepX = if (dailyMetrics.size <= 1) 0f else chartWidth / (dailyMetrics.size - 1).toFloat()

            repeat(3) { index ->
                val y = topPadding + chartHeight * (index / 2f)
                drawLine(
                    color = gridColor,
                    start = Offset(leftPadding, y),
                    end = Offset(size.width - rightPadding, y),
                    strokeWidth = 1f
                )
            }

            series.forEach { line ->
                var previousPoint: Offset? = null
                line.values.forEachIndexed { index, value ->
                    val x = leftPadding + stepX * index
                    val ratio = (value.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
                    val y = topPadding + chartHeight * (1f - ratio)
                    val point = Offset(x, y)
                    previousPoint?.let { last ->
                        drawLine(
                            color = line.color,
                            start = last,
                            end = point,
                            strokeWidth = 3f
                        )
                    }
                    drawCircle(color = line.color, radius = 4.2f, center = point)
                    previousPoint = point
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            dayLabels.forEach { day ->
                Text(day, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SummaryLegendChip(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(modifier = Modifier.size(8.dp)) {
            drawCircle(color = color)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
