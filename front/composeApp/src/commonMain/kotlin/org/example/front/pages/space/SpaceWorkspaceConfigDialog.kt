package org.example.front.pages.space

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.pages.plan.moveSecondaryFeatureCode
import org.example.front.pages.plan.secondaryFeatureMetaByCode
import org.example.front.pages.plan.supportedSecondaryFeatureMeta
import org.example.front.ui.theme.UiTokens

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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "配置小功能 · $spaceName",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "启用列表（前4个会显示在学习成果空间首屏）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                enabledCodes.forEachIndexed { index, code ->
                    val meta = secondaryFeatureMetaByCode(code) ?: return@forEachIndexed
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.surface),
                        border = androidx.compose.foundation.BorderStroke(
                            UiTokens.Sizes.hairline,
                            UiTokens.Colors.borderCard
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = meta.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = meta.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        onCodesChange(moveSecondaryFeatureCode(enabledCodes, index, index - 1))
                                    },
                                    enabled = index > 0 && !isSaving,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("上移")
                                }
                                OutlinedButton(
                                    onClick = {
                                        onCodesChange(moveSecondaryFeatureCode(enabledCodes, index, index + 1))
                                    },
                                    enabled = index < enabledCodes.lastIndex && !isSaving,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("下移")
                                }
                                OutlinedButton(
                                    onClick = {
                                        onCodesChange(enabledCodes.filterNot { it == code })
                                    },
                                    enabled = !isSaving,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("隐藏")
                                }
                            }
                        }
                    }
                }

                if (disabledCodes.isNotEmpty()) {
                    Text(
                        text = "未启用",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    disabledCodes.forEach { code ->
                        val meta = secondaryFeatureMetaByCode(code) ?: return@forEach
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(UiTokens.Radius.control),
                            colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.background),
                            border = androidx.compose.foundation.BorderStroke(
                                UiTokens.Sizes.hairline,
                                UiTokens.Colors.borderCard
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = meta.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = meta.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiTokens.Colors.hint
                                    )
                                }
                                TextButton(
                                    onClick = { onCodesChange(enabledCodes + code) },
                                    enabled = !isSaving
                                ) {
                                    Text("显示")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onSave,
                enabled = !isSaving
            ) {
                Text(if (isSaving) "保存中..." else "保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving
            ) {
                Text("取消")
            }
        }
    )
}
