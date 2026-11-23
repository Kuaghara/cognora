package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_assistant
import front.composeapp.generated.resources.ic_feature_bookmark
import front.composeapp.generated.resources.ic_feature_calendar
import front.composeapp.generated.resources.ic_feature_checklist
import front.composeapp.generated.resources.ic_feature_mic
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_feature_pomodoro
import front.composeapp.generated.resources.ic_feature_progress
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_feature_resource
import front.composeapp.generated.resources.ic_feature_school
import front.composeapp.generated.resources.ic_feature_template
import front.composeapp.generated.resources.ic_feature_timer
import front.composeapp.generated.resources.ic_feature_vocab
import front.composeapp.generated.resources.ic_tab_home
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_spark
import org.example.front.pages.common.V10AppBar
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun HeaderBar(
    title: String,
    onBack: () -> Unit,
    actionText: String,
    onAction: () -> Unit,
    actionEnabled: Boolean = true
) {
    V10AppBar(
        title = title,
        navigationIcon = Res.drawable.ic_v10_back,
        navigationDescription = "返回",
        onNavigationClick = onBack,
        actionIcon = Res.drawable.ic_v10_spark,
        actionDescription = actionText,
        onActionClick = onAction,
    )
}

@Composable
internal fun FeatureCard(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.background),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard),
        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
    ) {
        Column(
            modifier = Modifier.padding(UiTokens.Spacing.space16),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = UiTokens.Colors.text)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = UiTokens.Colors.hint)
        }
    }
}

@Composable
internal fun SmallFeatureCard(iconKey: String?, title: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .size(width = 92.dp, height = 92.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.surface),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard),
        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(UiTokens.Spacing.space10),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (iconKey == null) {
                Text("+", style = MaterialTheme.typography.titleMedium)
            } else {
                Icon(
                    painter = painterResource(featureIconDrawable(iconKey)),
                    contentDescription = null,
                    tint = UiTokens.Colors.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = UiTokens.Colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun MetricCard(modifier: Modifier, title: String, value: String, subtitle: String) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.surface),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard),
        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = UiTokens.Colors.hint, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, color = UiTokens.Colors.text, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = UiTokens.Colors.hint, maxLines = 1)
        }
    }
}

@Composable
internal fun HintCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.surface),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint
        )
    }
}

@Composable
internal fun ConclusionBlock(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(content, style = MaterialTheme.typography.bodySmall, color = UiTokens.Colors.hint)
    }
}

@Composable
internal fun ConclusionActionBlock(title: String, actions: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        actions.forEach { action ->
            Text("• $action", style = MaterialTheme.typography.bodySmall, color = UiTokens.Colors.hint)
        }
    }
}

@Composable
internal fun ArrangeFeatureCard(
    iconKey: String,
    title: String,
    subtitle: String,
    showLeft: Boolean,
    showRight: Boolean,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onPrimary: () -> Unit,
    primaryText: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.card),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.background),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard),
        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    painter = painterResource(featureIconDrawable(iconKey)),
                    contentDescription = null,
                    tint = UiTokens.Colors.primary,
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = UiTokens.Colors.hint)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPrimary, modifier = Modifier.weight(1f)) { Text(primaryText) }
                if (showLeft) OutlinedButton(onClick = onMoveLeft) { Text("←") }
                if (showRight) OutlinedButton(onClick = onMoveRight) { Text("→") }
            }
        }
    }
}

internal fun featureIconDrawable(iconKey: String): DrawableResource {
    return when (iconKey) {
        "assistant" -> Res.drawable.ic_feature_assistant
        "photo" -> Res.drawable.ic_feature_photo
        "mic" -> Res.drawable.ic_feature_mic
        "checklist" -> Res.drawable.ic_feature_checklist
        "progress" -> Res.drawable.ic_feature_progress
        "school" -> Res.drawable.ic_feature_school
        "bookmark" -> Res.drawable.ic_feature_bookmark
        "vocab" -> Res.drawable.ic_feature_vocab
        "timer" -> Res.drawable.ic_feature_timer
        "template" -> Res.drawable.ic_feature_template
        "reading" -> Res.drawable.ic_feature_reading
        "pomodoro" -> Res.drawable.ic_feature_pomodoro
        "calendar" -> Res.drawable.ic_feature_calendar
        "resource" -> Res.drawable.ic_feature_resource
        else -> Res.drawable.ic_tab_home
    }
}

internal fun curatedReaderParagraphs(raw: String): List<String> =
    normalizeCuratedContentForDisplay(raw)
        .split("\n")
        .map { it.trim() }
        .filter { it.isNotBlank() }

internal fun curatedReaderBody(raw: String): String =
    curatedReaderParagraphs(raw).joinToString("\n\n")
internal fun normalizeCuratedContentForDisplay(raw: String): String {
    return raw
        .replace("\\r\\n", "\n")
        .replace("\\n", "\n")
        .replace("/n", "\n")
        .replace("\r\n", "\n")
        .trim()
}
