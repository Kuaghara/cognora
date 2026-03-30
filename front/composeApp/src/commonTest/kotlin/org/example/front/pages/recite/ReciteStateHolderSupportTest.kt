package org.example.front.pages.recite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReciteStateHolderSupportTest {

    @Test
    fun `default articles should be empty`() {
        assertTrue(buildDefaultArticles().isEmpty())
    }

    @Test
    fun `merge should keep only custom articles when defaults are empty`() {
        val custom = listOf(
            ReciteArticle(
                id = "remote_1",
                title = "六级写作高频表达口述训练",
                sourceLabel = "默认文章",
                content = "content",
                remoteId = 1L,
                isCustom = true
            )
        )

        val merged = mergeArticles(emptyList(), custom)

        assertEquals(1, merged.size)
        assertEquals("六级写作高频表达口述训练", merged.first().title)
    }
}
