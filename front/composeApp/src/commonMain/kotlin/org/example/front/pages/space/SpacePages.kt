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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import org.example.front.model.proactivePlan
import org.example.front.model.responseStyle
import org.example.front.model.tone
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
    val templateOptions = uiState.templateOptions.ifEmpty { defaultSpaceTemplateOptions() }
    val defaultTemplateCode = templateOptions.firstOrNull()?.code ?: SPACE_TEMPLATE_CUSTOM
    var draftName by remember(uiState.userId) { mutableStateOf("") }
    var selectedTemplateCode by remember(uiState.userId, defaultTemplateCode) {
        mutableStateOf(defaultTemplateCode)
    }
    val selectedTemplate = templateOptions.firstOrNull { it.code == selectedTemplateCode }
        ?: templateOptions.first()
    val customTemplate = selectedTemplate.code == SPACE_TEMPLATE_CUSTOM || !selectedTemplate.isPreset
    val createEnabled = !uiState.isMutating && (!customTemplate || draftName.isNotBlank())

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
                            options = templateOptions,
                            selectedCode = selectedTemplate.code,
                            onSelected = { selectedTemplateCode = it }
                        )
                        OutlinedTextField(
                            value = draftName,
                            onValueChange = { draftName = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("例如：中考冲刺空间") }
                        )
                        Text(
                            text = if (customTemplate) {
                                "自定义空间需要填写名称"
                            } else {
                                "可留空，默认名称：${selectedTemplate.defaultSpaceName}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { onCreateSpace(selectedTemplate.code, draftName.trim()) },
                            enabled = createEnabled,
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
    val templateOptions = uiState.templateOptions.ifEmpty { defaultSpaceTemplateOptions() }
    val defaultTemplateCode = templateOptions.firstOrNull()?.code ?: SPACE_TEMPLATE_CUSTOM
    var draftName by remember(uiState.userId) { mutableStateOf("") }
    var selectedTemplateCode by remember(uiState.userId, defaultTemplateCode) {
        mutableStateOf(defaultTemplateCode)
    }
    val selectedTemplate = templateOptions.firstOrNull { it.code == selectedTemplateCode }
        ?: templateOptions.first()
    val customTemplate = selectedTemplate.code == SPACE_TEMPLATE_CUSTOM || !selectedTemplate.isPreset
    val createEnabled = !uiState.isMutating && (!customTemplate || draftName.isNotBlank())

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
                            options = templateOptions,
                            selectedCode = selectedTemplate.code,
                            onSelected = { selectedTemplateCode = it }
                        )
                        Text(
                            text = if (customTemplate) {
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
                            value = draftName,
                            onValueChange = { draftName = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("输入空间名") }
                        )
                        Text(
                            text = if (customTemplate) {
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
                                onClick = { onCreateSpace(selectedTemplate.code, draftName.trim()) },
                                enabled = createEnabled,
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
    onUpdateSpace: (Long, String) -> Unit,
    onUpdateAssistantPersona: (Long, String, String, String, String, Boolean) -> Unit,
    onUpdateWorkspaceConfig: (Long, List<String>) -> Unit,
    onOpenAiSettings: () -> Unit,
    autoOpenAssistantSpaceId: Long? = null,
    onAssistantEditorOpened: () -> Unit = {},
    onDeleteSpace: (Long) -> Unit
) {
    var editingSpaceId by remember(uiState.userId) { mutableLongStateOf(-1L) }
    var editingName by remember(uiState.userId) { mutableStateOf("") }
    var deletingSpaceId by remember(uiState.userId) { mutableLongStateOf(-1L) }
    var editingPersonaSpaceId by remember(uiState.userId) { mutableLongStateOf(-1L) }
    var personaName by remember(uiState.userId) { mutableStateOf("学习教练") }
    var personaAvatarKey by remember(uiState.userId) { mutableStateOf("coach") }
    var personaBio by remember(uiState.userId) {
        mutableStateOf("我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。")
    }
    var personaTone by remember(uiState.userId) { mutableStateOf("鼓励型") }
    var personaResponseStyle by remember(uiState.userId) { mutableStateOf("步骤清晰") }
    var personaProactivePlan by remember(uiState.userId) { mutableStateOf(true) }
    var editingWorkspaceSpaceId by remember(uiState.userId) { mutableLongStateOf(-1L) }
    var workspaceSecondaryCodes by remember(uiState.userId) {
        mutableStateOf(defaultVisibleSecondaryFeatureCodes())
    }

    LaunchedEffect(autoOpenAssistantSpaceId, uiState.assistantPersonaBySpace, uiState.spaces.size) {
        val targetSpaceId = autoOpenAssistantSpaceId ?: return@LaunchedEffect
        if (editingPersonaSpaceId > 0L) return@LaunchedEffect
        if (uiState.spaces.none { it.id == targetSpaceId }) return@LaunchedEffect
        val persona = uiState.assistantPersonaBySpace[targetSpaceId]
        personaName = persona?.assistantName ?: "学习教练"
        personaAvatarKey = persona?.assistantAvatarKey ?: "coach"
        personaBio = persona?.assistantBio
            ?: "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
        personaTone = persona?.tone ?: "鼓励型"
        personaResponseStyle = persona?.responseStyle ?: "步骤清晰"
        personaProactivePlan = persona?.proactivePlan ?: true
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
                                /*
                                    editingSpaceId = space.id
                                    editingName = space.displayNameText()
                                },
                                */
                                enabled = !uiState.isMutating,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("编辑")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val persona = uiState.assistantPersonaBySpace[space.id]
                                    personaName = persona?.assistantName ?: "学习教练"
                                    personaAvatarKey = persona?.assistantAvatarKey ?: "coach"
                                    personaTone = persona?.tone ?: "鼓励型"
                                    personaResponseStyle = persona?.responseStyle ?: "步骤清晰"
                                    personaProactivePlan = persona?.proactivePlan ?: true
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
                                    workspaceSecondaryCodes = normalizeSecondaryFeatureCodes(
                                        savedCodes ?: defaultVisibleSecondaryFeatureCodes()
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

    if (editingSpaceId > 0L) {
        AlertDialog(
            onDismissRequest = { editingSpaceId = -1L },
            title = { Text("编辑空间名称") },
            text = {
                OutlinedTextField(
                    value = editingName,
                    onValueChange = { editingName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateSpace(editingSpaceId, editingName.trim())
                        editingSpaceId = -1L
                    },
                    enabled = editingName.isNotBlank()
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSpaceId = -1L }) {
                    Text("取消")
                }
            }
        )
    }

    if (deletingSpaceId > 0L) {
        AlertDialog(
            onDismissRequest = { deletingSpaceId = -1L },
            title = { Text("删除空间") },
            text = { Text("删除后不可恢复，确认继续？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSpace(deletingSpaceId)
                        deletingSpaceId = -1L
                    }
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingSpaceId = -1L }) {
                    Text("取消")
                }
            }
        )
    }

    if (editingPersonaSpaceId > 0L) {
        AlertDialog(
            onDismissRequest = { editingPersonaSpaceId = -1L },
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
                        value = personaTone,
                        onValueChange = { personaTone = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("语气风格（鼓励型/严格型/伙伴型）") }
                    )
                    OutlinedTextField(
                        value = personaResponseStyle,
                        onValueChange = { personaResponseStyle = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("回答风格（步骤清晰/简洁结论/启发提问）") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("主动给学习计划建议")
                        Switch(
                            checked = personaProactivePlan,
                            onCheckedChange = { personaProactivePlan = it }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateAssistantPersona(
                            editingPersonaSpaceId,
                            personaName.trim(),
                            personaAvatarKey.trim(),
                            personaTone.trim(),
                            personaResponseStyle.trim(),
                            personaProactivePlan
                        )
                        editingPersonaSpaceId = -1L
                    },
                    enabled = personaName.isNotBlank()
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPersonaSpaceId = -1L }) {
                    Text("取消")
                }
            }
        )
    }

    if (editingWorkspaceSpaceId > 0L) {
        val targetSpace = uiState.spaces.firstOrNull { it.id == editingWorkspaceSpaceId }
        val targetSpaceName = targetSpace?.displayNameText().orEmpty().ifBlank { "当前空间" }
        SpaceWorkspaceConfigDialog(
            spaceName = targetSpaceName,
            codes = workspaceSecondaryCodes,
            isSaving = uiState.isMutating && uiState.pendingSpaceId == editingWorkspaceSpaceId,
            onCodesChange = { codes ->
                workspaceSecondaryCodes = normalizeSecondaryFeatureCodes(codes)
            },
            onDismiss = { editingWorkspaceSpaceId = -1L },
            onSave = {
                onUpdateWorkspaceConfig(editingWorkspaceSpaceId, workspaceSecondaryCodes)
                editingWorkspaceSpaceId = -1L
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
