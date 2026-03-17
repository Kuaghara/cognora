package org.example.front.pages.main

import kotlin.test.Test
import kotlin.test.assertEquals

class HomeEntryPolicyTest {

    @Test
    fun `home quick entries should match execution-only scope`() {
        val ids = homeQuickEntries().map { it.id }.toSet()

        assertEquals(
            emptySet(),
            ids
        )
    }

    @Test
    fun `home priority actions should not contain assistant`() {
        val ids = homePriorityActions().map { it.id }.toSet()

        assertEquals(
            emptySet(),
            ids
        )
    }
}
