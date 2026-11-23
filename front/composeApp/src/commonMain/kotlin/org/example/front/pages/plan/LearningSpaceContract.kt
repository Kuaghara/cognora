package org.example.front.pages.plan

import kotlinx.datetime.LocalDate
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.pages.common.stream.StreamSessionState

internal enum class LearningSpaceSubPage {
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

internal data class LearningOutcomesUiState(
    val isLoading: Boolean = false,
    val planCompletionRate: String = "--",
    val wrongbookConqueredCount: Int = 0,
    val reciteReachRate: String = "--",
    val notice: String? = null
)

internal data class CuratedUiState(
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val items: List<SpaceCuratedContentItem> = emptyList(),
    val page: Int = 0,
    val size: Int = 20,
    val total: Int = 0,
    val hasNext: Boolean = false,
    val error: String? = null
)

internal data class RecentSummaryUi(
    val dayKey: String,
    val cacheKey: String,
    val generatedAt: String,
    val overview: String,
    val metricTotals: List<SummaryMetricTotal>,
    val dailyMetrics: List<SummaryV1DailyMetric>,
    val customAiRemark: String,
    val conclusion: SummaryConclusion
)

internal object SummaryCacheStore {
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

internal data class LearningSpaceReaderUiState(
    val item: SpaceCuratedContentItem? = null,
    val selectedText: String = "",
    val selectionStart: Int = -1,
    val selectionEnd: Int = -1,
    val contextBefore: String = "",
    val contextAfter: String = "",
    val anchor: String? = null,
    val quickSessionId: String = "",
    val showQuickAi: Boolean = false,
    val question: String = "",
    val answer: String = "",
    val isStreaming: Boolean = false,
    val streamState: StreamSessionState? = null,
    val streamStatus: String? = null,
    val error: String? = null,
    val isSavingConversation: Boolean = false,
    val saveError: String? = null,
    val savedConversationId: String? = null,
    val isSavingProgress: Boolean = false,
    val progressError: String? = null
)

internal data class LearningSpaceResourceDraft(
    val title: String = "",
    val category: String = "",
    val source: String = "",
    val link: String = "",
    val note: String = ""
)

internal data class LearningSpaceMiniFeatureUiState(
    val resources: List<LearningResourceItem> = emptyList(),
    val writingTemplates: List<WritingTemplateItem> = emptyList(),
    val schoolCard: PostgradSchoolCardData = PostgradSchoolCardData(),
    val schoolCardDraft: PostgradSchoolCardData = PostgradSchoolCardData(),
    val pastExamCheckins: List<YearCheckItem> = emptyList(),
    val politicsChecklist: List<PoliticsChecklistItem> = emptyList(),
    val selectedPoliticsTopicId: Long? = null
)

internal data class LearningSpaceUiState(
    val initialized: Boolean = false,
    val userId: Long = 0L,
    val currentSpaceId: Long? = null,
    val currentSpaceName: String = "",
    val currentSpaceDday: String? = null,
    val currentSpaceGoal: String? = null,
    val currentSpaceTargetDate: String? = null,
    val currentPersona: SpaceAssistantPersona? = null,
    val workspaceConfig: SpaceWorkspaceConfig? = null,
    val preset: LearningSpacePreset = LearningSpacePreset.Custom,
    val curatedTitle: String? = null,
    val subPage: LearningSpaceSubPage = LearningSpaceSubPage.Home,
    val outcomes: LearningOutcomesUiState = LearningOutcomesUiState(isLoading = true),
    val curated: CuratedUiState = CuratedUiState(),
    val reader: LearningSpaceReaderUiState = LearningSpaceReaderUiState(),
    val summary: Result<RecentSummaryUi>? = null,
    val summaryPreview: RecentSummaryUi? = null,
    val secondaryCodes: List<String> = emptyList(),
    val isSavingFeatureConfig: Boolean = false,
    val showTargetEditor: Boolean = false,
    val targetGoalDraft: String = "",
    val targetDateDraft: String = "",
    val isSavingTarget: Boolean = false,
    val miniFeatures: LearningSpaceMiniFeatureUiState = LearningSpaceMiniFeatureUiState(),
    val resourceDraft: LearningSpaceResourceDraft = LearningSpaceResourceDraft(),
    val showResourceDialog: Boolean = false,
    val errorMessage: String? = null
)

internal sealed interface LearningSpaceUiIntent {
    data class Initialize(
        val userId: Long,
        val currentSpaceId: Long?,
        val currentSpaceName: String,
        val currentSpaceDday: String?,
        val currentSpaceGoal: String?,
        val currentSpaceTargetDate: String?,
        val currentPersona: SpaceAssistantPersona?,
        val workspaceConfig: SpaceWorkspaceConfig?,
        val externalRefreshToken: Long,
        val openTargetDateEditorSignal: Long
    ) : LearningSpaceUiIntent

