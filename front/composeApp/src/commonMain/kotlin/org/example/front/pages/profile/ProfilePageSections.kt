package org.example.front.pages.profile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import org.example.front.platform.PhotoInputBridge
import org.example.front.ui.theme.UiTokens

@Composable
internal fun AvatarBubble(
    avatarKey: String,
    customAvatarBase64: String? = null,
    size: Dp,
) {
    val option = if (avatarKey == "custom") {
        AvatarOption(key = "custom", title = "自定义", symbol = "图")
    } else {
        AvatarOptions.firstOrNull { it.key == avatarKey } ?: AvatarOptions.first()
    }
    val customBitmap = remember(customAvatarBase64) {
        customAvatarBase64
            ?.takeIf { it.isNotBlank() }
            ?.let { PhotoInputBridge.decodeBase64ToImageBitmap(it) }
    }
    val backgroundColor = when (avatarKey) {
        "cat" -> UiTokens.Colors.languageSoft
        "star" -> UiTokens.Colors.memorizeSoft
        "rocket" -> UiTokens.Colors.infoSoft
        "leaf" -> UiTokens.Colors.successSoft
        "sun" -> UiTokens.Colors.warningSoft
        "custom" -> UiTokens.Colors.surfaceMuted
        else -> UiTokens.Colors.primarySoft
    }
    val foreground = when (avatarKey) {
        "cat" -> UiTokens.Colors.language
        "star" -> UiTokens.Colors.memorize
        "rocket" -> UiTokens.Colors.info
        "leaf" -> UiTokens.Colors.success
        "sun" -> UiTokens.Colors.warning
        else -> UiTokens.Colors.primaryStrong
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarKey == "custom" && customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = "自定义头像",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                text = option.symbol,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = foreground,
            )
        }
    }
}
