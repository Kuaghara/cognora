package org.example.front.pages.photo

import kotlinx.coroutines.CancellationException
import org.example.front.model.PhotoAnalyzeResult
import kotlin.math.abs

/** The source that produced an explicit degraded result. */
enum class PhotoFallbackSource {
    EDGE_MODEL,
    RULE
}

/** Structured edge-model outcome, so an unavailable model is never silent. */
sealed interface PhotoEdgeModelOutcome {
    data class Success(val result: PhotoAnalyzeResult) : PhotoEdgeModelOutcome
    data class Unavailable(val reason: String) : PhotoEdgeModelOutcome
}

/** Structured fallback outcome consumed by the photo judge ViewModel. */
sealed interface PhotoJudgeFallbackOutcome {
    data class Completed(
        val result: PhotoAnalyzeResult,
        val source: PhotoFallbackSource,
        val message: String
    ) : PhotoJudgeFallbackOutcome

    data class Unavailable(val reason: String) : PhotoJudgeFallbackOutcome
}

/**
 * Optional on-device multimodal solver. A platform/model package can implement
 * this interface without changing the photo screen or ViewModel.
 */
interface PhotoEdgeModelSolver {
    suspend fun solve(questionText: String, answerText: String): PhotoEdgeModelOutcome
}

class UnavailablePhotoEdgeModelSolver(
    private val reason: String = "端侧多模态模型未安装或未启用"
) : PhotoEdgeModelSolver {
    override suspend fun solve(questionText: String, answerText: String): PhotoEdgeModelOutcome {
        return PhotoEdgeModelOutcome.Unavailable(reason)
    }
}

interface PhotoJudgeFallback {
    suspend fun solve(
        questionText: String,
        answerText: String,
        allowEdgeModel: Boolean
    ): PhotoJudgeFallbackOutcome
}

/**
 * Runs the confirmed degradation chain: optional edge model, then deterministic
 * rule fallback. Unsupported questions return [PhotoJudgeFallbackOutcome.Unavailable]
 * with a user-visible reason instead of inventing a result.
 */
class DefaultPhotoJudgeFallback(
    private val edgeModel: PhotoEdgeModelSolver = UnavailablePhotoEdgeModelSolver()
) : PhotoJudgeFallback {
    override suspend fun solve(
        questionText: String,
        answerText: String,
        allowEdgeModel: Boolean
    ): PhotoJudgeFallbackOutcome {
        var edgeUnavailableReason = "端侧模型回退已关闭"
        if (allowEdgeModel) {
            val edge = try {
                edgeModel.solve(questionText, answerText)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                PhotoEdgeModelOutcome.Unavailable(error.message ?: "端侧模型执行失败")
            }
            when (edge) {
                is PhotoEdgeModelOutcome.Success -> {
                    return PhotoJudgeFallbackOutcome.Completed(
                        result = edge.result.copy(resultSource = "EDGE_MODEL"),
                        source = PhotoFallbackSource.EDGE_MODEL,
                        message = "服务端 AI 不可用，已使用端侧模型兜底"
                    )
                }

                is PhotoEdgeModelOutcome.Unavailable -> {
                    edgeUnavailableReason = edge.reason
                }
            }
        }

        val ruleResult = solveSimpleArithmetic(questionText, answerText)
            ?: return PhotoJudgeFallbackOutcome.Unavailable(
                "$edgeUnavailableReason；本地规则不支持该题型"
            )
        val prefix = if (allowEdgeModel) {
            "端侧模型不可用（$edgeUnavailableReason）"
        } else {
            edgeUnavailableReason
        }
        return PhotoJudgeFallbackOutcome.Completed(
            result = ruleResult,
            source = PhotoFallbackSource.RULE,
            message = "$prefix，已使用本地规则兜底"
        )
    }
}

internal fun solveSimpleArithmetic(
    questionText: String,
    answerText: String
): PhotoAnalyzeResult? {
    val expression = normalizeRuleExpression(questionText)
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
    val given = parseRuleAnswer(answerText)
    if (given == null) {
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

    val correct = abs(given - expected) <= 0.0001
    return PhotoAnalyzeResult(
        isCorrect = correct,
        score = if (correct) 100 else 0,
        errorType = if (correct) "NONE" else "CALCULATION",
        explanation = if (correct) {
            "本地规则校验通过：$analysis"
        } else {
            "本地规则校验未通过：$analysis；你的答案为 ${formatRuleNumber(given)}"
        },
        standardAnswer = expectedText,
        analysis = analysis,
        knowledgeTags = listOf("基础运算"),
        mode = "JUDGE",
        resultSource = "RULE"
    )
}

private fun normalizeRuleExpression(questionText: String): String {
    var expression = questionText
        .trim()
        .replace("＋", "+")
        .replace("－", "-")
        .replace("−", "-")
        .replace("×", "*")
        .replace("÷", "/")
        .replace("（", "")
        .replace("）", "")
        .replace(" ", "")
    for (prefix in listOf("请计算", "计算", "求解", "求", "解")) {
        if (expression.startsWith(prefix)) {
            expression = expression.removePrefix(prefix).trim()
            break
        }
    }
    return expression.trimEnd('=', '?', '？', '。', '，', ',')
}

private fun parseRuleAnswer(answerText: String): Double? {
    val normalized = answerText
        .trim()
        .replace("＋", "+")
        .replace("－", "-")
        .replace("−", "-")
        .replace(" ", "")
        .removePrefix("答案：")
        .removePrefix("答案:")
        .removePrefix("答案是")
        .removePrefix("答案")
        .substringAfterLast('=')
        .trim('：', ':')
    return normalized.toDoubleOrNull()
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