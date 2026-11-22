package org.example.front.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import org.example.front.ui.theme.UiTokens

/**
 * 58dp page app bar used by [FullScreenScaffold].
 *
 * Navigation and action slots stay caller-owned so this component does not
 * introduce a navigation or icon dependency into the design foundation.
 */
@Composable
fun AppTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(UiTokens.Sizes.appBarHeight)
            .background(UiTokens.Colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = UiTokens.Spacing.appBarHorizontal),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            navigation?.let {
                it()
                Spacer(modifier = Modifier.width(UiTokens.Spacing.space8))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = UiTokens.Colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = UiTokens.Colors.hint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            actions()
        }

        HorizontalDivider(
            color = UiTokens.Colors.border,
            thickness = UiTokens.Sizes.hairline,
        )
    }
}