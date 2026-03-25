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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.example.front.model.AssistantChatRequest
import org.example.front.model.SpaceFeatureDataUpdateRequest
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient
import org.example.front.pages.common.LearningUiStyle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt
import kotlin.time.Clock

private enum class LearningSpaceSubPage {
    Home,
    CuratedLibrary,
    CuratedReader,
    FeatureArrange,
    RecentSummary,
    ResourceList,
    CetWritingTemplates,
    PostgradSchoolCard,
    PostgradPastExamCheckin,
    PostgradPoliticsChecklist,
    PostgradPoliticsKnowledgeDetail
}

private data class LearningOutcomesUiState(
    val isLoading: Boolean = false,
    val planCompletionRate: String = "--",
    val wrongbookConqueredCount: Int = 0,
    val reciteReachRate: String = "--",
    val notice: String? = null
)

private data class CuratedUiState(
    val isLoading: Boolean = false,
    val items: List<SpaceCuratedContentItem> = emptyList(),
    val error: String? = null
)

private data class SummaryMetricTotal(
    val label: String,
    val value: Int
)

internal data class SummaryV1DailyMetric(
    val date: LocalDate,
    val photoWrongbookAddedCount: Int,
    val reciteCount: Int,
    val completedTaskCount: Int
)

private data class SummaryTemplateMeta(
    val highlightTitle: String,
    val riskTitle: String,
    val actionTitle: String,
    val promptHint: String
)

private data class SummaryConclusion(
    val highlight: String,
    val risk: String,
    val nextActions: List<String>
)

private data class RecentSummaryUi(
    val dayKey: String,
    val cacheKey: String,
    val generatedAt: String,
    val overview: String,
    val metricTotals: List<SummaryMetricTotal>,
    val dailyMetrics: List<SummaryV1DailyMetric>,
    val customAiRemark: String,
    val conclusion: SummaryConclusion
)

private object SummaryCacheStore {
    private val cache = mutableMapOf<Long, RecentSummaryUi>()

    fun read(spaceId: Long, cacheKey: String): RecentSummaryUi? {
        val cached = cache[spaceId] ?: return null
        return if (cached.cacheKey == cacheKey) cached else null
    }

