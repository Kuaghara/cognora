package org.example.front.pages.space

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_school
import front.composeapp.generated.resources.ic_feature_template
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10BottomSheet
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10CardDefaults
import org.example.front.pages.common.V10ConfirmSheet
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.common.V10SkeletonCard
import org.example.front.pages.common.v10InputColors
import org.example.front.pages.plan.defaultVisibleSecondaryFeatureCodes
import org.example.front.pages.plan.detectLearningSpacePreset
import org.example.front.pages.plan.normalizeSecondaryFeatureCodes
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums

@Composable
fun SpaceOnboardingPage(
    uiState: SpaceUiState,
    onRefresh: () -> Unit,
    onActivateSpace: (Long) -> Unit,
    onCreateSpace: (templateType: String, name: String) -> Unit
) {
    val createDraft = rememberSpaceCreateDraftState(uiState)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        V10AppBar(
            title = "开始学习",
            subtitle = "先创建或激活一个学习空间"
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space18,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space28
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space20)
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(UiTokens.Radius.form),
                    color = UiTokens.Colors.darkSurface,
                ) {
                    Column(
                        modifier = Modifier.padding(UiTokens.Spacing.space20),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)
                    ) {
                        Text(
                            text = "创建你的学习空间",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = UiTokens.Colors.onDark
                        )
                        Text(
                            text = "不同空间的计划、错题本、资料与 AI 助教互相隔离，保持节奏清爽。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = UiTokens.Colors.darkMuted
                        )
                    }
                }
            }

            if (uiState.isLoading && uiState.spaces.isEmpty()) {
                item {
                    V10SkeletonCard(lineCount = 3)
                }
            }

            if (!uiState.visibleErrorText.isNullOrBlank()) {
                item {
                    HintCard(uiState.visibleErrorText.orEmpty(), isError = true)
                }
            }

            item {
                V10Card(
                    color = UiTokens.Colors.surface,
                    borderColor = UiTokens.Colors.border,
                    contentPadding = PaddingValues(UiTokens.Spacing.space16),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                        Text(
                            text = "新建空间",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.text,
                        )
                        SpaceTemplateSelector(
                            options = createDraft.templateOptions,
                            selectedCode = createDraft.selectedTemplate.code,
                            onSelected = { createDraft.onTemplateChanged(it) }
                        )
                        OutlinedTextField(
                            value = createDraft.name,
                            onValueChange = { createDraft.onNameChanged(it) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("空间名称") },
                            placeholder = { Text("例如：考研数学冲刺") },
                            supportingText = {
                                Text(
                                    if (createDraft.isCustomTemplate) {
                                        "自定义空间需要填写名称"
                                    } else {
                                        "可留空，默认名称：${createDraft.selectedTemplate.defaultSpaceName}"
                                    }
                                )
                            },
                            shape = RoundedCornerShape(UiTokens.Radius.input),
                            colors = v10InputColors(),
                        )
                        V10PrimaryButton(
                            text = "新建并进入",
                            onClick = {
                                onCreateSpace(
                                    createDraft.selectedTemplate.code,
                                    createDraft.name.trim()
                                )
                            },
                            enabled = createDraft.createEnabled,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "已有空间",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    SpaceInlineAction(
                        text = "刷新",
                        enabled = !uiState.isMutating,
                        onClick = onRefresh,
                    )
                }
            }

            if (uiState.spaces.isEmpty() && !uiState.isLoading) {
                item {
                    HintCard("暂时还没有可用空间，请先新建。")
                }
            } else {
                items(uiState.spaces, key = { it.id }) { space ->
                    SpaceSelectCard(
                        space = space,
                        selected = uiState.currentSpace?.id == space.id,
                        pending = uiState.pendingSpaceId == space.id && uiState.isMutating,
                        onClick = { onActivateSpace(space.id) }
                    )
                }
            }
        }
    }
}

