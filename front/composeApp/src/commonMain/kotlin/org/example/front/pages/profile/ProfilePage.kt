package org.example.front.pages.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_menu
import org.example.front.core.edge.EdgeDeviceTier
import org.example.front.core.edge.EdgeModelStatus
import org.example.front.core.edge.EdgeModelUiState
import org.example.front.platform.ThemeMode
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10ProgressBar
import org.example.front.pages.common.V10SectionTitle
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

internal data class AvatarOption(
    val key: String,
    val title: String,
    val symbol: String
)

internal val AvatarOptions = listOf(
    AvatarOption("book", "书卷", "书"),
    AvatarOption("cat", "小猫", "猫"),
    AvatarOption("star", "星星", "星"),
    AvatarOption("rocket", "火箭", "箭"),
    AvatarOption("leaf", "绿叶", "叶"),
    AvatarOption("sun", "太阳", "阳")
)

@Composable
internal fun ProfileScreen(
    uiState: ProfileUiState,
    edgeModelState: EdgeModelUiState = EdgeModelUiState(),
    snackbarHostState: SnackbarHostState,
    onOpenSpaceSwitcher: () -> Unit = {},
    onOpenReport: () -> Unit = {},
    onDownloadEdgeModel: () -> Unit = {},
    onCancelEdgeDownload: () -> Unit = {},
    onBenchmarkEdgeModel: () -> Unit = {},
    onDeleteEdgeModel: () -> Unit = {},
    onResetEdgeModel: () -> Unit = {},
    onIntent: (ProfileUiIntent) -> Unit
) {
    val user = uiState.user
    val nickname = user?.displayName?.ifBlank { null } ?: "游客"
    val avatarKey = user?.avatarKey ?: "book"

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
        ) {
            V10AppBar(
                title = "我的",
                subtitle = "账号与学习偏好",
                navigationIcon = Res.drawable.ic_v10_menu,
                navigationDescription = "切换学习空间",
                onNavigationClick = onOpenSpaceSwitcher,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space18,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18),
            ) {
                item {
                    ProfileIdentity(
                        user = user,
                        nickname = nickname,
                        avatarKey = avatarKey,
                        customAvatarBase64 = uiState.customAvatarBase64,
                        onLogin = { onIntent(ProfileUiIntent.Login) },
                        onEdit = if (user != null) {
                            { onIntent(ProfileUiIntent.OpenEditor) }
                        } else {
                            null
                        },
                    )
                }

                if (!uiState.refreshError.isNullOrBlank()) {
                    item {
                        V10Card(
                            color = UiTokens.Colors.errorSoft,
                            borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = uiState.refreshError.orEmpty(),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.error,
                                )
                                Text(
                                    text = "重试",
                                    modifier = Modifier
                                        .clickable { onIntent(ProfileUiIntent.Retry) }
                                        .padding(UiTokens.Spacing.space6),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                            }
                        }
                    }
                }

                item {
                    V10SectionTitle(
                        title = "偏好设置",
                        modifier = Modifier.padding(top = UiTokens.Spacing.space4),
                    )
                }
                item {
                    V10Card {
                        PreferenceRow(
                            title = "通知偏好",
                            value = if (uiState.settings.notificationEnabled) {
                                "每天 ${uiState.settings.notificationTime}"
                            } else {
                                "已关闭"
                            },
                            onClick = if (uiState.settings.notificationEnabled) {
                                {
                                    onIntent(
                                        ProfileUiIntent.SettingsChanged(
                                            uiState.settings.copy(
                                                notificationTime = nextNotificationTime(
                                                    uiState.settings.notificationTime
                                                )
                                            )
                                        )
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "学习提醒",
                            value = if (uiState.settings.notificationEnabled) "开启" else "关闭",
                            onClick = {
                                onIntent(
                                    ProfileUiIntent.SettingsChanged(
                                        uiState.settings.copy(
                                            notificationEnabled = !uiState.settings.notificationEnabled
                                        )
                                    )
                                )
                            },
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "主题模式",
                            value = uiState.settings.themeMode.label(),
                            onClick = {
                                onIntent(
                                    ProfileUiIntent.SettingsChanged(
                                        uiState.settings.copy(
                                            themeMode = uiState.settings.themeMode.next()
                                        )
                                    )
                                )
                            },
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "学习周报",
                            value = "统计与 AI 解读",
                            onClick = onOpenReport,
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "账号安全",
                            value = "密码与设备",
                            onClick = if (user != null) {
                                { onIntent(ProfileUiIntent.OpenEditor) }
                            } else {
                                { onIntent(ProfileUiIntent.Login) }
                            },
                        )
                    }
                }

                item {
                    V10SectionTitle(title = "AI 与离线")
                }
                item {
                    V10Card {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = UiTokens.Spacing.space16,
                                    vertical = UiTokens.Spacing.space14,
                                ),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                            ) {
                                Text(
                                    text = "允许端侧模型回退",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = "主链路超时后可在设备上轻量解题与判题；模型不可用会明确提示，并尝试规则兜底。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.hint,
                                )
                            }
                            Switch(
                                checked = uiState.settings.enableLocalFallback,
                                onCheckedChange = { checked ->
                                    onIntent(
                                        ProfileUiIntent.SettingsChanged(
                                            uiState.settings.copy(
                                                enableLocalFallback = checked
                                            )
                                        )
                                    )
                                },
                            )
                        }
                        V10HorizontalDivider()
                        EdgeModelManagerSection(
                            state = edgeModelState,
                            onDownload = onDownloadEdgeModel,
                            onCancelDownload = onCancelEdgeDownload,
                            onBenchmark = onBenchmarkEdgeModel,
                            onDelete = onDeleteEdgeModel,
                            onReset = onResetEdgeModel,
                        )
                    }
                }

                item {
                    V10SectionTitle(title = "数据")
                }
                item {
                    V10Card {
                        PreferenceRow(
                            title = "本周做题",
                            value = if (uiState.learningSummary.weeklyProblemCount > 0) {
                                "${uiState.learningSummary.weeklyProblemCount} 道 · 正确率 ${uiState.learningSummary.weeklyProblemAccuracy.toInt()}%"
                            } else {
                                "0 道"
                            },
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "本周背诵",
                            value = if (uiState.learningSummary.weeklyReciteCount > 0) {
                                "${uiState.learningSummary.weeklyReciteCount} 次 · 平均 ${uiState.learningSummary.weeklyReciteAccuracy.toInt()}%"
                            } else {
                                "0 次"
                            },
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "本周排期",
                            value = "${uiState.learningSummary.weekPlannedCount} 项 · 今日 ${uiState.learningSummary.todayTaskCount} 项",
                        )
                    }
                }

                if (user != null) {
                    item {
                        V10PrimaryButton(
                            text = "退出登录",
                            onClick = { onIntent(ProfileUiIntent.Logout) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = UiTokens.Spacing.space8),
                            variant = AppButtonVariant.DANGER,
                        )
                    }
                }
            }
        }

        if (user != null) {
            AnimatedVisibility(
                visible = uiState.isEditorVisible,
                enter = expandIn(expandFrom = Alignment.TopCenter) + fadeIn(),
                exit = shrinkOut(shrinkTowards = Alignment.TopCenter) + fadeOut()
            ) {
                ProfileEditorOverlay(
                    form = uiState.form,
                    customAvatarBase64 = uiState.customAvatarBase64,
                    saveState = uiState.saveState,
                    errorMessage = uiState.editorError,
                    onIntent = onIntent
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 88.dp)
        )
    }
}

