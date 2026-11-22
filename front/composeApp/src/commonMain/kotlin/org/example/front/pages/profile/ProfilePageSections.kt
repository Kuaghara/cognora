package org.example.front.pages.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.front.model.UserProfile
import org.example.front.platform.AppSettingsData
import org.example.front.platform.PhotoInputBridge
import org.example.front.platform.ThemeMode

@Composable
internal fun ProfileHeaderCard(
    user: UserProfile?,
    nickname: String,
    avatarKey: String,
    customAvatarBase64: String?,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onEditProfile: (() -> Unit)?
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onEditProfile != null) {
                    Modifier.clickable { onEditProfile() }
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AvatarBubble(
                avatarKey = avatarKey,
                customAvatarBase64 = customAvatarBase64,
                size = 72.dp
            )

            Text(
                text = nickname,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            if (user == null) {
                Text("当前未登录，登录后可同步个人学习数据。")
                Button(onClick = onLogin, modifier = Modifier.fillMaxWidth()) {
                    Text("登录 / 注册")
                }
            } else {
                Text("用户名：${user.username}")
                Text("用户ID：${user.userId}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "学习阶段：${user.grade?.takeIf { it.isNotBlank() } ?: "未设置"}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = if (isRefreshing) "正在刷新资料..." else "刷新资料",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(enabled = !isRefreshing) {
                        onRefresh()
                    }
                )
                Text(
                    "点击卡片编辑资料",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
                    Text("退出登录")
                }
            }
        }
    }
}

@Composable
internal fun AvatarBubble(
    avatarKey: String,
    customAvatarBase64: String? = null,
    size: Dp
) {
    val option = if (avatarKey == "custom") {
        AvatarOption(key = "custom", title = "自定义", symbol = "📷")
    } else {
        AvatarOptions.firstOrNull { it.key == avatarKey } ?: AvatarOptions.first()
    }
    val customBitmap = remember(customAvatarBase64) {
        customAvatarBase64
            ?.takeIf { it.isNotBlank() }
            ?.let { PhotoInputBridge.decodeBase64ToImageBitmap(it) }
    }
    val backgroundColor = when (avatarKey) {
        "cat" -> MaterialTheme.colorScheme.secondaryContainer
        "star" -> MaterialTheme.colorScheme.tertiaryContainer
        "rocket" -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
        "leaf" -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
        "sun" -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
        "custom" -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor),
        contentAlignment = Alignment.Center
    ) {
        if (avatarKey == "custom" && customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = option.symbol,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
internal fun LearningSummaryCard(
    todayTaskCount: Int,
    activeLongTermCount: Int,
    weekPlannedCount: Int,
    todayCreatedCount: Int
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("学习总览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SmallMetricCard(modifier = Modifier.weight(1f), label = "今日任务", value = "$todayTaskCount")
                SmallMetricCard(modifier = Modifier.weight(1f), label = "长期进行中", value = "$activeLongTermCount")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SmallMetricCard(modifier = Modifier.weight(1f), label = "本周排期", value = "$weekPlannedCount")
                SmallMetricCard(modifier = Modifier.weight(1f), label = "今日新增", value = "$todayCreatedCount")
            }
        }
    }
}

@Composable
private fun SmallMetricCard(
    modifier: Modifier,
    label: String,
    value: String
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun SettingsCard(
    settings: AppSettingsData,
    onSettingsChange: (AppSettingsData) -> Unit
) {
    var showThemeSheet by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
            ) {
                Column {
                    SettingArrowRow(
                        title = "主题模式",
                        value = settings.themeMode.label(),
                        onClick = { showThemeSheet = true }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                    SettingSwitchRow(
                        title = "启动本地兜底方案",
                        subtitle = "主链路超时后，自动使用本地OCR/语音转文字继续请求AI",
                        checked = settings.enableLocalFallback,
                        onCheckedChange = { checked ->
                            onSettingsChange(settings.copy(enableLocalFallback = checked))
                        }
                    )
                }
            }
        }
    }

    if (showThemeSheet) {
        ThemeModeSheet(
            selectedMode = settings.themeMode,
            onDismiss = { showThemeSheet = false },
            onSelect = { mode ->
                onSettingsChange(settings.copy(themeMode = mode))
                showThemeSheet = false
            }
        )
    }
}

@Composable
internal fun SystemCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("系统", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("版本：Demo v1.0", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "后续将支持 DeepSeek v4 主链路 + 本地兜底链路切换。",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SettingArrowRow(
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(modifier = Modifier.padding(start = 8.dp)) {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeModeSheet(
    selectedMode: ThemeMode,
    onDismiss: () -> Unit,
    onSelect: (ThemeMode) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text("主题模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("选择全局显示效果", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
        ThemeMode.values().forEachIndexed { index, mode ->
            ThemeModeOptionRow(
                title = mode.label(),
                subtitle = mode.description(),
                selected = selectedMode == mode,
                onClick = { onSelect(mode) }
            )
            if (index != ThemeMode.values().lastIndex) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f),
                    modifier = Modifier.padding(start = 16.dp)
                )
            }
        }
        Box(modifier = Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun ThemeModeOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RadioButton(
            selected = selected,
            onClick = null
        )
    }
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

private fun ThemeMode.description(): String = when (this) {
    ThemeMode.SYSTEM -> "自动跟随手机系统设置"
    ThemeMode.LIGHT -> "白天环境更清晰"
    ThemeMode.DARK -> "夜间阅读更舒适"
}
