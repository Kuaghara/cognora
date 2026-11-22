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
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_spark
import org.example.front.model.SpaceAssistantPersona
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.ui.theme.UiTokens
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        V10AppBar(
            title = "专属 AI 设置",
            subtitle = "空间：$spaceName",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回",
            onNavigationClick = latestOnBack,
            actionIcon = Res.drawable.ic_v10_spark,
            actionDescription = if (state.isSaving) "保存中" else "保存",
            onActionClick = {
                if (state.canSave) {
                    viewModel.dispatch(LearningSpaceAiSettingsIntent.Save)
                }
            },
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space18,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space24
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16)
        ) {
            item {
                V10Card {
                    Column(
                        modifier = Modifier.padding(UiTokens.Spacing.space16),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)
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
                        Text("头像预设", style = MaterialTheme.typography.bodySmall, color = UiTokens.Colors.hint)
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
                V10Card {
                    Column(
                        modifier = Modifier.padding(UiTokens.Spacing.space16),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)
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
                V10Card(color = UiTokens.Colors.primarySoft, borderColor = UiTokens.Colors.primary.copy(alpha = 0.12f)) {
                    Column(
                        modifier = Modifier.padding(UiTokens.Spacing.space16),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)
                    ) {
                        Text("卡片预览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("名称：${normalizedName.ifBlank { DEFAULT_ASSISTANT_NAME }}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            normalizedBio.ifBlank { DEFAULT_ASSISTANT_BIO },
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

