@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_progress
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_menu
import front.composeapp.generated.resources.ic_v10_spark
import kotlinx.coroutines.launch
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private object NoOpTextToolbar : TextToolbar {
    override val status: TextToolbarStatus = TextToolbarStatus.Hidden

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) = Unit

    override fun hide() = Unit
}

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
    onOpenSpaceSwitcher: () -> Unit = {},
    onReadingDetailVisibleChanged: (Boolean) -> Unit = {},
    onExit: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val viewModel: LearningSpaceViewModel = koinViewModel(
        key = "reading-route-$userId-${currentSpaceId ?: 0L}"
    ) {
        parametersOf(userId)
    }
    val uiState by viewModel.state.collectAsState()
    val isReaderDetail = uiState.subPage == LearningSpaceSubPage.CuratedReader

    LaunchedEffect(isReaderDetail) {
        onReadingDetailVisibleChanged(isReaderDetail)
    }
    DisposableEffect(Unit) {
        onDispose {
            onReadingDetailVisibleChanged(false)
        }
    }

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
            ReadingSystemBackIntent.DismissSectionSheet ->
                viewModel.dispatch(LearningSpaceUiIntent.DismissSectionSheet)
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
                libraryTitle = uiState.curatedTitle ?: "精选资料",
                state = uiState.reader,
                onIntent = viewModel::dispatch,
                onShowFeedback = { message ->
                    coroutineScope.launch { snackbarHostState.showSnackbar(message) }
                },
            )

            else -> CuratedLibraryPage(
                state = uiState.curated,
                onOpenSpaceSwitcher = onOpenSpaceSwitcher,
                onSearchChange = { viewModel.dispatch(LearningSpaceUiIntent.UpdateCuratedSearch(it)) },
                onSelectTab = { viewModel.dispatch(LearningSpaceUiIntent.SelectCuratedTab(it)) },
                onOpenDetail = { viewModel.dispatch(LearningSpaceUiIntent.OpenReader(it)) },
                onRefresh = { viewModel.dispatch(LearningSpaceUiIntent.RefreshCurated) },
                onLoadMore = { viewModel.dispatch(LearningSpaceUiIntent.LoadMoreCurated) },
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    horizontal = UiTokens.Spacing.pageHorizontal,
                    vertical = UiTokens.Spacing.space12,
                ),
        )
    }
}

