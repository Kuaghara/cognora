package org.example.front.pages.wrongbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.common.learningNoticeCardColors
import org.example.front.pages.common.learningPrimaryCardColors
import org.example.front.pages.common.learningTopCardColors

@Composable
internal fun HeaderBar(
    showSearch: Boolean,
    onBack: () -> Unit,
    onAddFromPhoto: () -> Unit,
    onToggleSearch: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.topCardCorner),
        colors = learningTopCardColors(),
        elevation = CardDefaults.cardElevation(defaultElevation = LearningUiStyle.lowElevation)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LearningUiStyle.cardInnerPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.height(LearningUiStyle.buttonHeight),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) { Text("返回") }
            Text(
                text = "错题本",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            FilledTonalButton(
                onClick = onAddFromPhoto,
                shape = RoundedCornerShape(LearningUiStyle.chipCorner),
                modifier = Modifier.height(LearningUiStyle.buttonHeight)
            ) {
                Text("拍题")
            }
            FilledTonalButton(
                onClick = onToggleSearch,
                shape = RoundedCornerShape(LearningUiStyle.chipCorner),
                modifier = Modifier.height(LearningUiStyle.buttonHeight)
            ) {
                Text(if (showSearch) "收起" else "搜索")
            }
        }
    }
}

@Composable
internal fun BottomTabBar(
    currentTab: WrongBookTab,
    onTabChange: (WrongBookTab) -> Unit,
    modifier: Modifier = Modifier
) {
    FloatingBottomShell(
        widthFraction = 0.88f,
        modifier = modifier
    ) {
        BottomTabItem(
            modifier = Modifier.weight(1f),
            title = "错题记录",
            hint = "复盘",
            selected = currentTab == WrongBookTab.Records,
            onClick = { onTabChange(WrongBookTab.Records) }
        )
        BottomTabItem(
            modifier = Modifier.weight(1f),
            title = "AI推荐",
            hint = "推题",
            selected = currentTab == WrongBookTab.Recommendations,
            onClick = { onTabChange(WrongBookTab.Recommendations) }
        )
    }
}

@Composable
private fun BottomTabItem(
    modifier: Modifier,
    title: String,
    hint: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .clip(RoundedCornerShape(LearningUiStyle.buttonCorner))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(LearningUiStyle.buttonCorner),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.84f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = LearningUiStyle.sectionSpacing),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun SelectionDeleteBar(
    selectedCount: Int,
    isDeleting: Boolean,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    FloatingBottomShell(
        widthFraction = 0.94f,
        modifier = modifier
    ) {
        OutlinedButton(
            onClick = onCancel,
            enabled = !isDeleting,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
        ) {
            Text("取消")
        }
        Button(
            onClick = onDelete,
            enabled = selectedCount > 0 && !isDeleting,
            modifier = Modifier.weight(1.4f),
            shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
        ) {
            Text("删除已选（$selectedCount）")
        }
    }
}

@Composable
private fun FloatingBottomShell(
    widthFraction: Float,
    modifier: Modifier = Modifier,
    itemSpacing: Dp = LearningUiStyle.sectionSpacing,
    content: @Composable RowScope.() -> Unit
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(top = 2.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        val barWidth = (maxWidth * widthFraction).coerceIn(220.dp, 420.dp)
        Card(
            modifier = Modifier.width(barWidth),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = LearningUiStyle.sectionSpacing,
                        vertical = LearningUiStyle.sectionSpacing
                    ),
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

@Composable
internal fun NoticeBar(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
        colors = learningNoticeCardColors()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LearningUiStyle.cardInnerPadding,
                    vertical = LearningUiStyle.sectionSpacing
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun LoadingPane() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = learningPrimaryCardColors()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing)
            ) {
                CircularProgressIndicator()
                Text("正在加载错题本数据")
            }
        }
    }
}

@Composable
internal fun ErrorPane(message: String, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = LearningUiStyle.noticeAlpha)
        )
    ) {
        Column(
            modifier = Modifier.padding(LearningUiStyle.cardInnerPaddingLarge),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            Text("错题本加载失败", fontWeight = FontWeight.Bold)
            Text(text = message, color = MaterialTheme.colorScheme.error)
            Button(
                onClick = onRetry,
                modifier = Modifier.widthIn(min = 110.dp),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) { Text("重试") }
        }
    }
}
