package org.example.front.pages.space

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceCreateRequest
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceAssistantCard
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.pages.plan.DEFAULT_ASSISTANT_AVATAR
import org.example.front.pages.plan.DEFAULT_ASSISTANT_BIO
import org.example.front.pages.plan.DEFAULT_ASSISTANT_NAME
import org.example.front.pages.plan.defaultVisibleSecondaryFeatureCodes
import org.example.front.pages.plan.detectLearningSpacePreset
import org.example.front.pages.plan.normalizeSecondaryFeatureCodes
import org.example.front.pages.plan.toApiSecondaryFeatureCodes
import org.example.front.pages.plan.toDisplaySecondaryFeatureCodes

data class SpaceLoadSnapshot(
    val spaces: List<SpaceItem>,
    val currentSpace: SpaceItem?,
    val templateOptions: List<SpaceTemplateOption>,
    val assistantPersonaBySpace: Map<Long, SpaceAssistantPersona>,
    val workspaceConfigBySpace: Map<Long, SpaceWorkspaceConfig>,
    val requiresOnboarding: Boolean,
    val errorMessage: String?,
    val partialErrors: List<String>
)

class SpaceUseCases(
    private val repository: SpaceRepository
) {
    suspend fun loadSnapshot(
        userId: Long,
        fallback: SpaceUiState
    ): SpaceLoadSnapshot = coroutineScope {
        val spacesDeferred = async { repository.getSpaces(userId) }
        val currentDeferred = async { repository.getCurrentSpace(userId) }
        val templatesDeferred = async { repository.getSpaceTemplates(userId) }

        val spacesResult = spacesDeferred.await()
        val currentResult = currentDeferred.await()
        val templatesResult = templatesDeferred.await()
        val currentError = currentResult.exceptionOrNull()
        val noActiveSpace = repository.isNoActiveSpaceError(currentError)

        val fetchedSpaces = spacesResult.getOrElse { fallback.spaces }
        val activeFromList = fetchedSpaces.firstOrNull { it.isActive == true }
        val currentSpace = currentResult.getOrNull() ?: activeFromList
        val spaces = when {
            fetchedSpaces.isNotEmpty() -> fetchedSpaces
            currentSpace != null -> listOf(currentSpace)
            else -> fetchedSpaces
        }

        val personaDeferredBySpaceId = spaces.associate { space ->
            space.id to async {
                repository.getAssistantPersona(spaceId = space.id, userId = userId)
            }
        }
        val workspaceConfigDeferredBySpaceId = spaces.associate { space ->
            space.id to async {
                repository.getWorkspaceConfig(spaceId = space.id, userId = userId)
            }
        }
        val personaResults = personaDeferredBySpaceId.mapValues { (_, deferred) -> deferred.await() }
        val workspaceResults = workspaceConfigDeferredBySpaceId.mapValues { (_, deferred) ->
            deferred.await()
        }

        val personaMap = personaResults.mapNotNull { (spaceId, result) ->
            result.getOrNull()?.let { spaceId to it }
        }.toMap()

        val workspaceConfigMap = spaces.associate { space ->
            val persona = personaMap[space.id]
            space.id to normalizeWorkspaceConfig(
                spaceId = space.id,
                spaceName = space.displayNameText(),
                config = workspaceResults[space.id]?.getOrNull(),
                persona = persona
            )
        }

        val partialErrors = buildList {
            templatesResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let {
                add("空间模板加载失败：$it")
            }
            personaResults.forEach { (spaceId, result) ->
                result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let {
                    add("空间 $spaceId 的助教人设加载失败：$it")
                }
            }
            workspaceResults.forEach { (spaceId, result) ->
                result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let {
                    add("空间 $spaceId 的工作区配置加载失败：$it")
                }
            }
        }

        val templateOptions = templatesResult
            .getOrNull()
            ?.ifEmpty { defaultSpaceTemplateOptions() }
            ?: fallback.templateOptions.ifEmpty { defaultSpaceTemplateOptions() }

        val requiresOnboarding = (noActiveSpace && currentSpace == null) ||
            (spacesResult.isSuccess && currentSpace == null && spaces.isEmpty())

        val errorMessage = when {
            requiresOnboarding || noActiveSpace -> null
            currentResult.isFailure -> currentError?.message
            spacesResult.isFailure -> spacesResult.exceptionOrNull()?.message
            else -> null
        }

        SpaceLoadSnapshot(
            spaces = spaces,
            currentSpace = currentSpace,
            templateOptions = templateOptions,
            assistantPersonaBySpace = personaMap,
            workspaceConfigBySpace = workspaceConfigMap,
            requiresOnboarding = requiresOnboarding,
            errorMessage = errorMessage,
            partialErrors = partialErrors
        )
    }

    suspend fun activate(spaceId: Long, userId: Long): Result<Unit> =
        repository.activateSpace(spaceId = spaceId, userId = userId)

    suspend fun createAndActivate(
        userId: Long,
        templateType: String?,
        name: String?,
        activateAfterCreate: Boolean
    ): Result<Unit> {
        val normalizedTemplateType = templateType
            ?.trim()
            ?.uppercase()
            .orEmpty()
            .ifBlank { SPACE_TEMPLATE_CUSTOM }
        val safeName = name?.trim()?.ifBlank { null }
        if (normalizedTemplateType == SPACE_TEMPLATE_CUSTOM && safeName.isNullOrBlank()) {
            return Result.failure(IllegalStateException("空间名称不能为空"))
        }

        val created = repository.createSpace(
            SpaceCreateRequest(
                userId = userId,
                name = safeName,
                templateType = normalizedTemplateType
            )
        ).getOrElse { return Result.failure(it) }

        if (!activateAfterCreate) return Result.success(Unit)
        return repository.activateSpace(spaceId = created.id, userId = userId)
    }

    suspend fun delete(spaceId: Long, userId: Long): Result<Unit> =
        repository.deleteSpace(spaceId = spaceId, userId = userId)

    suspend fun updateTargetPlan(
        userId: Long,
        spaceId: Long,
        goal: String,
        targetDate: String?
    ): Result<Unit> {
        val normalizedTargetDate = targetDate?.trim()?.ifBlank { null }
        if (normalizedTargetDate != null && parseSpaceDate(normalizedTargetDate) == null) {
            return Result.failure(IllegalStateException("目标日格式错误，请使用 YYYY-MM-DD"))
        }
        val normalizedGoal = goal.trim()
        if (normalizedTargetDate != null && normalizedGoal.isBlank()) {
            return Result.failure(IllegalStateException("设置目标日时请填写目标"))
        }

        return repository.updateSpace(
            id = spaceId,
            request = SpaceUpdateRequest(
                userId = userId,
                goal = normalizedGoal,
                examDate = normalizedTargetDate
            )
        ).map { _ -> }
    }

    suspend fun updateWorkspaceConfig(
        userId: Long,
        spaceId: Long,
        spaceName: String,
        secondaryCodes: List<String>,
        persona: SpaceAssistantPersona?
    ): Result<SpaceWorkspaceConfig> {
        val preset = detectLearningSpacePreset(spaceName)
        val normalizedDisplayCodes = normalizeSecondaryFeatureCodes(
            codes = secondaryCodes,
            preset = preset
        )
        return repository.updateWorkspaceConfig(
            spaceId = spaceId,
            request = SpaceWorkspaceConfigUpdateRequest(
                userId = userId,
                secondaryFeatures = toApiSecondaryFeatureCodes(normalizedDisplayCodes)
            )
        ).map { saved ->
            normalizeWorkspaceConfig(
                spaceId = spaceId,
                spaceName = spaceName,
                config = saved,
                persona = persona
            )
        }
    }

    suspend fun updateAssistantPersona(
        userId: Long,
        spaceId: Long,
        name: String,
        avatarKey: String,
        bio: String
    ): Result<SpaceAssistantPersona> = repository.updateAssistantPersona(
        spaceId = spaceId,
        request = SpaceAssistantPersonaUpdateRequest(
            userId = userId,
            assistantName = name.trim().ifBlank { DEFAULT_ASSISTANT_NAME },
            assistantAvatarKey = avatarKey.trim().ifBlank { DEFAULT_ASSISTANT_AVATAR },
            assistantBio = bio
                .replace("\r\n", "\n")
                .trim()
                .ifBlank { DEFAULT_ASSISTANT_BIO }
        )
    )

    fun mergePersonaIntoWorkspace(
        workspace: SpaceWorkspaceConfig?,
        persona: SpaceAssistantPersona
    ): SpaceWorkspaceConfig? {
        if (workspace == null) return null
        return workspace.copy(
            assistantCard = workspace.assistantCard.copy(
                assistantName = persona.assistantName,
                personaDescription = buildPersonaDescription(persona.assistantBio),
                quickAskEnabled = true
            )
        )
    }

    private fun normalizeWorkspaceConfig(
        spaceId: Long,
        spaceName: String,
        config: SpaceWorkspaceConfig?,
        persona: SpaceAssistantPersona?
    ): SpaceWorkspaceConfig {
        if (config == null) {
            return buildFallbackWorkspaceConfig(
                spaceId = spaceId,
                spaceName = spaceName,
                persona = persona
            )
        }
        val preset = detectLearningSpacePreset(spaceName)
        val normalizedSecondary = normalizeSecondaryFeatureCodes(
            codes = toDisplaySecondaryFeatureCodes(config.secondaryFeatures, preset),
            preset = preset
        )
        val assistantName = config.assistantCard.assistantName.trim()
            .ifBlank { persona?.assistantName?.trim().orEmpty() }
            .ifBlank { DEFAULT_ASSISTANT_NAME }
        val assistantBio = persona?.assistantBio
            ?.replace("\r\n", "\n")
            ?.trim()
            .orEmpty()
            .ifBlank { config.assistantCard.personaDescription.trim() }
            .ifBlank { DEFAULT_ASSISTANT_BIO }
        return config.copy(
            secondaryFeatures = normalizedSecondary,
            assistantCard = config.assistantCard.copy(
                assistantName = assistantName,
                personaDescription = buildPersonaDescription(assistantBio),
                quickAskEnabled = true
            )
        )
    }

    private fun buildFallbackWorkspaceConfig(
        spaceId: Long,
        spaceName: String,
        persona: SpaceAssistantPersona?
    ): SpaceWorkspaceConfig {
        val safePersona = persona ?: SpaceAssistantPersona(
            spaceId = spaceId,
            assistantName = DEFAULT_ASSISTANT_NAME,
            assistantAvatarKey = DEFAULT_ASSISTANT_AVATAR,
            assistantBio = DEFAULT_ASSISTANT_BIO
        )
        val preset = detectLearningSpacePreset(spaceName)
        return SpaceWorkspaceConfig(
            spaceId = spaceId,
            primaryFeatures = listOf("plan", "wrongbook"),
            secondaryFeatures = defaultVisibleSecondaryFeatureCodes(preset),
            assistantCard = SpaceWorkspaceAssistantCard(
                title = DEFAULT_ASSISTANT_NAME,
                assistantName = safePersona.assistantName,
                personaDescription = buildPersonaDescription(safePersona.assistantBio),
                quickAskEnabled = true
            )
        )
    }

    private fun buildPersonaDescription(assistantBio: String): String {
        return assistantBio
            .replace("\r\n", "\n")
            .trim()
            .ifBlank { DEFAULT_ASSISTANT_BIO }
    }
}
