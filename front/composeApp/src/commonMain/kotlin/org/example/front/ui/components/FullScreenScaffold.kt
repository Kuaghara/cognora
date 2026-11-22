package org.example.front.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.example.front.ui.theme.UiTokens

internal enum class FullScreenScaffoldSlot {
    APP_BAR,
    CONTENT,
    FOOTER,
    TAB_BAR,
}

/**
 * Pure slot contract kept outside composition so commonTest can verify the
 * fixed top/content/bottom ordering without a Compose UI test runtime.
 */
internal object FullScreenScaffoldContract {
    val requiredSlots = listOf(
        FullScreenScaffoldSlot.APP_BAR,
        FullScreenScaffoldSlot.CONTENT,
    )

    fun presentSlots(hasFooter: Boolean, hasTabBar: Boolean): List<FullScreenScaffoldSlot> = buildList {
        add(FullScreenScaffoldSlot.APP_BAR)
        add(FullScreenScaffoldSlot.CONTENT)
        if (hasFooter) add(FullScreenScaffoldSlot.FOOTER)
        if (hasTabBar) add(FullScreenScaffoldSlot.TAB_BAR)
    }
}

/**
 * Full-height mobile page shell.
 *
 * The content receives only the space left after the fixed 58dp app bar and
 * optional footer/tab bar, so fixed bottom controls can never cover the
 * scrollable body. Safe drawing insets are applied once at the root.
 */
@Composable
fun FullScreenScaffold(
    appBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
    tabBar: (@Composable () -> Unit)? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    content: @Composable (PaddingValues) -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = UiTokens.Colors.background,
        contentColor = UiTokens.Colors.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(contentWindowInsets),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(UiTokens.Sizes.appBarHeight),
            ) {
                appBar()
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                content(PaddingValues(UiTokens.Spacing.space0))
            }

            footer?.let {
                Box(modifier = Modifier.fillMaxWidth()) {
                    it()
                }
            }

            tabBar?.let {
                Box(modifier = Modifier.fillMaxWidth()) {
                    it()
                }
            }
        }
    }
}

/**
 * Canonical sticky footer for form actions, chat composers and reader tools.
 * It participates in the scaffold flex layout instead of overlaying content.
 */
@Composable
fun FooterDock(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(UiTokens.Colors.background),
    ) {
        HorizontalDivider(
            color = UiTokens.Colors.border,
            thickness = UiTokens.Sizes.hairline,
        )
        Column(
            modifier = Modifier.padding(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.footerTop,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.footerBottom,
            ),
            content = content,
        )
    }
}