@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_spark
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10ListRow
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.common.V10TextBadge
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ReadingRoute(
    userId: Long,
    currentSpaceId: Long?,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentPersona: SpaceAssistantPersona?,
    workspaceConfig: SpaceWorkspaceConfig?,
    externalRefreshToken: Long = 0L,
    onExit: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val viewModel: LearningSpaceViewModel = koinViewModel(
        key = "reading-route-$userId-${currentSpaceId ?: 0L}"
    ) {
        parametersOf(userId)
    }
    val uiState by viewModel.state.collectAsState()

    LaunchedEffect(
        viewModel,
        userId,
        currentSpaceId,
        currentSpaceName,
        currentSpaceDday,
        currentSpaceGoal,
        currentSpaceTargetDate,
        currentPersona,
        workspaceConfig,
        externalRefreshToken,
    ) {
        viewModel.dispatch(
            LearningSpaceUiIntent.Initialize(
                userId = userId,
                currentSpaceId = currentSpaceId,
                currentSpaceName = currentSpaceName,
                currentSpaceDday = currentSpaceDday,
                currentSpaceGoal = currentSpaceGoal,
                currentSpaceTargetDate = currentSpaceTargetDate,
                currentPersona = currentPersona,
                workspaceConfig = workspaceConfig,
                externalRefreshToken = externalRefreshToken,
                openTargetDateEditorSignal = 0L,
            )
        )
        viewModel.dispatch(LearningSpaceUiIntent.OpenCuratedLibrary)
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            if (effect is LearningSpaceUiEffect.ShowMessage) {
                snackbarHostState.showSnackbar(effect.message)
            }
        }
    }

    BackHandler {
        when (resolveReadingSystemBackIntent(uiState)) {
            ReadingSystemBackIntent.DismissQuickAi ->
                viewModel.dispatch(LearningSpaceUiIntent.DismissQuickAi)
            ReadingSystemBackIntent.ClearSelection ->
                viewModel.dispatch(LearningSpaceUiIntent.ClearReaderSelection)
            ReadingSystemBackIntent.BackToLibrary ->
                viewModel.dispatch(LearningSpaceUiIntent.NavigateBack)
            ReadingSystemBackIntent.ExitReading -> onExit()
        }
    }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.dispatch(LearningSpaceUiIntent.CancelQuickAi)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (uiState.subPage) {
            LearningSpaceSubPage.CuratedReader -> CuratedReaderPage(
                libraryTitle = uiState.curatedTitle ?: "资料库",
                state = uiState.reader,
                onIntent = viewModel::dispatch,
            )

            else -> CuratedLibraryPage(
                title = uiState.curatedTitle ?: "资料库",
                state = uiState.curated,
                onBack = onExit,
                onOpenDetail = { viewModel.dispatch(LearningSpaceUiIntent.OpenReader(it)) },
                onRefresh = { viewModel.dispatch(LearningSpaceUiIntent.RefreshCurated) },
                onLoadMore = { viewModel.dispatch(LearningSpaceUiIntent.LoadMoreCurated) }
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = UiTokens.Spacing.pageHorizontal),
        )
    }
}

