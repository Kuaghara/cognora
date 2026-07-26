package com.eduapp.backen.domain.service

import com.eduapp.backen.util.SimilarityUtils
import com.eduapp.backen.util.TextCleaner
import kotlin.math.abs
import kotlin.math.roundToInt

// ── 结果数据类 & 错误类型枚举（自包含，与 Spring Boot 端 domain.model 对应） ──

enum class ErrorType {
    CORRECT,
    CALCULATION,
    MISSING_KEYWORDS,
    LOW_SIMILARITY,
    FORMAT_ERROR,
    RECITE_OMISSION,
    RECITE_MISMATCH
}

data class RulePhotoResult(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: ErrorType,
    val explanation: String,
    val knowledgeTags: List<String>
)

// ── 规则引擎 ──────────────────────────────────────────────────────────────────

/** 拍题规则引擎，提供基于关键词提取、Levenshtein相似度、公式计算的本地判题能力，作为AI判题的兜底方案。 */
class PhotoRuleEngine {
    private val keywordRegex = Regex("[\\u4e00-\\u9fa5A-Za-z0-9]{2,}")
    private val numberRegex = Regex("\\d+(?:\\.\\d+)?")
    private val mathOperatorRegex = Regex("[+\\-*/=]")
    private val equationPattern = Regex("[0-9a-zA-Z+\\-*/().]+=[0-9a-zA-Z+\\-*/().]+")
    private val arithmeticPattern = Regex("[0-9+\\-*/().]+")

    // 基于关键词、相似度和公式匹配进行本地判题。
    fun evaluate(questionText: String, standardAnswer: String, studentAnswer: String): RulePhotoResult {
        val standard = TextCleaner.normalize(standardAnswer)
        val student = TextCleaner.normalize(studentAnswer)
        val tags = extractTags(questionText)

        if (standard == student) {
            return RulePhotoResult(
                isCorrect = true,
                score = 100,
                errorType = ErrorType.CORRECT,
                explanation = "答案正确，步骤与结果匹配。",
                knowledgeTags = tags
            )
        }

        val similarity = SimilarityUtils.similarity(standard, student)
        val score = (similarity * 100).roundToInt().coerceIn(0, 99)
        val standardKeywords = keywordRegex.findAll(standardAnswer).map { it.value }.toSet()
        val studentKeywords = keywordRegex.findAll(studentAnswer).map { it.value }.toSet()
        val missingKeywords = standardKeywords - studentKeywords
        val standardNumbers = numberRegex.findAll(standardAnswer).map { it.value }.toList()
        val studentNumbers = numberRegex.findAll(studentAnswer).map { it.value }.toList()

        val errorType = when {
            looksLikeCalculation(questionText, standardAnswer) && standardNumbers != studentNumbers -> ErrorType.CALCULATION
            missingKeywords.isNotEmpty() -> ErrorType.MISSING_KEYWORDS
            score < 65 -> ErrorType.LOW_SIMILARITY
            else -> ErrorType.FORMAT_ERROR
        }

        val explanation = when (errorType) {
            ErrorType.CALCULATION -> "计算结果与标准答案不一致，建议复核运算步骤。"
            ErrorType.MISSING_KEYWORDS -> "缺少关键点：${missingKeywords.take(5).joinToString("、")}"
            ErrorType.LOW_SIMILARITY -> "与标准答案语义相似度较低，请检查步骤和结论。"
            ErrorType.FORMAT_ERROR -> "主要内容接近，但表达格式或细节有偏差。"
            else -> ""
        }

        return RulePhotoResult(
            isCorrect = false,
            score = score,
            errorType = errorType,
            explanation = explanation,
            knowledgeTags = (tags + "易错复盘").distinct()
        )
    }

    // 尝试从题目文本中推导标准答案（解方程或四则运算）。
    fun tryDeriveStandardAnswer(questionText: String): Pair<String, String>? {
        val normalized = normalizeQuestion(questionText)

        val equation = equationPattern.find(normalized)?.value
        if (!equation.isNullOrBlank()) {
            solveLinearEquation(equation)?.let { solved ->
                return formatNumber(solved.value) to "根据方程移项计算，得到 ${solved.variable}=${formatNumber(solved.value)}。"
            }
        }

        val arithmeticExpression = arithmeticPattern.findAll(normalized)
            .map { it.value }
            .filter { candidate ->
                candidate.any { it.isDigit() } && candidate.any { it in charArrayOf('+', '-', '*', '/') }
            }
            .maxByOrNull { it.length }

        if (!arithmeticExpression.isNullOrBlank()) {
            evaluateExpression(arithmeticExpression)?.let { value ->
                return formatNumber(value) to "根据四则运算规则，计算得到 ${formatNumber(value)}。"
            }
        }

        return null
    }

    private fun normalizeQuestion(text: String): String {
        return text
            .replace("（", "(")
            .replace("）", ")")
            .replace("＋", "+")
            .replace("－", "-")
            .replace("×", "*")
            .replace("÷", "/")
            .replace("＝", "=")
            .replace("：", ":")
            .replace("？", "?")
            .replace(" ", "")
            .replace("\n", "")
            .replace("\r", "")
    }

