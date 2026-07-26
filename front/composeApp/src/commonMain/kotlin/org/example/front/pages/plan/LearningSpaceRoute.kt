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

internal data class SummaryConclusion(
    val highlight: String,
    val risk: String,
    val nextActions: List<String>
)

internal data class SummaryNarrativeFacts(
    val photoCount: Int,
    val reciteCount: Int,
    val completedTaskCount: Int,
    val activeDayCount: Int,
    val quietDayCount: Int,
    val busiestDate: LocalDate?,
    val busiestTotalCount: Int,
    val dominantMetricLabel: String,
    val dominantMetricCount: Int,
    val reciteWeak: Boolean,
    val taskWeak: Boolean,
    val photoHeavy: Boolean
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

    fun clear() {
        cache.clear()
    }
}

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

internal fun buildSummaryNarrativeFacts(
    dailyMetrics: List<SummaryV1DailyMetric>,
    photoCount: Int,
    reciteCount: Int,
    completedTaskCount: Int
): SummaryNarrativeFacts {
    val activeDays = dailyMetrics.count {
        it.photoWrongbookAddedCount + it.reciteCount + it.completedTaskCount > 0
    }
    val quietDays = dailyMetrics.size - activeDays
    val busiest = dailyMetrics.maxByOrNull {
        it.photoWrongbookAddedCount + it.reciteCount + it.completedTaskCount
    }
    val metricCandidates = listOf(
        "拍题纠错" to photoCount,
        "背诵练习" to reciteCount,
        "任务收口" to completedTaskCount
    )
    val dominant = metricCandidates.maxByOrNull { it.second } ?: ("任务收口" to 0)
    val zeroReciteDays = dailyMetrics.count { it.reciteCount <= 0 }
    val zeroTaskDays = dailyMetrics.count { it.completedTaskCount <= 0 }

    return SummaryNarrativeFacts(
        photoCount = photoCount,
        reciteCount = reciteCount,
        completedTaskCount = completedTaskCount,
        activeDayCount = activeDays,
        quietDayCount = quietDays,
        busiestDate = busiest?.date,
        busiestTotalCount = busiest?.let { it.photoWrongbookAddedCount + it.reciteCount + it.completedTaskCount } ?: 0,
        dominantMetricLabel = dominant.first,
        dominantMetricCount = dominant.second,
        reciteWeak = reciteCount <= 1 || zeroReciteDays >= 5,
        taskWeak = completedTaskCount <= 2 || zeroTaskDays >= 4,
        photoHeavy = photoCount >= 4 && photoCount >= reciteCount * 2 && photoCount >= completedTaskCount * 2
    )
}

