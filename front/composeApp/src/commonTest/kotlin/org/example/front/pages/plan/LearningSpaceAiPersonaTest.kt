package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.front.model.SpaceAssistantPersona

class LearningSpaceAiPersonaTest {

    @Test
    fun `build draft should use defaults when persona is null`() {
        val draft = buildLearningSpacePersonaDraft(null)

        assertEquals("学习教练", draft.assistantName)
        assertEquals("coach", draft.assistantAvatarKey)
        assertEquals("鼓励型", draft.tone)
        assertEquals("步骤清晰", draft.responseStyle)
        assertTrue(draft.proactivePlan)
    }

    @Test
    fun `normalized should trim values and fallback for blank fields`() {
        val persona = SpaceAssistantPersona(
            assistantName = "  ",
            assistantAvatarKey = " star ",
            tone = " 伙伴型 ",
            responseStyle = " ",
            proactivePlan = false
        )

        val normalized = buildLearningSpacePersonaDraft(persona).normalized()

        assertEquals("学习教练", normalized.assistantName)
        assertEquals("star", normalized.assistantAvatarKey)
        assertEquals("伙伴型", normalized.tone)
        assertEquals("步骤清晰", normalized.responseStyle)
        assertEquals(false, normalized.proactivePlan)
    }
}
