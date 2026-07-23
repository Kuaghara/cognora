package com.eduapp.backen.integration.ai.koog

import com.eduapp.backen.integration.ai.ReciteAdvicePort

class KoogReciteAdviceAdapter : ReciteAdvicePort {
    override fun enhanceRecite(referenceText: String, recitedText: String, missingWords: List<String>): String = ""
}
