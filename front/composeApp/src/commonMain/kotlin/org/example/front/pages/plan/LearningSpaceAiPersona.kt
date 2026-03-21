package org.example.front.pages.plan

import org.example.front.model.SpaceAssistantPersona

data class LearningSpacePersonaDraft(
    val assistantName: String,
    val assistantAvatarKey: String,
    val assistantBio: String
)

fun buildLearningSpacePersonaDraft(persona: SpaceAssistantPersona?): LearningSpacePersonaDraft {
    val source = persona ?: return defaultLearningSpacePersonaDraft()
    return LearningSpacePersonaDraft(
        assistantName = source.assistantName,
        assistantAvatarKey = source.assistantAvatarKey,
        assistantBio = source.assistantBio
    ).normalized()
}

fun defaultLearningSpacePersonaDraft(): LearningSpacePersonaDraft {
    return LearningSpacePersonaDraft(
        assistantName = DEFAULT_ASSISTANT_NAME,
        assistantAvatarKey = DEFAULT_ASSISTANT_AVATAR,
        assistantBio = DEFAULT_ASSISTANT_BIO
    )
}

fun LearningSpacePersonaDraft.normalized(): LearningSpacePersonaDraft {
    return copy(
        assistantName = assistantName.trim().ifBlank { DEFAULT_ASSISTANT_NAME },
        assistantAvatarKey = assistantAvatarKey.trim().ifBlank { DEFAULT_ASSISTANT_AVATAR },
        assistantBio = assistantBio
            .replace("\r\n", "\n")
            .trim()
            .ifBlank { DEFAULT_ASSISTANT_BIO }
    )
}

fun validateAssistantNameInput(input: String): String? {
    val value = input.trim()
    return when {
        value.isBlank() -> "人物名称不能为空"
        !ASSISTANT_NAME_PATTERN.matches(value) -> "人物名称需为2-16位中文/英文/数字"
        else -> null
    }
}

fun validateAssistantBioInput(input: String): String? {
    val value = input.replace("\r\n", "\n").trim()
    return when {
        value.isBlank() -> "人物简介不能为空"
        value.length < 20 || value.length > 100 -> "人物简介需为20-100字"
        !ASSISTANT_BIO_PATTERN.matches(value) -> "人物简介仅支持纯文字，不支持链接/Markdown/HTML"
        else -> null
    }
}

const val DEFAULT_ASSISTANT_NAME = "学习教练"
const val DEFAULT_ASSISTANT_AVATAR = "coach"
const val DEFAULT_ASSISTANT_BIO = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"

private val ASSISTANT_NAME_PATTERN = Regex("^[\\u4e00-\\u9fa5A-Za-z0-9]{2,16}$")
private val ASSISTANT_BIO_PATTERN =
    Regex("^[\\u4e00-\\u9fa5A-Za-z0-9，。！？；：、“”‘’（）()《》【】—…,.!?:;\\-\\s]+$")