@Composable
private fun CuratedLibraryPage(
    title: String,
    state: CuratedUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenDetail: (SpaceCuratedContentItem) -> Unit,
) {
    val grouped = remember(state.items) {
        state.items.groupBy { it.category.trim().ifBlank { "其他资料" } }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = "资料阅读",
            subtitle = "官方资料与个人导入资料",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回今天",
            onNavigationClick = onBack,
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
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
                        text = title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = "从上次停下的位置继续，也可以按分类找资料。",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                }
            }

            when {
                state.isLoading -> item {
                    ReaderStateCard("正在加载资料…")
                }

                !state.error.isNullOrBlank() -> item {
                    ReaderErrorCard(state.error.orEmpty(), onRefresh)
                }

                state.items.isEmpty() -> item {
                    EmptyLibraryState(onRefresh = onRefresh)
                }

                else -> {
                    val recent = listOfNotNull(state.items.maxByOrNull { it.updatedAt })
                    if (recent.isNotEmpty()) {
                        item { V10SectionTitle(title = "最近阅读") }
                        item {
                            V10Card {
                                recent.forEachIndexed { index, item ->
                                    CuratedBookRow(
                                        item = item,
                                        onClick = { onOpenDetail(item) },
                                    )
                                    if (index != recent.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(
                                                start = UiTokens.Spacing.space64
                                            ),
                                            color = UiTokens.Colors.border,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    grouped.forEach { (category, list) ->
                        item(key = "header_$category") {
                            V10SectionTitle(title = category, meta = "${list.size} 份")
                        }
                        item(key = "group_$category") {
                            V10Card {
                                list.forEachIndexed { index, item ->
                                    CuratedBookRow(
                                        item = item,
                                        onClick = { onOpenDetail(item) },
                                    )
                                    if (index != list.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(
                                                start = UiTokens.Spacing.space64
                                            ),
                                            color = UiTokens.Colors.border,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (state.hasNext || state.isLoadingMore) {
                        item(key = "load-more-curated") {
                            V10PrimaryButton(
                                text = if (state.isLoadingMore) "正在加载更多…" else "加载更多资料",
                                onClick = onLoadMore,
                                enabled = !state.isLoadingMore,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(onRefresh: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 560.dp)
            .padding(
                start = UiTokens.Spacing.space24,
                end = UiTokens.Spacing.space24,
                top = UiTokens.Spacing.space54,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            UiTokens.Spacing.space16,
            Alignment.CenterVertically,
        ),
    ) {
        V10IconBadge(
            icon = Res.drawable.ic_feature_reading,
            contentDescription = null,
            size = 64.dp,
        )
        Text(
            text = "还没有可读资料",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
        )
        Text(
            text = "当前空间还没有资料。刷新同步，或先在空间管理中补充阅读内容。",
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
        V10PrimaryButton(
            text = "刷新资料",
            onClick = onRefresh,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CuratedBookRow(
    item: SpaceCuratedContentItem,
    onClick: () -> Unit,
) {
    V10ListRow(
        title = item.title,
        subtitle = buildString {
            append(item.category.ifBlank { "资料" })
            if (item.progressPercent > 0) {
                append(" · 已读 ")
                append(item.progressPercent.coerceIn(0.0, 100.0).toInt())
                append("%")
            } else {
                append(" · 未开始")
            }
        },
        leading = {
            V10TextBadge(text = item.title.take(1))
        },
        trailing = {
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = UiTokens.Colors.hint,
            )
        },
        onClick = onClick,
    )
}

@Composable
private fun ReaderStateCard(message: String) {
    V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space18)) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
    }
}

@Composable
private fun ReaderErrorCard(message: String, onRetry: () -> Unit) {
    V10Card(
        color = UiTokens.Colors.errorSoft,
        borderColor = UiTokens.Colors.error.copy(alpha = 0.3f),
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.error,
            )
            OutlinedButton(
                onClick = onRetry,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(
                    UiTokens.Radius.control
                ),
            ) {
                Text("重试")
            }
        }
    }
}

@Composable
private fun CuratedReaderPage(
    libraryTitle: String,
    state: LearningSpaceReaderUiState,
    onIntent: (LearningSpaceUiIntent) -> Unit,
) {
    val item = state.item
    val clipboardManager = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = "资料阅读",
            subtitle = item?.title ?: "$libraryTitle · 阅读",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回资料库",
            onNavigationClick = { onIntent(LearningSpaceUiIntent.NavigateBack) },
            actionIcon = Res.drawable.ic_v10_spark,
            actionDescription = "打开快捷 AI",
            onActionClick = {
                if (item != null) onIntent(LearningSpaceUiIntent.ShowQuickAi)
            },
        )

        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (item == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(UiTokens.Spacing.pageHorizontal),
                        contentAlignment = Alignment.Center,
                    ) {
                        ReaderStateCard("未找到资料内容，请返回列表重试。")
                    }
                } else {
                    val paragraphs = remember(item.content) {
                        curatedReaderParagraphs(item.content)
                    }
                    val body = remember(item.content) { curatedReaderBody(item.content) }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = UiTokens.Spacing.space22,
                                top = UiTokens.Spacing.space18,
                                end = UiTokens.Spacing.space22,
                                bottom = UiTokens.Spacing.space32,
                            ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "第 ${item.sectionIndex + 1} 节",
                                style = MaterialTheme.typography.labelMedium,
                                color = UiTokens.Colors.hint,
                            )
                            Text(
                                text = "${item.progressPercent.coerceIn(0.0, 100.0).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = UiTokens.Colors.primaryStrong,
                            )
                        }
                        Spacer(modifier = Modifier.height(UiTokens.Spacing.space10))
                        V10ProgressBar(progress = (item.progressPercent / 100.0).toFloat())
                        Spacer(modifier = Modifier.height(UiTokens.Spacing.space22))
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = UiTokens.Typography.readingSerif,
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.text,
                        )
                        if (item.tags.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(UiTokens.Spacing.space10))
                            Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                                item.tags.take(3).forEach { tag ->
                                    V10Pill(
                                        text = tag,
                                        foreground = UiTokens.Colors.info,
                                        background = UiTokens.Colors.infoSoft,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(UiTokens.Spacing.space22))
                        if (paragraphs.isEmpty()) {
                            Text(
                                text = "暂无正文内容",
                                style = MaterialTheme.typography.bodyMedium,
                                color = UiTokens.Colors.hint,
                            )
                        } else {
                            ReaderSelectableText(
                                text = body,
                                selectedText = state.selectedText,
                                onSelection = { start, end, selected ->
                                    onIntent(
                                        LearningSpaceUiIntent.UpdateReaderSelection(
                                            selectedText = selected,
                                            selectionStart = start,
                                            selectionEnd = end
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = UiTokens.Colors.border,
                    thickness = UiTokens.Sizes.hairline,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(UiTokens.Colors.background)
                        .padding(horizontal = UiTokens.Spacing.space8),
                ) {
                    ReaderFooterAction(
                        label = if (state.isSavingProgress) "保存中…" else "保存进度",
                        active = false,
                        onClick = {
                            if (item != null && !state.isSavingProgress) {
                                onIntent(LearningSpaceUiIntent.SaveReadingProgress)
                            }
                        },
                    )
                    ReaderFooterAction(
                        label = "快捷 AI",
                        active = state.showQuickAi,
                        onClick = {
                            if (item != null) {
                                onIntent(LearningSpaceUiIntent.ShowQuickAi)
                            }
                        },
                    )
                }
            }

            if (state.selectedText.isNotBlank() && !state.showQuickAi && item != null) {
                V10Card(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = UiTokens.Spacing.space14,
                            end = UiTokens.Spacing.space14,
                            bottom = UiTokens.Spacing.space64,
                        ),
                    borderColor = UiTokens.Colors.primary,
                    contentPadding = PaddingValues(UiTokens.Spacing.space12),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已选 ${state.selectedText.length} 字",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.primaryStrong,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                Text(
                                    text = "复制",
                                    modifier = Modifier
                                        .clickable {
                                            clipboardManager.setText(
                                                AnnotatedString(state.selectedText)
                                            )
                                        }
                                        .padding(UiTokens.Spacing.space4),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                                Text(
                                    text = "清除",
                                    modifier = Modifier
                                        .clickable {
                                            onIntent(LearningSpaceUiIntent.ClearReaderSelection)
                                        }
                                        .padding(UiTokens.Spacing.space4),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                            }
                        }
                        Text(
                            text = state.selectedText.take(90).let {
                                if (state.selectedText.length > 90) "$it…" else it
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.readerText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onIntent(
                                        LearningSpaceUiIntent.AskQuickAi("解释当前选中内容")
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                    UiTokens.Radius.control
                                ),
                                contentPadding = PaddingValues(UiTokens.Spacing.space8),
                            ) {
                                Text("解释", style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = {
                                    onIntent(LearningSpaceUiIntent.ShowQuickAi)
                                },
                                modifier = Modifier.weight(1f),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                    UiTokens.Radius.control
                                ),
                                contentPadding = PaddingValues(UiTokens.Spacing.space8),
                            ) {
                                Text("侧窗提问", style = MaterialTheme.typography.labelMedium)
                            }
                            V10PrimaryButton(
                                text = "加入对话",
                                onClick = {
                                    onIntent(
                                        LearningSpaceUiIntent.AskQuickAi(
                                            "把当前选中内容整理成可加入学习对话的要点"
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1.15f),
                            )
                        }
                    }
                }
            }
            if (state.showQuickAi && state.isQuickAiMinimized && item != null) {
                V10Card(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = UiTokens.Spacing.space14,
                            bottom = UiTokens.Spacing.space64,
                        )
                        .clickable {
                            onIntent(LearningSpaceUiIntent.ToggleMinimizeQuickAi)
                        },
                    borderColor = UiTokens.Colors.primary,
                    contentPadding = PaddingValues(
                        horizontal = UiTokens.Spacing.space14,
                        vertical = UiTokens.Spacing.space10,
                    ),
                ) {
                    Text(
                        text = if (state.isStreaming) "快捷 AI 生成中 · 展开" else "展开快捷 AI",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.primaryStrong,
                    )
                }
            }
            if (state.showQuickAi && !state.isQuickAiMinimized && item != null) {
                V10Card(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = UiTokens.Spacing.space14,
                            end = UiTokens.Spacing.space14,
                            bottom = UiTokens.Spacing.space54,
                        )
                        .heightIn(max = 430.dp),
                    borderColor = UiTokens.Colors.borderStrong,
                    contentPadding = PaddingValues(UiTokens.Spacing.space16),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                                Text(
                                    text = "快捷 AI",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = "已选 ${state.selectedText.length} 字 · 前后各 1 段",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "最小化",
                                    modifier = Modifier
                                        .clickable {
                                            onIntent(LearningSpaceUiIntent.ToggleMinimizeQuickAi)
                                        }
                                        .padding(UiTokens.Spacing.space4),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                                V10IconButton(
                                    icon = Res.drawable.ic_v10_close,
                                    contentDescription = "关闭快捷 AI",
                                    onClick = {
                                        onIntent(LearningSpaceUiIntent.DismissQuickAi)
                                    },
                                )
                            }
                        }
                        if (state.selectedText.isNotBlank()) {
                            Text(
                                text = "选中内容",
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.hint,
                            )
                            Text(
                                text = state.selectedText.take(120).let {
                                    if (state.selectedText.length > 120) "$it…" else it
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.readerText,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                            items(
                                listOf(
                                    Triple("解释", "解释这段内容的重点", "EXPLAIN"),
                                    Triple("总结", "总结这一页的核心观点", "SUMMARY"),
                                    Triple("翻译", "翻译当前选中内容", "TRANSLATE"),
                                    Triple("提取知识点", "提取当前资料的关键知识点", "KEY_POINTS"),
                                )
                            ) { (label, prompt, action) ->
                                OutlinedButton(
                                    onClick = {
                                        onIntent(LearningSpaceUiIntent.AskQuickAi(prompt, action))
                                    },
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                        UiTokens.Radius.pill
                                    ),
                                    contentPadding = PaddingValues(
                                        horizontal = UiTokens.Spacing.space12,
                                        vertical = UiTokens.Spacing.space4,
                                    ),
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        if (state.citations.isNotEmpty()) {
                            Text(
                                text = "来源引用：${state.citations.joinToString(" · ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.hint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (state.answer.isNotBlank()) {
                            Text(
                                text = state.answer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 148.dp)
                                    .verticalScroll(rememberScrollState()),
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.readerText,
                            )
                        }
                        if (state.isStreaming) {
                            Text(
                                text = "AI 正在继续整理…",
                                style = MaterialTheme.typography.labelMedium,
                                color = UiTokens.Colors.primaryStrong,
                            )
                        } else if (
                            !state.streamStatus.isNullOrBlank() &&
                            state.streamStatus != state.error
                        ) {
                            Text(
                                text = state.streamStatus.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                        state.error?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.error,
                            )
                        }
                        state.saveError?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.error,
                            )
                        }
                        OutlinedTextField(
                            value = state.question,
                            onValueChange = {
                                onIntent(LearningSpaceUiIntent.UpdateQuickQuestion(it))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("继续追问这段内容…") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                UiTokens.Radius.pill
                            ),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                        ) {
                            if (state.answer.isNotBlank()) {
                                OutlinedButton(
                                    enabled = !state.isSavingConversation &&
                                        state.savedConversationId == null,
                                    onClick = {
                                        onIntent(LearningSpaceUiIntent.SaveQuickAiConversation)
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                        UiTokens.Radius.control
                                    ),
                                ) {
                                    Text(
                                        when {
                                            state.isSavingConversation -> "保存中…"
                                            state.savedConversationId != null -> "已保存"
                                            else -> "保存"
                                        }
                                    )
                                }
                            }
                            V10PrimaryButton(
                                text = if (state.isStreaming) "停止" else "发送",
                                onClick = {
                                    if (state.isStreaming) {
                                        onIntent(LearningSpaceUiIntent.CancelQuickAi)
                                    } else {
                                        onIntent(
                                            LearningSpaceUiIntent.AskQuickAi(state.question)
                                        )
                                    }
                                },
                                enabled = state.isStreaming || state.question.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderSelectableText(
    text: String,
    selectedText: String,
    onSelection: (start: Int, end: Int, selected: String) -> Unit,
) {
    var fieldValue by remember(text) {
        mutableStateOf(TextFieldValue(text = text, selection = TextRange(0)))
    }
    LaunchedEffect(selectedText) {
        if (selectedText.isBlank() && !fieldValue.selection.collapsed) {
            fieldValue = fieldValue.copy(
                selection = TextRange(fieldValue.selection.max)
            )
        }
    }
    BasicTextField(
        value = fieldValue,
        onValueChange = { updated ->
            fieldValue = updated
            val start = minOf(updated.selection.start, updated.selection.end)
                .coerceIn(0, text.length)
            val end = maxOf(updated.selection.start, updated.selection.end)
                .coerceIn(start, text.length)
            val selected = text.substring(start, end)
            if (selected.isNotBlank()) {
                onSelection(start, end, selected)
            }
        },
        modifier = Modifier.fillMaxWidth(),
        readOnly = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            fontFamily = UiTokens.Typography.readingSerif,
            lineHeight = UiTokens.Typography.line30,
            color = UiTokens.Colors.readerText,
        ),
        cursorBrush = SolidColor(UiTokens.Colors.primary.copy(alpha = 0f)),
    )
}
@Composable
private fun RowScope.ReaderFooterAction(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clickable(onClick = onClick)
            .padding(vertical = UiTokens.Spacing.space10),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
    ) {
        if (active) {
            Icon(
                painter = painterResource(Res.drawable.ic_v10_spark),
                contentDescription = null,
                tint = UiTokens.Colors.primaryStrong,
                modifier = Modifier.size(UiTokens.Spacing.space18),
            )
        } else {
            Box(modifier = Modifier.size(UiTokens.Spacing.space18))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) UiTokens.Colors.primaryStrong else UiTokens.Colors.hint,
        )
    }
}
