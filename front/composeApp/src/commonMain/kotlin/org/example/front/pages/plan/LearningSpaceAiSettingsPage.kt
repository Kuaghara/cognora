package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.SpaceAssistantPersona
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun LearningSpaceAiSettingsPage(
    spaceName: String,
    persona: SpaceAssistantPersona?,
    isSaving: Boolean,
    onBack: () -> Unit,
    onSave: (
        assistantName: String,
        assistantAvatarKey: String,
        assistantBio: String
    ) -> Unit
) {
    val viewModel: LearningSpaceAiSettingsViewModel = koinViewModel(
        key = "learning-space-ai-settings-${persona?.spaceId ?: spaceName}"
    )
    val state by viewModel.state.collectAsState()
    val latestOnBack by rememberUpdatedState(onBack)
    val latestOnSave by rememberUpdatedState(onSave)
    val avatarOptions = remember { listOf("coach", "star", "book") }

    LaunchedEffect(viewModel, spaceName, persona, isSaving) {
        viewModel.dispatch(
            LearningSpaceAiSettingsIntent.Sync(
                spaceName = spaceName,
                persona = persona,
                isSaving = isSaving
            )
        )
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is LearningSpaceAiSettingsEffect.Save -> latestOnSave(
                    effect.assistantName,
                    effect.assistantAvatarKey,
                    effect.assistantBio
                )
            }
        }
    }

    val normalizedName = state.normalizedName
    val normalizedBio = state.normalizedBio
    val nameError = state.nameError
    val bioError = state.bioError

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.82f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = latestOnBack, enabled = !state.isSaving) { Text("返回") }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("专属AI设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("空间：$spaceName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        TextButton(
                            onClick = { viewModel.dispatch(LearningSpaceAiSettingsIntent.Save) },
                            enabled = state.canSave
                        ) { Text(if (state.isSaving) "保存中..." else "保存") }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("基础配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = state.assistantName,
                            onValueChange = {
                                viewModel.dispatch(LearningSpaceAiSettingsIntent.UpdateName(it))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("助教名称（2-16）") },
                            isError = nameError != null,
                            supportingText = { if (nameError != null) Text(nameError) }
                        )
                        Text("头像预设", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(avatarOptions) { item ->
                                FilterChip(
                                    selected = state.assistantAvatarKey == item,
                                    onClick = {
                                        viewModel.dispatch(LearningSpaceAiSettingsIntent.UpdateAvatar(item))
                                    },
                                    label = { Text(item) }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("人物简介", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = state.assistantBio,
                            onValueChange = {
                                viewModel.dispatch(LearningSpaceAiSettingsIntent.UpdateBio(it))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 4,
                            maxLines = 6,
                            label = { Text("20-100 字，纯文字") },
                            isError = bioError != null,
                            supportingText = {
                                if (bioError != null) {
                                    Text(bioError)
                                } else {
                                    Text("当前 ${normalizedBio.length} 字")
                                }
                            }
                        )
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("卡片预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("名称：${normalizedName.ifBlank { DEFAULT_ASSISTANT_NAME }}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            normalizedBio.ifBlank { DEFAULT_ASSISTANT_BIO },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

