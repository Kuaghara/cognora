package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.stereotype.Service

data class WrongBookCleanResult(
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val cleanedByAi: Boolean,
    val cleanConfidence: Int?
)

@Service
class WrongBookTextCleanerService(
    private val deepSeekClient: DeepSeekClient,
    private val deepSeekProperties: DeepSeekProperties,
    private val objectMapper: ObjectMapper
) {
    fun clean(
        questionTextRaw: String,
        wrongAnswerRaw: String,
        correctAnswerRaw: String
    ): WrongBookCleanResult {
        val localQuestion = localClean(questionTextRaw)
        val localWrong = localClean(wrongAnswerRaw)
        val localCorrect = localClean(correctAnswerRaw)

        if (deepSeekProperties.apiKey.isBlank()) {
            return buildFallback(localQuestion, localWrong, localCorrect)
        }

        val messages = listOf(
            DeepSeekMessage(
                role = "system",
                content = """
                    You are a text cleaner for wrong-book entries.
                    Return only one JSON object and no markdown.
                    Required fields:
                    - questionText
                    - wrongAnswer
                    - correctAnswer
                    - confidence (0-100)
                """.trimIndent()
            ),
            DeepSeekMessage(
                role = "user",
                content = """
                    Clean the following text by trimming noise and normalizing format while keeping meaning.
                    questionTextRaw: $questionTextRaw
                    wrongAnswerRaw: $wrongAnswerRaw
                    correctAnswerRaw: $correctAnswerRaw
                """.trimIndent()
            )
        )

        val result = runCatching {
            deepSeekClient.chatJsonWithMeta(
                messages = messages,
                model = deepSeekProperties.cleanerModel,
                requestTimeoutMillis = CLEAN_REQUEST_TIMEOUT_MILLIS
            )
        }.getOrNull()

        if (result?.isSuccess != true) {
            return buildFallback(localQuestion, localWrong, localCorrect)
        }

        val parsed = runCatching { objectMapper.readTree(result.content) }.getOrNull()
            ?: return buildFallback(localQuestion, localWrong, localCorrect)

        return WrongBookCleanResult(
            questionText = ensureNotBlank(readText(parsed, "questionText"), localQuestion),
            wrongAnswer = ensureNotBlank(readText(parsed, "wrongAnswer"), localWrong),
            correctAnswer = ensureNotBlank(readText(parsed, "correctAnswer"), localCorrect),
            cleanedByAi = true,
            cleanConfidence = readConfidence(parsed)
        )
    }

    private fun buildFallback(questionText: String, wrongAnswer: String, correctAnswer: String): WrongBookCleanResult {
        return WrongBookCleanResult(
            questionText = questionText,
            wrongAnswer = wrongAnswer,
            correctAnswer = correctAnswer,
            cleanedByAi = false,
            cleanConfidence = null
        )
    }

    private fun readText(node: JsonNode, key: String): String {
        return localClean(node.path(key).asText(""))
    }

    private fun readConfidence(node: JsonNode): Int? {
        val target = node.path("confidence")
        return when {
            target.isInt || target.isLong -> target.asInt().coerceIn(0, 100)
            else -> target.asText("").trim().toIntOrNull()?.coerceIn(0, 100)
        }
    }

    private fun ensureNotBlank(cleaned: String, fallback: String): String {
        return cleaned.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun localClean(raw: String): String {
        val trimmed = raw.trim()
        val withoutControl = trimmed.replace(Regex("[\\u0000-\\u001F]+"), " ")
        val withoutNoise = withoutControl
            .replace(Regex("[`~^*_#=|]+"), " ")
            .replace(Regex("^[\\-\\.:;\\s]+|[\\-\\.:;\\s]+$"), " ")
        val normalizedWhitespace = withoutNoise.replace(Regex("\\s+"), " ").trim()
        return normalizedWhitespace.ifBlank { trimmed.ifBlank { raw } }
    }

    companion object {
        private const val CLEAN_REQUEST_TIMEOUT_MILLIS = 7_000L
    }
}
