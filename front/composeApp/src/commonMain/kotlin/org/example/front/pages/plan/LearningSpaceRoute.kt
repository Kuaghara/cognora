package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.ic_feature_assistant
import front.composeapp.generated.resources.ic_feature_bookmark
import front.composeapp.generated.resources.ic_feature_calendar
import front.composeapp.generated.resources.ic_feature_checklist
import front.composeapp.generated.resources.ic_feature_mic
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_feature_pomodoro
import front.composeapp.generated.resources.ic_feature_progress
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_feature_resource
import front.composeapp.generated.resources.ic_feature_school
import front.composeapp.generated.resources.ic_feature_template
import front.composeapp.generated.resources.ic_feature_timer
import front.composeapp.generated.resources.ic_feature_vocab
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_tab_home
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.pages.common.LearningUiStyle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** 登出时统一清理学习空间的进程级本地缓存，避免跨账号污染（缓存仅按 spaceId 键控，不区分用户）。 */
internal object LearningSpaceLocalStores {
    fun clearAll() {
        SummaryCacheStore.clear()
        LearningSpaceMiniFeatureStore.clear()
    }
}

@Composable
fun LearningSpaceRoute(
    userId: Long,
    currentSpaceId: Long?,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentPersona: SpaceAssistantPersona?,
    workspaceConfig: SpaceWorkspaceConfig?,
    externalRefreshToken: Long = 0L,
    openTargetDateEditorSignal: Long = 0L,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenWrongBookRecommendations: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenSpaceManage: () -> Unit,
    onOpenAiSettings: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val openPhoto = rememberUpdatedState(onOpenPhoto)
    val openRecite = rememberUpdatedState(onOpenRecite)
    val openWrongBook = rememberUpdatedState(onOpenWrongBook)
    val openWrongBookRecommendations = rememberUpdatedState(onOpenWrongBookRecommendations)
    val openPlan = rememberUpdatedState(onOpenPlan)
    val openSpaceManage = rememberUpdatedState(onOpenSpaceManage)
    val openAiSettings = rememberUpdatedState(onOpenAiSettings)
    val viewModel: LearningSpaceViewModel = koinViewModel(
        key = "learning-space-$userId-${currentSpaceId ?: 0L}"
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
        openTargetDateEditorSignal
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
                openTargetDateEditorSignal = openTargetDateEditorSignal
            )
        )
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is LearningSpaceUiEffect.ShowMessage ->
                    snackbarHostState.showSnackbar(effect.message)
                LearningSpaceUiEffect.OpenPhoto -> openPhoto.value()
                LearningSpaceUiEffect.OpenRecite -> openRecite.value()
                LearningSpaceUiEffect.OpenWrongBook -> openWrongBook.value()
                LearningSpaceUiEffect.OpenWrongBookRecommendations ->
                    openWrongBookRecommendations.value()
                LearningSpaceUiEffect.OpenPlan -> openPlan.value()
                LearningSpaceUiEffect.OpenSpaceManage -> openSpaceManage.value()
                LearningSpaceUiEffect.OpenAiSettings -> openAiSettings.value()
            }
        }
    }

    DisposableEffect(viewModel) {
        onDispose {
            viewModel.dispatch(LearningSpaceUiIntent.CancelQuickAi)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (uiState.subPage) {
            LearningSpaceSubPage.Home -> LearningSpaceHomePage(
                currentSpaceName = uiState.currentSpaceName,
                currentSpaceDday = uiState.currentSpaceDday,
                currentSpaceGoal = uiState.currentSpaceGoal,
                currentSpaceTargetDate = uiState.currentSpaceTargetDate,
                currentPersona = uiState.currentPersona,
                todaySummaryPreview = uiState.summaryPreview,
                outcomes = uiState.outcomes,
                preset = uiState.preset,
                curatedTitle = uiState.curatedTitle,
                secondaryCodes = uiState.secondaryCodes,
                onOpenPlan = { viewModel.dispatch(LearningSpaceUiIntent.OpenPlan) },
                onOpenWrongBook = { viewModel.dispatch(LearningSpaceUiIntent.OpenWrongBook) },
                onOpenCurated = { viewModel.dispatch(LearningSpaceUiIntent.OpenCuratedLibrary) },
                onSecondaryFeatureClick = {
                    viewModel.dispatch(LearningSpaceUiIntent.OpenSecondaryFeature(it))
                },
                onOpenSummary = { viewModel.dispatch(LearningSpaceUiIntent.OpenSummary) },
                onOpenAiSettings = { viewModel.dispatch(LearningSpaceUiIntent.OpenAiSettings) },
                onOpenSpaceManage = {
                    viewModel.dispatch(LearningSpaceUiIntent.OpenSpaceManage)
                }
            )

            LearningSpaceSubPage.CuratedLibrary -> CuratedLibraryPage(
                title = uiState.curatedTitle ?: "资料库",
                state = uiState.curated,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onRefresh = { viewModel.dispatch(LearningSpaceUiIntent.RefreshCurated) },
                onOpenDetail = { item ->
                    viewModel.dispatch(LearningSpaceUiIntent.OpenReader(item))
                }
            )

            LearningSpaceSubPage.CuratedReader -> CuratedReaderPage(
                libraryTitle = uiState.curatedTitle ?: "资料库",
                state = uiState.reader,
                onIntent = viewModel::dispatch
            )

            LearningSpaceSubPage.FeatureArrange -> FeatureArrangePage(
                preset = uiState.preset,
                enabledCodes = uiState.secondaryCodes,
                isSaving = uiState.isSavingFeatureConfig,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onMoveFeature = { from, to ->
                    viewModel.dispatch(LearningSpaceUiIntent.MoveFeature(from, to))
                },
                onRemoveFeature = { code ->
                    viewModel.dispatch(LearningSpaceUiIntent.RemoveFeature(code))
                },
                onAddFeature = { code ->
                    viewModel.dispatch(LearningSpaceUiIntent.AddFeature(code))
                },
                onSave = {
                    viewModel.dispatch(LearningSpaceUiIntent.SaveFeatureConfig)
                }
            )

            LearningSpaceSubPage.ResourceList -> ResourceListFeaturePage(
                items = uiState.miniFeatures.resources,
                draft = uiState.resourceDraft,
                showDialog = uiState.showResourceDialog,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onOpenDialog = { viewModel.dispatch(LearningSpaceUiIntent.OpenResourceDialog) },
                onDismissDialog = {
                    viewModel.dispatch(LearningSpaceUiIntent.DismissResourceDialog)
                },
                onDraftChange = {
                    viewModel.dispatch(LearningSpaceUiIntent.UpdateResourceDraft(it))
                },
                onAdd = { viewModel.dispatch(LearningSpaceUiIntent.AddResourceFromDraft) },
                onToggleReviewed = { id ->
                    viewModel.dispatch(LearningSpaceUiIntent.ToggleResourceReviewed(id))
                },
                onDelete = { id ->
                    viewModel.dispatch(LearningSpaceUiIntent.DeleteResource(id))
                }
            )

            LearningSpaceSubPage.CetWritingTemplates -> CetWritingTemplatesFeaturePage(
                items = uiState.miniFeatures.writingTemplates,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onToggleFavorite = { id ->
                    viewModel.dispatch(LearningSpaceUiIntent.ToggleWritingTemplateFavorite(id))
                },
                onTogglePracticed = { id ->
                    viewModel.dispatch(LearningSpaceUiIntent.ToggleWritingTemplatePracticed(id))
                }
            )

            LearningSpaceSubPage.PostgradSchoolCard -> PostgradSchoolCardFeaturePage(
                data = uiState.miniFeatures.schoolCard,
                draft = uiState.miniFeatures.schoolCardDraft,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onDraftChange = {
                    viewModel.dispatch(LearningSpaceUiIntent.UpdateSchoolCardDraft(it))
                },
                onSave = { updated ->
                    viewModel.dispatch(LearningSpaceUiIntent.SaveSchoolCard(updated))
                }
            )

            LearningSpaceSubPage.PostgradPastExamCheckin -> PostgradPastExamCheckinFeaturePageEnhanced(
                items = uiState.miniFeatures.pastExamCheckins,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onToggle = { year ->
                    viewModel.dispatch(LearningSpaceUiIntent.TogglePastExamCompleted(year))
                },
                onIncreaseSets = { year ->
                    viewModel.dispatch(LearningSpaceUiIntent.IncreasePastExamSets(year))
                },
                onDecreaseSets = { year ->
                    viewModel.dispatch(LearningSpaceUiIntent.DecreasePastExamSets(year))
                },
                onToggleSecondRound = { year ->
                    viewModel.dispatch(LearningSpaceUiIntent.TogglePastExamSecondRound(year))
                },
                onToggleWrongReview = { year ->
                    viewModel.dispatch(LearningSpaceUiIntent.TogglePastExamWrongReview(year))
                },
                onCompleteRecentThreeYears = {
                    viewModel.dispatch(LearningSpaceUiIntent.CompleteRecentThreeExamYears)
                },
                onBoostOneRoundAll = {
                    viewModel.dispatch(LearningSpaceUiIntent.BoostAllPastExamSets)
                }
            )

            LearningSpaceSubPage.PostgradPoliticsChecklist -> PostgradPoliticsChecklistFeaturePage(
                items = uiState.miniFeatures.politicsChecklist,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onToggle = { id ->
                    viewModel.dispatch(LearningSpaceUiIntent.TogglePoliticsDone(id))
                },
                onOpenTopic = { topic ->
                    viewModel.dispatch(LearningSpaceUiIntent.OpenPoliticsTopic(topic.id))
                }
            )

            LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail -> {
                val topicId = uiState.miniFeatures.selectedPoliticsTopicId
                val topic = uiState.miniFeatures.politicsChecklist.firstOrNull { it.id == topicId }
                if (topic == null) {
                    LaunchedEffect(topicId, uiState.miniFeatures.politicsChecklist) {
                        viewModel.dispatch(LearningSpaceUiIntent.NavigateBack)
                    }
                } else {
                    PostgradPoliticsKnowledgeDetailPage(
                        topic = topic,
                        onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                        onToggleDone = {
                            viewModel.dispatch(LearningSpaceUiIntent.TogglePoliticsDone(topic.id))
                        }
                    )
                }
            }

            LearningSpaceSubPage.RecentSummary -> RecentLearningSummaryPage(
                preset = uiState.preset,
                persona = uiState.currentPersona,
                result = uiState.summary,
                onBack = { viewModel.dispatch(LearningSpaceUiIntent.NavigateBack) },
                onRefresh = { viewModel.dispatch(LearningSpaceUiIntent.RefreshSummary) }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = LearningUiStyle.pageBottomSafePadding + 8.dp)
        )
    }

    if (uiState.showTargetEditor) {
        AlertDialog(
            onDismissRequest = {
                viewModel.dispatch(LearningSpaceUiIntent.DismissTargetEditor)
            },
            title = { Text("设置目标日") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = uiState.targetGoalDraft,
                        onValueChange = {
                            viewModel.dispatch(LearningSpaceUiIntent.UpdateTargetGoal(it))
                        },
                        singleLine = true,
                        enabled = !uiState.isSavingTarget,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：数学提到 95 分") }
                    )
                    OutlinedTextField(
                        value = uiState.targetDateDraft,
                        onValueChange = {
                            viewModel.dispatch(LearningSpaceUiIntent.UpdateTargetDate(it))
                        },
                        singleLine = true,
                        enabled = !uiState.isSavingTarget,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：2026-12-20") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dispatch(LearningSpaceUiIntent.SaveTargetPlan)
                    },
                    enabled = !uiState.isSavingTarget
                ) { Text(if (uiState.isSavingTarget) "保存中..." else "保存") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewModel.dispatch(LearningSpaceUiIntent.DismissTargetEditor)
                    },
                    enabled = !uiState.isSavingTarget
                ) { Text("取消") }
            }
        )
    }
}

