package org.example.front.pages.assistant

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantStateHolderTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `final reply with actions should be mounted to assistant message`() = runBlocking {
        val stateHolder = AssistantStateHolder(
            userId = 1001L,
            apiClient = EduApiClient("http://127.0.0.1:65535"),
            loadAssistantHistory = { Result.success(emptyList()) },
            streamAssistantReply = { _, onEvent ->
                val payload = json.parseToJsonElement(
                    """
                    {
                      "reply": "ok",
                      "actions": [
                        {"type": "OPEN_PHOTO_SOLVER", "label": "Go Photo"}
                      ]
                    }
                    """.trimIndent()
                )
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        done = true,
                        payload = payload
                    )
                )
                Result.success(Unit)
            },
            fallbackAssistantReply = { Result.failure(IllegalStateException("fallback should not be called")) }
        )

        stateHolder.onInputChange("photo solve")
        stateHolder.send()

        val lastAssistant = stateHolder.uiState.messages.last { it.role == AssistantRole.Assistant }
        assertTrue(lastAssistant.content.isNotBlank())
        assertEquals(1, lastAssistant.actions.size)
        assertEquals("OPEN_PHOTO_SOLVER", lastAssistant.actions.first().type)
        assertFalse(stateHolder.uiState.isSending)
    }

    @Test
    fun `should infer plan and target date actions from outgoing message`() {
        val actions = inferAssistantActionsFromOutgoing("请帮我新增计划并设置目标日，也想删除一个旧计划")
        val types = actions.map { it.type }

        assertTrue(types.contains("OPEN_PLAN_ADD"))
        assertTrue(types.contains("OPEN_PLAN_DELETE"))
        assertTrue(types.contains("OPEN_TARGET_DATE_EDITOR"))
    }

    @Test
    fun `space refresh token should only be consumed once per version`() {
        val stateHolder = AssistantStateHolder(
            userId = 1001L,
            apiClient = EduApiClient("http://127.0.0.1:65535"),
            loadAssistantHistory = { Result.success(emptyList()) },
            streamAssistantReply = { _, _ -> Result.success(Unit) },
            fallbackAssistantReply = { Result.success(org.example.front.model.AssistantChatResult(reply = "ok")) }
        )

        assertFalse(stateHolder.consumeSpaceRefreshToken(0L))
        assertTrue(stateHolder.consumeSpaceRefreshToken(1L))
        assertFalse(stateHolder.consumeSpaceRefreshToken(1L))
        assertTrue(stateHolder.consumeSpaceRefreshToken(2L))
    }
}