    private data class EquationSolution(
        val variable: Char,
        val value: Double
    )

    private data class LinearExpression(
        val coeff: Double,
        val constant: Double
    )

    private fun solveLinearEquation(equation: String): EquationSolution? {
        val variable = equation.firstOrNull { it.isLetter() } ?: return null
        val parts = equation.split("=")
        if (parts.size != 2) return null

        val leftExpr = parseLinearExpression(parts[0], variable) ?: return null
        val rightExpr = parseLinearExpression(parts[1], variable) ?: return null

        val coeff = leftExpr.coeff - rightExpr.coeff
        val constant = rightExpr.constant - leftExpr.constant
        if (abs(coeff) < 1e-9) return null

        val value = constant / coeff
        if (!value.isFinite()) return null
        return EquationSolution(variable = variable, value = value)
    }

    private fun parseLinearExpression(expression: String, variable: Char): LinearExpression? {
        val normalized = expression.replace("*", "")
        val terms = splitTerms(normalized)
        if (terms.isEmpty()) return null

        var coeff = 0.0
        var constant = 0.0

        terms.forEach { term ->
            if (term.contains(variable)) {
                coeff += parseVariableTerm(term, variable) ?: return null
            } else {
                constant += term.toDoubleOrNull() ?: return null
            }
        }
        return LinearExpression(coeff = coeff, constant = constant)
    }

    private fun splitTerms(expression: String): List<String> {
        if (expression.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        val builder = StringBuilder()
        expression.forEachIndexed { index, c ->
            if ((c == '+' || c == '-') && index != 0) {
                result += builder.toString()
                builder.clear()
            }
            builder.append(c)
        }
        result += builder.toString()
        return result.filter { it.isNotBlank() }
    }

    private fun parseVariableTerm(term: String, variable: Char): Double? {
        val simple = term.replace(variable.toString(), "")
        if ("/" !in term) {
            return when (simple) {
                "", "+" -> 1.0
                "-" -> -1.0
                else -> simple.toDoubleOrNull()
            }
        }

        val regex = Regex("^([+\\-]?)$variable/(\\d+(?:\\.\\d+)?)$")
        val match = regex.find(term) ?: return null
        val sign = if (match.groupValues[1] == "-") -1.0 else 1.0
        val denominator = match.groupValues[2].toDoubleOrNull() ?: return null
        if (denominator == 0.0) return null
        return sign / denominator
    }

    private class ExprParser(private val input: String) {
        private var index = 0

        fun parse(): Double? {
            val value = parseExpression() ?: return null
            skipSpaces()
            if (index != input.length) return null
            return value
        }

        private fun parseExpression(): Double? {
            var value = parseTerm() ?: return null
            while (true) {
                skipSpaces()
                if (match('+')) {
                    value += parseTerm() ?: return null
                } else if (match('-')) {
                    value -= parseTerm() ?: return null
                } else {
                    break
                }
            }
            return value
        }

        private fun parseTerm(): Double? {
            var value = parseFactor() ?: return null
            while (true) {
                skipSpaces()
                if (match('*')) {
                    value *= parseFactor() ?: return null
                } else if (match('/')) {
                    val rhs = parseFactor() ?: return null
                    if (rhs == 0.0) return null
                    value /= rhs
                } else {
                    break
                }
            }
            return value
        }

        private fun parseFactor(): Double? {
            skipSpaces()
            if (match('+')) return parseFactor()
            if (match('-')) return (parseFactor() ?: return null) * -1

            if (match('(')) {
                val nested = parseExpression() ?: return null
                skipSpaces()
                if (!match(')')) return null
                return nested
            }
            return parseNumber()
        }

        private fun parseNumber(): Double? {
            skipSpaces()
            val start = index
            var hasDot = false
            while (index < input.length) {
                val c = input[index]
                when {
                    c.isDigit() -> index++
                    c == '.' && !hasDot -> {
                        hasDot = true
                        index++
                    }
                    else -> break
                }
            }
            if (start == index) return null
            return input.substring(start, index).toDoubleOrNull()
        }

        private fun skipSpaces() {
            while (index < input.length && input[index].isWhitespace()) index++
        }

        private fun match(c: Char): Boolean {
            if (index < input.length && input[index] == c) {
                index++
                return true
            }
            return false
        }
    }

    private fun evaluateExpression(expression: String): Double? {
        return ExprParser(expression).parse()
    }

    private fun looksLikeCalculation(questionText: String, standardAnswer: String): Boolean {
        return mathOperatorRegex.containsMatchIn(questionText) ||
            mathOperatorRegex.containsMatchIn(standardAnswer) ||
            numberRegex.containsMatchIn(standardAnswer)
    }

    private fun extractTags(questionText: String): List<String> {
        val candidates = listOf("分数", "方程", "几何", "古诗", "阅读理解", "英语语法", "化学方程式", "物理公式")
        val matched = candidates.filter { questionText.contains(it) }
        return if (matched.isEmpty()) listOf("基础计算") else matched
    }

    private fun formatNumber(value: Double): String {
        return if (abs(value % 1.0) < 1e-9) value.toLong().toString() else value.toString()
    }
}