internal fun buildRuleBasedSummaryConclusion(
    preset: LearningSpacePreset,
    facts: SummaryNarrativeFacts
): SummaryConclusion {
    val busiestDayText = facts.busiestDate?.let { "${it.month.ordinal + 1}-${it.day}" } ?: "本周中段"
    val highlight = buildString {
        append("近7天你有")
        append(facts.activeDayCount)
        append("天留下了有效学习记录，主要精力压在")
        append(facts.dominantMetricLabel)
        append("，累计")
        append(facts.dominantMetricCount)
        append("次。")
        if (facts.busiestTotalCount > 0) {
            append("其中 ")
            append(busiestDayText)
            append(" 的学习动作最集中，说明这段时间推进是能拉起来的。")
        }
    }

    val risk = when {
        facts.reciteWeak && facts.taskWeak ->
            "当前短板不在“做得少”，而在收口偏弱。背诵只有${facts.reciteCount}次、完成任务${facts.completedTaskCount}项，拍题后的知识回收和当天任务闭环还不够稳。"
        facts.photoHeavy ->
            "这周明显偏向拍题纠错，但背诵和任务收尾没有同步跟上。若继续只做输入不做回收，错题会越积越多，学习报告看上去热闹，实际沉淀会偏薄。"
        facts.reciteWeak ->
            "这周背诵练习偏少，仅有${facts.reciteCount}次。对需要记忆和口述输出的内容而言，当前节奏更像“看过了”，还没有进入“能说出来、能复现”的状态。"
        facts.taskWeak ->
            "任务完成数只有${facts.completedTaskCount}项，说明你本周的主要问题不是不会做，而是当天任务没有稳定收口。计划如果只挂在列表里，后面会越来越挤。"
        facts.quietDayCount >= 3 ->
            "近7天里有${facts.quietDayCount}天空档较明显，节奏起伏偏大。只要中间断得久，前面做过的题和背过的内容都会出现回落。"
        else ->
            "整体节奏已经起来了，但还需要继续把重点动作固定在每天可执行的时间段里，避免学习状态受当天情绪和临时任务影响。"
    }

    val actions = when (preset) {
        LearningSpacePreset.Postgrad -> listOf(
            if (facts.reciteWeak) "明天先安排1次20分钟政治或英语口述背诵，先把输出链路补上。" else "明天先用20分钟复述今天最容易卡壳的知识点，保证记忆不过夜。",
            if (facts.photoCount > 0) "拍题后只保留1组高频错题，补一句错因和一条二刷条件，不再只看答案。" else "明天补1组定向练习，并在做完后立刻记录错因。",
            if (facts.taskWeak) "把明天任务压缩成2项主任务，晚间只检查是否闭环，不再继续外扩。" else "把明天主任务拆成上午推进、晚间回看两段，保证当天就能收口。"
        )

        LearningSpacePreset.Cet -> listOf(
            if (facts.reciteWeak) "明天先做1段写作模板或翻译表达口述，把背诵从“看懂”拉到“说出”。" else "明天保留1次短时背诵输出，避免表达素材只看不练。",
            if (facts.photoHeavy) "错题回看只抓1类高频题型，做完马上写下触发词和解题判断，不再泛复盘。" else "明天围绕1类错题题型做定向复练，训练后当场核对错误来源。",
            if (facts.taskWeak) "任务列表只留阅读、背诵两项主线，晚上必须完成收尾再新增内容。" else "把阅读和写作安排成前后衔接的两段，减少中间切换损耗。"
        )

        LearningSpacePreset.Custom -> listOf(
            if (facts.taskWeak) "明天只保留2项最关键任务，优先保证完成，不再继续堆新目标。" else "明天先完成主线任务，再处理补充项，保持节奏稳定。",
            if (facts.photoCount > 0) "把今天新增错题里最典型的1题做二刷，并补一条错因记录。" else "明天补1次带复盘的练习，做完后立刻记录问题点。",
            if (facts.reciteWeak) "补1段5到10分钟的口述复现，让输入内容真正转成输出。" else "晚间留5分钟做复述或简短总结，帮助当天内容落地。"
        )
    }

    return SummaryConclusion(
        highlight = highlight,
        risk = risk,
        nextActions = actions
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
    val facts = buildSummaryNarrativeFacts(
        dailyMetrics = dailyMetrics,
        photoCount = photoCount,
        reciteCount = reciteCount,
        completedTaskCount = completedTaskCount
    )
    val template = summaryTemplateMeta(preset)
    val assistantName = currentPersona?.assistantName?.trim().orEmpty().ifBlank { "专属AI" }
    val personaPrompt = currentPersona?.assistantBio?.trim().orEmpty().ifBlank {
        "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }
    val conclusion = generateSummaryConclusion(
        userId = userId,
        preset = preset,
        template = template,
        personaPrompt = personaPrompt,
        facts = facts,
        apiClient = apiClient
    )
    val customAiRemark = generateCustomAiRemark(
        userId = userId,
        assistantName = assistantName,
        assistantBio = personaPrompt,
        facts = facts,
        conclusion = conclusion,
        apiClient = apiClient
    )
    val cacheKey = buildSummaryCacheKey(today.toString(), preset, currentPersona)
    val generatedAt = "${today} ${now.hour.toString().padStart(2, '0')}:${now.minute.toString().padStart(2, '0')}"
    val overview = buildString {
        append("近7天累计拍题 ")
        append(photoCount)
        append(" 次、背诵 ")
        append(reciteCount)
        append(" 次、完成任务 ")
        append(completedTaskCount)
        append(" 项。")
        if (facts.busiestTotalCount > 0) {
            append(" ")
            append(facts.busiestDate?.let { "${it.month.ordinal + 1}-${it.day}" } ?: "本周中段")
            append(" 是动作最集中的一天，当前主线更偏向")
            append(facts.dominantMetricLabel)
            append("。")
        }
    }

    RecentSummaryUi(
        dayKey = today.toString(),
        cacheKey = cacheKey,
        generatedAt = generatedAt,
        overview = overview,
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
    facts: SummaryNarrativeFacts,
    apiClient: EduApiClient
): SummaryConclusion {
    val fallback = fallbackSummaryConclusion(
        preset = preset,
        facts = facts
    )
    if (userId <= 0L) return fallback

    val prompt = buildString {
        appendLine("你是学习总结润色助手。请严格输出 JSON，不要 Markdown，不要代码块。")
        appendLine("输出格式：{\"highlight\":\"...\",\"risk\":\"...\",\"actions\":[\"...\",\"...\",\"...\"]}")
        appendLine("你的任务不是重新分析数据，而是只基于给定草稿做润色。")
        appendLine("禁止新增任何未提供的数字、日期、趋势判断和结论。")
        appendLine("场景模板：${template.promptHint}")
        appendLine("专属AI设定：$personaPrompt")
        appendLine("已知数据：拍题${facts.photoCount}次，背诵${facts.reciteCount}次，完成任务${facts.completedTaskCount}项，活跃天数${facts.activeDayCount}天，空档天数${facts.quietDayCount}天，动作最集中的一天是${facts.busiestDate?.let { "${it.month.ordinal + 1}-${it.day}" } ?: "本周中段"}。")
        appendLine("草稿 highlight：${fallback.highlight}")
        appendLine("草稿 risk：${fallback.risk}")
        appendLine("草稿 actions：${fallback.nextActions.joinToString("；")}")
        appendLine("要求：")
        appendLine("1) highlight/risk 各 1 句，20-60字。")
        appendLine("2) actions 必须返回 3 条，每条 12-36字。")
        appendLine("3) 语言务实、可执行，避免“继续加油、保持状态、稳步提升”这类空话。")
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
    facts: SummaryNarrativeFacts,
    conclusion: SummaryConclusion,
    apiClient: EduApiClient
): String {
    val fallback = fallbackCustomAiRemark(
        assistantName = assistantName,
        facts = facts,
        conclusion = conclusion
    )
    if (userId <= 0L) return fallback

    val prompt = buildString {
        appendLine("你要扮演用户自定义的专属AI，并只输出一段评语。")
        appendLine("请输出纯文字，不要Markdown，不要列表，不要JSON。")
        appendLine("AI名称：$assistantName")
        appendLine("人物简介：$assistantBio")
        appendLine("已知数据：拍题${facts.photoCount}次，背诵${facts.reciteCount}次，完成任务${facts.completedTaskCount}项，活跃${facts.activeDayCount}天，空档${facts.quietDayCount}天，主线偏向${facts.dominantMetricLabel}。")
        appendLine("本周结论：${conclusion.highlight}")
        appendLine("明日动作建议：${conclusion.nextActions.firstOrNull().orEmpty()}")
        appendLine("要求：")
        appendLine("1) 长度50-90字，只写一段。")
        appendLine("2) 必须包含1个基于数据的本周判断和1个明天可执行的建议。")
        appendLine("3) 语气体现该AI的人设，但不得虚构数据，不得出现“继续加油、保持状态、稳步提升、再接再厉”等空泛表达。")
        appendLine("4) 不要提到“助学团”。")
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
    facts: SummaryNarrativeFacts,
    conclusion: SummaryConclusion
): String {
    val firstAction = conclusion.nextActions.firstOrNull().orEmpty()
    val weeklyJudgement = when {
        facts.reciteWeak && facts.taskWeak ->
            "这周你的主要问题不在投入不够，而在背诵输出和任务收口都偏弱。"
        facts.photoHeavy ->
            "这周你把精力更多压在了拍题纠错上，但回收动作还没有完全接上。"
        facts.quietDayCount >= 3 ->
            "这周节奏起伏比较明显，空档天一多，前面推进过的内容就容易松掉。"
        else ->
            "这周整体推进是连贯的，说明你已经摸到适合自己的节奏了。"
    }
    return "$assistantName 看下来，$weeklyJudgement 明天先按这条执行：$firstAction"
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
    facts: SummaryNarrativeFacts
): SummaryConclusion {
    return buildRuleBasedSummaryConclusion(
        preset = preset,
        facts = facts
    )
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
