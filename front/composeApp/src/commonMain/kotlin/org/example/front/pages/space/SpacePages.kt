package org.example.front.pages.space

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.pages.plan.detectLearningSpacePreset
import org.example.front.pages.plan.buildLearningSpacePersonaDraft
import org.example.front.pages.plan.DEFAULT_ASSISTANT_AVATAR
import org.example.front.pages.plan.DEFAULT_ASSISTANT_BIO
import org.example.front.pages.plan.DEFAULT_ASSISTANT_NAME
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.plan.defaultVisibleSecondaryFeatureCodes
import org.example.front.pages.plan.normalizeSecondaryFeatureCodes

@Composable
fun SpaceOnboardingPage(
    uiState: SpaceUiState,
    onRefresh: () -> Unit,
    onActivateSpace: (Long) -> Unit,
    onCreateSpace: (templateType: String, name: String) -> Unit
) {
    val createDraft = rememberSpaceCreateDraftState(uiState)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                top = 12.dp,
                end = 14.dp,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.86f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "创建你的学习空间",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "系统检测到当前账号没有激活空间，请先选择或新建一个空间。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (uiState.isLoading && uiState.spaces.isEmpty()) {
                item {
                    HintCard("正在加载学习空间...")
                }
            }

            if (!uiState.errorMessage.isNullOrBlank()) {
                item {
                    HintCard(uiState.errorMessage.orEmpty())
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "新建空间",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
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
                            placeholder = { Text("例如：中考冲刺空间") }
                        )
                        Text(
                            text = if (createDraft.isCustomTemplate) {
                                "自定义空间需要填写名称"
                            } else {
                                "可留空，默认名称：${createDraft.selectedTemplate.defaultSpaceName}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { onCreateSpace(createDraft.selectedTemplate.code, createDraft.name.trim()) },
                            enabled = createDraft.createEnabled,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("新建并进入")
                        }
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
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = onRefresh, enabled = !uiState.isMutating) {
                        Text("刷新")
                    }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceSwitcherBottomSheet(
    uiState: SpaceUiState,
    onDismiss: () -> Unit,
    onActivateSpace: (Long) -> Unit,
    onCreateSpace: (templateType: String, name: String) -> Unit,
    onOpenManage: () -> Unit
) {
    val createDraft = rememberSpaceCreateDraftState(uiState)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "切换学习空间",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "当前：${uiState.currentSpace?.displayNameText() ?: "未激活"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 8.dp,
                end = 16.dp,
                bottom = 8.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("模板选择", fontWeight = FontWeight.SemiBold)
                        SpaceTemplateSelector(
                            options = createDraft.templateOptions,
                            selectedCode = createDraft.selectedTemplate.code,
                            onSelected = { createDraft.onTemplateChanged(it) }
                        )
                        Text(
                            text = if (createDraft.isCustomTemplate) {
                                "当前为自定义模板，空间名必填"
                            } else {
                                "当前为预设模板，可留空使用默认空间名"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("新建空间", fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = createDraft.name,
                            onValueChange = { createDraft.onNameChanged(it) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("输入空间名") }
                        )
                        Text(
                            text = if (createDraft.isCustomTemplate) {
                                "自定义模板请填写空间名称"
                            } else {
                                "预设模板可留空名称"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onOpenManage,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("管理空间")
                            }
                            Button(
                                onClick = { onCreateSpace(createDraft.selectedTemplate.code, createDraft.name.trim()) },
                                enabled = createDraft.createEnabled,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("新建")
                            }
                        }
                    }
                }
            }

            if (!uiState.errorMessage.isNullOrBlank()) {
                item {
                    HintCard(uiState.errorMessage.orEmpty())
                }
            }
        }
        Box(modifier = Modifier.padding(bottom = 8.dp))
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
    onOpenAiSettings: () -> Unit,
    autoOpenAssistantSpaceId: Long? = null,
    onAssistantEditorOpened: () -> Unit = {},
    onDeleteSpace: (Long) -> Unit
) {
    var deletingSpaceId by remember(uiState.userId) { mutableStateOf<Long?>(null) }
    var editingPersonaSpaceId by remember(uiState.userId) { mutableStateOf<Long?>(null) }
    var personaName by remember(uiState.userId) { mutableStateOf(DEFAULT_ASSISTANT_NAME) }
    var personaAvatarKey by remember(uiState.userId) { mutableStateOf(DEFAULT_ASSISTANT_AVATAR) }
    var personaBio by remember(uiState.userId) {
        mutableStateOf(DEFAULT_ASSISTANT_BIO)
    }
    var editingWorkspaceSpaceId by remember(uiState.userId) { mutableStateOf<Long?>(null) }
    var workspaceSecondaryCodes by remember(uiState.userId) {
        mutableStateOf(defaultVisibleSecondaryFeatureCodes())
    }

    LaunchedEffect(autoOpenAssistantSpaceId, uiState.assistantPersonaBySpace, uiState.spaces.size) {
        val targetSpaceId = autoOpenAssistantSpaceId ?: return@LaunchedEffect
        if (editingPersonaSpaceId != null) return@LaunchedEffect
        if (uiState.spaces.none { it.id == targetSpaceId }) return@LaunchedEffect
        val persona = uiState.assistantPersonaBySpace[targetSpaceId]
        val personaDraft = buildLearningSpacePersonaDraft(persona)
        personaName = personaDraft.assistantName
        personaAvatarKey = personaDraft.assistantAvatarKey
        personaBio = personaDraft.assistantBio
        editingPersonaSpaceId = targetSpaceId
        onAssistantEditorOpened()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.98f))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 12.dp,
                top = 10.dp,
                end = 12.dp,
                bottom = LearningUiStyle.pageBottomSafePadding
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onBack) { Text("返回") }
                        Text(
                            text = "空间管理",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(onClick = onRefresh) { Text("刷新") }
                    }
                }
            }

            if (uiState.spaces.isEmpty() && !uiState.isLoading) {
                item {
                    HintCard("暂无学习空间。")
                }
            }

            items(uiState.spaces, key = { it.id }) { space ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (uiState.currentSpace?.id == space.id) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = space.displayNameText(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = space.targetExamDateLabel(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onActivateSpace(space.id) },
                                enabled = !uiState.isMutating,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (uiState.currentSpace?.id == space.id) "当前空间" else "设为当前")
                            }
                            OutlinedButton(
                                onClick = onOpenAiSettings,
                                enabled = !uiState.isMutating,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("编辑")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val personaDraft = buildLearningSpacePersonaDraft(
                                        uiState.assistantPersonaBySpace[space.id]
                                    )
                                    personaName = personaDraft.assistantName
                                    personaAvatarKey = personaDraft.assistantAvatarKey
                                    personaBio = personaDraft.assistantBio
                                    editingPersonaSpaceId = space.id
                                },
                                enabled = !uiState.isMutating,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("AI助理")
                            }
                            OutlinedButton(
                                onClick = {
                                    val savedCodes = uiState.workspaceConfigBySpace[space.id]?.secondaryFeatures
                                    val preset = detectLearningSpacePreset(space.displayNameText())
                                    workspaceSecondaryCodes = normalizeSecondaryFeatureCodes(
                                        savedCodes ?: defaultVisibleSecondaryFeatureCodes(preset),
                                        preset = preset
                                    )
                                    editingWorkspaceSpaceId = space.id
                                },
                                enabled = !uiState.isMutating,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("小功能")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = { deletingSpaceId = space.id },
                                enabled = !uiState.isMutating,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("删除")
                            }
                        }
                    }
                }
            }
        }
    }

    if (deletingSpaceId != null) {
        val targetSpaceId = deletingSpaceId ?: return
        AlertDialog(
            onDismissRequest = { deletingSpaceId = null },
            title = { Text("删除空间") },
            text = { Text("删除后不可恢复，确认继续？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSpace(targetSpaceId)
                        deletingSpaceId = null
                    }
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingSpaceId = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (editingPersonaSpaceId != null) {
        val targetSpaceId = editingPersonaSpaceId ?: return
        AlertDialog(
            onDismissRequest = { editingPersonaSpaceId = null },
            title = { Text("自定义AI助理") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = personaName,
                        onValueChange = { personaName = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("助理名称") }
                    )
                    OutlinedTextField(
                        value = personaAvatarKey,
                        onValueChange = { personaAvatarKey = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("头像Key（book/star/coach）") }
                    )
                    OutlinedTextField(
                        value = personaBio,
                        onValueChange = { personaBio = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        label = { Text("人物简介（20-100字）") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateAssistantPersona(
                            targetSpaceId,
                            personaName.trim(),
                            personaAvatarKey.trim(),
                            personaBio.trim()
                        )
                        editingPersonaSpaceId = null
                    },
                    enabled = personaName.isNotBlank()
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPersonaSpaceId = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (editingWorkspaceSpaceId != null) {
        val targetSpaceId = editingWorkspaceSpaceId ?: return
        val targetSpace = uiState.spaces.firstOrNull { it.id == targetSpaceId }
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
                onUpdateWorkspaceConfig(targetSpaceId, workspaceSecondaryCodes)
                editingWorkspaceSpaceId = null
            }
        )
    }
}

@Composable
private fun SpaceTemplateSelector(
    options: List<SpaceTemplateOption>,
    selectedCode: String,
    onSelected: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            val selected = option.code == selectedCode
            OutlinedButton(
                onClick = { onSelected(option.code) },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(
                    width = if (selected) 1.2.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    }
                )
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Text(
                        text = option.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.84f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(
            width = if (selected) 1.2.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.36f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = space.displayNameText(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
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
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = when {
                    pending -> "切换中"
                    selected -> "当前"
                    else -> "进入"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun HintCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
