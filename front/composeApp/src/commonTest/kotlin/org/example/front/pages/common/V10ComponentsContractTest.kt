package org.example.front.pages.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import org.example.front.ui.components.AppButtonVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class V10ComponentsContractTest {

    @Test
    fun segmentedControlMeetsMinimumTouchHeight() {
        assertTrue(V10ComponentContract.segmentedItemMinHeight >= 44.dp)
    }

    @Test
    fun textButtonIsBorderlessWhileSecondaryKeepsBorder() {
        assertFalse(V10ComponentContract.textButtonHasBorder(AppButtonVariant.TEXT))
        assertTrue(V10ComponentContract.textButtonHasBorder(AppButtonVariant.SECONDARY))
        assertTrue(V10ComponentContract.textButtonHasBorder(AppButtonVariant.PRIMARY))
        assertTrue(V10ComponentContract.textButtonHasBorder(AppButtonVariant.DANGER))
    }

    @Test
    fun cardDefaultsExposeCanonicalV10Padding() {
        assertEquals(PaddingValues(16.dp), V10CardDefaults.ContentPadding)
    }
}
