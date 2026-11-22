package org.example.front.ui.components

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UiComponentsContractTest {

    @Test
    fun appButtonAlwaysMeetsTouchTarget() {
        assertEquals(48.dp, AppButtonContract.minHeight)
        assertTrue(AppButtonContract.minTouchTarget.value >= 48f)
        assertEquals(
            listOf(
                AppButtonVariant.PRIMARY,
                AppButtonVariant.SECONDARY,
                AppButtonVariant.SOFT,
                AppButtonVariant.TEXT,
                AppButtonVariant.DANGER,
            ),
            AppButtonVariant.entries,
        )
    }

    @Test
    fun scaffoldKeepsAppBarAndContentWhenBottomSlotsAreAbsent() {
        assertEquals(
            listOf(
                FullScreenScaffoldSlot.APP_BAR,
                FullScreenScaffoldSlot.CONTENT,
            ),
            FullScreenScaffoldContract.presentSlots(hasFooter = false, hasTabBar = false),
        )
    }

    @Test
    fun scaffoldOrdersOptionalFooterBeforeTabBar() {
        assertEquals(
            listOf(
                FullScreenScaffoldSlot.APP_BAR,
                FullScreenScaffoldSlot.CONTENT,
                FullScreenScaffoldSlot.FOOTER,
                FullScreenScaffoldSlot.TAB_BAR,
            ),
            FullScreenScaffoldContract.presentSlots(hasFooter = true, hasTabBar = true),
        )
    }
}
