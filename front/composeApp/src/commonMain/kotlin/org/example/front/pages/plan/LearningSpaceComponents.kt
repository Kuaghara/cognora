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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            TextButton(onClick = onAction, enabled = actionEnabled) { Text(actionText) }
        }
    }
}

@Composable
internal fun FeatureCard(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SmallFeatureCard(iconKey: String?, title: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .size(width = 82.dp, height = 82.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (iconKey == null) {
                Text("+", style = MaterialTheme.typography.titleMedium)
            } else {
                Icon(
                    painter = painterResource(featureIconDrawable(iconKey)),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun MetricCard(modifier: Modifier, title: String, value: String, subtitle: String) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
internal fun HintCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun ConclusionBlock(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ConclusionActionBlock(title: String, actions: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        actions.forEach { action ->
            Text("• $action", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    painter = painterResource(featureIconDrawable(iconKey)),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

internal fun normalizeCuratedContentForDisplay(raw: String): String {
    return raw
        .replace("\\r\\n", "\n")
        .replace("\\n", "\n")
        .replace("/n", "\n")
        .replace("\r\n", "\n")
        .trim()
}
