package org.example.front.pages.main

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_calendar
import front.composeapp.generated.resources.ic_feature_checklist
import front.composeapp.generated.resources.ic_feature_mic
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_v10_menu
import front.composeapp.generated.resources.ic_v10_spark
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10ListRow
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.pages.common.V10SectionTitle
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.DrawableResource
import kotlin.math.roundToInt
import kotlin.time.Clock

@Composable
internal fun MainPageLoadingComponent() {
    Column(modifier = Modifier.fillMaxSize()) {
        V10AppBar(
            title = "今天",
            subtitle = "正在同步学习数据",
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(UiTokens.Spacing.pageHorizontal),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
        ) {
            LoadingBlock(height = 64.dp)
            LoadingBlock(height = 180.dp)
            LoadingBlock(height = 84.dp)
            LoadingBlock(height = 220.dp)
        }
    }
}

@Composable
private fun LoadingBlock(height: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(UiTokens.Colors.surfaceMuted, RoundedCornerShape(UiTokens.Radius.card)),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            color = UiTokens.Colors.primary,
            strokeWidth = 2.dp,
        )
    }
}

@Composable
internal fun MainPageErrorComponent(message: String, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        V10AppBar(title = "今天", subtitle = "学习数据同步中断")
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(UiTokens.Spacing.pageHorizontal),
            verticalArrangement = Arrangement.Center,
        ) {
            V10Card(
                color = UiTokens.Colors.errorSoft,
                borderColor = UiTokens.Colors.error.copy(alpha = 0.34f),
                contentPadding = PaddingValues(UiTokens.Spacing.space18),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                    Text(
                        text = "暂时无法加载",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.error,
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.textSecondary,
                    )
                    V10PrimaryButton(
                        text = "重新加载",
                        onClick = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
            }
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
    onOpenAssistant: () -> Unit,
    onOpenSpaceSwitcher: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenReading: () -> Unit,
    onOpenReport: () -> Unit,
    partialErrors: List<String>,
    onRetry: () -> Unit,
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    val dateLabel = "${today.month.ordinal + 1} 月 ${today.day} 日 · ${today.dayOfWeek.chineseShort()}"

    Column(modifier = Modifier.fillMaxSize()) {
        V10AppBar(
            title = "今天",
            subtitle = dateLabel,
            navigationIcon = Res.drawable.ic_v10_menu,
            navigationDescription = "切换学习空间",
            onNavigationClick = onOpenSpaceSwitcher,
            actionIcon = Res.drawable.ic_v10_spark,
            actionDescription = "打开 AI 助学团",
            onActionClick = onOpenAssistant,
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space18,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space24,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                    Text(
                        text = "今天也前进一点",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = "先完成眼前这一件事。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = UiTokens.Colors.hint,
                    )
                }
            }

            item {
                SpaceHero(
                    progress = dashboard.photoProgress,
                    currentSpaceName = currentSpaceName,
                    currentSpaceDday = currentSpaceDday,
                    currentSpaceGoal = currentSpaceGoal,
                    currentSpaceTargetDate = currentSpaceTargetDate,
                )
            }

            item {
                V10Card(
                    onClick = onOpenReport,
                    contentPadding = PaddingValues(UiTokens.Spacing.space16),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                            Text(
                                text = "本周学习周报",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.text,
                            )
                            Text(
                                text = "查看统计趋势、薄弱知识点与 AI 解读",
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                        Text(
                            text = "查看",
                            style = MaterialTheme.typography.labelMedium,
                            color = UiTokens.Colors.primaryStrong,
                        )
                    }
                }
            }
            item {
                ShortcutGrid(
                    onOpenPhoto = onOpenPhoto,
                    onOpenRecite = onOpenRecite,
                    onOpenWrongBook = onOpenWrongBook,
                    onOpenReading = onOpenReading,
                )
            }

            if (partialErrors.isNotEmpty()) {
                item {
                    V10Card(
                        color = UiTokens.Colors.warningSoft,
                        borderColor = UiTokens.Colors.warningBorder,
                        contentPadding = PaddingValues(
                            horizontal = UiTokens.Spacing.space14,
                            vertical = UiTokens.Spacing.space10,
                        ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                        ) {
                            Text(
                                text = "部分数据未同步",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.warning,
                            )
                            Text(
                                text = "重试",
                                modifier = Modifier
                                    .clickable(onClick = onRetry)
                                    .padding(vertical = UiTokens.Spacing.space4),
                                style = MaterialTheme.typography.labelMedium,
                                color = UiTokens.Colors.primaryStrong,
                            )
                        }
                    }
                }
            }

            item {
                V10SectionTitle(
                    title = "今天要做",
                    meta = if (dashboard.plansAvailable) {
                        "${dashboard.todayPlanSection.todayTaskCount} 项"
                    } else {
                        "暂不可用"
                    },
                )
            }

            item {
                TodayTaskList(
                    dashboard = dashboard,
                    onOpenPlan = onOpenPlan,
                    onRetry = onRetry,
                )
            }

            item {
                V10SectionTitle(title = "接着上次继续")
            }

            item {
                ContinueLearningCard(
                    dashboard = dashboard,
                    onOpenReading = onOpenReading,
                    onOpenWrongBook = onOpenWrongBook,
                    onOpenPlan = onOpenPlan,
                )
            }
        }
    }
}