@Composable
private fun LearningSpaceHomePage(
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    currentPersona: SpaceAssistantPersona?,
    todaySummaryPreview: RecentSummaryUi?,
    outcomes: LearningOutcomesUiState,
    preset: LearningSpacePreset,
    curatedTitle: String?,
    secondaryCodes: List<String>,
    onOpenPlan: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenCurated: () -> Unit,
    onSecondaryFeatureClick: (String) -> Unit,
    onOpenSummary: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenSpaceManage: () -> Unit
) {
    val featuresWithPlus = remember(secondaryCodes, preset) {
        normalizeSecondaryFeatureCodes(secondaryCodes, preset) + SecondaryFeatureArrangePlaceholder
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.84f))
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("学习空间", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("当前空间：$currentSpaceName ${currentSpaceDday ?: ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("目标日：${currentSpaceTargetDate?.ifBlank { null } ?: "未设置"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("目标：${currentSpaceGoal?.ifBlank { null } ?: "未设置"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    OutlinedButton(onClick = onOpenSpaceManage) { Text("空间设置") }
                }
            }
        }

        item { LearningOutcomesSection(outcomes) }

        item {
            PrimaryFeatureSection(
                showCurated = curatedTitle != null,
                curatedTitle = curatedTitle ?: "",
                onOpenPlan = onOpenPlan,
                onOpenWrongBook = onOpenWrongBook,
                onOpenCurated = onOpenCurated
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("小功能", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(featuresWithPlus, key = { it }) { code ->
                            val isAdd = code == SecondaryFeatureArrangePlaceholder
                            val meta = if (isAdd) null else secondaryFeatureMetaByCode(code)
                            SmallFeatureCard(
                                iconKey = if (isAdd) null else meta?.iconKey,
                                title = if (isAdd) "添加" else meta?.title.orEmpty(),
                                onClick = { onSecondaryFeatureClick(code) }
                            )
                        }
                    }
                }
            }
        }

        item {
            CustomAiFeatureCard(
                currentPersona = currentPersona,
                todaySummaryPreview = todaySummaryPreview,
                onOpenAiSettings = onOpenAiSettings,
                onOpenSummary = onOpenSummary
            )
        }
    }
}

