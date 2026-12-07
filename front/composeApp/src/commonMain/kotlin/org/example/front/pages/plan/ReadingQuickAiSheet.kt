package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_spark
import org.example.front.model.QuickReaderMessage
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.pages.assistant.AssistantMarkdownText
import org.example.front.pages.common.V10IconButton
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.jetbrains.compose.resources.painterResource

internal data class QuickAiPresetOption(
    val label: String,
    val prompt: String,
    val action: String,
)

internal val ReadingQuickAiPresets = listOf(
    QuickAiPresetOption(label = "解释", prompt = "解释这段内容的重点", action = "EXPLAIN"),
    QuickAiPresetOption(label = "总结", prompt = "总结这段内容的核心观点", action = "SUMMARY"),
    QuickAiPresetOption(label = "翻译", prompt = "翻译当前选中内容", action = "TRANSLATE"),
    QuickAiPresetOption(label = "知识点", prompt = "提取当前选段的关键知识点", action = "EXTRACT_POINTS"),
)

@Composable
internal fun <T> ReadingSegmentedControl(
    options: List<Pair<T, String>>,
    selectedOption: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val trackShape = RoundedCornerShape(UiTokens.Radius.control)
    val itemShape = RoundedCornerShape(UiTokens.Radius.radius10)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(UiTokens.Colors.surfaceMuted)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, trackShape)
            .padding(UiTokens.Spacing.space4),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (option, label) ->
            val isSelected = option == selectedOption
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UiTokens.Sizes.chipHeight)
                    .clip(itemShape)
                    .semantics {
                        role = Role.Tab
                        selected = isSelected
                    }
                    .clickable(enabled = enabled) { onSelect(option) },
                shape = itemShape,
                color = if (isSelected) UiTokens.Colors.background else UiTokens.Colors.surfaceMuted,
                shadowElevation = if (isSelected) UiTokens.Elevation.card else UiTokens.Elevation.none,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UiTokens.Spacing.space8, vertical = UiTokens.Spacing.space8),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) UiTokens.Colors.primaryStrong else UiTokens.Colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Strictly 3 connected selection actions: 侧窗提问 (primary) / 复制 / 取消选择.
 */
