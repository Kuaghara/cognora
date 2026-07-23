package com.eduapp.backen.integration.ai

interface ChatCompletionPort { fun complete(prompt: String): String }
interface PhotoJudgePort { fun judge(question: String): String }

class DeepSeekChatAdapter : ChatCompletionPort {
    override fun complete(prompt: String): String = error("DeepSeek integration has not been migrated yet.")
}

class KoogPhotoJudgeAdapter : PhotoJudgePort {
    override fun judge(question: String): String = error("Koog integration has not been migrated yet.")
}