    fun write(spaceId: Long, value: RecentSummaryUi) {
        cache[spaceId] = value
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
    apiClient: EduApiClient,
    externalRefreshToken: Long = 0L,
    openTargetDateEditorSignal: Long = 0L,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenWrongBookRecommendations: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenSpaceManage: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onUpdateWorkspaceConfig: suspend (spaceId: Long, secondaryCodes: List<String>) -> Result<Unit>,
    onUpdateTargetPlan: suspend (goal: String, targetDate: String?) -> Result<Unit>
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val preset = remember(currentSpaceName) { detectLearningSpacePreset(currentSpaceName) }
    val curatedTitle = remember(preset) { curatedLibraryTitle(preset) }

    var subPage by remember(currentSpaceId) { mutableStateOf(LearningSpaceSubPage.Home) }
    var outcomes by remember(userId, currentSpaceId) { mutableStateOf(LearningOutcomesUiState(isLoading = true)) }
    var curatedState by remember(currentSpaceId) { mutableStateOf(CuratedUiState()) }
    var selectedCuratedItem by remember(currentSpaceId) { mutableStateOf<SpaceCuratedContentItem?>(null) }
    var summaryState by remember(currentSpaceId) { mutableStateOf<Result<RecentSummaryUi>?>(null) }
    var savingArrange by remember(currentSpaceId) { mutableStateOf(false) }
    var showTargetDialog by remember(currentSpaceId) { mutableStateOf(false) }
    var targetDateDraft by remember(currentSpaceId, currentSpaceTargetDate) { mutableStateOf(currentSpaceTargetDate.orEmpty()) }
    var targetGoalDraft by remember(currentSpaceId, currentSpaceGoal) { mutableStateOf(currentSpaceGoal.orEmpty()) }
    var savingTarget by remember(currentSpaceId) { mutableStateOf(false) }

    val secondaryFromConfig = remember(workspaceConfig?.secondaryFeatures, preset) {
        toDisplaySecondaryFeatureCodes(
            codes = workspaceConfig?.secondaryFeatures ?: defaultVisibleSecondaryFeatureCodes(preset),
            preset = preset
        )
    }
    var localSecondaryCodes by remember(currentSpaceId) {
        mutableStateOf(normalizeSecondaryFeatureCodes(secondaryFromConfig, preset))
    }
    val miniFeatureSpaceId = remember(currentSpaceId) { miniFeatureSpaceKey(currentSpaceId) }
    var resourceItems by remember(currentSpaceId, preset) {
        mutableStateOf(LearningSpaceMiniFeatureStore.loadResources(miniFeatureSpaceId, preset))
    }
    var writingTemplates by remember(currentSpaceId) {
        mutableStateOf(LearningSpaceMiniFeatureStore.loadWritingTemplates(miniFeatureSpaceId))
    }
    var schoolCardData by remember(currentSpaceId) {
        mutableStateOf(LearningSpaceMiniFeatureStore.loadSchoolCard(miniFeatureSpaceId))
    }
    var pastExamCheckins by remember(currentSpaceId) {
        mutableStateOf(LearningSpaceMiniFeatureStore.loadPastExamCheckins(miniFeatureSpaceId))
    }
    var politicsChecklist by remember(currentSpaceId) {
        mutableStateOf(LearningSpaceMiniFeatureStore.loadPoliticsChecklist(miniFeatureSpaceId))
    }
    var selectedPoliticsTopicId by remember(currentSpaceId) { mutableStateOf<Long?>(null) }

    LaunchedEffect(currentSpaceId, secondaryFromConfig, preset) {
        localSecondaryCodes = normalizeSecondaryFeatureCodes(secondaryFromConfig, preset)
    }

    LaunchedEffect(userId, currentSpaceId, externalRefreshToken) {
        outcomes = loadLearningOutcomes(userId, apiClient)
    }

    LaunchedEffect(userId, currentSpaceId, preset, externalRefreshToken) {
        val fallbackResources = LearningSpaceMiniFeatureStore.loadResources(miniFeatureSpaceId, preset)
        val fallbackTemplates = LearningSpaceMiniFeatureStore.loadWritingTemplates(miniFeatureSpaceId)
        val fallbackSchoolCard = LearningSpaceMiniFeatureStore.loadSchoolCard(miniFeatureSpaceId)
        val fallbackPastExam = LearningSpaceMiniFeatureStore.loadPastExamCheckins(miniFeatureSpaceId)
        val fallbackPolitics = LearningSpaceMiniFeatureStore.loadPoliticsChecklist(miniFeatureSpaceId)

        resourceItems = fallbackResources
        writingTemplates = fallbackTemplates
        schoolCardData = fallbackSchoolCard
        pastExamCheckins = fallbackPastExam
        politicsChecklist = fallbackPolitics

        val spaceId = currentSpaceId ?: return@LaunchedEffect

        coroutineScope {
            val resourcesDeferred = async {
                apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeatureCommonResourceList)
            }
            val templatesDeferred = async {
                apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeatureCetWritingTemplates)
            }
            val schoolCardDeferred = async {
                apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeaturePostgradSchoolCard)
            }
            val pastExamDeferred = async {
                apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeaturePostgradPastExamCheckin)
            }
            val politicsDeferred = async {
                apiClient.getSpaceFeatureData(spaceId, userId, SecondaryFeaturePostgradPoliticsChecklist)
            }

            resourcesDeferred.await().getOrNull()?.payload?.let { payload ->
                resourceItems = decodeMiniFeaturePayload(payload, fallbackResources)
                LearningSpaceMiniFeatureStore.saveResources(miniFeatureSpaceId, resourceItems)
            }
            templatesDeferred.await().getOrNull()?.payload?.let { payload ->
                writingTemplates = decodeMiniFeaturePayload(payload, fallbackTemplates)
                LearningSpaceMiniFeatureStore.saveWritingTemplates(miniFeatureSpaceId, writingTemplates)
            }
            schoolCardDeferred.await().getOrNull()?.payload?.let { payload ->
                schoolCardData = decodeMiniFeaturePayload(payload, fallbackSchoolCard)
                LearningSpaceMiniFeatureStore.saveSchoolCard(miniFeatureSpaceId, schoolCardData)
            }
            pastExamDeferred.await().getOrNull()?.payload?.let { payload ->
                pastExamCheckins = decodeMiniFeaturePayload(payload, fallbackPastExam)
                LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
            }
            politicsDeferred.await().getOrNull()?.payload?.let { payload ->
                politicsChecklist = decodeMiniFeaturePayload(payload, fallbackPolitics)
                LearningSpaceMiniFeatureStore.savePoliticsChecklist(miniFeatureSpaceId, politicsChecklist)
            }
        }
    }

    LaunchedEffect(currentSpaceId, openTargetDateEditorSignal) {
        if (openTargetDateEditorSignal <= 0L || currentSpaceId == null) return@LaunchedEffect
        targetDateDraft = currentSpaceTargetDate.orEmpty()
        targetGoalDraft = currentSpaceGoal.orEmpty()
        showTargetDialog = true
    }

    fun onSecondaryClick(code: String) {
        when (code) {
            SecondaryFeatureArrangePlaceholder -> subPage = LearningSpaceSubPage.FeatureArrange
            SecondaryFeaturePhotoSolve -> onOpenPhoto()
            SecondaryFeatureReciteImageCheck -> onOpenRecite()
            SecondaryFeatureWrongbookQuick -> onOpenWrongBookRecommendations()
            SecondaryFeatureCommonResourceList -> subPage = LearningSpaceSubPage.ResourceList
            SecondaryFeatureCetWritingTemplates -> subPage = LearningSpaceSubPage.CetWritingTemplates
            SecondaryFeaturePostgradSchoolCard -> subPage = LearningSpaceSubPage.PostgradSchoolCard
            SecondaryFeaturePostgradPastExamCheckin -> subPage = LearningSpaceSubPage.PostgradPastExamCheckin
            SecondaryFeaturePostgradPoliticsChecklist -> subPage = LearningSpaceSubPage.PostgradPoliticsChecklist
            else -> scope.launch { snackbarHostState.showSnackbar("该功能即将开放，先体验其他功能") }
        }
    }

    suspend fun saveFeatureArrange(codes: List<String>): Result<Unit> {
        val spaceId = currentSpaceId ?: return Result.failure(IllegalStateException("当前没有激活学习空间"))
        val normalized = normalizeSecondaryFeatureCodes(codes, preset)
        val result = onUpdateWorkspaceConfig(spaceId, normalized)
        return if (result.isSuccess) {
            localSecondaryCodes = normalized
            Result.success(Unit)
        } else {
            Result.failure(result.exceptionOrNull() ?: IllegalStateException("保存失败"))
        }
    }

    fun persistMiniFeatureData(featureCode: String, payload: kotlinx.serialization.json.JsonElement) {
        val spaceId = currentSpaceId ?: return
        scope.launch {
            val result = apiClient.updateSpaceFeatureData(
                spaceId = spaceId,
                featureCode = featureCode,
                request = SpaceFeatureDataUpdateRequest(
                    userId = userId,
                    payload = payload
                )
            )
            if (result.isFailure) {
                snackbarHostState.showSnackbar(result.exceptionOrNull()?.message ?: "小功能数据保存失败")
            }
        }
    }

    fun loadCurated() {
        val spaceId = currentSpaceId ?: return
        scope.launch {
            curatedState = curatedState.copy(isLoading = true, error = null)
            val result = apiClient.getSpaceCuratedContent(spaceId = spaceId, userId = userId)
            curatedState = if (result.isSuccess) {
                val rows = result.getOrNull().orEmpty()
                if (selectedCuratedItem?.id != null && rows.none { it.id == selectedCuratedItem?.id }) {
                    selectedCuratedItem = null
                }
                CuratedUiState(items = rows)
            } else {
                CuratedUiState(error = result.exceptionOrNull()?.message ?: "加载失败")
            }
        }
    }

    fun loadSummary(forceRefresh: Boolean) {
        val spaceId = currentSpaceId ?: return
        val dayKey = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
        val cacheKey = buildSummaryCacheKey(dayKey, preset, currentPersona)
        if (!forceRefresh) {
            val cached = SummaryCacheStore.read(spaceId, cacheKey)
            if (cached != null) {
                summaryState = Result.success(cached)
                return
            }
        }
        scope.launch {
            summaryState = null
            val result = generateRecentSummary(
                userId = userId,
                preset = preset,
                currentPersona = currentPersona,
                apiClient = apiClient
            )
            if (result.isSuccess) {
                result.getOrNull()?.let { SummaryCacheStore.write(spaceId, it) }
            }
            summaryState = result
        }
    }

    LaunchedEffect(subPage, currentSpaceId, currentSpaceName) {
        when (subPage) {
            LearningSpaceSubPage.CuratedLibrary -> {
                if (curatedTitle == null) {
                    subPage = LearningSpaceSubPage.Home
                } else {
                    loadCurated()
                }
            }

            LearningSpaceSubPage.RecentSummary -> loadSummary(forceRefresh = false)
            else -> Unit
        }
    }

    val todaySummaryPreview = currentSpaceId?.let { spaceId ->
        val dayKey = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
        val cacheKey = buildSummaryCacheKey(dayKey, preset, currentPersona)
        SummaryCacheStore.read(spaceId, cacheKey)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (subPage) {
            LearningSpaceSubPage.Home -> LearningSpaceHomePage(
                currentSpaceName = currentSpaceName,
                currentSpaceDday = currentSpaceDday,
                currentSpaceGoal = currentSpaceGoal,
                currentSpaceTargetDate = currentSpaceTargetDate,
                currentPersona = currentPersona,
                todaySummaryPreview = todaySummaryPreview,
                outcomes = outcomes,
                preset = preset,
                curatedTitle = curatedTitle,
                secondaryCodes = localSecondaryCodes,
                onOpenPlan = onOpenPlan,
                onOpenWrongBook = onOpenWrongBook,
                onOpenCurated = { if (curatedTitle != null) subPage = LearningSpaceSubPage.CuratedLibrary },
                onSecondaryFeatureClick = ::onSecondaryClick,
                onOpenSummary = { subPage = LearningSpaceSubPage.RecentSummary },
                onOpenAiSettings = onOpenAiSettings,
                onOpenSpaceManage = onOpenSpaceManage
            )

            LearningSpaceSubPage.CuratedLibrary -> CuratedLibraryPage(
                title = curatedTitle ?: "资料库",
                state = curatedState,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onRefresh = ::loadCurated,
                onOpenDetail = { item ->
                    selectedCuratedItem = item
                    subPage = LearningSpaceSubPage.CuratedReader
                }
            )

            LearningSpaceSubPage.CuratedReader -> CuratedReaderPage(
                libraryTitle = curatedTitle ?: "资料库",
                item = selectedCuratedItem,
                onBack = { subPage = LearningSpaceSubPage.CuratedLibrary }
            )

            LearningSpaceSubPage.FeatureArrange -> FeatureArrangePage(
                preset = preset,
                enabledCodes = localSecondaryCodes,
                isSaving = savingArrange,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onMoveFeature = { from, to ->
                    localSecondaryCodes = moveSecondaryFeatureCode(localSecondaryCodes, from, to)
                },
                onRemoveFeature = { code ->
                    localSecondaryCodes = localSecondaryCodes.filterNot { it == code }
                },
                onAddFeature = { code ->
                    if (!localSecondaryCodes.contains(code)) {
                        localSecondaryCodes = localSecondaryCodes + code
                    }
                },
                onSave = {
                    scope.launch {
                        savingArrange = true
                        val result = saveFeatureArrange(localSecondaryCodes)
                        savingArrange = false
                        if (result.isSuccess) {
                            snackbarHostState.showSnackbar("小功能编排已保存")
                            subPage = LearningSpaceSubPage.Home
                        } else {
                            snackbarHostState.showSnackbar(result.exceptionOrNull()?.message ?: "保存失败")
                        }
                    }
                }
            )

            LearningSpaceSubPage.ResourceList -> ResourceListFeaturePage(
                items = resourceItems,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onAdd = { item ->
                    resourceItems = resourceItems + item
                    LearningSpaceMiniFeatureStore.saveResources(miniFeatureSpaceId, resourceItems)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeatureCommonResourceList,
                        payload = encodeMiniFeaturePayload(resourceItems)
                    )
                },
                onToggleReviewed = { id ->
                    resourceItems = resourceItems.map { item ->
                        if (item.id == id) item.copy(reviewed = !item.reviewed) else item
                    }
                    LearningSpaceMiniFeatureStore.saveResources(miniFeatureSpaceId, resourceItems)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeatureCommonResourceList,
                        payload = encodeMiniFeaturePayload(resourceItems)
                    )
                },
                onDelete = { id ->
                    resourceItems = resourceItems.filterNot { it.id == id }
                    LearningSpaceMiniFeatureStore.saveResources(miniFeatureSpaceId, resourceItems)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeatureCommonResourceList,
                        payload = encodeMiniFeaturePayload(resourceItems)
                    )
                }
            )

            LearningSpaceSubPage.CetWritingTemplates -> CetWritingTemplatesFeaturePage(
                items = writingTemplates,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onToggleFavorite = { id ->
                    writingTemplates = writingTemplates.map { template ->
                        if (template.id == id) template.copy(favorite = !template.favorite) else template
                    }
                    LearningSpaceMiniFeatureStore.saveWritingTemplates(miniFeatureSpaceId, writingTemplates)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeatureCetWritingTemplates,
                        payload = encodeMiniFeaturePayload(writingTemplates)
                    )
                },
                onTogglePracticed = { id ->
                    writingTemplates = writingTemplates.map { template ->
                        if (template.id == id) template.copy(practiced = !template.practiced) else template
                    }
                    LearningSpaceMiniFeatureStore.saveWritingTemplates(miniFeatureSpaceId, writingTemplates)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeatureCetWritingTemplates,
                        payload = encodeMiniFeaturePayload(writingTemplates)
                    )
                }
            )

            LearningSpaceSubPage.PostgradSchoolCard -> PostgradSchoolCardFeaturePage(
                data = schoolCardData,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onSave = { updated ->
                    schoolCardData = updated
                    LearningSpaceMiniFeatureStore.saveSchoolCard(miniFeatureSpaceId, updated)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradSchoolCard,
                        payload = encodeMiniFeaturePayload(updated)
                    )
                    scope.launch { snackbarHostState.showSnackbar("院校信息卡已保存") }
                }
            )

            LearningSpaceSubPage.PostgradPastExamCheckin -> PostgradPastExamCheckinFeaturePageEnhanced(
                items = pastExamCheckins,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onToggle = { year ->
                    pastExamCheckins = pastExamCheckins.map { item ->
                        if (item.year == year) item.copy(completed = !item.completed) else item
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                },
                onIncreaseSets = { year ->
                    pastExamCheckins = pastExamCheckins.map { item ->
                        if (item.year == year) item.copy(totalSets = item.totalSets + 1) else item
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                },
                onDecreaseSets = { year ->
                    pastExamCheckins = pastExamCheckins.map { item ->
                        if (item.year == year) item.copy(totalSets = (item.totalSets - 1).coerceAtLeast(0)) else item
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                },
                onToggleSecondRound = { year ->
                    pastExamCheckins = pastExamCheckins.map { item ->
                        if (item.year == year) item.copy(secondRoundDone = !item.secondRoundDone) else item
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                },
                onToggleWrongReview = { year ->
                    pastExamCheckins = pastExamCheckins.map { item ->
                        if (item.year == year) item.copy(wrongReviewDone = !item.wrongReviewDone) else item
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                },
                onCompleteRecentThreeYears = {
                    val latestYears = pastExamCheckins
                        .map { it.year }
                        .sortedDescending()
                        .take(3)
                        .toSet()
                    pastExamCheckins = pastExamCheckins.map { item ->
                        if (latestYears.contains(item.year)) item.copy(completed = true) else item
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                },
                onBoostOneRoundAll = {
                    pastExamCheckins = pastExamCheckins.map { item ->
                        item.copy(totalSets = item.totalSets + 1)
                    }
                    LearningSpaceMiniFeatureStore.savePastExamCheckins(miniFeatureSpaceId, pastExamCheckins)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPastExamCheckin,
                        payload = encodeMiniFeaturePayload(pastExamCheckins)
                    )
                }
            )

            LearningSpaceSubPage.PostgradPoliticsChecklist -> PostgradPoliticsChecklistFeaturePage(
                items = politicsChecklist,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onToggle = { id ->
                    politicsChecklist = politicsChecklist.map { item ->
                        if (item.id == id) item.copy(completed = !item.completed) else item
                    }
                    LearningSpaceMiniFeatureStore.savePoliticsChecklist(miniFeatureSpaceId, politicsChecklist)
                    persistMiniFeatureData(
                        featureCode = SecondaryFeaturePostgradPoliticsChecklist,
                        payload = encodeMiniFeaturePayload(politicsChecklist)
                    )
                },
                onOpenTopic = { topic ->
                    selectedPoliticsTopicId = topic.id
                    subPage = LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail
                }
            )

            LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail -> {
                val topicId = selectedPoliticsTopicId
                val topic = politicsChecklist.firstOrNull { it.id == topicId }
                if (topic == null) {
                    LaunchedEffect(subPage, politicsChecklist) {
                        subPage = LearningSpaceSubPage.PostgradPoliticsChecklist
                    }
                } else {
                    PostgradPoliticsKnowledgeDetailPage(
                        topic = topic,
                        onBack = { subPage = LearningSpaceSubPage.PostgradPoliticsChecklist },
                        onToggleDone = {
                            politicsChecklist = politicsChecklist.map { item ->
                                if (item.id == topic.id) item.copy(completed = !item.completed) else item
                            }
                            LearningSpaceMiniFeatureStore.savePoliticsChecklist(miniFeatureSpaceId, politicsChecklist)
                            persistMiniFeatureData(
                                featureCode = SecondaryFeaturePostgradPoliticsChecklist,
                                payload = encodeMiniFeaturePayload(politicsChecklist)
                            )
                        }
                    )
                }
            }

            LearningSpaceSubPage.RecentSummary -> RecentLearningSummaryPage(
                preset = preset,
                persona = currentPersona,
                result = summaryState,
                onBack = { subPage = LearningSpaceSubPage.Home },
                onRefresh = { loadSummary(forceRefresh = true) }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = LearningUiStyle.pageBottomSafePadding + 8.dp)
        )
    }

    if (showTargetDialog) {
        AlertDialog(
            onDismissRequest = { if (!savingTarget) showTargetDialog = false },
            title = { Text("设置目标日") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = targetGoalDraft,
                        onValueChange = { targetGoalDraft = it },
                        singleLine = true,
                        enabled = !savingTarget,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：数学提到 95 分") }
                    )
                    OutlinedTextField(
                        value = targetDateDraft,
                        onValueChange = { targetDateDraft = it },
                        singleLine = true,
                        enabled = !savingTarget,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：2026-12-20") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (savingTarget) return@TextButton
                        val normalizedGoal = targetGoalDraft.trim()
                        val normalizedDate = targetDateDraft.trim().ifBlank { null }
                        if (normalizedDate != null && normalizedGoal.isBlank()) {
                            scope.launch { snackbarHostState.showSnackbar("设置目标日时请先填写目标") }
                            return@TextButton
                        }
                        savingTarget = true
                        scope.launch {
                            val result = onUpdateTargetPlan(normalizedGoal, normalizedDate)
                            savingTarget = false
                            if (result.isSuccess) {
                                showTargetDialog = false
                                snackbarHostState.showSnackbar("目标日已更新")
                            } else {
                                snackbarHostState.showSnackbar(result.exceptionOrNull()?.message ?: "更新失败")
                            }
                        }
                    },
                    enabled = !savingTarget
                ) { Text(if (savingTarget) "保存中..." else "保存") }
            },
            dismissButton = {
                TextButton(onClick = { showTargetDialog = false }, enabled = !savingTarget) { Text("取消") }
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

        if (false) item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSummary),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f))
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("近期学习总结", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("默认 7 天，进入页面自动生成；优先显示当天缓存，可手动刷新。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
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
            item { Text(category, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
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
    item: SpaceCuratedContentItem?,
    onBack: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { HeaderBar(item?.title ?: "$libraryTitle · 阅读", onBack, "目录", onBack) }
        if (item == null) {
            item { HintCard("未找到资料内容，请返回列表重试。") }
        } else {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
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

@Composable
private fun HeaderBar(
    title: String,
    onBack: () -> Unit,
    actionText: String,
    onAction: () -> Unit,
    actionEnabled: Boolean = true
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            TextButton(onClick = onAction, enabled = actionEnabled) { Text(actionText) }
        }
    }
}

@Composable
private fun FeatureCard(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SmallFeatureCard(iconKey: String?, title: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .size(width = 82.dp, height = 82.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (iconKey == null) {
                Text("+", style = MaterialTheme.typography.titleMedium)
            } else {
                Icon(
                    painter = painterResource(featureIconDrawable(iconKey)),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MetricCard(modifier: Modifier, title: String, value: String, subtitle: String) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun HintCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ConclusionBlock(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ConclusionActionBlock(title: String, actions: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        actions.forEach { action ->
            Text("• $action", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ArrangeFeatureCard(
    iconKey: String,
    title: String,
    subtitle: String,
    showLeft: Boolean,
    showRight: Boolean,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onPrimary: () -> Unit,
    primaryText: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    painter = painterResource(featureIconDrawable(iconKey)),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPrimary, modifier = Modifier.weight(1f)) { Text(primaryText) }
                if (showLeft) OutlinedButton(onClick = onMoveLeft) { Text("←") }
                if (showRight) OutlinedButton(onClick = onMoveRight) { Text("→") }
            }
        }
    }
}

private val SummaryPhotoColor = Color(0xFF4C8DFF)
private val SummaryReciteColor = Color(0xFF2FAE7E)
private val SummaryTaskColor = Color(0xFF6F89D9)

@Composable
private fun SummaryTreeBarChart(totals: List<SummaryMetricTotal>) {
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

private data class SummaryLineSeries(
    val label: String,
    val color: Color,
    val values: List<Int>
)

@Composable
private fun SummaryTrendLineChart(dailyMetrics: List<SummaryV1DailyMetric>) {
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

private fun featureIconDrawable(iconKey: String): DrawableResource {
    return when (iconKey) {
        "assistant" -> Res.drawable.ic_feature_assistant
        "photo" -> Res.drawable.ic_feature_photo
        "mic" -> Res.drawable.ic_feature_mic
        "checklist" -> Res.drawable.ic_feature_checklist
        "progress" -> Res.drawable.ic_feature_progress
        "school" -> Res.drawable.ic_feature_school
        "bookmark" -> Res.drawable.ic_feature_bookmark
        "vocab" -> Res.drawable.ic_feature_vocab
        "timer" -> Res.drawable.ic_feature_timer
        "template" -> Res.drawable.ic_feature_template
        "reading" -> Res.drawable.ic_feature_reading
        "pomodoro" -> Res.drawable.ic_feature_pomodoro
        "calendar" -> Res.drawable.ic_feature_calendar
        "resource" -> Res.drawable.ic_feature_resource
        else -> Res.drawable.ic_tab_home
    }
}

private fun normalizeCuratedContentForDisplay(raw: String): String {
    return raw
        .replace("\\r\\n", "\n")
        .replace("\\n", "\n")
        .replace("/n", "\n")
        .replace("\r\n", "\n")
        .trim()
}

private suspend fun loadLearningOutcomes(userId: Long, apiClient: EduApiClient): LearningOutcomesUiState = coroutineScope {
    if (userId <= 0L) return@coroutineScope LearningOutcomesUiState(notice = "当前为演示模式")

    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val weekStart = planRouteStartOfWeek(today)
    val sevenDaysAgo = today.plus(-6, DateTimeUnit.DAY)

    val weekPlansDeferred = async { apiClient.getWeekPlans(userId = userId, weekStart = weekStart.toString()) }
    val weeklyReportDeferred = async { apiClient.getWeeklyReport(userId = userId) }
    val wrongBookDeferred = async { apiClient.getWrongBook(userId = userId) }

    val plans = weekPlansDeferred.await().getOrNull()?.tasks ?: emptyList()
    val weeklyReport = weeklyReportDeferred.await().getOrNull()
    val wrongBook = wrongBookDeferred.await().getOrNull() ?: emptyList()

    LearningOutcomesUiState(
        isLoading = false,
        planCompletionRate = calculatePlanCompletionRate(plans),
        wrongbookConqueredCount = calculateConqueredWrongbookCount(wrongBook, sevenDaysAgo, today),
        reciteReachRate = calculateReciteReachRate(weeklyReport),
        notice = "数据口径：近7天"
    )
}

private fun recentSevenDays(today: LocalDate): List<LocalDate> {
    return (6 downTo 0).map { offset ->
        today.plus(-offset, DateTimeUnit.DAY)
    }
}

internal fun parseSummarySourceDate(raw: String): LocalDate? {
    val text = raw.trim()
    if (text.isBlank()) return null
    val dateText = if (text.length >= 10) text.substring(0, 10) else text
    return parseIsoDate(dateText)
}

private suspend fun loadRecentWindowPlans(
    userId: Long,
    today: LocalDate,
    apiClient: EduApiClient
): List<StudyPlanItem> = coroutineScope {
    val currentWeekStart = planRouteStartOfWeek(today)
    val previousWeekStart = currentWeekStart.plus(-7, DateTimeUnit.DAY)
    val currentWeekDeferred = async { apiClient.getWeekPlans(userId, currentWeekStart.toString()) }
    val previousWeekDeferred = async { apiClient.getWeekPlans(userId, previousWeekStart.toString()) }

    val currentTasks = currentWeekDeferred.await().getOrNull()?.tasks.orEmpty()
    val previousTasks = previousWeekDeferred.await().getOrNull()?.tasks.orEmpty()
    (currentTasks + previousTasks).distinctBy { it.id }
}

internal fun buildV1SummaryDailyMetrics(
    days: List<LocalDate>,
    wrongBook: List<WrongBookItem>,
    weeklyReport: WeeklyReport?,
    plans: List<StudyPlanItem>
): List<SummaryV1DailyMetric> {
    val daySet = days.toSet()
    val wrongBookByDay = wrongBook
        .asSequence()
        .mapNotNull { item -> parseSummarySourceDate(item.updatedAt) }
        .filter { it in daySet }
        .groupingBy { it }
        .eachCount()
    val reciteByDay = weeklyReport
        ?.dailyStats
        .orEmpty()
        .asSequence()
        .mapNotNull { stat ->
            parseSummarySourceDate(stat.date)?.let { date -> date to stat.recites }
        }
        .filter { (date, _) -> date in daySet }
        .groupBy(keySelector = { it.first }, valueTransform = { it.second })
        .mapValues { (_, values) -> values.sum() }
    val completedTaskByDay = plans
        .asSequence()
        .filter { plan -> isCompletedPlanStatus(plan.status) }
        .mapNotNull { plan ->
            val startDate = parseSummarySourceDate(plan.startDate)
            val endDate = parseSummarySourceDate(plan.endDate)
            if (plan.isLongTerm) {
                endDate ?: startDate
            } else {
                startDate ?: endDate
            }
        }
        .filter { it in daySet }
        .groupingBy { it }
        .eachCount()

    return days.map { day ->
        SummaryV1DailyMetric(
            date = day,
            photoWrongbookAddedCount = wrongBookByDay[day] ?: 0,
            reciteCount = reciteByDay[day] ?: 0,
            completedTaskCount = completedTaskByDay[day] ?: 0
        )
    }
}

private fun buildSummaryMetricTotals(dailyMetrics: List<SummaryV1DailyMetric>): List<SummaryMetricTotal> {
    val photoTotal = dailyMetrics.sumOf { it.photoWrongbookAddedCount }
    val reciteTotal = dailyMetrics.sumOf { it.reciteCount }
    val taskTotal = dailyMetrics.sumOf { it.completedTaskCount }
    return listOf(
        SummaryMetricTotal(label = "拍题数", value = photoTotal),
        SummaryMetricTotal(label = "背诵数", value = reciteTotal),
        SummaryMetricTotal(label = "完成任务数", value = taskTotal)
    )
}

private suspend fun generateRecentSummary(
    userId: Long,
    preset: LearningSpacePreset,
    currentPersona: SpaceAssistantPersona?,
    apiClient: EduApiClient
): Result<RecentSummaryUi> = runCatching {
    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    val today = now.date
    val days = recentSevenDays(today)
    val plans = loadRecentWindowPlans(userId = userId, today = today, apiClient = apiClient)
    val wrongBook = apiClient.getWrongBook(userId).getOrNull() ?: emptyList()
    val report = apiClient.getWeeklyReport(userId).getOrNull()
    val dailyMetrics = buildV1SummaryDailyMetrics(
        days = days,
        wrongBook = wrongBook,
        weeklyReport = report,
        plans = plans
    )
    val metricTotals = buildSummaryMetricTotals(dailyMetrics)
    val photoCount = metricTotals.firstOrNull { it.label == "拍题数" }?.value ?: 0
    val reciteCount = metricTotals.firstOrNull { it.label == "背诵数" }?.value ?: 0
    val completedTaskCount = metricTotals.firstOrNull { it.label == "完成任务数" }?.value ?: 0
    val template = summaryTemplateMeta(preset)
    val assistantName = currentPersona?.assistantName?.trim().orEmpty().ifBlank { "专属AI" }
    val personaPrompt = currentPersona?.assistantBio?.trim().orEmpty().ifBlank {
        "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }
    val customAiRemark = generateCustomAiRemark(
        userId = userId,
        assistantName = assistantName,
        assistantBio = personaPrompt,
        photoCount = photoCount,
        reciteCount = reciteCount,
        completedTaskCount = completedTaskCount,
        apiClient = apiClient
    )
    val conclusion = generateSummaryConclusion(
        userId = userId,
        preset = preset,
        template = template,
        personaPrompt = personaPrompt,
        completedTaskCount = completedTaskCount,
        photoCount = photoCount,
        reciteCount = reciteCount,
        apiClient = apiClient
    )
    val cacheKey = buildSummaryCacheKey(today.toString(), preset, currentPersona)
    val generatedAt = "${today} ${now.hour.toString().padStart(2, '0')}:${now.minute.toString().padStart(2, '0')}"

    RecentSummaryUi(
        dayKey = today.toString(),
        cacheKey = cacheKey,
        generatedAt = generatedAt,
        overview = "基于你的专属AI设定：$personaPrompt 近7天拍题 $photoCount 次（按错题新增）、背诵 $reciteCount 次、完成任务 $completedTaskCount 条。",
        metricTotals = metricTotals,
        dailyMetrics = dailyMetrics,
        customAiRemark = customAiRemark,
        conclusion = conclusion
    )
}

private fun summaryTemplateMeta(preset: LearningSpacePreset): SummaryTemplateMeta {
    return when (preset) {
        LearningSpacePreset.Postgrad -> SummaryTemplateMeta(
            highlightTitle = "学习亮点",
            riskTitle = "风险预警",
            actionTitle = "明日行动（上岸向）",
            promptHint = "考研冲刺，上岸导向，强调政治/英语/专业课统筹推进。"
        )

        LearningSpacePreset.Cet -> SummaryTemplateMeta(
            highlightTitle = "学习亮点",
            riskTitle = "风险预警",
            actionTitle = "明日行动（提分向）",
            promptHint = "四六级冲刺，提分导向，强调词汇/听力/阅读/写作配比。"
        )

        LearningSpacePreset.Custom -> SummaryTemplateMeta(
            highlightTitle = "学习亮点",
            riskTitle = "风险预警",
            actionTitle = "明日行动（通用）",
            promptHint = "通用学习空间，强调任务闭环和节奏稳定。"
        )
    }
}

private fun buildSummaryCacheKey(
    dayKey: String,
    preset: LearningSpacePreset,
    persona: SpaceAssistantPersona?
): String {
    val personaFingerprint = buildString {
        append(persona?.assistantName?.trim().orEmpty())
        append("|")
        append(persona?.assistantBio?.trim().orEmpty())
    }.hashCode()
    return "$dayKey|${preset.name}|$personaFingerprint"
}

private suspend fun generateSummaryConclusion(
    userId: Long,
    preset: LearningSpacePreset,
    template: SummaryTemplateMeta,
    personaPrompt: String,
    completedTaskCount: Int,
    photoCount: Int,
    reciteCount: Int,
    apiClient: EduApiClient
): SummaryConclusion {
    val fallback = fallbackSummaryConclusion(
        preset = preset,
        completedTaskCount = completedTaskCount,
        photoCount = photoCount,
        reciteCount = reciteCount
    )
    if (userId <= 0L) return fallback

    val prompt = buildString {
        appendLine("你是学习总结助手。请严格输出 JSON，不要 Markdown，不要代码块。")
        appendLine("输出格式：{\"highlight\":\"...\",\"risk\":\"...\",\"actions\":[\"...\",\"...\",\"...\"]}")
        appendLine("场景模板：${template.promptHint}")
        appendLine("数据：近7天拍题数（按错题新增）$photoCount，背诵数 $reciteCount，完成任务数 $completedTaskCount（按状态近似）")
        appendLine("专属AI设定：$personaPrompt")
        appendLine("要求：")
        appendLine("1) highlight/risk 各 1 句，20-60字。")
        appendLine("2) actions 必须返回 3 条，每条 12-36字。")
        appendLine("3) 语言务实、可执行，避免空话。")
    }

    val response = apiClient.assistantChat(
        AssistantChatRequest(
            userId = userId,
            message = prompt,
            scene = "learning_summary",
            persistHistory = false,
            useStoredHistory = false
        )
    ).getOrNull()?.reply.orEmpty()

    if (response.isBlank()) return fallback
    val parsed = parseSummaryConclusionFromReply(response)
    return parsed ?: fallback
}

private suspend fun generateCustomAiRemark(
    userId: Long,
    assistantName: String,
    assistantBio: String,
    photoCount: Int,
    reciteCount: Int,
    completedTaskCount: Int,
    apiClient: EduApiClient
): String {
    val fallback = fallbackCustomAiRemark(
        assistantName = assistantName,
        photoCount = photoCount,
        reciteCount = reciteCount,
        completedTaskCount = completedTaskCount
    )
    if (userId <= 0L) return fallback

    val prompt = buildString {
        appendLine("你要扮演一个由用户自定义的人设AI，并只输出一段评语。")
        appendLine("请输出纯文字，不要Markdown，不要列表，不要JSON。")
        appendLine("AI名称：$assistantName")
        appendLine("人物简介：$assistantBio")
        appendLine("近7天学习数据：拍题（按错题新增）$photoCount，背诵$reciteCount，完成任务$completedTaskCount")
        appendLine("要求：")
        appendLine("1) 长度40-100字。")
        appendLine("2) 语气要体现该AI的人设。")
        appendLine("3) 必须给出一条明天可执行的建议。")
    }

    val reply = apiClient.assistantChat(
        AssistantChatRequest(
            userId = userId,
            message = prompt,
            scene = "learning_remark",
            persistHistory = false,
            useStoredHistory = false
        )
    ).getOrNull()?.reply.orEmpty()

    return sanitizePlainTextRemark(reply).ifBlank { fallback }
}

private fun sanitizePlainTextRemark(reply: String): String {
    if (reply.isBlank()) return ""
    return reply
        .replace("```", " ")
        .replace("\r", " ")
        .lineSequence()
        .map { line ->
            line.trim()
                .replace(Regex("^[-*•]+\\s*"), "")
                .replace(Regex("^\\d+\\.\\s*"), "")
        }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .joinToString(separator = " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

private fun fallbackCustomAiRemark(
    assistantName: String,
    photoCount: Int,
    reciteCount: Int,
    completedTaskCount: Int
): String {
    return "$assistantName 观察到你近7天拍题${photoCount}次、背诵${reciteCount}次、完成任务${completedTaskCount}项。明天先完成最关键的1项任务，再安排一轮错题回看。"
}

private fun parseSummaryConclusionFromReply(reply: String): SummaryConclusion? {
    val jsonText = extractFirstJsonObject(reply) ?: return null
    val jsonObject = runCatching {
        Json.parseToJsonElement(jsonText).jsonObject
    }.getOrNull() ?: return null

    val highlight = jsonObject["highlight"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    val risk = jsonObject["risk"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    val actions = jsonObject["actions"]
        ?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
        ?.filter { it.isNotBlank() }
        .orEmpty()
        .take(3)

    if (highlight.isBlank() || risk.isBlank() || actions.size < 3) return null
    return SummaryConclusion(
        highlight = highlight,
        risk = risk,
        nextActions = actions
    )
}

private fun extractFirstJsonObject(text: String): String? {
    val start = text.indexOf('{')
    if (start < 0) return null
    var depth = 0
    for (index in start until text.length) {
        when (text[index]) {
            '{' -> depth += 1
            '}' -> {
                depth -= 1
                if (depth == 0) return text.substring(start, index + 1)
            }
        }
    }
    return null
}

private fun fallbackSummaryConclusion(
    preset: LearningSpacePreset,
    completedTaskCount: Int,
    photoCount: Int,
    reciteCount: Int
): SummaryConclusion {
    return when (preset) {
        LearningSpacePreset.Postgrad -> SummaryConclusion(
            highlight = "近7天拍题 $photoCount 次、背诵 $reciteCount 次、完成任务 $completedTaskCount 条，学习推进正在形成节奏。",
            risk = "V1 统计中，拍题和任务按近似口径归档，需避免因数据颗粒度不足导致判断偏差。",
            nextActions = listOf(
                "明天先完成1个核心科目主任务，再做1次错题回看。",
                "背诵训练安排在固定时段，至少完成1轮连续训练。",
                "晚间复盘当天完成任务数，提前排好次日优先级。"
            )
        )

        LearningSpacePreset.Cet -> SummaryConclusion(
            highlight = "近7天拍题 $photoCount 次、背诵 $reciteCount 次、完成任务 $completedTaskCount 条，提分动作已形成连续性。",
            risk = "V1 统计口径下任务与拍题为近似值，仍需结合当天学习内容做人工复核。",
            nextActions = listOf(
                "词汇任务与阅读训练配对执行，先词后篇章。",
                "安排一段精听计时训练，完成后记录薄弱点。",
                "把当日完成任务拆成两段执行，保证收尾可验收。"
            )
        )

        LearningSpacePreset.Custom -> SummaryConclusion(
            highlight = "近7天拍题 $photoCount 次、背诵 $reciteCount 次、完成任务 $completedTaskCount 条，学习闭环正在建立。",
            risk = "V1 里拍题与任务按近似口径统计，趋势可用但不代表精确行为日志。",
            nextActions = listOf(
                "明天优先完成最关键的1项任务，再处理次级任务。",
                "把错题复盘拆成短时段执行，避免集中拖延。",
                "收尾前做5分钟复盘，明确次日第一件事。"
            )
        )
    }
}

private val miniFeaturePayloadJson = Json { ignoreUnknownKeys = true }

private inline fun <reified T> decodeMiniFeaturePayload(
    payload: kotlinx.serialization.json.JsonElement,
    fallback: T
): T {
    return runCatching {
        miniFeaturePayloadJson.decodeFromJsonElement<T>(payload)
    }.getOrDefault(fallback)
}

private inline fun <reified T> encodeMiniFeaturePayload(value: T): kotlinx.serialization.json.JsonElement {
    return miniFeaturePayloadJson.encodeToJsonElement(value)
}

private fun calculatePlanCompletionRate(plans: List<StudyPlanItem>): String {
    if (plans.isEmpty()) return "--"
    val completed = plans.count { it.status.trim().uppercase() in setOf("DONE", "COMPLETED", "FINISHED") }
    return "${(completed.toDouble() / plans.size.toDouble() * 100.0).roundToInt()}%"
}

private fun calculateConqueredWrongbookCount(wrongBook: List<WrongBookItem>, startDate: LocalDate, endDate: LocalDate): Int {
    return wrongBook.count { item ->
        val date = parseSummarySourceDate(item.updatedAt)
        date != null && date >= startDate && date <= endDate && (item.priority <= 2 || item.errorCount <= 1)
    }
}

private fun calculateReciteReachRate(report: WeeklyReport?): String {
    val safe = report ?: return "--"
    if (safe.totalRecites <= 0) return "--"
    return "${safe.avgReciteAccuracy.roundToInt()}%"
}
