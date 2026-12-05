package org.example.front.pages.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

object V10CardDefaults {
    val ContentPadding: PaddingValues = PaddingValues(UiTokens.Spacing.space16)
}

internal object V10ComponentContract {
    val segmentedItemMinHeight: Dp = UiTokens.Sizes.segmentedItemMinHeight
    val skeletonDefaultHeight: Dp = UiTokens.Spacing.space14
    fun textButtonHasBorder(variant: AppButtonVariant): Boolean = variant != AppButtonVariant.TEXT
}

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
        val hasNavigation = navigationIcon != null && onNavigationClick != null
        val hasTrailing = actions != null || (actionIcon != null && onActionClick != null)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(UiTokens.Sizes.appBarHeight)
                .padding(horizontal = UiTokens.Spacing.appBarHorizontal),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasNavigation) {
                V10IconButton(
                    icon = navigationIcon,
                    contentDescription = navigationDescription,
                    onClick = onNavigationClick,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = if (hasNavigation) UiTokens.Spacing.space4 else UiTokens.Spacing.space6,
                        end = if (hasTrailing) UiTokens.Spacing.space4 else UiTokens.Spacing.space6,
                    ),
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
    fillWidth: Boolean = true,
    content: @Composable () -> Unit,
) {
    val cardShape = RoundedCornerShape(UiTokens.Radius.card)
    Card(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(cardShape)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                }
            ),
        shape = cardShape,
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
            containerColor = Color.Transparent,
            contentColor = UiTokens.Colors.primaryStrong,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = UiTokens.Colors.hint,
        )
        AppButtonVariant.DANGER -> ButtonDefaults.buttonColors(
            containerColor = UiTokens.Colors.error,
            contentColor = UiTokens.Colors.onPrimary,
            disabledContainerColor = UiTokens.Colors.error.copy(alpha = UiTokens.Alpha.disabled),
            disabledContentColor = UiTokens.Colors.onPrimary.copy(alpha = UiTokens.Alpha.disabled),
        )
    }
    val borderStroke = when (variant) {
        AppButtonVariant.PRIMARY -> BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.primary)
        AppButtonVariant.SECONDARY -> BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong)
        AppButtonVariant.SOFT -> BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.primarySoft)
        AppButtonVariant.TEXT -> null
        AppButtonVariant.DANGER -> BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.error)
    }
    val horizontalPadding = if (variant == AppButtonVariant.TEXT) {
        UiTokens.Spacing.space12
    } else {
        UiTokens.Spacing.space18
    }
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = UiTokens.Sizes.touchTarget),
        enabled = enabled,
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = colors,
        border = borderStroke,
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = UiTokens.Elevation.none,
            pressedElevation = UiTokens.Elevation.none,
            focusedElevation = UiTokens.Elevation.none,
            hoveredElevation = UiTokens.Elevation.none,
            disabledElevation = UiTokens.Elevation.none,
        ),
        contentPadding = PaddingValues(
            horizontal = horizontalPadding,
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

/**
 * Connected single-line segmented control matching v10 `.segmented` spec.
 * Each segment keeps >= 44dp touch height and single-line ellipsized label.
 */
@Composable
fun <T> V10SegmentedControl(
    options: List<Pair<T, String>>,
    selectedOption: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return
    val trackShape = RoundedCornerShape(UiTokens.Radius.control)
    val itemShape = RoundedCornerShape(UiTokens.Radius.radius10)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(UiTokens.Colors.surfaceMuted)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, trackShape)
            .padding(UiTokens.Spacing.space4),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (option, label) ->
            val isSelected = option == selectedOption
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = V10ComponentContract.segmentedItemMinHeight)
                    .clip(itemShape)
                    .semantics {
                        role = Role.Tab
                        selected = isSelected
                    }
                    .clickable(enabled = enabled) { onSelect(option) },
                shape = itemShape,
                color = if (isSelected) UiTokens.Colors.background else Color.Transparent,
                shadowElevation = if (isSelected) UiTokens.Elevation.card else UiTokens.Elevation.none,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = UiTokens.Spacing.space8,
                            vertical = UiTokens.Spacing.space8,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = when {
                            !enabled -> UiTokens.Colors.hint
                            isSelected -> UiTokens.Colors.primaryStrong
                            else -> UiTokens.Colors.textSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Static v10 skeleton bar (zero infinite shimmer/blinking per docs/06 §1).
 */
@Composable
fun V10SkeletonBlock(
    modifier: Modifier = Modifier,
    height: Dp = V10ComponentContract.skeletonDefaultHeight,
    widthFraction: Float? = 1f,
    cornerRadius: Dp = UiTokens.Radius.pill,
) {
    Box(
        modifier = modifier
            .then(
                if (widthFraction != null) {
                    Modifier.fillMaxWidth(widthFraction.coerceIn(0.05f, 1f))
                } else {
                    Modifier
                }
            )
            .height(height)
            .clip(RoundedCornerShape(cornerRadius))
            .background(UiTokens.Colors.surfaceMuted),
    )
}

/**
 * Static v10 skeleton placeholder card replacing raw CircularProgressIndicator walls.
 */
@Composable
fun V10SkeletonCard(
    modifier: Modifier = Modifier,
    lineCount: Int = 3,
    showLeadingBlock: Boolean = false,
    contentPadding: PaddingValues = V10CardDefaults.ContentPadding,
) {
    val widths = listOf(0.58f, 0.92f, 0.74f, 0.85f)
    val clampedLines = lineCount.coerceIn(1, 6)
    V10Card(
        modifier = modifier,
        contentPadding = contentPadding,
    ) {
        if (showLeadingBlock) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                verticalAlignment = Alignment.Top,
            ) {
                V10SkeletonBlock(
                    modifier = Modifier.size(UiTokens.Sizes.iconButton),
                    height = UiTokens.Sizes.iconButton,
                    widthFraction = null,
                    cornerRadius = UiTokens.Radius.radius12,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                ) {
                    repeat(clampedLines) { index ->
                        V10SkeletonBlock(
                            height = if (index == 0) UiTokens.Spacing.space16 else UiTokens.Spacing.space14,
                            widthFraction = widths[index % widths.size],
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                repeat(clampedLines) { index ->
                    V10SkeletonBlock(
                        height = if (index == 0) UiTokens.Spacing.space16 else UiTokens.Spacing.space14,
                        widthFraction = widths[index % widths.size],
                    )
                }
            }
        }
    }
}
