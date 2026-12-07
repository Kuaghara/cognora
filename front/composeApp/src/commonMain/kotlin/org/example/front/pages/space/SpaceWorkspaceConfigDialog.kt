package org.example.front.pages.space

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.plan.moveSecondaryFeatureCode
import org.example.front.pages.plan.secondaryFeatureMetaByCode
import org.example.front.pages.plan.supportedSecondaryFeatureMeta
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums

@Composable
internal fun SpaceWorkspaceConfigDialog(
    spaceName: String,
    codes: List<String>,
    isSaving: Boolean,
    onCodesChange: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val supported = supportedSecondaryFeatureMeta()
    val supportedCodes = supported.map { it.code }
    val enabledCodes = codes.filter { supportedCodes.contains(it) }
    val disabledCodes = supportedCodes.filterNot { enabledCodes.contains(it) }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            V10AppBar(
                title = "配置空间小功能",
                subtitle = "空间：$spaceName",
                navigationIcon = Res.drawable.ic_v10_back,
                navigationDescription = "返回",
                onNavigationClick = { if (!isSaving) onDismiss() },
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space16,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
            ) {
                item {
                    V10Card(
                        color = UiTokens.Colors.infoSoft,
                        borderColor = UiTokens.Colors.info.copy(alpha = 0.24f),
                        contentPadding = PaddingValues(UiTokens.Spacing.space14),
                    ) {
                        Text(
                            text = "排在前 4 位的小功能会固定展示在空间首屏，可按学习习惯自由调整顺序或隐藏。",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.info,
                        )
                    }
                }

                item {
                    V10SectionTitle(
                        title = "已启用功能",
                        meta = "${enabledCodes.size} 项",
                    )
                }

                if (enabledCodes.isEmpty()) {
                    item {
                        V10Card(
                            color = UiTokens.Colors.surface,
                            contentPadding = PaddingValues(UiTokens.Spacing.space16),
                        ) {
                            Text(
                                text = "当前没有启用的小功能，可在下方重新启用。",
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                    }
                } else {
                    itemsIndexed(enabledCodes, key = { _, code -> "enabled-$code" }) { index, code ->
                        val meta = secondaryFeatureMetaByCode(code) ?: return@itemsIndexed
                        val isPinnedOnHome = index < 4
                        V10Card(
                            color = UiTokens.Colors.surface,
                            borderColor = if (isPinnedOnHome) {
                                UiTokens.Colors.borderStrong
                            } else {
                                UiTokens.Colors.border
                            },
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(UiTokens.Spacing.space36)
                                            .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                            .background(
                                                if (isPinnedOnHome) UiTokens.Colors.primary else UiTokens.Colors.surfaceMuted
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "${index + 1}",
                                            style = MaterialTheme.typography.labelLarge.tabularNums(),
                                            fontWeight = FontWeight.Bold,
                                            color = if (isPinnedOnHome) UiTokens.Colors.onPrimary else UiTokens.Colors.textSecondary,
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = meta.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = UiTokens.Colors.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (isPinnedOnHome) {
                                                V10Pill(
                                                    text = "首屏展示",
                                                    foreground = UiTokens.Colors.primaryStrong,
                                                    background = UiTokens.Colors.primarySoft,
                                                )
                                            }
                                        }
                                        Text(
                                            text = meta.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = UiTokens.Colors.hint,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                ) {
                                    ConfigActionPill(
                                        text = "↑ 上移",
                                        enabled = index > 0 && !isSaving,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            onCodesChange(
                                                moveSecondaryFeatureCode(enabledCodes, index, index - 1)
                                            )
                                        },
                                    )
                                    ConfigActionPill(
                                        text = "↓ 下移",
                                        enabled = index < enabledCodes.lastIndex && !isSaving,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            onCodesChange(
                                                moveSecondaryFeatureCode(enabledCodes, index, index + 1)
                                            )
                                        },
                                    )
                                    ConfigActionPill(
                                        text = "隐藏",
                                        enabled = !isSaving,
                                        isDanger = true,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            onCodesChange(enabledCodes.filterNot { it == code })
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                if (disabledCodes.isNotEmpty()) {
                    item {
                        V10SectionTitle(
                            title = "未启用功能",
                            meta = "${disabledCodes.size} 项",
                        )
                    }

                    items(disabledCodes, key = { code -> "disabled-$code" }) { code ->
                        val meta = secondaryFeatureMetaByCode(code) ?: return@items
                        V10Card(
                            color = UiTokens.Colors.background,
                            borderColor = UiTokens.Colors.border,
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                                ) {
                                    Text(
                                        text = meta.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.text,
                                    )
                                    Text(
                                        text = meta.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiTokens.Colors.hint,
                                    )
                                }
                                V10PrimaryButton(
                                    text = "启用",
                                    onClick = { onCodesChange(enabledCodes + code) },
                                    enabled = !isSaving,
                                    variant = AppButtonVariant.SOFT,
                                )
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
                        onClick = onDismiss,
                        enabled = !isSaving,
                        variant = AppButtonVariant.SECONDARY,
                        modifier = Modifier.weight(1f),
                    )
                    V10PrimaryButton(
                        text = if (isSaving) "保存中…" else "保存配置",
                        onClick = onSave,
                        enabled = !isSaving,
                        variant = AppButtonVariant.PRIMARY,
                        modifier = Modifier.weight(1.6f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigActionPill(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    isDanger: Boolean = false,
    onClick: () -> Unit,
) {
    val fgColor = when {
        !enabled -> UiTokens.Colors.hint.copy(alpha = UiTokens.Alpha.disabled)
        isDanger -> UiTokens.Colors.error
        else -> UiTokens.Colors.primaryStrong
    }
    val bgColor = when {
        !enabled -> UiTokens.Colors.surfaceMuted
        isDanger -> UiTokens.Colors.errorSoft
        else -> UiTokens.Colors.background
    }
    val borderColor = when {
        !enabled -> UiTokens.Colors.border
        isDanger -> UiTokens.Colors.error.copy(alpha = 0.25f)
        else -> UiTokens.Colors.borderStrong
    }

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
            .clip(RoundedCornerShape(UiTokens.Radius.radius10))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.radius10),
        color = bgColor,
        border = BorderStroke(UiTokens.Sizes.hairline, borderColor),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space8,
                vertical = UiTokens.Spacing.space8,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = fgColor,
                maxLines = 1,
            )
        }
    }
}
