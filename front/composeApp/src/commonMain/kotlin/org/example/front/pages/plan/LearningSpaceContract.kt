package org.example.front.pages.plan

import org.example.front.model.QuickReaderMessage
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.pages.common.stream.StreamSessionState

internal enum class LearningSpaceSubPage {
    Home,
    CuratedLibrary,
    CuratedReader,
    FeatureArrange
}

internal enum class CuratedLibraryTab {
    Recent,
    All
}

internal data class CuratedUiState(
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val items: List<SpaceCuratedContentItem> = emptyList(),
    val page: Int = 0,
    val size: Int = 20,
    val total: Int = 0,
    val hasNext: Boolean = false,
    val searchQuery: String = "",
    val activeTab: CuratedLibraryTab = CuratedLibraryTab.All,
    val hasUserSelectedTab: Boolean = false,
    val error: String? = null
)

internal data class LearningSpaceReaderUiState(
    val item: SpaceCuratedContentItem? = null,
    val selectedText: String = "",
    val selectionStart: Int = -1,
    val selectionEnd: Int = -1,
    val contextBefore: String = "",
    val contextAfter: String = "",
    val anchor: String? = null,
    val showQuickAi: Boolean = false,
    val isQuickAiMinimized: Boolean = false,
    val showSectionSheet: Boolean = false,
    val isLoadingSection: Boolean = false,
    val sectionError: String? = null,
    val activeQuickAction: String = "EXPLAIN",
    val citations: List<String> = emptyList(),
    val quickMessages: List<QuickReaderMessage> = emptyList(),
    val pendingQuestion: String = "",
    val question: String = "",
    val answer: String = "",
    val isStreaming: Boolean = false,
    val streamState: StreamSessionState? = null,
    val streamStatus: String? = null,
    val error: String? = null,
    val isSavingProgress: Boolean = false,
    val progressError: String? = null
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
    val curated: CuratedUiState = CuratedUiState(),
    val reader: LearningSpaceReaderUiState = LearningSpaceReaderUiState(),
    val secondaryCodes: List<String> = emptyList(),
    val isSavingFeatureConfig: Boolean = false,
    val showTargetEditor: Boolean = false,
    val targetGoalDraft: String = "",
    val targetDateDraft: String = "",
    val isSavingTarget: Boolean = false,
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

    data object NavigateBack : LearningSpaceUiIntent
    data object OpenCuratedLibrary : LearningSpaceUiIntent
    data object RefreshCurated : LearningSpaceUiIntent
    data object LoadMoreCurated : LearningSpaceUiIntent
    data class UpdateCuratedSearch(val query: String) : LearningSpaceUiIntent
    data class SelectCuratedTab(val tab: CuratedLibraryTab) : LearningSpaceUiIntent
    data class OpenReader(val item: SpaceCuratedContentItem) : LearningSpaceUiIntent
    data class SwitchReaderSection(val sectionIndex: Int) : LearningSpaceUiIntent
    data object OpenSectionSheet : LearningSpaceUiIntent
    data object DismissSectionSheet : LearningSpaceUiIntent
    data object SaveReadingProgress : LearningSpaceUiIntent
    data object OpenFeatureArrange : LearningSpaceUiIntent
    data class MoveFeature(val fromIndex: Int, val toIndex: Int) : LearningSpaceUiIntent
    data class RemoveFeature(val code: String) : LearningSpaceUiIntent
    data class AddFeature(val code: String) : LearningSpaceUiIntent
    data object SaveFeatureConfig : LearningSpaceUiIntent
    data object ShowTargetEditor : LearningSpaceUiIntent
    data object DismissTargetEditor : LearningSpaceUiIntent
    data class UpdateTargetGoal(val value: String) : LearningSpaceUiIntent
    data class UpdateTargetDate(val value: String) : LearningSpaceUiIntent
    data object SaveTargetPlan : LearningSpaceUiIntent
    data object ShowQuickAi : LearningSpaceUiIntent
    data class UpdateReaderSelection(
        val selectedText: String,
        val selectionStart: Int,
        val selectionEnd: Int
    ) : LearningSpaceUiIntent
    data object ClearReaderSelection : LearningSpaceUiIntent
    data class UpdateQuickQuestion(val value: String) : LearningSpaceUiIntent
    data class AskQuickAi(
        val prompt: String,
        val action: String = "EXPLAIN",
        val isPreset: Boolean = false
    ) : LearningSpaceUiIntent
    data object ToggleMinimizeQuickAi : LearningSpaceUiIntent
    data object CancelQuickAi : LearningSpaceUiIntent
    data object DismissQuickAi : LearningSpaceUiIntent
    data object ClearError : LearningSpaceUiIntent
}

internal sealed interface LearningSpaceUiEffect {
    data class ShowMessage(val message: String) : LearningSpaceUiEffect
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

internal fun curatedReaderParagraphs(raw: String): List<String> =
    normalizeCuratedContentForDisplay(raw)
        .split("\n")
        .map { it.trim() }
        .filter { it.isNotBlank() }

internal fun curatedReaderBody(raw: String): String =
    curatedReaderParagraphs(raw).joinToString("\n\n")

internal fun normalizeCuratedContentForDisplay(raw: String): String {
    return raw
        .replace("\\r\\n", "\n")
        .replace("\\n", "\n")
        .replace("/n", "\n")
        .replace("\r\n", "\n")
        .trim()
}

internal fun filterCuratedItems(
    items: List<SpaceCuratedContentItem>,
    tab: CuratedLibraryTab,
    query: String
): List<SpaceCuratedContentItem> {
    val deduped = items.distinctBy { it.id }
    val normalizedQuery = query.trim()
    val searched = if (normalizedQuery.isEmpty()) {
        deduped
    } else {
        deduped.filter { item ->
            item.title.contains(normalizedQuery, ignoreCase = true) ||
                item.summary.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
                item.category.contains(normalizedQuery, ignoreCase = true)
        }
    }
    return when (tab) {
        CuratedLibraryTab.Recent -> searched
            .filter { it.progressPercent > 0.0 }
            .sortedWith(
                compareByDescending<SpaceCuratedContentItem> { it.updatedAt }
                    .thenByDescending { it.progressPercent }
                    .thenBy { it.sortOrder }
            )

        CuratedLibraryTab.All -> searched
            .sortedWith(
                compareBy<SpaceCuratedContentItem> { it.sortOrder }
                    .thenBy { it.id }
            )
    }
}

internal fun estimateSectionProgressPercent(
    currentPercent: Double,
    sectionIndex: Int,
    hasNext: Boolean
): Double {
    val safeCurrent = currentPercent.coerceIn(0.0, 100.0)
    return when {
        !hasNext -> 100.0
        sectionIndex > 0 -> {
            val positional = (sectionIndex.toDouble() / (sectionIndex + 1).toDouble()) * 100.0
            maxOf(safeCurrent, positional.coerceIn(1.0, 95.0))
        }
        else -> maxOf(safeCurrent, 1.0)
    }
}
