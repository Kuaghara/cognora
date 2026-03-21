package org.example.front.pages.assistant

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantAutoScrollPolicyTest {

    @Test
    fun `should not auto scroll when not sending`() {
        assertFalse(shouldAutoScrollAssistant(isSending = false, messageCount = 12))
    }

    @Test
    fun `should auto scroll when sending and has messages`() {
        assertTrue(shouldAutoScrollAssistant(isSending = true, messageCount = 2))
    }

    @Test
    fun `should not auto scroll when sending but message list is empty`() {
        assertFalse(shouldAutoScrollAssistant(isSending = true, messageCount = 0))
    }
}