@Composable
private fun ProfileIdentity(
    user: org.example.front.model.UserProfile?,
    nickname: String,
    avatarKey: String,
    customAvatarBase64: String?,
    onLogin: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onEdit != null) {
                    Modifier.clickable(onClick = onEdit)
                } else {
                    Modifier
                }
            )
            .padding(vertical = UiTokens.Spacing.space10),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarBubble(
            avatarKey = avatarKey,
            customAvatarBase64 = customAvatarBase64,
            size = 64.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
        ) {
            Text(
                text = nickname,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            Text(
                text = user?.username?.let { "@$it" } ?: "登录后同步学习进度与偏好",
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
            if (user != null) {
                V10Pill(
                    text = "点击编辑资料",
                    foreground = UiTokens.Colors.primaryStrong,
                    background = UiTokens.Colors.primarySoft,
                )
            } else {
                V10PrimaryButton(
                    text = "登录 / 注册",
                    onClick = onLogin,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PreferenceRow(
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(
                horizontal = UiTokens.Spacing.space16,
                vertical = UiTokens.Spacing.space16,
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = UiTokens.Colors.text,
        )
        Text(
            text = if (onClick != null) "$value ›" else value,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
    }
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

private fun ThemeMode.next(): ThemeMode = when (this) {
    ThemeMode.SYSTEM -> ThemeMode.LIGHT
    ThemeMode.LIGHT -> ThemeMode.DARK
    ThemeMode.DARK -> ThemeMode.SYSTEM
}
private fun nextNotificationTime(current: String): String {
    val times = listOf("18:00", "19:00", "20:00", "21:00", "22:00")
    val index = times.indexOf(current).takeIf { it >= 0 } ?: 2
    return times[(index + 1) % times.size]
}

@Composable
private fun EdgeModelManagerSection(
    state: EdgeModelUiState,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onBenchmark: () -> Unit,
    onDelete: () -> Unit,
    onReset: () -> Unit,
) {
    val caps = state.capabilities
    val ramGb = (caps.totalRamMb + 512L) / 1024L
    val freeGb = caps.availableStorageMb / 1024L
    val tierColors = when (state.tier) {
        EdgeDeviceTier.T3, EdgeDeviceTier.T2 -> UiTokens.Colors.primaryStrong to UiTokens.Colors.primarySoft
        EdgeDeviceTier.T1 -> UiTokens.Colors.warning to UiTokens.Colors.warningSoft
        EdgeDeviceTier.T0 -> UiTokens.Colors.hint to UiTokens.Colors.surfaceMuted
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = UiTokens.Spacing.space16,
                vertical = UiTokens.Spacing.space14,
            ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
            ) {
                Text(
                    text = "${state.spec.displayName} · ${state.spec.quantization}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = if (caps.totalRamMb > 0L) {
                        "${ramGb} GB 内存 · ${caps.cpuCores} 核 · 可用 ${freeGb} GB · " +
                            if (caps.supportsVulkan) "Vulkan" else "无 Vulkan"
                    } else {
                        "按需下载并校验 SHA-256（约 ${state.spec.sizeMb} MB）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
            }
            V10Pill(
                text = "${state.tier.code} ${state.tier.title}",
                foreground = tierColors.first,
                background = tierColors.second,
            )
        }

        when (val status = state.status) {
            is EdgeModelStatus.NotSupported -> {
                Text(
                    text = status.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
                if (state.installedFileSizeMb > 0) {
                    V10PrimaryButton(
                        text = "删除已下载模型（${state.installedFileSizeMb} MB）",
                        onClick = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
            }

            EdgeModelStatus.NotInstalled -> {
                Text(
                    text = "未下载（约 ${state.spec.sizeMb} MB，不打包进安装包，支持 SHA-256 校验与随时删除）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
                V10PrimaryButton(
                    text = "按需下载端侧模型",
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                    variant = AppButtonVariant.SECONDARY,
                )
            }

            is EdgeModelStatus.Downloading -> {
                val pct = (status.progress * 100f).toInt().coerceIn(0, 100)
                Text(
                    text = "正在下载模型… $pct%（${status.downloadedMb} / ${status.totalMb} MB）",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.primaryStrong,
                )
                V10ProgressBar(progress = status.progress)
                V10PrimaryButton(
                    text = "取消下载",
                    onClick = onCancelDownload,
                    modifier = Modifier.fillMaxWidth(),
                    variant = AppButtonVariant.SECONDARY,
                )
            }

            EdgeModelStatus.Verifying -> {
                Text(
                    text = "正在校验模型 SHA-256 完整性…",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.primaryStrong,
                )
            }

            EdgeModelStatus.InstalledPendingBenchmark -> {
                Text(
                    text = "已下载并通过 SHA-256 校验（${state.installedFileSizeMb} MB）。请先运行基准测试，达标后自动启用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = "运行基准测试",
                        onClick = onBenchmark,
                        modifier = Modifier.weight(1f),
                        variant = AppButtonVariant.SOFT,
                    )
                    V10PrimaryButton(
                        text = "删除",
                        onClick = onDelete,
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
            }

            EdgeModelStatus.Benchmarking -> {
                Text(
                    text = "正在运行端侧加载与推理基准测试（测量首字耗时与 tok/s）…",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.primaryStrong,
                )
            }

            is EdgeModelStatus.Ready -> {
                val tps = ((status.benchmark.tokensPerSecond * 10.0).toInt() / 10.0)
                Text(
                    text = "已就绪（${state.installedFileSizeMb} MB）· 首字 ${status.benchmark.firstTokenMs} ms · ${tps} tok/s",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.success,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = "重新测速",
                        onClick = onBenchmark,
                        modifier = Modifier.weight(1f),
                        variant = AppButtonVariant.SECONDARY,
                    )
                    V10PrimaryButton(
                        text = "删除模型",
                        onClick = onDelete,
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
            }

            is EdgeModelStatus.AutoDisabled -> {
                Text(
                    text = "已自动停用：${status.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.warning,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = "重置状态",
                        onClick = onReset,
                        modifier = Modifier.weight(1f),
                        variant = AppButtonVariant.SECONDARY,
                    )
                    if (state.installedFileSizeMb > 0) {
                        V10PrimaryButton(
                            text = "删除模型",
                            onClick = onDelete,
                            variant = AppButtonVariant.SECONDARY,
                        )
                    }
                }
            }

            is EdgeModelStatus.Error -> {
                Text(
                    text = status.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.error,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = "重新下载",
                        onClick = onDownload,
                        modifier = Modifier.weight(1f),
                        variant = AppButtonVariant.SECONDARY,
                    )
                    if (state.installedFileSizeMb > 0) {
                        V10PrimaryButton(
                            text = "清理文件",
                            onClick = onDelete,
                            variant = AppButtonVariant.SECONDARY,
                        )
                    }
                }
            }
        }
    }
}
