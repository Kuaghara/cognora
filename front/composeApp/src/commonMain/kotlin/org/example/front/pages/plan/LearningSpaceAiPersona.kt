package org.example.front.pages.plan

import org.example.front.model.SpaceAssistantPersona

data class LearningSpacePersonaDraft(
    val assistantName: String,
    val assistantAvatarKey: String,
    val tone: String,
    val responseStyle: String,
    val proactivePlan: Boolean
)

fun buildLearningSpacePersonaDraft(persona: SpaceAssistantPersona?): LearningSpacePersonaDraft {
    val source = persona ?: return defaultLearningSpacePersonaDraft()
    return LearningSpacePersonaDraft(
        assistantName = source.assistantName,
        assistantAvatarKey = source.assistantAvatarKey,
        tone = source.tone,
        responseStyle = source.responseStyle,
        proactivePlan = source.proactivePlan
    ).normalized()
}

fun defaultLearningSpacePersonaDraft(): LearningSpacePersonaDraft {
    return LearningSpacePersonaDraft(
        assistantName = DEFAULT_ASSISTANT_NAME,
        assistantAvatarKey = DEFAULT_ASSISTANT_AVATAR,
        tone = DEFAULT_TONE,
        responseStyle = DEFAULT_RESPONSE_STYLE,
        proactivePlan = true
    )
}

fun LearningSpacePersonaDraft.normalized(): LearningSpacePersonaDraft {
    return copy(
        assistantName = assistantName.trim().ifBlank { DEFAULT_ASSISTANT_NAME },
        assistantAvatarKey = assistantAvatarKey.trim().ifBlank { DEFAULT_ASSISTANT_AVATAR },
        tone = tone.trim().ifBlank { DEFAULT_TONE },
        responseStyle = responseStyle.trim().ifBlank { DEFAULT_RESPONSE_STYLE }
    )
}

const val DEFAULT_ASSISTANT_NAME = "学习教练"
const val DEFAULT_ASSISTANT_AVATAR = "coach"
const val DEFAULT_TONE = "鼓励型"
const val DEFAULT_RESPONSE_STYLE = "步骤清晰"
