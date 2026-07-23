package com.eduapp.backen.integration.ai.koog

import com.eduapp.backen.integration.ai.PhotoJudgePort

class KoogPhotoJudgeAdapter : PhotoJudgePort {
    override fun directJudge(questionText: String, ocrText: String): String = ""

    override fun judgeWithStandard(questionText: String, ocrText: String, standardAnswer: String): String = ""

    override fun solveAndJudge(questionText: String, ocrText: String): String = ""
}