@Composable
private fun CuratedLibraryPage(
    state: CuratedUiState,
    onOpenSpaceSwitcher: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectTab: (CuratedLibraryTab) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenDetail: (SpaceCuratedContentItem) -> Unit,
) {
    val filteredItems = remember(state.items, state.activeTab, state.searchQuery) {
        filterCuratedItems(
            items = state.items,
            tab = state.activeTab,
            query = state.searchQuery,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = "资料阅读",
            subtitle = "当前空间 · 精选资料",
            navigationIcon = Res.drawable.ic_v10_menu,
            navigationDescription = "切换学习空间",
            onNavigationClick = onOpenSpaceSwitcher,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space16,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space12,
                ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = "搜索资料标题",
                        style = MaterialTheme.typography.bodyMedium,
                        color = UiTokens.Colors.hint,
                    )
                },
                trailingIcon = if (state.searchQuery.isNotBlank()) {
                    {
                        V10IconButton(
                            icon = Res.drawable.ic_v10_close,
                            contentDescription = "清空搜索",
                            onClick = { onSearchChange("") },
                        )
                    }
                } else {
                    null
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

            ReadingSegmentedControl(
                options = listOf(
                    CuratedLibraryTab.Recent to "最近阅读",
                    CuratedLibraryTab.All to "全部精选",
                ),
                selectedOption = state.activeTab,
                onSelect = onSelectTab,
            )
        }

        when {
            state.isLoading -> {
                CuratedLibrarySkeleton(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }

            !state.error.isNullOrBlank() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(UiTokens.Spacing.pageHorizontal),
                    contentAlignment = Alignment.Center,
                ) {
                    ReaderErrorCard(state.error.orEmpty(), onRefresh)
                }
            }

            state.items.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = UiTokens.Spacing.space24),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyLibraryState(onRefresh = onRefresh)
                }
            }

            filteredItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = UiTokens.Spacing.space24),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyFilteredLibraryState(
                        hasSearchQuery = state.searchQuery.isNotBlank(),
                        onAction = {
                            if (state.searchQuery.isNotBlank()) {
                                onSearchChange("")
                            } else {
                                onSelectTab(CuratedLibraryTab.All)
                            }
                        },
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = UiTokens.Spacing.pageHorizontal,
                        top = UiTokens.Spacing.space4,
                        end = UiTokens.Spacing.pageHorizontal,
                        bottom = UiTokens.Spacing.space24,
                    ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
                ) {
                    item(key = "curated-list-header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (state.activeTab == CuratedLibraryTab.Recent) {
                                    "最近阅读"
                                } else {
                                    "全部精选"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = UiTokens.Colors.text,
                            )
                            Text(
                                text = "${filteredItems.size} 份",
                                style = MaterialTheme.typography.bodySmall.tabularNums(),
                                color = UiTokens.Colors.hint,
                            )
                        }
                    }

                    item(key = "curated-list-card") {
                        V10Card {
                            filteredItems.forEachIndexed { index, item ->
                                CuratedBookRow(
                                    item = item,
                                    onClick = { onOpenDetail(item) },
                                )
                                if (index != filteredItems.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 76.dp),
                                        color = UiTokens.Colors.border,
                                        thickness = UiTokens.Sizes.hairline,
                                    )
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
                                variant = AppButtonVariant.SECONDARY,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CuratedLibrarySkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(
            horizontal = UiTokens.Spacing.pageHorizontal,
            vertical = UiTokens.Spacing.space8,
        ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
    ) {
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(UiTokens.Radius.radius8))
                .background(UiTokens.Colors.surfaceMuted)
        )
        V10Card {
            repeat(4) { index ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = UiTokens.Spacing.space16,
                            vertical = UiTokens.Spacing.space16,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 48.dp, height = 62.dp)
                            .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                            .background(UiTokens.Colors.surfaceMuted)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (index % 2 == 0) 0.78f else 0.64f)
                                .height(16.dp)
                                .clip(RoundedCornerShape(UiTokens.Radius.radius8))
                                .background(UiTokens.Colors.surfaceMuted)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.45f)
                                .height(13.dp)
                                .clip(RoundedCornerShape(UiTokens.Radius.radius8))
                                .background(UiTokens.Colors.surfaceMuted)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(UiTokens.Spacing.space6)
                                .clip(RoundedCornerShape(UiTokens.Radius.pill))
                                .background(UiTokens.Colors.surfaceMuted)
                        )
                    }
                }
                if (index < 3) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 76.dp),
                        color = UiTokens.Colors.border,
                        thickness = UiTokens.Sizes.hairline,
                    )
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
            .widthIn(max = 360.dp)
            .padding(vertical = UiTokens.Spacing.space24),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
    ) {
        V10IconBadge(
            icon = Res.drawable.ic_feature_reading,
            contentDescription = null,
            tint = UiTokens.Colors.reading,
            background = UiTokens.Colors.readingSoft,
            size = 56.dp,
        )
        Text(
            text = "当前空间还没有精选资料",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = UiTokens.Colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "点击刷新同步当前空间的精选资料，或通过左上角切换学习空间。",
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(UiTokens.Spacing.space4))
        V10PrimaryButton(
            text = "刷新资料",
            onClick = onRefresh,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun EmptyFilteredLibraryState(
    hasSearchQuery: Boolean,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 360.dp)
            .padding(vertical = UiTokens.Spacing.space24),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
    ) {
        V10IconBadge(
            icon = Res.drawable.ic_feature_reading,
            contentDescription = null,
            tint = UiTokens.Colors.reading,
            background = UiTokens.Colors.readingSoft,
            size = 52.dp,
        )
        Text(
            text = if (hasSearchQuery) "没有匹配的资料" else "还没有最近阅读记录",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = UiTokens.Colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = if (hasSearchQuery) {
                "试试换个关键词，或清空搜索查看全部精选资料。"
            } else {
                "打开任意精选资料开始阅读后，这里会保留你上次停下的进度。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
            textAlign = TextAlign.Center,
        )
        V10PrimaryButton(
            text = if (hasSearchQuery) "清空搜索" else "查看全部精选",
            onClick = onAction,
            variant = AppButtonVariant.SECONDARY,
        )
    }
}

@Composable
private fun CuratedBookRow(
    item: SpaceCuratedContentItem,
    onClick: () -> Unit,
) {
    val pct = item.progressPercent.coerceIn(0.0, 100.0).toInt()
    val coverInitial = item.title.trim().firstOrNull()?.toString() ?: "阅"
    val metaText = if (pct > 0) {
        "第 ${item.sectionIndex + 1} 节 · 已读 $pct%"
    } else {
        "第 ${item.sectionIndex + 1} 节 · 未开始"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UiTokens.Sizes.listItemMinHeight)
            .clickable(onClick = onClick)
            .padding(
                horizontal = UiTokens.Spacing.space16,
                vertical = UiTokens.Spacing.space14,
            ),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 62.dp)
                .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                .background(UiTokens.Colors.readingSoft)
                .border(
                    UiTokens.Sizes.hairline,
                    UiTokens.Colors.border,
                    RoundedCornerShape(UiTokens.Radius.radius10),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = coverInitial,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = UiTokens.Typography.readingSerif,
                    fontSize = UiTokens.Typography.font18,
                ),
                fontWeight = FontWeight.Bold,
                color = UiTokens.Colors.reading,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metaText,
                style = MaterialTheme.typography.bodySmall.tabularNums(),
                color = UiTokens.Colors.hint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            V10ProgressBar(
                progress = (item.progressPercent / 100.0).toFloat(),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(UiTokens.Radius.pill)),
            )
        }

        if (pct > 0) {
            Text(
                text = "继续",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.primaryStrong,
            )
        } else {
            Text(
                text = "›",
                style = MaterialTheme.typography.titleMedium,
                color = UiTokens.Colors.hint,
            )
        }
    }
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
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.error,
            )
            OutlinedButton(
                onClick = onRetry,
                border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong),
                shape = RoundedCornerShape(UiTokens.Radius.control),
                modifier = Modifier.defaultMinSize(minHeight = UiTokens.Sizes.touchTarget),
            ) {
                Text(
                    text = "重试",
                    style = MaterialTheme.typography.labelLarge,
                    color = UiTokens.Colors.text,
                )
            }
        }
    }
}