@Composable
internal fun ReaderSelectionBar(
    selectedText: String,
    onAskQuickAi: () -> Unit,
    onCopy: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.control)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = UiTokens.Spacing.space14, vertical = UiTokens.Spacing.space12),
        shape = shape,
        color = UiTokens.Colors.background,
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong),
        shadowElevation = UiTokens.Elevation.floating,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(UiTokens.Colors.surface)
                    .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space8),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已选 ${selectedText.length} 字",
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.primaryStrong,
                )
                Text(
                    text = selectedText.replace("\n", " "),
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(color = UiTokens.Colors.border, thickness = UiTokens.Sizes.hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(UiTokens.Sizes.touchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1.15f)
                        .fillMaxHeight()
                        .background(UiTokens.Colors.primary)
                        .clickable(onClick = onAskQuickAi),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "侧窗提问",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.onPrimary,
                        maxLines = 1,
                    )
                }
                Box(
                    modifier = Modifier
                        .width(UiTokens.Sizes.hairline)
                        .fillMaxHeight()
                        .background(UiTokens.Colors.border)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClick = onCopy),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "复制",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.textSecondary,
                        maxLines = 1,
                    )
                }
                Box(
                    modifier = Modifier
                        .width(UiTokens.Sizes.hairline)
                        .fillMaxHeight()
                        .background(UiTokens.Colors.border)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClick = onClearSelection),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "取消选择",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MinimizedQuickAiCapsule(
    isStreaming: Boolean,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.pill)
    Surface(
        modifier = modifier
            .wrapContentWidth()
            .padding(end = UiTokens.Spacing.space14, bottom = UiTokens.Spacing.space12)
            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
            .clip(shape)
            .clickable(onClick = onExpand),
        shape = shape,
        color = UiTokens.Colors.background,
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.primary),
        shadowElevation = UiTokens.Elevation.floating,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space14,
                vertical = UiTokens.Spacing.space10,
            ),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_v10_spark),
                contentDescription = null,
                tint = UiTokens.Colors.primary,
                modifier = Modifier.size(UiTokens.Spacing.space16),
            )
            Text(
                text = if (isStreaming) "快捷 AI 生成中 · 展开" else "展开快捷 AI",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.primaryStrong,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ReaderSectionDock(
    item: SpaceCuratedContentItem,
    isLoadingSection: Boolean,
    onSelectSection: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.form)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space8),
        shape = shape,
        color = UiTokens.Colors.background,
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong),
        shadowElevation = UiTokens.Elevation.floating,
    ) {
        Column(
            modifier = Modifier.padding(UiTokens.Spacing.space14),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "章节切换",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = buildString {
                            append("当前第 ${item.sectionIndex + 1} 节")
                            item.sectionTitle?.takeIf { it.isNotBlank() }?.let {
                                append(" · ")
                                append(it)
                            }
                            append(" · 已读 ${item.progressPercent.coerceIn(0.0, 100.0).toInt()}%")
                        },
                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                        color = UiTokens.Colors.hint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                V10IconButton(
                    icon = Res.drawable.ic_v10_close,
                    contentDescription = "关闭章节切换",
                    onClick = onDismiss,
                )
            }

            if (item.previousSection == null && item.nextSection == null) {
                Text(
                    text = "当前资料仅包含本节内容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                ) {
                    val previous = item.previousSection
                    val next = item.nextSection
                    SectionNavButton(
                        label = previous?.let {
                            "上一节 · 第 ${it.index + 1} 节"
                        } ?: "已是第一节",
                        subtitle = previous?.title?.takeIf { it.isNotBlank() },
                        enabled = previous != null && !isLoadingSection,
                        highlighted = false,
                        onClick = { previous?.let { onSelectSection(it.index) } },
                        modifier = Modifier.weight(1f),
                    )
                    SectionNavButton(
                        label = next?.let {
                            "下一节 · 第 ${it.index + 1} 节"
                        } ?: "已是最后一节",
                        subtitle = next?.title?.takeIf { it.isNotBlank() },
                        enabled = next != null && !isLoadingSection,
                        highlighted = next != null,
                        onClick = { next?.let { onSelectSection(it.index) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionNavButton(
    label: String,
    subtitle: String?,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.control)
    val bg = when {
        !enabled -> UiTokens.Colors.surfaceMuted
        highlighted -> UiTokens.Colors.primarySoft
        else -> UiTokens.Colors.surface
    }
    val borderColor = when {
        !enabled -> UiTokens.Colors.border
        highlighted -> UiTokens.Colors.primary
        else -> UiTokens.Colors.borderStrong
    }
    val fg = when {
        !enabled -> UiTokens.Colors.hint
        highlighted -> UiTokens.Colors.primaryStrong
        else -> UiTokens.Colors.text
    }
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.touchTarget)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = shape,
        color = bg,
        border = BorderStroke(UiTokens.Sizes.hairline, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space12,
                vertical = UiTokens.Spacing.space10,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.tabularNums(),
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Flexible docked Quick AI sheet placed in the parent Column directly above
 * the reader bottom bar. Top bar, 4-segment toggle, and single-line bottom
 * composer are pinned; the middle history area uses weight(1f, fill = false)
 * so long replies scroll smoothly and the composer can never clip off-screen.
 */
@Composable
internal fun QuickAiDockedSheet(
    state: LearningSpaceReaderUiState,
    onIntent: (LearningSpaceUiIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.form)
    val historyScroll = rememberScrollState()

    LaunchedEffect(state.quickMessages.size, state.answer.length, state.isStreaming) {
        historyScroll.scrollTo(historyScroll.maxValue)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space8),
        shape = shape,
        color = UiTokens.Colors.background,
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong),
        shadowElevation = UiTokens.Elevation.floating,
    ) {
        Column(
            modifier = Modifier.padding(UiTokens.Spacing.space14),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            // 1. Pinned Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "快捷 AI",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = if (state.selectedText.isNotBlank()) {
                            "· 已选 ${state.selectedText.length} 字 · 前后各 1 段"
                        } else {
                            "· 仅当前选段"
                        },
                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                        color = UiTokens.Colors.hint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onIntent(LearningSpaceUiIntent.ToggleMinimizeQuickAi) },
                        modifier = Modifier
                            .size(UiTokens.Sizes.iconButton)
                            .semantics { contentDescription = "最小化快捷 AI" },
                    ) {
                        Box(
                            modifier = Modifier
                                .width(UiTokens.Spacing.space16)
                                .height(UiTokens.Spacing.space2)
                                .background(
                                    UiTokens.Colors.textSecondary,
                                    RoundedCornerShape(UiTokens.Radius.pill),
                                )
                        )
                    }
                    V10IconButton(
                        icon = Res.drawable.ic_v10_close,
                        contentDescription = "关闭快捷 AI",
                        onClick = { onIntent(LearningSpaceUiIntent.DismissQuickAi) },
                    )
                }
            }

            // 2. Pinned Connected 4-Segment Action Toggle
            ReadingSegmentedControl(
                options = ReadingQuickAiPresets.map { it.action to it.label },
                selectedOption = state.activeQuickAction,
                enabled = !state.isStreaming,
                onSelect = { action ->
                    val preset = ReadingQuickAiPresets.firstOrNull { it.action == action }
                    if (preset != null) {
                        onIntent(
                            LearningSpaceUiIntent.AskQuickAi(
                                prompt = preset.prompt,
                                action = preset.action,
                                isPreset = true,
                            )
                        )
                    }
                },
            )

            // 3. Flexible Middle Scrollable History Area (NEVER pushes composer off-screen)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(historyScroll),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                if (state.selectedText.isNotBlank()) {
                    QuickAiSelectionExcerpt(selectedText = state.selectedText)
                } else if (state.quickMessages.isEmpty() && !state.isStreaming) {
                    QuickAiNoSelectionHint()
                }

                if (state.quickMessages.isNotEmpty()) {
                    state.quickMessages.forEach { message ->
                        QuickAiMessageBubble(message = message)
                    }
                }

                val showLiveTurn = state.isStreaming ||
                    (state.pendingQuestion.isNotBlank()) ||
                    (state.answer.isNotBlank() && state.quickMessages.lastOrNull()?.content != state.answer.trim())

                if (showLiveTurn) {
                    if (state.pendingQuestion.isNotBlank()) {
                        QuickAiUserBubble(text = state.pendingQuestion)
                    }
                    QuickAiAssistantBubble(
                        markdown = state.answer.ifBlank { "正在整理这段内容的要点…" },
                        isPlaceholder = state.answer.isBlank(),
                    )
                }

                if (state.citations.isNotEmpty()) {
                    Text(
                        text = "来源引用：${state.citations.joinToString(" · ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (state.isStreaming) {
                    Text(
                        text = "AI 正在流式生成，可随时点击停止…",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.primaryStrong,
                    )
                } else if (
                    !state.streamStatus.isNullOrBlank() &&
                    state.streamStatus != state.error
                ) {
                    Text(
                        text = state.streamStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                }

                state.error?.takeIf { it.isNotBlank() }?.let { errorText ->
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.error,
                    )
                }
            }

            // 4. Pinned Single-Line Bottom Composer (Input + Send/Stop on one row)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.question,
                    onValueChange = { onIntent(LearningSpaceUiIntent.UpdateQuickQuestion(it)) },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = "基于当前浮窗记录继续追问…",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.hint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = UiTokens.Colors.text),
                    singleLine = true,
                    shape = RoundedCornerShape(UiTokens.Radius.control),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = UiTokens.Colors.primary,
                        unfocusedBorderColor = UiTokens.Colors.borderStrong,
                        focusedContainerColor = UiTokens.Colors.surface,
                        unfocusedContainerColor = UiTokens.Colors.surface,
                        cursorColor = UiTokens.Colors.primary,
                    ),
                )
                val actionEnabled = state.isStreaming || state.question.isNotBlank()
                Button(
                    onClick = {
                        if (state.isStreaming) {
                            onIntent(LearningSpaceUiIntent.CancelQuickAi)
                        } else {
                            onIntent(
                                LearningSpaceUiIntent.AskQuickAi(
                                    prompt = state.question,
                                    action = "CUSTOM",
                                    isPreset = false,
                                )
                            )
                        }
                    },
                    enabled = actionEnabled,
                    modifier = Modifier.defaultMinSize(minHeight = UiTokens.Sizes.touchTarget),
                    shape = RoundedCornerShape(UiTokens.Radius.control),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isStreaming) UiTokens.Colors.error else UiTokens.Colors.primary,
                        contentColor = UiTokens.Colors.onPrimary,
                        disabledContainerColor = UiTokens.Colors.primary.copy(alpha = UiTokens.Alpha.disabled),
                        disabledContentColor = UiTokens.Colors.onPrimary.copy(alpha = UiTokens.Alpha.disabled),
                    ),
                    contentPadding = PaddingValues(
                        horizontal = UiTokens.Spacing.space16,
                        vertical = UiTokens.Spacing.space10,
                    ),
                ) {
                    Text(
                        text = if (state.isStreaming) "停止" else "发送",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickAiSelectionExcerpt(selectedText: String) {
    val shape = RoundedCornerShape(UiTokens.Radius.radius12)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(UiTokens.Colors.surface)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, shape)
            .padding(UiTokens.Spacing.space10),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(34.dp)
                .background(UiTokens.Colors.primary, RoundedCornerShape(UiTokens.Radius.pill))
        )
        Text(
            text = selectedText.replace("\n", " "),
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.readerText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun QuickAiNoSelectionHint() {
    val shape = RoundedCornerShape(UiTokens.Radius.control)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(UiTokens.Colors.surface)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, shape)
            .padding(UiTokens.Spacing.space12),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
    ) {
        Text(
            text = "先在正文中长按选中一段文字",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
        )
        Text(
            text = "选中后可使用上方指令或输入问题，结合前后各 1 段进行无状态多轮追问。",
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.textSecondary,
        )
    }
}

@Composable
private fun QuickAiMessageBubble(message: QuickReaderMessage) {
    if (message.role.equals("user", ignoreCase = true)) {
        QuickAiUserBubble(text = message.content)
    } else {
        QuickAiAssistantBubble(markdown = message.content, isPlaceholder = false)
    }
}

@Composable
private fun QuickAiUserBubble(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(UiTokens.Radius.control))
                .background(UiTokens.Colors.primarySoft)
                .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space8),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = UiTokens.Colors.primaryStrong,
            )
        }
    }
}

@Composable
private fun QuickAiAssistantBubble(
    markdown: String,
    isPlaceholder: Boolean,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.control)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(UiTokens.Colors.surface)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, shape)
            .padding(UiTokens.Spacing.space12),
    ) {
        if (isPlaceholder) {
            Text(
                text = markdown,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
        } else {
            AssistantMarkdownText(
                markdown = markdown,
                textColor = UiTokens.Colors.readerText,
                strongColor = UiTokens.Colors.text,
                accentColor = UiTokens.Colors.primary,
                codeColor = UiTokens.Colors.primaryStrong,
                codeBackground = UiTokens.Colors.primarySoft,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