@Composable
private fun CustomAiFeatureCard(
    currentPersona: SpaceAssistantPersona?,
    todaySummaryPreview: RecentSummaryUi?,
    onOpenAiSettings: () -> Unit,
    onOpenSummary: () -> Unit
) {
    val personaName = currentPersona?.assistantName?.trim().orEmpty().ifBlank { "专属AI" }
    val summaryStatusText = todaySummaryPreview?.generatedAt
        ?.let { "今日学习总结：已生成（$it）" }
        ?: "今日学习总结：未生成"
    val personaBio = currentPersona?.assistantBio?.trim().orEmpty().ifBlank {
        "根据你的学习习惯生成近期学习总结，默认分析近7天并支持刷新。"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("自定义AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "当前角色：$personaName",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = personaBio,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summaryStatusText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenAiSettings, modifier = Modifier.weight(1f)) {
                    Text("AI设定")
                }
                Button(onClick = onOpenSummary, modifier = Modifier.weight(1f)) {
                    Text("生成学习总结")
                }
            }
        }
    }
}

@Composable
private fun PrimaryFeatureSection(
    showCurated: Boolean,
    curatedTitle: String,
    onOpenPlan: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenCurated: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("主功能", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FeatureCard("计划", "学习计划编排与执行", onOpenPlan)
            FeatureCard("错题本", "错题归档与强化", onOpenWrongBook)
            if (showCurated) {
                FeatureCard(curatedTitle, "管理员维护的只读内容库", onOpenCurated)
            }
        }
    }
}

