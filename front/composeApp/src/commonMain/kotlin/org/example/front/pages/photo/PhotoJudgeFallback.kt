package org.example.front.pages.photo

import org.example.front.model.PhotoAnalyzeResult
import kotlin.math.abs

/**
 * Optional on-device multimodal solver. A platform/model package can implement
 * this interface without changing the photo screen or ViewModel.
 */
interface PhotoEdgeModelSolver {
    suspend fun solve(questionText: String, answerText: String): PhotoAnalyzeResult?
}

class UnavailablePhotoEdgeModelSolver : PhotoEdgeModelSolver {
    override suspend fun solve(questionText: String, answerText: String): PhotoAnalyzeResult? = null
}

interface PhotoJudgeFallback {
    suspend fun solve(questionText: String, answerText: String): PhotoAnalyzeResult?
}

/**
 * Runs the confirmed degradation chain: optional edge model, then deterministic
 * rule fallback. Unsupported questions return null instead of inventing a result.
 */
class DefaultPhotoJudgeFallback(
    private val edgeModel: PhotoEdgeModelSolver = UnavailablePhotoEdgeModelSolver()
) : PhotoJudgeFallback {
    override suspend fun solve(
        questionText: String,
        answerText: String
    ): PhotoAnalyzeResult? {
        return edgeModel.solve(questionText, answerText)
            ?: solveSimpleArithmetic(questionText, answerText)
    }
}

internal fun solveSimpleArithmetic(
    questionText: String,
    answerText: String
): PhotoAnalyzeResult? {
    val expression = questionText
        .trim()
        .replace(" ", "")
        .removeSuffix("=")
        .removeSuffix("？")
        .removeSuffix("?")
    val match = SimpleArithmeticRegex.matchEntire(expression) ?: return null
    val left = match.groupValues[1].toDoubleOrNull() ?: return null
    val operator = match.groupValues[2]
    val right = match.groupValues[3].toDoubleOrNull() ?: return null
    val expected = when (operator) {
        "+" -> left + right
        "-" -> left - right
        "*" -> left * right
        "/" -> if (right == 0.0) return null else left / right
        else -> return null
    }
    val expectedText = formatRuleNumber(expected)
    val analysis = "本地规则识别到基础算式：${formatRuleNumber(left)} $operator " +
        "${formatRuleNumber(right)} = $expectedText"
    val given = answerText.trim()
    if (given.isBlank()) {
        return PhotoAnalyzeResult(
            isCorrect = null,
            score = null,
            errorType = "",
            explanation = analysis,
            standardAnswer = expectedText,
            analysis = analysis,
            knowledgeTags = listOf("基础运算"),
            mode = "SOLVE",
            resultSource = "RULE"
        )
    }

    val givenValue = given.toDoubleOrNull() ?: return null
    val correct = abs(givenValue - expected) <= 0.0001
    return PhotoAnalyzeResult(
        isCorrect = correct,
        score = if (correct) 100 else 0,
        errorType = if (correct) "NONE" else "CALCULATION",
        explanation = if (correct) {
            "本地规则校验通过：$analysis"
        } else {
            "本地规则校验未通过：$analysis；你的答案为 $given"
        },
        standardAnswer = expectedText,
        analysis = analysis,
        knowledgeTags = listOf("基础运算"),
        mode = "JUDGE",
        resultSource = "RULE"
    )
}

private fun formatRuleNumber(value: Double): String {
    val rounded = kotlin.math.round(value * 1_000_000.0) / 1_000_000.0
    return if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        rounded.toString()
    }
}

private val SimpleArithmeticRegex =
    Regex("""^([+-]?\d+(?:\.\d+)?)([+\-*/])([+-]?\d+(?:\.\d+)?)$""")