    data object Refresh : LearningSpaceUiIntent
    data object NavigateBack : LearningSpaceUiIntent
    data object OpenCuratedLibrary : LearningSpaceUiIntent
    data object RefreshCurated : LearningSpaceUiIntent
    data object LoadMoreCurated : LearningSpaceUiIntent
    data class OpenReader(val item: SpaceCuratedContentItem) : LearningSpaceUiIntent
    data object SaveReadingProgress : LearningSpaceUiIntent
    data object OpenFeatureArrange : LearningSpaceUiIntent
    data class MoveFeature(val fromIndex: Int, val toIndex: Int) : LearningSpaceUiIntent
    data class RemoveFeature(val code: String) : LearningSpaceUiIntent
    data class AddFeature(val code: String) : LearningSpaceUiIntent
    data object SaveFeatureConfig : LearningSpaceUiIntent
    data object OpenSummary : LearningSpaceUiIntent
    data object RefreshSummary : LearningSpaceUiIntent
    data object ShowTargetEditor : LearningSpaceUiIntent
    data object DismissTargetEditor : LearningSpaceUiIntent
    data class UpdateTargetGoal(val value: String) : LearningSpaceUiIntent
    data class UpdateTargetDate(val value: String) : LearningSpaceUiIntent
    data object SaveTargetPlan : LearningSpaceUiIntent
    data class OpenSecondaryFeature(val code: String) : LearningSpaceUiIntent
    data object OpenPhoto : LearningSpaceUiIntent
    data object OpenRecite : LearningSpaceUiIntent
    data object OpenWrongBook : LearningSpaceUiIntent
    data object OpenWrongBookRecommendations : LearningSpaceUiIntent
    data object OpenPlan : LearningSpaceUiIntent
    data object OpenSpaceManage : LearningSpaceUiIntent
    data object OpenAiSettings : LearningSpaceUiIntent
    data object ShowQuickAi : LearningSpaceUiIntent
    data class UpdateReaderSelection(
        val selectedText: String,
        val selectionStart: Int,
        val selectionEnd: Int
    ) : LearningSpaceUiIntent
    data object ClearReaderSelection : LearningSpaceUiIntent
    data class UpdateQuickQuestion(val value: String) : LearningSpaceUiIntent
    data class AskQuickAi(val prompt: String) : LearningSpaceUiIntent
    data object CancelQuickAi : LearningSpaceUiIntent
    data object DismissQuickAi : LearningSpaceUiIntent
    data object SaveQuickAiConversation : LearningSpaceUiIntent
    data object OpenResourceDialog : LearningSpaceUiIntent
    data object DismissResourceDialog : LearningSpaceUiIntent
    data class UpdateResourceDraft(val draft: LearningSpaceResourceDraft) : LearningSpaceUiIntent
    data object AddResourceFromDraft : LearningSpaceUiIntent
    data class ToggleResourceReviewed(val id: Long) : LearningSpaceUiIntent
    data class DeleteResource(val id: Long) : LearningSpaceUiIntent
    data class ToggleWritingTemplateFavorite(val id: Long) : LearningSpaceUiIntent
    data class ToggleWritingTemplatePracticed(val id: Long) : LearningSpaceUiIntent
    data class UpdateSchoolCardDraft(val draft: PostgradSchoolCardData) : LearningSpaceUiIntent
    data class SaveSchoolCard(val card: PostgradSchoolCardData) : LearningSpaceUiIntent
    data class TogglePastExamCompleted(val year: Int) : LearningSpaceUiIntent
    data class IncreasePastExamSets(val year: Int) : LearningSpaceUiIntent
    data class DecreasePastExamSets(val year: Int) : LearningSpaceUiIntent
    data class TogglePastExamSecondRound(val year: Int) : LearningSpaceUiIntent
    data class TogglePastExamWrongReview(val year: Int) : LearningSpaceUiIntent
    data object CompleteRecentThreeExamYears : LearningSpaceUiIntent
    data object BoostAllPastExamSets : LearningSpaceUiIntent
    data class TogglePoliticsDone(val id: Long) : LearningSpaceUiIntent
    data class OpenPoliticsTopic(val id: Long) : LearningSpaceUiIntent
    data object ClearError : LearningSpaceUiIntent
}

internal sealed interface LearningSpaceUiEffect {
    data class ShowMessage(val message: String) : LearningSpaceUiEffect
    data object OpenPhoto : LearningSpaceUiEffect
    data object OpenRecite : LearningSpaceUiEffect
    data object OpenWrongBook : LearningSpaceUiEffect
    data object OpenWrongBookRecommendations : LearningSpaceUiEffect
    data object OpenPlan : LearningSpaceUiEffect
    data object OpenSpaceManage : LearningSpaceUiEffect
    data object OpenAiSettings : LearningSpaceUiEffect
}

internal data class LearningSpaceAiSettingsUiState(
    val spaceName: String = "",
    val assistantName: String = DEFAULT_ASSISTANT_NAME,
    val assistantAvatarKey: String = DEFAULT_ASSISTANT_AVATAR,
    val assistantBio: String = DEFAULT_ASSISTANT_BIO,
    val isSaving: Boolean = false,
    val isInitialized: Boolean = false
) {
    val normalizedName: String
        get() = assistantName.trim()

    val normalizedBio: String
        get() = assistantBio.replace("\r\n", "\n").trim()

    val nameError: String?
        get() = validateAssistantNameInput(normalizedName)

    val bioError: String?
        get() = validateAssistantBioInput(normalizedBio)

    val canSave: Boolean
        get() = isInitialized && !isSaving && nameError == null && bioError == null
}

internal sealed interface LearningSpaceAiSettingsIntent {
    data class Sync(
        val spaceName: String,
        val persona: SpaceAssistantPersona?,
        val isSaving: Boolean
    ) : LearningSpaceAiSettingsIntent