@Composable
private fun LearningOutcomesSection(state: LearningOutcomesUiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("近 7 天学习数据", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (state.isLoading) {
                Text("正在加载...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard(Modifier.weight(1f), "计划完成率", state.planCompletionRate, "近7天")
                MetricCard(Modifier.weight(1f), "攻克错题", state.wrongbookConqueredCount.toString(), "近7天")
                MetricCard(Modifier.weight(1f), "背诵达标率", state.reciteReachRate, "阈值85%")
            }
            if (!state.notice.isNullOrBlank()) {
                Text(state.notice.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CuratedLibraryPage(
    title: String,
    state: CuratedUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenDetail: (SpaceCuratedContentItem) -> Unit
) {
    val grouped = remember(state.items) { state.items.groupBy { it.category.trim().ifBlank { "默认分组" } } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { HeaderBar(title, onBack, "刷新", onRefresh) }
        if (state.isLoading) item { HintCard("正在加载内容...") }
        if (!state.error.isNullOrBlank()) item { HintCard(state.error.orEmpty()) }
        if (!state.isLoading && state.items.isEmpty()) item { HintCard("暂无内容") }
        grouped.forEach { (category, list) ->
            item(key = "header_$category") { Text(category, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            items(list, key = { it.id }) { item ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDetail(item) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (!item.summary.isNullOrBlank()) {
                            Text(item.summary.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val normalizedContent = remember(item.content) { normalizeCuratedContentForDisplay(item.content) }
                        val excerpt = normalizedContent.lineSequence().firstOrNull().orEmpty()
                        if (excerpt.isNotBlank()) {
                            Text(
                                excerpt,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (item.tags.isNotEmpty()) {
                            Text("标签：${item.tags.joinToString(" / ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("点击进入阅读", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun CuratedReaderPage(
    libraryTitle: String,
    state: LearningSpaceReaderUiState,
    onIntent: (LearningSpaceUiIntent) -> Unit
) {
    val item = state.item

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                HeaderBar(
                    title = item?.title ?: "$libraryTitle · 阅读",
                    onBack = { onIntent(LearningSpaceUiIntent.NavigateBack) },
                    actionText = "AI 伴读",
                    onAction = { onIntent(LearningSpaceUiIntent.ShowQuickAi) }
                )
            }
            if (item == null) {
                item { HintCard("未找到资料内容，请返回列表重试。") }
            } else {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "分类：${item.category} · 更新时间：${item.updatedAt}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (item.tags.isNotEmpty()) {
                                Text(
                                    "标签：${item.tags.joinToString(" / ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                            val paragraphs = normalizeCuratedContentForDisplay(item.content)
                                .split("\n")
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                            if (paragraphs.isEmpty()) {
                                Text("暂无正文内容", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                paragraphs.forEach { paragraph ->
                                    Text(
                                        paragraph,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (item != null) {
            Button(
                onClick = { onIntent(LearningSpaceUiIntent.ShowQuickAi) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Text("AI 伴读")
            }
        }
    }

    if (state.showQuickAi && item != null) {
        AlertDialog(
            onDismissRequest = { onIntent(LearningSpaceUiIntent.DismissQuickAi) },
            title = { Text("AI 伴读") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("基于当前资料回答问题，临时上下文 15 分钟后失效。")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                onIntent(LearningSpaceUiIntent.AskQuickAi("解释这段内容的重点"))
                            }
                        ) { Text("解释") }
                        TextButton(
                            onClick = {
                                onIntent(LearningSpaceUiIntent.AskQuickAi("总结这一页的核心观点"))
                            }
                        ) { Text("总结") }
                        TextButton(
                            onClick = {
                                onIntent(
                                    LearningSpaceUiIntent.AskQuickAi("根据这段内容出 3 个复习问题")
                                )
                            }
                        ) { Text("出题") }
                    }
                    OutlinedTextField(
                        value = state.question,
                        onValueChange = {
                            onIntent(LearningSpaceUiIntent.UpdateQuickQuestion(it))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("问点什么") },
                        minLines = 2
                    )
                    if (state.isStreaming) {
                        Text("正在流式生成…", color = MaterialTheme.colorScheme.primary)
                    } else if (
                        !state.streamStatus.isNullOrBlank() &&
                        state.streamStatus != state.error
                    ) {
                        Text(
                            state.streamStatus.orEmpty(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.answer.isNotBlank()) {
                        Text(state.answer)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                enabled = !state.isSavingConversation &&
                                    state.savedConversationId == null,
                                onClick = {
                                    onIntent(LearningSpaceUiIntent.SaveQuickAiConversation)
                                }
                            ) {
                                Text(
                                    when {
                                        state.isSavingConversation -> "正在保存…"
                                        state.savedConversationId != null -> "已保存为对话"
                                        else -> "保存为对话"
                                    }
                                )
                            }
                            state.savedConversationId?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    state.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    state.saveError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = state.question.isNotBlank() && !state.isStreaming,
                    onClick = {
                        onIntent(LearningSpaceUiIntent.AskQuickAi(state.question))
                    }
                ) { Text("发送") }
            },
            dismissButton = {
                TextButton(
                    onClick = { onIntent(LearningSpaceUiIntent.DismissQuickAi) }
                ) {
                    Text("关闭")
                }
            }
        )
    }
}

@Composable
private fun FeatureArrangePage(
    preset: LearningSpacePreset,
    enabledCodes: List<String>,
    isSaving: Boolean,
    onBack: () -> Unit,
    onMoveFeature: (from: Int, to: Int) -> Unit,
    onRemoveFeature: (String) -> Unit,
    onAddFeature: (String) -> Unit,
    onSave: () -> Unit
) {
    val enabledMeta = remember(enabledCodes) { enabledCodes.mapNotNull { secondaryFeatureMetaByCode(it) } }
    val recommended = remember(preset, enabledCodes) {
        recommendedSecondaryFeatureMeta(preset).filterNot { enabledCodes.contains(it.code) }
    }
    val common = remember(enabledCodes) {
        commonSecondaryFeatureMeta().filterNot { enabledCodes.contains(it.code) }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { HeaderBar("编排小功能", onBack, "保存", onSave, actionEnabled = !isSaving) }
        item { Text("已启用", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (enabledMeta.isEmpty()) item { HintCard("暂无已启用功能") }
        items(enabledMeta, key = { it.code }) { meta ->
            val index = enabledCodes.indexOf(meta.code)
            ArrangeFeatureCard(
                iconKey = meta.iconKey,
                title = meta.title,
                subtitle = meta.subtitle,
                showLeft = index > 0,
                showRight = index in 0 until enabledCodes.lastIndex,
                onMoveLeft = { onMoveFeature(index, index - 1) },
                onMoveRight = { onMoveFeature(index, index + 1) },
                onPrimary = { onRemoveFeature(meta.code) },
                primaryText = "移除"
            )
        }
        item { HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)) }
        item { Text("推荐添加", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (recommended.isEmpty()) item { HintCard("暂无推荐功能") }
        items(recommended, key = { it.code }) { meta ->
            ArrangeFeatureCard(meta.iconKey, meta.title, meta.subtitle, false, false, {}, {}, { onAddFeature(meta.code) }, "添加到学习空间")
        }
        item { HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)) }
        item { Text("通用工具", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (common.isEmpty()) item { HintCard("通用功能已全部启用") }
        items(common, key = { it.code }) { meta ->
            ArrangeFeatureCard(meta.iconKey, meta.title, meta.subtitle, false, false, {}, {}, { onAddFeature(meta.code) }, "添加到学习空间")
        }
    }
}

@Composable
private fun RecentLearningSummaryPage(
    preset: LearningSpacePreset,
    persona: SpaceAssistantPersona?,
    result: Result<RecentSummaryUi>?,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    val template = remember(preset) { summaryTemplateMeta(preset) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { HeaderBar("近期学习总结", onBack, "刷新", onRefresh) }
        item {
            HintCard(
                "专属AI设定：${
                    persona?.assistantBio?.trim().orEmpty().ifBlank {
                        "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
                    }
                }"
            )
        }
        if (result == null) item { HintCard("正在生成总结...") }
        if (result != null && result.isFailure) item { HintCard(result.exceptionOrNull()?.message ?: "生成失败") }
        result?.getOrNull()?.let { summary ->
            item { HintCard("生成时间：${summary.generatedAt}\n${summary.overview}") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("学习图表（近7天）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        SummaryTreeBarChart(summary.metricTotals)
                        SummaryTrendLineChart(summary.dailyMetrics)
                        Text(
                            "V1口径：拍题=错题本新增；完成任务=按计划完成状态近似统计。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("三段结论", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        ConclusionBlock(title = template.highlightTitle, content = summary.conclusion.highlight)
                        ConclusionBlock(title = template.riskTitle, content = summary.conclusion.risk)
                        ConclusionActionBlock(title = template.actionTitle, actions = summary.conclusion.nextActions)
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("自定义AI评语", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "来自 ${persona?.assistantName?.trim().orEmpty().ifBlank { "专属AI" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = summary.customAiRemark,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            item { HintCard("缓存说明：当天缓存优先，点击刷新会重新生成。") }
        }
    }
}
