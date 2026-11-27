package org.example.front.pages.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * Compose translation of the frozen v10 component layer.
 *
 * Every visual literal here resolves through UiTokens. Feature screens compose
 * these primitives and keep business state outside the presentation layer.
 */
@Composable
fun V10AppBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: DrawableResource? = null,
    navigationDescription: String? = null,
    onNavigationClick: (() -> Unit)? = null,
    actionIcon: DrawableResource? = null,
    actionDescription: String? = null,
    onActionClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(UiTokens.Colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(UiTokens.Sizes.appBarHeight)
                .padding(horizontal = UiTokens.Spacing.appBarHorizontal),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null && onNavigationClick != null) {
                V10IconButton(
                    icon = navigationIcon,
                    contentDescription = navigationDescription,
                    onClick = onNavigationClick,
                )
            } else {
                Spacer(modifier = Modifier.width(UiTokens.Sizes.iconButton))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = UiTokens.Spacing.space4),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = UiTokens.Colors.hint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when {
                actions != null -> actions()
                actionIcon != null && onActionClick != null -> V10IconButton(
                    icon = actionIcon,
                    contentDescription = actionDescription,
                    onClick = onActionClick,
                )
                else -> Spacer(modifier = Modifier.width(UiTokens.Sizes.iconButton))
            }
        }
        HorizontalDivider(
            color = UiTokens.Colors.border,
            thickness = UiTokens.Sizes.hairline,
        )
    }
}

@Composable
fun V10IconButton(
    icon: DrawableResource,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = UiTokens.Colors.textSecondary,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(UiTokens.Sizes.iconButton),
        enabled = enabled,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = if (enabled) tint else UiTokens.Colors.hint.copy(alpha = UiTokens.Alpha.disabled),
            modifier = Modifier.size(UiTokens.Spacing.space22),
        )
    }
}

@Composable
fun V10Card(
    modifier: Modifier = Modifier,
    color: Color = UiTokens.Colors.background,
    borderColor: Color = UiTokens.Colors.borderCard,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(UiTokens.Radius.card),
        colors = CardDefaults.cardColors(containerColor = color),
        border = BorderStroke(UiTokens.Sizes.hairline, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none),
    ) {
        Column(modifier = Modifier.padding(contentPadding)) {
            content()
        }
    }
}

@Composable
fun V10SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
        )
        meta?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
        }
    }
}

@Composable
fun V10Pill(
    text: String,
    modifier: Modifier = Modifier,
    foreground: Color = UiTokens.Colors.primaryStrong,
    background: Color = UiTokens.Colors.primarySoft,
    border: Color = Color.Transparent,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.pillMinHeight)
            .background(background, RoundedCornerShape(UiTokens.Radius.pill))
            .padding(horizontal = UiTokens.Spacing.space10, vertical = UiTokens.Spacing.space4),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun V10IconBadge(
    icon: DrawableResource,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = UiTokens.Colors.primary,
    background: Color = UiTokens.Colors.primarySoft,
    size: Dp = UiTokens.Sizes.touchTarget,
) {
    Box(
        modifier = modifier
            .size(size)
            .background(background, RoundedCornerShape(UiTokens.Radius.radius14)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(UiTokens.Spacing.space24),
        )
    }
}

@Composable
fun V10TextBadge(
    text: String,
    modifier: Modifier = Modifier,
    foreground: Color = UiTokens.Colors.primaryStrong,
    background: Color = UiTokens.Colors.primarySoft,
) {
    Box(
        modifier = modifier
            .size(UiTokens.Sizes.touchTarget)
            .background(background, RoundedCornerShape(UiTokens.Radius.radius14)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.take(1),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = foreground,
        )
    }
}

@Composable
fun V10ListRow(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    showDivider: Boolean = false,
) {
    Column {
        Row(
            modifier = modifier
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
                    vertical = UiTokens.Spacing.space14,
                ),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = UiTokens.Spacing.space54),
                color = UiTokens.Colors.border,
                thickness = UiTokens.Sizes.hairline,
            )
        }
    }
}

@Composable
fun V10PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: AppButtonVariant = AppButtonVariant.PRIMARY,
    leading: (@Composable BoxScope.() -> Unit)? = null,
) {
    val colors = when (variant) {
        AppButtonVariant.PRIMARY -> ButtonDefaults.buttonColors(
            containerColor = UiTokens.Colors.primary,
            contentColor = UiTokens.Colors.onPrimary,
            disabledContainerColor = UiTokens.Colors.primary.copy(alpha = UiTokens.Alpha.disabled),
            disabledContentColor = UiTokens.Colors.onPrimary.copy(alpha = UiTokens.Alpha.disabled),
        )
        AppButtonVariant.SECONDARY -> ButtonDefaults.buttonColors(
            containerColor = UiTokens.Colors.background,
            contentColor = UiTokens.Colors.primaryStrong,
            disabledContainerColor = UiTokens.Colors.surfaceMuted,
            disabledContentColor = UiTokens.Colors.hint,
        )
        AppButtonVariant.SOFT -> ButtonDefaults.buttonColors(
            containerColor = UiTokens.Colors.primarySoft,
            contentColor = UiTokens.Colors.primaryStrong,
            disabledContainerColor = UiTokens.Colors.surfaceMuted,
            disabledContentColor = UiTokens.Colors.hint,
        )
        AppButtonVariant.TEXT -> ButtonDefaults.buttonColors(
            containerColor = UiTokens.Colors.background,
            contentColor = UiTokens.Colors.primaryStrong,
            disabledContainerColor = UiTokens.Colors.surfaceMuted,
            disabledContentColor = UiTokens.Colors.hint,
        )
        AppButtonVariant.DANGER -> ButtonDefaults.buttonColors(
            containerColor = UiTokens.Colors.error,
            contentColor = UiTokens.Colors.onPrimary,
            disabledContainerColor = UiTokens.Colors.error.copy(alpha = UiTokens.Alpha.disabled),
            disabledContentColor = UiTokens.Colors.onPrimary.copy(alpha = UiTokens.Alpha.disabled),
        )
    }
    val borderColor = when (variant) {
        AppButtonVariant.PRIMARY -> UiTokens.Colors.primary
        AppButtonVariant.SECONDARY, AppButtonVariant.TEXT -> UiTokens.Colors.borderStrong
        AppButtonVariant.SOFT -> UiTokens.Colors.primarySoft
        AppButtonVariant.DANGER -> UiTokens.Colors.error
    }
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = UiTokens.Sizes.touchTarget),
        enabled = enabled,
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = colors,
        border = BorderStroke(UiTokens.Sizes.hairline, borderColor),
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space18,
            vertical = UiTokens.Spacing.space10,
        ),
    ) {
        if (leading != null) {
            Box(modifier = Modifier.size(UiTokens.Spacing.space18), content = leading)
            Spacer(modifier = Modifier.width(UiTokens.Spacing.space8))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
fun V10ProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = UiTokens.Colors.primary,
    trackColor: Color = UiTokens.Colors.surfaceMuted,
) {
    LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = modifier
            .fillMaxWidth()
            .height(UiTokens.Spacing.space6),
        color = color,
        trackColor = trackColor,
        drawStopIndicator = {},
    )
}

@Composable
fun V10HorizontalDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.fillMaxWidth(),
        color = UiTokens.Colors.border,
        thickness = UiTokens.Sizes.hairline,
    )
}