    data class UpdateName(val value: String) : LearningSpaceAiSettingsIntent
    data class UpdateAvatar(val value: String) : LearningSpaceAiSettingsIntent
    data class UpdateBio(val value: String) : LearningSpaceAiSettingsIntent
    data object Save : LearningSpaceAiSettingsIntent
}

internal sealed interface LearningSpaceAiSettingsEffect {
    data class Save(
        val assistantName: String,
        val assistantAvatarKey: String,
        val assistantBio: String
    ) : LearningSpaceAiSettingsEffect
}

internal enum class AiPackageGroup(val label: String) {
    Plan("计划编排"),
    TargetDate("目标日"),
    WrongBook("错题联动"),
    Recite("背诵联动")
}

internal enum class AiPackageActionType {
    CreatePlan,
    DeletePlan,
    UpdateTargetDate
}

internal data class AiPackageAction(
    val id: String,
    val group: AiPackageGroup,
    val type: AiPackageActionType,
    val summary: String,
    val reason: String,
    val enabled: Boolean = true,
    val planId: Long? = null,
    val planType: PlanType = PlanType.Review,
    val title: String = "",
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val isLongTerm: Boolean = false,
    val goal: String = "",
    val targetDate: LocalDate? = null
)

internal data class AiActionPackage(
    val createdAtLabel: String,
    val actions: List<AiPackageAction>
)

internal data class AiActionReceipt(
    val summary: String,
    val success: Boolean,
    val message: String
)

internal data class LearningSpaceAiWorkbenchUiState(
    val userId: Long = 0L,
    val currentSpaceId: Long? = null,
    val currentSpaceGoal: String? = null,
    val currentSpaceTargetDate: String? = null,
    val generatedPackage: AiActionPackage? = null,
    val expanded: Boolean = false,
    val isGenerating: Boolean = false,
    val isExecuting: Boolean = false,
    val receipts: List<AiActionReceipt> = emptyList()
)

internal sealed interface LearningSpaceAiWorkbenchIntent {
    data class Sync(
        val userId: Long,
        val currentSpaceId: Long?,
        val currentSpaceGoal: String?,
        val currentSpaceTargetDate: String?
    ) : LearningSpaceAiWorkbenchIntent

    data object Generate : LearningSpaceAiWorkbenchIntent
    data object ToggleExpanded : LearningSpaceAiWorkbenchIntent
    data object SelectAll : LearningSpaceAiWorkbenchIntent
    data object ClearSelection : LearningSpaceAiWorkbenchIntent
    data class ToggleAction(val actionId: String, val enabled: Boolean) : LearningSpaceAiWorkbenchIntent
    data class UpdateAction(
        val actionId: String,
        val transform: (AiPackageAction) -> AiPackageAction
    ) : LearningSpaceAiWorkbenchIntent

    data object Execute : LearningSpaceAiWorkbenchIntent
}

internal sealed interface LearningSpaceAiWorkbenchEffect {
    data class ShowMessage(val message: String) : LearningSpaceAiWorkbenchEffect
}
