package org.example.front.pages.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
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
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.common.V10SkeletonBlock
import org.example.front.pages.common.V10SkeletonCard
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt
import kotlin.time.Clock

@Composable
internal fun MainPageLoadingComponent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background),
    ) {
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
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                V10SkeletonBlock(height = UiTokens.Spacing.space24, widthFraction = 0.52f)
                V10SkeletonBlock(height = UiTokens.Spacing.space14, widthFraction = 0.36f)
            }
            V10SkeletonCard(lineCount = 3)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                repeat(4) {
                    V10SkeletonBlock(
                        modifier = Modifier.weight(1f),
                        height = 82.dp,
                        widthFraction = null,
                        cornerRadius = UiTokens.Radius.control,
                    )
                }
            }
            V10SkeletonCard(lineCount = 3, showLeadingBlock = true)
            V10SkeletonCard(lineCount = 2, showLeadingBlock = true)
        }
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
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "部分数据未同步",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.warning,
                            )
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                    .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                    .clickable(onClick = onRetry)
                                    .padding(horizontal = UiTokens.Spacing.space10),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "重试",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                            }
                        }
                    }
                }
            }

            item {
                val totalToday = dashboard.todayPlanSection.allTodayTasks.size
                val completedToday = dashboard.todayPlanSection.completedTodayCount
                V10SectionTitle(
                    title = "今天要做",
                    meta = when {
                        !dashboard.plansAvailable -> "暂不可用"
                        completedToday > 0 && totalToday > 0 -> "$completedToday / $totalToday 已完成"
                        else -> "$totalToday 项"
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
                Text(
                    text = currentSpaceDday ?: "未设目标日",
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.accent,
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
                    style = MaterialTheme.typography.bodySmall.tabularNums(),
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
                    style = MaterialTheme.typography.labelLarge.tabularNums(),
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
        ShortcutItem("拍照解题", Res.drawable.ic_feature_photo, UiTokens.Colors.math, onOpenPhoto),
        ShortcutItem("背诵检查", Res.drawable.ic_feature_mic, UiTokens.Colors.memorize, onOpenRecite),
        ShortcutItem("错题推荐", Res.drawable.ic_feature_checklist, UiTokens.Colors.review, onOpenWrongBook),
        ShortcutItem("资料阅读", Res.drawable.ic_feature_reading, UiTokens.Colors.reading, onOpenReading),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
    ) {
        items.forEach { item ->
            val shape = RoundedCornerShape(UiTokens.Radius.control)
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 82.dp)
                    .clip(shape)
                    .clickable(onClick = item.onClick),
                shape = shape,
                color = UiTokens.Colors.background,
                border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border),
                shadowElevation = UiTokens.Elevation.none,
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = UiTokens.Spacing.space4,
                        vertical = UiTokens.Spacing.space12,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    Icon(
                        painter = painterResource(item.icon),
                        contentDescription = item.label,
                        tint = item.tint,
                        modifier = Modifier.size(UiTokens.Spacing.space24),
                    )
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = UiTokens.Colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private data class ShortcutItem(
    val label: String,
    val icon: DrawableResource,
    val tint: Color,
    val onClick: () -> Unit,
)

@Composable
private fun TodayTaskList(
    dashboard: MainPageDashboard,
    onOpenPlan: () -> Unit,
    onRetry: () -> Unit,
) {
    val displayTasks = dashboard.todayPlanSection.allTodayTasks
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
            displayTasks.isEmpty() -> {
                EmptyDetail(
                    title = "今天还没有任务",
                    description = "先安排一个 20 分钟的小任务。",
                    action = "去计划",
                    onClick = onOpenPlan,
                )
            }
            else -> {
                displayTasks.forEachIndexed { index, task ->
                    val completed = task.isCompleted
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UiTokens.Spacing.space64)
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
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (completed) UiTokens.Colors.success else UiTokens.Colors.background
                                )
                                .border(
                                    width = 1.5.dp,
                                    color = if (completed) {
                                        UiTokens.Colors.success
                                    } else {
                                        UiTokens.Colors.borderStrong
                                    },
                                    shape = RoundedCornerShape(7.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (completed) {
                                Text(
                                    text = "✓",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = UiTokens.Colors.onPrimary,
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                        ) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = if (completed) {
                                        TextDecoration.LineThrough
                                    } else {
                                        TextDecoration.None
                                    },
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = if (completed) UiTokens.Colors.hint else UiTokens.Colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = task.type.homeTypeLabel(),
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(
                                        if (completed) UiTokens.Colors.success else UiTokens.Colors.warning,
                                        CircleShape,
                                    ),
                            )
                            Text(
                                text = homeTaskStatusLabel(completed),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (completed) UiTokens.Colors.success else UiTokens.Colors.warning,
                            )
                        }
                    }
                    if (index != displayTasks.lastIndex) {
                        V10HorizontalDivider()
                    }
                }
            }
        }
    }
}

internal fun homeTaskStatusLabel(isCompleted: Boolean): String =
    if (isCompleted) "已完成" else "待开始"

@Composable
private fun ContinueLearningCard(
    dashboard: MainPageDashboard,
    onOpenReading: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlan: () -> Unit,
) {
    val trailingChevron: @Composable () -> Unit = {
        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium,
            color = UiTokens.Colors.hint,
        )
    }
    V10Card {
        V10ListRow(
            title = "资料阅读",
            subtitle = "继续上次读到的章节",
            leading = {
                V10IconBadge(
                    icon = Res.drawable.ic_feature_reading,
                    contentDescription = null,
                    tint = UiTokens.Colors.reading,
                    background = UiTokens.Colors.readingSoft,
                    size = UiTokens.Spacing.space40,
                )
            },
            trailing = trailingChevron,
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
            trailing = trailingChevron,
            onClick = onOpenWrongBook,
        )
        if (dashboard.plansAvailable) {
            V10HorizontalDivider()
            V10ListRow(
                title = "今日计划",
                subtitle = if (dashboard.todayPlanSection.todayTaskCount > 0) {
                    "剩余 ${dashboard.todayPlanSection.todayTaskCount} 个待完成任务"
                } else if (dashboard.todayPlanSection.completedTodayCount > 0) {
                    "今日 ${dashboard.todayPlanSection.completedTodayCount} 项已全部完成"
                } else {
                    "去安排今天的学习节奏"
                },
                leading = {
                    V10IconBadge(
                        icon = Res.drawable.ic_feature_calendar,
                        contentDescription = null,
                        size = UiTokens.Spacing.space40,
                    )
                },
                trailing = trailingChevron,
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
