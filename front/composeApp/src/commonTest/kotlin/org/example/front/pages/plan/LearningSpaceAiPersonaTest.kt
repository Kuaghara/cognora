package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.front.model.SpaceAssistantPersona

class LearningSpaceAiPersonaTest {

    @Test
    fun `build draft should use defaults when persona is null`() {
        val draft = buildLearningSpacePersonaDraft(null)

        assertEquals(DEFAULT_ASSISTANT_NAME, draft.assistantName)
        assertEquals(DEFAULT_ASSISTANT_AVATAR, draft.assistantAvatarKey)
        assertEquals(DEFAULT_ASSISTANT_BIO, draft.assistantBio)
    }

    @Test
    fun `normalized should trim values and fallback for blank fields`() {
        val persona = SpaceAssistantPersona(
            assistantName = "  ",
            assistantAvatarKey = " star ",
            assistantBio = "   "
        )

        val normalized = buildLearningSpacePersonaDraft(persona).normalized()

        assertEquals(DEFAULT_ASSISTANT_NAME, normalized.assistantName)
        assertEquals("star", normalized.assistantAvatarKey)
        assertEquals(DEFAULT_ASSISTANT_BIO, normalized.assistantBio)
    }

    @Test
    fun `bio validation should pass for plain text within length`() {
        val error = validateAssistantBioInput("这是一个用于测试的人物简介内容，长度超过二十个字，并且是纯文本。")
        assertNull(error)
    }
}

