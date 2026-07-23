package com.eduapp.presentation.feature.space

import com.eduapp.data.model.SpaceItem
import com.eduapp.data.model.SpaceTemplateOption

data class SpaceState(
    val spaces: List<SpaceItem> = emptyList(),
    val currentSpace: SpaceItem? = null,
    val templates: List<SpaceTemplateOption> = emptyList(),
    val isLoading: Boolean = true,
    val isCreating: Boolean = false,
    val isMutating: Boolean = false,
    val showCreateDialog: Boolean = false,
    val newSpaceName: String = "",
    val newSpaceTemplate: String? = null,
    val newSpaceGoal: String = "",
    val newSpaceExamDate: String = "",
    val error: String? = null,
    val userId: Long = 0,
)

sealed interface SpaceIntent {
    data class Load(val userId: Long) : SpaceIntent
    data class SelectSpace(val spaceId: Long) : SpaceIntent
    data object ShowCreateDialog : SpaceIntent
    data object DismissCreateDialog : SpaceIntent
    data class SetNewName(val name: String) : SpaceIntent
    data class SetNewTemplate(val template: String) : SpaceIntent
    data class SetNewGoal(val goal: String) : SpaceIntent
    data class SetNewExamDate(val date: String) : SpaceIntent
    data object CreateSpace : SpaceIntent
    data class DeleteSpace(val spaceId: Long) : SpaceIntent
    data object DismissError : SpaceIntent
}

sealed interface SpaceEffect {
    data class ShowSnackbar(val message: String) : SpaceEffect
    data class SpaceChanged(val spaceId: Long) : SpaceEffect
}