@Composable
fun SpaceSwitcherBottomSheet(
    uiState: SpaceUiState,
    onDismiss: () -> Unit,
    onActivateSpace: (Long) -> Unit,
    onCreateSpace: (templateType: String, name: String) -> Unit,
    onOpenManage: () -> Unit
) {
    val createDraft = rememberSpaceCreateDraftState(uiState)

    V10BottomSheet(
        title = "切换学习空间",
        subtitle = "当前：${uiState.currentSpace?.displayNameText() ?: "未激活"}",
        onDismiss = onDismiss,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            items(uiState.spaces, key = { it.id }) { space ->
                SpaceSelectCard(
                    space = space,
                    selected = uiState.currentSpace?.id == space.id,
                    pending = uiState.pendingSpaceId == space.id && uiState.isMutating,
                    onClick = { onActivateSpace(space.id) }
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                    V10HorizontalDivider()
                    Text(
                        text = "快速新建空间",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    SpaceTemplateSelector(
                        options = createDraft.templateOptions,
                        selectedCode = createDraft.selectedTemplate.code,
                        onSelected = { createDraft.onTemplateChanged(it) }
                    )
                    OutlinedTextField(
                        value = createDraft.name,
                        onValueChange = { createDraft.onNameChanged(it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("空间名称") },
                        placeholder = {
                            Text(
                                if (createDraft.isCustomTemplate) {
                                    "必填，例如：英语冲刺"
                                } else {
                                    "留空则使用：${createDraft.selectedTemplate.defaultSpaceName}"
                                }
                            )
                        },
                        trailingIcon = if (createDraft.name.isNotEmpty()) {
                            {
                                V10IconButton(
                                    icon = Res.drawable.ic_v10_close,
                                    contentDescription = "清空空间名称",
                                    onClick = { createDraft.onNameChanged("") },
                                )
                            }
                        } else {
                            null
                        },
                        shape = RoundedCornerShape(UiTokens.Radius.input),
                        colors = v10InputColors(),
                    )
                }
            }

            if (!uiState.visibleErrorText.isNullOrBlank()) {
                item {
                    HintCard(uiState.visibleErrorText.orEmpty(), isError = true)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            V10PrimaryButton(
                text = "管理空间",
                onClick = onOpenManage,
                variant = AppButtonVariant.SECONDARY,
                modifier = Modifier.weight(1f),
            )
            V10PrimaryButton(
                text = "新建空间",
                onClick = {
                    onCreateSpace(createDraft.selectedTemplate.code, createDraft.name.trim())
                },
                enabled = createDraft.createEnabled,
                variant = AppButtonVariant.PRIMARY,
                modifier = Modifier.weight(1.3f),
            )
        }
    }
}

@Composable
fun SpaceManagePage(
    uiState: SpaceUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onActivateSpace: (Long) -> Unit,
    onUpdateAssistantPersona: (Long, String, String, String) -> Unit,
    onUpdateWorkspaceConfig: (Long, List<String>) -> Unit,
    onOpenAiSettings: (Long) -> Unit,
    autoOpenAssistantSpaceId: Long? = null,
    onAssistantEditorOpened: () -> Unit = {},
    onDeleteSpace: (Long) -> Unit
) {
    @Suppress("UNUSED_VARIABLE")
    val keepPersonaCallback = onUpdateAssistantPersona
    var deletingSpace by remember(uiState.userId) { mutableStateOf<SpaceItem?>(null) }
    var editingWorkspaceSpaceId by remember(uiState.userId) { mutableStateOf<Long?>(null) }
    var workspaceSecondaryCodes by remember(uiState.userId) {
        mutableStateOf(defaultVisibleSecondaryFeatureCodes())
    }
    val controlsEnabled = !uiState.isMutating

    fun openWorkspaceEditor(space: SpaceItem) {
        val savedCodes = uiState.workspaceConfigBySpace[space.id]?.secondaryFeatures
        val preset = detectLearningSpacePreset(space.displayNameText())
        workspaceSecondaryCodes = normalizeSecondaryFeatureCodes(
            savedCodes ?: defaultVisibleSecondaryFeatureCodes(preset),
            preset = preset
        )
        editingWorkspaceSpaceId = space.id
    }

    LaunchedEffect(autoOpenAssistantSpaceId, uiState.spaces.size) {
        val targetSpaceId = autoOpenAssistantSpaceId ?: return@LaunchedEffect
        if (uiState.spaces.none { it.id == targetSpaceId }) return@LaunchedEffect
        onAssistantEditorOpened()
        onOpenAiSettings(targetSpaceId)
    }

    val blockingInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
            .semantics { isTraversalGroup = true }
            .clickable(
                interactionSource = blockingInteraction,
                indication = null,
                onClick = {},
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        V10AppBar(
            title = "空间管理",
            subtitle = "管理激活空间、AI 助教与首屏小功能",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回",
            onNavigationClick = onBack,
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space16,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space24
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    V10SectionTitle(
                        title = "我的学习空间",
                        meta = "${uiState.spaces.size} 个",
                        modifier = Modifier.weight(1f),
                    )
                    SpaceInlineAction(
                        text = "刷新",
                        enabled = controlsEnabled,
                        onClick = onRefresh,
                    )
                }
            }

            if (uiState.isLoading && uiState.spaces.isEmpty()) {
                item {
                    V10SkeletonCard(lineCount = 3)
                }
            }

            if (!uiState.visibleErrorText.isNullOrBlank()) {
                item {
                    HintCard(uiState.visibleErrorText.orEmpty(), isError = true)
                }
            }

            if (uiState.spaces.isEmpty() && !uiState.isLoading) {
                item {
                    HintCard("暂无学习空间，可在切换面板中快速新建。")
                }
            }

            items(uiState.spaces, key = { it.id }) { space ->
                val isCurrent = uiState.currentSpace?.id == space.id
                val isPending = uiState.pendingSpaceId == space.id && uiState.isMutating
                val dDay = space.dDayLabel()
                val personaName = uiState.assistantPersonaBySpace[space.id]
                    ?.assistantName
                    ?.takeIf { it.isNotBlank() }

                V10Card(
                    modifier = Modifier.fillMaxWidth(),
                    color = if (isCurrent) UiTokens.Colors.surface else UiTokens.Colors.background,
                    borderColor = if (isCurrent) UiTokens.Colors.primary else UiTokens.Colors.borderCard,
                    contentPadding = V10CardDefaults.ContentPadding,
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            V10IconBadge(
                                icon = if (isCurrent) Res.drawable.ic_feature_school else Res.drawable.ic_feature_template,
                                contentDescription = space.displayNameText(),
                                tint = if (isCurrent) UiTokens.Colors.primary else UiTokens.Colors.reading,
                                background = if (isCurrent) UiTokens.Colors.primarySoft else UiTokens.Colors.readingSoft,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = space.displayNameText(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (isCurrent) {
                                        Text(
                                            text = "当前空间",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = UiTokens.Colors.primaryStrong,
                                        )
                                    }
                                }
                                Text(
                                    text = buildString {
                                        append(space.targetExamDateLabel())
                                        if (!dDay.isNullOrBlank()) append(" · $dDay")
                                        if (!personaName.isNullOrBlank()) append(" · 助教：$personaName")
                                    },
                                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                                    color = UiTokens.Colors.hint,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        V10HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                        ) {
                            if (!isCurrent) {
                                V10PrimaryButton(
                                    text = if (isPending) "切换中…" else "设为当前",
                                    onClick = { onActivateSpace(space.id) },
                                    enabled = controlsEnabled,
                                    variant = AppButtonVariant.SOFT,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            V10PrimaryButton(
                                text = "AI 助教",
                                onClick = { onOpenAiSettings(space.id) },
                                enabled = controlsEnabled,
                                variant = if (isCurrent) AppButtonVariant.SOFT else AppButtonVariant.SECONDARY,
                                modifier = Modifier.weight(1f),
                            )
                            V10PrimaryButton(
                                text = "小功能",
                                onClick = { openWorkspaceEditor(space) },
                                enabled = controlsEnabled,
                                variant = AppButtonVariant.SECONDARY,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            SpaceInlineAction(
                                text = "删除空间",
                                enabled = controlsEnabled,
                                isDanger = true,
                                onClick = { deletingSpace = space },
                            )
                        }
                    }
                }
            }
        }
    }

    deletingSpace?.let { target ->
        V10ConfirmSheet(
            title = "删除学习空间",
            message = "删除「${target.displayNameText()}」后，该空间下的计划、错题记录与专属助教配置将无法恢复，确认继续？",
            confirmText = "确认删除",
            isDestructive = true,
            isConfirming = uiState.isMutating && uiState.pendingSpaceId == target.id,
            onDismiss = { deletingSpace = null },
            onConfirm = {
                onDeleteSpace(target.id)
                deletingSpace = null
            },
        )
    }

    if (editingWorkspaceSpaceId != null) {
        val targetSpaceId = editingWorkspaceSpaceId
        val targetSpace = targetSpaceId?.let { id ->
            uiState.spaces.firstOrNull { it.id == id }
        }
        val targetSpaceName = targetSpace?.displayNameText().orEmpty().ifBlank { "当前空间" }
        SpaceWorkspaceConfigDialog(
            spaceName = targetSpaceName,
            codes = workspaceSecondaryCodes,
            isSaving = uiState.isMutating && uiState.pendingSpaceId == targetSpaceId,
            onCodesChange = { codes ->
                workspaceSecondaryCodes = normalizeSecondaryFeatureCodes(codes)
            },
            onDismiss = { editingWorkspaceSpaceId = null },
            onSave = {
                if (targetSpaceId != null) {
                    onUpdateWorkspaceConfig(targetSpaceId, workspaceSecondaryCodes)
                }
                editingWorkspaceSpaceId = null
            }
        )
    }
}

@Composable
private fun SpaceInlineAction(
    text: String,
    enabled: Boolean,
    isDanger: Boolean = false,
    onClick: () -> Unit,
) {
    val foreground = when {
        !enabled -> UiTokens.Colors.hint.copy(alpha = UiTokens.Alpha.disabled)
        isDanger -> UiTokens.Colors.error
        else -> UiTokens.Colors.primaryStrong
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
            .clip(RoundedCornerShape(UiTokens.Radius.control))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space8),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = foreground,
        )
    }
}

@Composable
private fun SpaceTemplateSelector(
    options: List<SpaceTemplateOption>,
    selectedCode: String,
    onSelected: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
        options.forEach { option ->
            val selected = option.code == selectedCode
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UiTokens.Sizes.touchTarget)
                    .clip(RoundedCornerShape(UiTokens.Radius.control))
                    .clickable { onSelected(option.code) },
                shape = RoundedCornerShape(UiTokens.Radius.control),
                color = if (selected) UiTokens.Colors.primarySoft else UiTokens.Colors.background,
                border = BorderStroke(
                    width = if (selected) 1.5.dp else UiTokens.Sizes.hairline,
                    color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.borderCard
                ),
                shadowElevation = UiTokens.Elevation.none,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UiTokens.Spacing.space14),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.text
                        )
                        Text(
                            text = option.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.hint
                        )
                    }
                    if (selected) {
                        Text(
                            text = "已选",
                            modifier = Modifier.padding(start = UiTokens.Spacing.space10),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.primaryStrong,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpaceSelectCard(
    space: SpaceItem,
    selected: Boolean,
    pending: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UiTokens.Sizes.touchTarget)
            .clip(RoundedCornerShape(UiTokens.Radius.card))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.card),
        color = if (selected) UiTokens.Colors.primarySoft else UiTokens.Colors.background,
        border = BorderStroke(
            width = if (selected) 1.5.dp else UiTokens.Sizes.hairline,
            color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.borderCard
        ),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.space16, vertical = UiTokens.Spacing.space14),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)
            ) {
                Text(
                    text = space.displayNameText(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val dDay = space.dDayLabel()
                Text(
                    text = if (dDay.isNullOrBlank()) {
                        space.targetExamDateLabel()
                    } else {
                        "${space.targetExamDateLabel()} · $dDay"
                    },
                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                    color = UiTokens.Colors.hint
                )
            }

            Text(
                text = when {
                    pending -> "切换中…"
                    selected -> "当前"
                    else -> "进入"
                },
                modifier = Modifier.padding(start = UiTokens.Spacing.space10),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.textSecondary,
            )
        }
    }
}

