package org.example.front.pages.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.plan.PlanStore
import org.example.front.platform.AppSettingsData
import org.example.front.platform.LoginSessionData
import org.example.front.platform.LoginSessionStore
import org.example.front.platform.PhotoInputBridge
import org.example.front.platform.ThemeMode
import org.example.front.platform.UserAvatarStore
import kotlin.time.Clock

private data class AvatarOption(
    val key: String,
    val title: String,
    val symbol: String
)

private val AvatarOptions = listOf(
    AvatarOption("book", "书卷", "书"),
    AvatarOption("cat", "小猫", "猫"),
    AvatarOption("star", "星星", "星"),
    AvatarOption("rocket", "火箭", "箭"),
    AvatarOption("leaf", "绿叶", "叶"),
    AvatarOption("sun", "太阳", "阳")
)

@Composable
fun ProfilePage(
    user: UserProfile?,
    apiClient: EduApiClient,
    settings: AppSettingsData,
    onSettingsChange: (AppSettingsData) -> Unit,
    onProfileUpdated: (UserProfile) -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    PlanStore.ensureSeed(today)
    val summary = PlanStore.todaySummary(today)
    val nickname = user?.displayName?.ifBlank { null } ?: "游客"
    val avatarKey = user?.avatarKey ?: "book"
    var customAvatarBase64 by remember(user?.userId) {
        mutableStateOf(user?.userId?.let { UserAvatarStore.load(it) })
    }
    var showEditor by rememberSaveable(user?.userId) { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(
                start = 12.dp,
                top = 10.dp,
                end = 12.dp,
                bottom = LearningUiStyle.pageBottomSafePadding
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                ProfileHeaderCard(
                    user = user,
                    nickname = nickname,
                    avatarKey = avatarKey,
                    customAvatarBase64 = customAvatarBase64,
                    onLogin = onLogin,
                    onLogout = onLogout,
                    onEditProfile = if (user != null) ({ showEditor = true }) else null
                )
            }

            item {
                LearningSummaryCard(
                    todayTaskCount = summary.todayTaskCount,
                    activeLongTermCount = summary.activeLongTermCount,
                    weekPlannedCount = summary.weekPlannedCount,
                    todayCreatedCount = summary.todayCreatedCount
                )
            }

            item {
                SettingsCard(
                    settings = settings,
                    onSettingsChange = onSettingsChange
                )
            }

            item {
                SystemCard()
            }
        }

        if (user != null) {
            AnimatedVisibility(
                visible = showEditor,
                enter = expandIn(expandFrom = Alignment.TopCenter) + fadeIn(),
                exit = shrinkOut(shrinkTowards = Alignment.TopCenter) + fadeOut()
            ) {
                ProfileEditorOverlay(
                    initialUser = user,
                    initialCustomAvatarBase64 = customAvatarBase64,
                    apiClient = apiClient,
                    onDismiss = { showEditor = false },
                    onSaved = { updated, latestCustomAvatar ->
                        customAvatarBase64 = latestCustomAvatar
                        onProfileUpdated(updated)
                        showEditor = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ProfileHeaderCard(
    user: UserProfile?,
    nickname: String,
    avatarKey: String,
    customAvatarBase64: String?,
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

            Text(nickname, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            if (user == null) {
                Text("当前未登录，登录后可同步个人学习数据。")
                Button(onClick = onLogin, modifier = Modifier.fillMaxWidth()) {
                    Text("登录 / 注册")
                }
            } else {
                Text("用户名：${user.username}")
                Text("用户ID：${user.userId}", style = MaterialTheme.typography.bodySmall)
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
private fun AvatarBubble(
    avatarKey: String,
    customAvatarBase64: String? = null,
    size: androidx.compose.ui.unit.Dp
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
private fun LearningSummaryCard(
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
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SettingsCard(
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
private fun SystemCard() {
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
            Text("后续将支持 DeepSeek v4 主链路 + 本地兜底链路切换。", style = MaterialTheme.typography.bodySmall)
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

@Composable
private fun ProfileEditorOverlay(
    initialUser: UserProfile,
    initialCustomAvatarBase64: String?,
    apiClient: EduApiClient,
    onDismiss: () -> Unit,
    onSaved: (UserProfile, String?) -> Unit
) {
    var username by rememberSaveable(initialUser.userId) { mutableStateOf(initialUser.username) }
    var displayName by rememberSaveable(initialUser.userId) { mutableStateOf(initialUser.displayName) }
    var avatarKey by rememberSaveable(initialUser.userId) { mutableStateOf(initialUser.avatarKey) }
    var customAvatarBase64 by remember(initialUser.userId) { mutableStateOf(initialCustomAvatarBase64) }
    var currentPassword by rememberSaveable(initialUser.userId) { mutableStateOf("") }
    var newPassword by rememberSaveable(initialUser.userId) { mutableStateOf("") }
    var confirmPassword by rememberSaveable(initialUser.userId) { mutableStateOf("") }
    var isSaving by rememberSaveable(initialUser.userId) { mutableStateOf(false) }
    var errorMessage by rememberSaveable(initialUser.userId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val editorFieldShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.08f))
    ) {
        Card(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 8.dp),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "取消",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable(enabled = !isSaving) { onDismiss() }
                    )
                    Text("编辑资料", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (isSaving) "保存中" else "保存",
                        color = if (isSaving) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(enabled = !isSaving) {
                            val trimmedUsername = username.trim()
                            val trimmedDisplayName = displayName.trim()
                            val trimmedCurrentPwd = currentPassword.trim()
                            val trimmedNewPwd = newPassword.trim()
                            val trimmedConfirmPwd = confirmPassword.trim()

                            when {
                                trimmedUsername.length !in 3..64 -> {
                                    errorMessage = "用户名长度需在 3~64 之间"
                                }

                                trimmedDisplayName.isBlank() -> {
                                    errorMessage = "称呼不能为空"
                                }

                                trimmedNewPwd.isNotBlank() && trimmedCurrentPwd.isBlank() -> {
                                    errorMessage = "修改密码需要先填写当前密码"
                                }

                                trimmedNewPwd.isNotBlank() && trimmedNewPwd != trimmedConfirmPwd -> {
                                    errorMessage = "两次输入的新密码不一致"
                                }

                                trimmedNewPwd.isNotBlank() && trimmedNewPwd.length !in 6..64 -> {
                                    errorMessage = "新密码长度需在 6~64 之间"
                                }

                                else -> {
                                    isSaving = true
                                    errorMessage = null
                                    scope.launch {
                                        val effectiveAvatarKey =
                                            if (avatarKey == "custom" && !customAvatarBase64.isNullOrBlank()) {
                                                "custom"
                                            } else {
                                                avatarKey
                                            }
                                        val result = apiClient.updateProfile(
                                            ProfileUpdateRequest(
                                                userId = initialUser.userId,
                                                username = trimmedUsername,
                                                displayName = trimmedDisplayName,
                                                avatarKey = effectiveAvatarKey,
                                                currentPassword = trimmedCurrentPwd.ifBlank { null },
                                                newPassword = trimmedNewPwd.ifBlank { null }
                                            )
                                        )
                                        result.fold(
                                            onSuccess = { updated ->
                                                val latestCustomAvatar = if (effectiveAvatarKey == "custom") {
                                                    customAvatarBase64
                                                } else {
                                                    null
                                                }
                                                if (latestCustomAvatar.isNullOrBlank()) {
                                                    UserAvatarStore.clear(initialUser.userId)
                                                } else {
                                                    UserAvatarStore.save(initialUser.userId, latestCustomAvatar)
                                                }
                                                val session = LoginSessionStore.load()
                                                if (session != null) {
                                                    LoginSessionStore.save(
                                                        LoginSessionData(
                                                            username = trimmedUsername,
                                                            password = trimmedNewPwd.ifBlank { session.password }
                                                        )
                                                    )
                                                }
                                                isSaving = false
                                                onSaved(updated, latestCustomAvatar)
                                            },
                                            onFailure = { error ->
                                                isSaving = false
                                                errorMessage = error.message ?: "保存失败，请稍后重试"
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))

                if (isSaving) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("正在同步资料到服务器...")
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("头像", fontWeight = FontWeight.SemiBold)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    AvatarBubble(
                                        avatarKey = avatarKey,
                                        customAvatarBase64 = customAvatarBase64,
                                        size = 58.dp
                                    )
                                    Text("选择一个你喜欢的头像风格", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        enabled = !isSaving,
                                        onClick = {
                                            scope.launch {
                                                val result = PhotoInputBridge.captureByCameraBase64()
                                                result.onSuccess { image ->
                                                    customAvatarBase64 = image
                                                    avatarKey = "custom"
                                                    errorMessage = null
                                                }.onFailure { error ->
                                                    errorMessage = error.message ?: "拍照失败，请稍后重试"
                                                }
                                            }
                                        }
                                    ) {
                                        Text("拍照")
                                    }
                                    OutlinedButton(
                                        enabled = !isSaving,
                                        onClick = {
                                            scope.launch {
                                                val result = PhotoInputBridge.pickImageFromGalleryBase64()
                                                result.onSuccess { image ->
                                                    customAvatarBase64 = image
                                                    avatarKey = "custom"
                                                    errorMessage = null
                                                }.onFailure { error ->
                                                    errorMessage = error.message ?: "选择图片失败，请稍后重试"
                                                }
                                            }
                                        }
                                    ) {
                                        Text("相册")
                                    }
                                    if (avatarKey == "custom") {
                                        OutlinedButton(
                                            enabled = !isSaving,
                                            onClick = {
                                                avatarKey = "book"
                                                customAvatarBase64 = null
                                                errorMessage = null
                                            }
                                        ) {
                                            Text("默认")
                                        }
                                    }
                                }
                                AvatarOptions.chunked(3).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        row.forEach { option ->
                                            FilterChip(
                                                selected = avatarKey == option.key,
                                                onClick = {
                                                    avatarKey = option.key
                                                    errorMessage = null
                                                },
                                                label = { Text(option.title) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = {
                                displayName = it
                                errorMessage = null
                            },
                            label = { Text("称呼") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                errorMessage = null
                            },
                            label = { Text("用户名") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = currentPassword,
                            onValueChange = {
                                currentPassword = it
                                errorMessage = null
                            },
                            label = { Text("当前密码（不改密可留空）") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = {
                                newPassword = it
                                errorMessage = null
                            },
                            label = { Text("新密码") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                errorMessage = null
                            },
                            label = { Text("确认新密码") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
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