@Composable
private fun SpaceHero(
    progress: Float,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
) {
    V10Card(
        color = UiTokens.Colors.darkSurface,
        borderColor = UiTokens.Colors.darkSurface,
        contentPadding = PaddingValues(UiTokens.Spacing.space20),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = currentSpaceName,
                    style = MaterialTheme.typography.labelLarge,
                    color = UiTokens.Colors.darkMuted,
                )
                V10Pill(
                    text = currentSpaceDday ?: "未设目标日",
                    foreground = UiTokens.Colors.accent,
                    background = UiTokens.Colors.darkSurface,
                )
            }
            Text(
                text = currentSpaceGoal?.takeIf { it.isNotBlank() } ?: "把今天的小目标完成",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.darkText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            currentSpaceTargetDate?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = "目标日期 · $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.darkMuted,
                )
            }
            Spacer(modifier = Modifier.height(UiTokens.Spacing.space2))
            V10ProgressBar(
                progress = progress,
                color = UiTokens.Colors.accent,
                trackColor = UiTokens.Colors.darkMuted.copy(alpha = 0.34f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "本周完成",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.darkMuted,
                )
                Text(
                    text = "${(progress.coerceIn(0f, 1f) * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.darkText,
                )
            }
        }
    }
}

@Composable
private fun ShortcutGrid(
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenReading: () -> Unit,
) {
    val items = listOf(
        ShortcutItem("拍照解题", Res.drawable.ic_feature_photo, onOpenPhoto),
        ShortcutItem("背诵检查", Res.drawable.ic_feature_mic, onOpenRecite),
        ShortcutItem("错题推荐", Res.drawable.ic_feature_checklist, onOpenWrongBook),
        ShortcutItem("资料阅读", Res.drawable.ic_feature_reading, onOpenReading),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
    ) {
        items.forEach { item ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = item.onClick)
                    .background(
                        UiTokens.Colors.background,
                        RoundedCornerShape(UiTokens.Radius.control),
                    )
                    .padding(vertical = UiTokens.Spacing.space12),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10IconBadge(
                    icon = item.icon,
                    contentDescription = item.label,
                    tint = UiTokens.Colors.primaryStrong,
                    background = UiTokens.Colors.primarySoft,
                    size = UiTokens.Spacing.space40,
                )
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

private data class ShortcutItem(
    val label: String,
    val icon: DrawableResource,
    val onClick: () -> Unit,
)

@Composable
private fun TodayTaskList(
    dashboard: MainPageDashboard,
    onOpenPlan: () -> Unit,
    onRetry: () -> Unit,
) {
    V10Card {
        when {
            !dashboard.plansAvailable -> {
                EmptyDetail(
                    title = "计划暂不可用",
                    description = "网络恢复后可重新同步今日任务。",
                    action = "重试",
                    onClick = onRetry,
                )
            }
            dashboard.todayPlanSection.tasks.isEmpty() -> {
                EmptyDetail(
                    title = "今天还没有任务",
                    description = "先安排一个 20 分钟的小任务。",
                    action = "去计划",
                    onClick = onOpenPlan,
                )
            }
            else -> {
                dashboard.todayPlanSection.tasks.forEachIndexed { index, task ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPlan)
                            .padding(
                                horizontal = UiTokens.Spacing.space16,
                                vertical = UiTokens.Spacing.space14,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(UiTokens.Spacing.space22)
                                .background(
                                    if (index == 0) {
                                        UiTokens.Colors.primarySoft
                                    } else {
                                        UiTokens.Colors.surfaceMuted
                                    },
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "",
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.primary,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                        ) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = task.type.homeTypeLabel(),
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                        V10Pill(
                            text = "待开始",
                            foreground = UiTokens.Colors.warning,
                            background = UiTokens.Colors.warningSoft,
                        )
                    }
                    if (index != dashboard.todayPlanSection.tasks.lastIndex) {
                        V10HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueLearningCard(
    dashboard: MainPageDashboard,
    onOpenReading: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlan: () -> Unit,
) {
    V10Card {
        V10ListRow(
            title = "资料阅读",
            subtitle = "继续上次读到的章节",
            leading = {
                V10IconBadge(
                    icon = Res.drawable.ic_feature_reading,
                    contentDescription = null,
                    size = UiTokens.Spacing.space40,
                )
            },
            trailing = { V10Pill(text = "继续") },
            onClick = onOpenReading,
        )
        V10HorizontalDivider()
        V10ListRow(
            title = if (dashboard.pendingWrongCount > 0) {
                "待复习错题 ${dashboard.pendingWrongCount} 道"
            } else {
                "错题复盘"
            },
            subtitle = dashboard.weakPoints.firstOrNull()?.let {
                "优先补强 · ${it.knowledgeTag}"
            } ?: "把容易错的知识点再过一遍",
            leading = {
                V10IconBadge(
                    icon = Res.drawable.ic_feature_checklist,
                    contentDescription = null,
                    tint = UiTokens.Colors.review,
                    background = UiTokens.Colors.reviewSoft,
                    size = UiTokens.Spacing.space40,
                )
            },
            trailing = { V10Pill(text = "去复习") },
            onClick = onOpenWrongBook,
        )
        if (dashboard.plansAvailable) {
            V10HorizontalDivider()
            V10ListRow(
                title = "今日计划",
                subtitle = "完成 ${dashboard.todayPlanSection.todayTaskCount} 个学习任务",
                leading = {
                    V10IconBadge(
                        icon = Res.drawable.ic_feature_calendar,
                        contentDescription = null,
                        size = UiTokens.Spacing.space40,
                    )
                },
                trailing = { Text("›", color = UiTokens.Colors.hint) },
                onClick = onOpenPlan,
            )
        }
    }
}

@Composable
private fun EmptyDetail(
    title: String,
    description: String,
    action: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(UiTokens.Spacing.space18),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
        V10PrimaryButton(
            text = action,
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            variant = AppButtonVariant.SECONDARY,
        )
    }
}

private fun DayOfWeek.chineseShort(): String = when (this) {
    DayOfWeek.MONDAY -> "周一"
    DayOfWeek.TUESDAY -> "周二"
    DayOfWeek.WEDNESDAY -> "周三"
    DayOfWeek.THURSDAY -> "周四"
    DayOfWeek.FRIDAY -> "周五"
    DayOfWeek.SATURDAY -> "周六"
    DayOfWeek.SUNDAY -> "周日"
}

private fun String.homeTypeLabel(): String = when (trim().uppercase()) {
    "RECITE" -> "背诵"
    "PHOTO" -> "拍题"
    "REVIEW" -> "复盘"
    "READING" -> "阅读"
    else -> "计划"
}