@Composable
private fun HintCard(text: String, isError: Boolean = false) {
    V10Card(
        color = if (isError) UiTokens.Colors.errorSoft else UiTokens.Colors.surface,
        borderColor = if (isError) UiTokens.Colors.error.copy(alpha = 0.28f) else UiTokens.Colors.borderCard,
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space14,
            vertical = UiTokens.Spacing.space12,
        ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) UiTokens.Colors.error else UiTokens.Colors.hint
        )
    }
}

private data class SpaceCreateDraftState(
    val templateOptions: List<SpaceTemplateOption>,
    val selectedTemplate: SpaceTemplateOption,
    val name: String,
    val isCustomTemplate: Boolean,
    val createEnabled: Boolean,
    val onTemplateChanged: (String) -> Unit,
    val onNameChanged: (String) -> Unit
)

@Composable
private fun rememberSpaceCreateDraftState(
    uiState: SpaceUiState
): SpaceCreateDraftState {
    val templateOptions = uiState.templateOptions.ifEmpty { defaultSpaceTemplateOptions() }
    val defaultTemplateCode = templateOptions.firstOrNull()?.code ?: SPACE_TEMPLATE_CUSTOM
    var draftName by remember(uiState.userId) { mutableStateOf("") }
    var selectedTemplateCode by remember(uiState.userId, defaultTemplateCode) {
        mutableStateOf(defaultTemplateCode)
    }
    val selectedTemplate = templateOptions.firstOrNull { it.code == selectedTemplateCode }
        ?: templateOptions.first()
    val isCustomTemplate = selectedTemplate.code == SPACE_TEMPLATE_CUSTOM || !selectedTemplate.isPreset
    val createEnabled = !uiState.isMutating && (!isCustomTemplate || draftName.isNotBlank())
    return SpaceCreateDraftState(
        templateOptions = templateOptions,
        selectedTemplate = selectedTemplate,
        name = draftName,
        isCustomTemplate = isCustomTemplate,
        createEnabled = createEnabled,
        onTemplateChanged = { selectedTemplateCode = it },
        onNameChanged = { draftName = it }
    )
}
