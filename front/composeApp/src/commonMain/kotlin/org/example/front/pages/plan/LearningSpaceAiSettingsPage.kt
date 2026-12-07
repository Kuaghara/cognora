package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_feature_school
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_spark
import org.example.front.model.SpaceAssistantPersona
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SelectableChip
import org.example.front.pages.common.v10InputColors
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.jetbrains.compose.resources.DrawableResource
import org.koin.compose.viewmodel.koinViewModel

internal data class AssistantAvatarPreset(
    val key: String,
    val label: String,
    val tagline: String,
    val icon: DrawableResource,
    val tint: Color,
    val softBackground: Color,
)

internal fun assistantAvatarPresets(): List<AssistantAvatarPreset> = listOf(
    AssistantAvatarPreset(
        key = "coach",
        label = "督学教练",
        tagline = "节奏拆解",
        icon = Res.drawable.ic_feature_school,
        tint = UiTokens.Colors.primary,
        softBackground = UiTokens.Colors.primarySoft,
    ),
    AssistantAvatarPreset(
        key = "star",
        label = "灵感星探",
        tagline = "启发引导",
        icon = Res.drawable.ic_v10_spark,
        tint = UiTokens.Colors.memorize,
        softBackground = UiTokens.Colors.memorizeSoft,
    ),
    AssistantAvatarPreset(
        key = "book",
        label = "学科书童",
        tagline = "精讲答疑",
        icon = Res.drawable.ic_feature_reading,
        tint = UiTokens.Colors.reading,
        softBackground = UiTokens.Colors.readingSoft,
    ),
)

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
    val avatarPresets = remember { assistantAvatarPresets() }
    val bioTemplates = remember {
        listOf(
            "严谨督学" to "专注学习节奏拆解与错题复盘，每次回答先给结论再分步骤讲解，提醒当日未完成任务。",
            "温和精讲" to "语气温和耐心，擅长用生活化类比拆解难懂概念，帮助建立知识框架并巩固高频考点。"
        )
    }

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
    val selectedPreset = avatarPresets.firstOrNull { it.key == state.assistantAvatarKey }
        ?: avatarPresets.first()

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
            .imePadding()
    ) {
        V10AppBar(
            title = "专属 AI 助教",
            subtitle = "空间：$spaceName",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回",
            onNavigationClick = latestOnBack,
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
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16)
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(UiTokens.Radius.form),
                    color = UiTokens.Colors.darkSurface,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(UiTokens.Spacing.space18),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
                        verticalAlignment = Alignment.Top,
                    ) {
                        V10IconBadge(
                            icon = selectedPreset.icon,
                            contentDescription = selectedPreset.label,
                            tint = UiTokens.Colors.darkSurface,
                            background = UiTokens.Colors.accent,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = normalizedName.ifBlank { DEFAULT_ASSISTANT_NAME },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = UiTokens.Colors.onDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                V10Pill(
                                    text = selectedPreset.label,
                                    foreground = UiTokens.Colors.darkSurface,
                                    background = UiTokens.Colors.accent,
                                )
                            }
                            Text(
                                text = normalizedBio.ifBlank { DEFAULT_ASSISTANT_BIO },
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.onDarkSoft,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            item {
                V10Card(
                    color = UiTokens.Colors.surface,
                    borderColor = UiTokens.Colors.border,
                    contentPadding = PaddingValues(UiTokens.Spacing.space16),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "助教形象",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.text,
                            )
                            Text(
                                text = "用于对话与伴读头像",
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.hint,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                        ) {
                            avatarPresets.forEach { preset ->
                                val selected = state.assistantAvatarKey == preset.key
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(UiTokens.Radius.radius14))
                                        .clickable(enabled = !state.isSaving) {
                                            viewModel.dispatch(
                                                LearningSpaceAiSettingsIntent.UpdateAvatar(preset.key)
                                            )
                                        },
                                    shape = RoundedCornerShape(UiTokens.Radius.radius14),
                                    color = if (selected) UiTokens.Colors.primarySoft else UiTokens.Colors.background,
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else UiTokens.Sizes.hairline,
                                        color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.border,
                                    ),
                                    shadowElevation = UiTokens.Elevation.none,
                                ) {
                                    Column(
                                        modifier = Modifier.padding(
                                            horizontal = UiTokens.Spacing.space8,
                                            vertical = UiTokens.Spacing.space12,
                                        ),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                                    ) {
                                        V10IconBadge(
                                            icon = preset.icon,
                                            contentDescription = preset.label,
                                            tint = preset.tint,
                                            background = if (selected) UiTokens.Colors.background else preset.softBackground,
                                            size = UiTokens.Spacing.space40,
                                        )
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.text,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = if (selected) "✓ 已选" else preset.tagline,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) UiTokens.Colors.primaryStrong else UiTokens.Colors.hint,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = state.assistantName,
                            onValueChange = {
                                viewModel.dispatch(LearningSpaceAiSettingsIntent.UpdateName(it))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isSaving,
                            singleLine = true,
                            label = { Text("助教名称（2-16 字）") },
                            placeholder = { Text("例如：考研数学督学官") },
                            trailingIcon = if (state.assistantName.isNotEmpty() && !state.isSaving) {
                                {
                                    V10IconButton(
                                        icon = Res.drawable.ic_v10_close,
                                        contentDescription = "清空名称",
                                        onClick = {
                                            viewModel.dispatch(LearningSpaceAiSettingsIntent.UpdateName(""))
                                        },
                                    )
                                }
                            } else {
                                null
                            },
                            isError = nameError != null,
                            supportingText = {
                                Text(
                                    text = nameError ?: "${normalizedName.length} / 16",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                )
                            },
                            shape = RoundedCornerShape(UiTokens.Radius.input),
                            colors = v10InputColors(),
                        )
                    }
                }
            }

            item {
                V10Card(
                    color = UiTokens.Colors.surface,
                    borderColor = UiTokens.Colors.border,
                    contentPadding = PaddingValues(UiTokens.Spacing.space16),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "人设与风格说明",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.text,
                            )
                            Text(
                                text = "${normalizedBio.length} / 100",
                                style = MaterialTheme.typography.labelMedium.tabularNums(),
                                fontWeight = FontWeight.SemiBold,
                                color = if (bioError != null) UiTokens.Colors.error else UiTokens.Colors.primaryStrong,
                            )
                        }

                        OutlinedTextField(
                            value = state.assistantBio,
                            onValueChange = {
                                viewModel.dispatch(LearningSpaceAiSettingsIntent.UpdateBio(it))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isSaving,
                            minLines = 4,
                            maxLines = 6,
                            label = { Text("人物简介（20-100 字，纯文字）") },
                            placeholder = { Text("描述助教的讲解风格、关注学科或提醒方式…") },
                            isError = bioError != null,
                            supportingText = {
                                Text(bioError ?: "该简介会同步给本空间 AI 助学团作为风格指引")
                            },
                            shape = RoundedCornerShape(UiTokens.Radius.input),
                            colors = v10InputColors(),
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                            Text(
                                text = "一键套用风格模板",
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.hint,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                items(bioTemplates) { (label, content) ->
                                    V10SelectableChip(
                                        text = label,
                                        selected = normalizedBio == content,
                                        enabled = !state.isSaving,
                                        onClick = {
                                            viewModel.dispatch(
                                                LearningSpaceAiSettingsIntent.UpdateBio(content)
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FooterDock {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                V10PrimaryButton(
                    text = "取消",
                    onClick = latestOnBack,
                    enabled = !state.isSaving,
                    variant = AppButtonVariant.SECONDARY,
                    modifier = Modifier.weight(1f),
                )
                V10PrimaryButton(
                    text = if (state.isSaving) "保存中…" else "保存设置",
                    onClick = { viewModel.dispatch(LearningSpaceAiSettingsIntent.Save) },
                    enabled = state.canSave,
                    variant = AppButtonVariant.PRIMARY,
                    modifier = Modifier.weight(1.6f),
                )
            }
        }
    }
}
