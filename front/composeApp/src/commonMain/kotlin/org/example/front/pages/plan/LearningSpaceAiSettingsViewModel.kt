package org.example.front.pages.plan

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.example.front.model.SpaceAssistantPersona

internal class LearningSpaceAiSettingsViewModel : ViewModel() {
    private val _state = MutableStateFlow(LearningSpaceAiSettingsUiState())
    val state: StateFlow<LearningSpaceAiSettingsUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<LearningSpaceAiSettingsEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<LearningSpaceAiSettingsEffect> = _effects.asSharedFlow()

    private var personaFingerprint: String? = null

    fun dispatch(intent: LearningSpaceAiSettingsIntent) {
        when (intent) {
            is LearningSpaceAiSettingsIntent.Sync -> sync(
                spaceName = intent.spaceName,
                persona = intent.persona,
                isSaving = intent.isSaving
            )
            is LearningSpaceAiSettingsIntent.UpdateName ->
                _state.update { it.copy(assistantName = intent.value) }
            is LearningSpaceAiSettingsIntent.UpdateAvatar ->
                _state.update { it.copy(assistantAvatarKey = intent.value) }
            is LearningSpaceAiSettingsIntent.UpdateBio ->
                _state.update { it.copy(assistantBio = intent.value) }
            LearningSpaceAiSettingsIntent.Save -> save()
        }
    }

    private fun sync(
        spaceName: String,
        persona: SpaceAssistantPersona?,
        isSaving: Boolean
    ) {
        val fingerprint = listOf(
            persona?.id,
            persona?.assistantName,
            persona?.assistantAvatarKey,
            persona?.assistantBio
        ).joinToString("|")
        val personaChanged = personaFingerprint != fingerprint
        if (personaChanged) {
            personaFingerprint = fingerprint
        }
        val draft = buildLearningSpacePersonaDraft(persona)
        _state.update { current ->
            if (!current.isInitialized || personaChanged) {
                current.copy(
                    spaceName = spaceName,
                    assistantName = draft.assistantName,
                    assistantAvatarKey = draft.assistantAvatarKey,
                    assistantBio = draft.assistantBio,
                    isSaving = isSaving,
                    isInitialized = true
                )
            } else {
                current.copy(spaceName = spaceName, isSaving = isSaving)
            }
        }
    }

    private fun save() {
        val snapshot = _state.value
        if (!snapshot.canSave) return
        _effects.tryEmit(
            LearningSpaceAiSettingsEffect.Save(
                assistantName = snapshot.normalizedName.ifBlank { DEFAULT_ASSISTANT_NAME },
                assistantAvatarKey = snapshot.assistantAvatarKey.trim()
                    .ifBlank { DEFAULT_ASSISTANT_AVATAR },
                assistantBio = snapshot.normalizedBio
            )
        )
    }
}
