package org.example.front.pages.recite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.front.platform.ReciteAudioChunk

class ReciteStateHolderSupportTest {

    @Test
    fun `audio chunks are wrapped as a playable wav container`() {
        val wav = assertNotNull(
            buildWavFromChunks(
                listOf(
                    ReciteAudioChunk(byteArrayOf(1, 0, 2, 0), 16_000, 1),
                    ReciteAudioChunk(byteArrayOf(3, 0), 16_000, 1)
                )
            )
        )
        assertEquals("RIFF", wav.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", wav.copyOfRange(8, 12).decodeToString())
        assertEquals("data", wav.copyOfRange(36, 40).decodeToString())
        assertEquals(6, wav[40].toInt() and 0xff)
        assertEquals(50, wav.size)
    }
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