@Composable
private fun CuratedReaderPage(
    libraryTitle: String,
    state: LearningSpaceReaderUiState,
    onIntent: (LearningSpaceUiIntent) -> Unit,
    onShowFeedback: (String) -> Unit,
) {
    val item = state.item
    val clipboardManager = LocalClipboardManager.current
    val readerScroll = rememberScrollState()

    LaunchedEffect(item?.id, item?.sectionIndex) {
        readerScroll.scrollTo(0)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
            .imePadding()
    ) {
        V10AppBar(
            title = "资料阅读",
            subtitle = item?.let {
                buildString {
                    append(it.title)
                    append(" · 第 ${it.sectionIndex + 1} 节")
                }
            } ?: "$libraryTitle · 阅读",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回资料库",
            onNavigationClick = { onIntent(LearningSpaceUiIntent.NavigateBack) },
            actionIcon = Res.drawable.ic_v10_spark,
            actionDescription = "打开快捷 AI",
            onActionClick = {
                if (item != null) onIntent(LearningSpaceUiIntent.ShowQuickAi)
            },
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val quickSheetMaxHeight = (maxHeight * 0.65f).coerceAtLeast(280.dp)
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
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
                        val progressPct = item.progressPercent.coerceIn(0.0, 100.0).toInt()
                        val sectionHeader = buildString {
                            append("第 ${item.sectionIndex + 1} 节")
                            item.sectionTitle?.takeIf {
                                it.isNotBlank() && it != item.title
                            }?.let {
                                append(" · ")
                                append(it)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(readerScroll),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = UiTokens.Sizes.readerMaxMeasure)
                                    .padding(
                                        start = UiTokens.Spacing.space20,
                                        top = UiTokens.Spacing.space18,
                                        end = UiTokens.Spacing.space20,
                                        bottom = UiTokens.Spacing.space36,
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = sectionHeader,
                                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                                        color = UiTokens.Colors.hint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(modifier = Modifier.width(UiTokens.Spacing.space8))
                                    Text(
                                        text = "已读 $progressPct%",
                                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                                        color = UiTokens.Colors.primaryStrong,
                                    )
                                }

                                Spacer(modifier = Modifier.height(UiTokens.Spacing.space8))

                                V10ProgressBar(
                                    progress = (item.progressPercent / 100.0).toFloat(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(UiTokens.Radius.pill)),
                                )

                                Spacer(modifier = Modifier.height(UiTokens.Spacing.space20))

                                val headingText = item.sectionTitle?.takeIf { it.isNotBlank() } ?: item.title
                                if (shouldShowReaderSectionHeading(headingText, body)) {
                                    Text(
                                        text = headingText,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = UiTokens.Typography.readingSerif,
                                            fontSize = UiTokens.Typography.font18,
                                            lineHeight = UiTokens.Typography.line26,
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = UiTokens.Colors.text,
                                    )
                                }

                                if (state.isLoadingSection) {
                                    Spacer(modifier = Modifier.height(UiTokens.Spacing.space16))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(UiTokens.Spacing.space18),
                                            color = UiTokens.Colors.primary,
                                            strokeWidth = 2.dp,
                                        )
                                        Text(
                                            text = "正在切换章节…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = UiTokens.Colors.hint,
                                        )
                                    }
                                }

                                state.sectionError?.takeIf { it.isNotBlank() }?.let { err ->
                                    Spacer(modifier = Modifier.height(UiTokens.Spacing.space12))
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiTokens.Colors.error,
                                    )
                                }

                                Spacer(modifier = Modifier.height(UiTokens.Spacing.space18))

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
                                                    selectionEnd = end,
                                                )
                                            )
                                        },
                                    )
                                }

                                if (item.previousSection != null || item.nextSection != null) {
                                    Spacer(modifier = Modifier.height(UiTokens.Spacing.space28))
                                    HorizontalDivider(
                                        color = UiTokens.Colors.border,
                                        thickness = UiTokens.Sizes.hairline,
                                    )
                                    Spacer(modifier = Modifier.height(UiTokens.Spacing.space14))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                                    ) {
                                        val prev = item.previousSection
                                        val next = item.nextSection
                                        V10PrimaryButton(
                                            text = prev?.let { "上一节" } ?: "已是第一节",
                                            onClick = {
                                                prev?.let {
                                                    onIntent(LearningSpaceUiIntent.SwitchReaderSection(it.index))
                                                }
                                            },
                                            enabled = prev != null && !state.isLoadingSection,
                                            variant = AppButtonVariant.SECONDARY,
                                            modifier = Modifier.weight(1f),
                                        )
                                        V10PrimaryButton(
                                            text = next?.let { "下一节" } ?: "已读完本篇",
                                            onClick = {
                                                next?.let {
                                                    onIntent(LearningSpaceUiIntent.SwitchReaderSection(it.index))
                                                }
                                            },
                                            enabled = next != null && !state.isLoadingSection,
                                            variant = AppButtonVariant.SOFT,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (
                        state.selectedText.isNotBlank() &&
                        !state.showQuickAi &&
                        !state.showSectionSheet &&
                        item != null
                    ) {
                        ReaderSelectionBar(
                            selectedText = state.selectedText,
                            onAskQuickAi = { onIntent(LearningSpaceUiIntent.ShowQuickAi) },
                            onCopy = {
                                clipboardManager.setText(AnnotatedString(state.selectedText))
                                onShowFeedback("已复制选中内容")
                            },
                            onClearSelection = {
                                onIntent(LearningSpaceUiIntent.ClearReaderSelection)
                            },
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }

                    if (state.showQuickAi && state.isQuickAiMinimized && item != null) {
                        MinimizedQuickAiCapsule(
                            isStreaming = state.isStreaming,
                            onExpand = { onIntent(LearningSpaceUiIntent.ToggleMinimizeQuickAi) },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }

                if (state.showSectionSheet && item != null) {
                    ReaderSectionDock(
                        item = item,
                        isLoadingSection = state.isLoadingSection,
                        onSelectSection = { targetIndex ->
                            onIntent(LearningSpaceUiIntent.SwitchReaderSection(targetIndex))
                        },
                        onDismiss = { onIntent(LearningSpaceUiIntent.DismissSectionSheet) },
                    )
                }

                if (state.showQuickAi && !state.isQuickAiMinimized && item != null) {
                    QuickAiDockedSheet(
                        state = state,
                        onIntent = onIntent,
                        modifier = Modifier.heightIn(max = quickSheetMaxHeight),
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
                .padding(horizontal = UiTokens.Spacing.space8, vertical = UiTokens.Spacing.space4),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReaderFooterAction(
                icon = Res.drawable.ic_feature_reading,
                label = "章节",
                active = state.showSectionSheet,
                enabled = item != null && !state.isLoadingSection,
                onClick = {
                    if (state.showSectionSheet) {
                        onIntent(LearningSpaceUiIntent.DismissSectionSheet)
                    } else {
                        onIntent(LearningSpaceUiIntent.OpenSectionSheet)
                    }
                },
            )
            ReaderFooterAction(
                icon = Res.drawable.ic_v10_spark,
                label = "快捷 AI",
                active = state.showQuickAi,
                enabled = item != null,
                onClick = {
                    if (state.showQuickAi && !state.isQuickAiMinimized) {
                        onIntent(LearningSpaceUiIntent.ToggleMinimizeQuickAi)
                    } else {
                        onIntent(LearningSpaceUiIntent.ShowQuickAi)
                    }
                },
            )
            ReaderFooterAction(
                icon = Res.drawable.ic_feature_progress,
                label = if (state.isSavingProgress) "保存中…" else "保存进度",
                active = false,
                enabled = item != null && !state.isSavingProgress,
                onClick = {
                    if (item != null && !state.isSavingProgress) {
                        onIntent(LearningSpaceUiIntent.SaveReadingProgress)
                    }
                },
            )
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
    CompositionLocalProvider(LocalTextToolbar provides NoOpTextToolbar) {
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
                fontSize = UiTokens.Typography.font16,
                lineHeight = UiTokens.Typography.line30,
                color = UiTokens.Colors.readerText,
            ),
            cursorBrush = SolidColor(UiTokens.Colors.primary.copy(alpha = 0f)),
        )
    }
}

@Composable
private fun RowScope.ReaderFooterAction(
    icon: DrawableResource,
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(UiTokens.Radius.radius10)
    val contentColor = when {
        !enabled -> UiTokens.Colors.hint.copy(alpha = UiTokens.Alpha.disabled)
        active -> UiTokens.Colors.primaryStrong
        else -> UiTokens.Colors.textSecondary
    }
    Column(
        modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 52.dp)
            .clip(shape)
            .background(if (active) UiTokens.Colors.primarySoft else UiTokens.Colors.background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = UiTokens.Spacing.space6, horizontal = UiTokens.Spacing.space4),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(UiTokens.Spacing.space20),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = UiTokens.Typography.font13,
            ),
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun shouldShowReaderSectionHeading(heading: String, body: String): Boolean {
    val normalizedHeading = heading.trim()
    if (normalizedHeading.isEmpty()) return false
    return normalizedHeading != body.trim()
}
