package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ReciteComparisonResult
import com.eduapp.backen.util.TextCleaner
import org.springframework.stereotype.Component
import kotlin.math.roundToInt

@Component
class ReciteComparisonEngine {
    fun compare(standardText: String, asrText: String): ReciteComparisonResult {
        val standardTokens = TextCleaner.tokenize(standardText)
        val recitedTokens = TextCleaner.tokenize(asrText)

        if (standardTokens.isEmpty()) {
            return ReciteComparisonResult(0.0, emptyList(), emptyList(), "标准文本为空，无法评分。")
        }

        val lcsTokens = longestCommonSubsequence(standardTokens, recitedTokens)
        val lcsSet = lcsTokens.groupingBy { it }.eachCount().toMutableMap()

        val missingWords = mutableListOf<String>()
        standardTokens.forEach { token ->
            val count = lcsSet[token] ?: 0
            if (count > 0) {
                lcsSet[token] = count - 1
            } else {
                missingWords += token
            }
        }

        val lcsSetForRecited = lcsTokens.groupingBy { it }.eachCount().toMutableMap()
        val wrongWords = mutableListOf<String>()
        recitedTokens.forEach { token ->
            val count = lcsSetForRecited[token] ?: 0
            if (count > 0) {
                lcsSetForRecited[token] = count - 1
            } else {
                wrongWords += token
            }
        }

        val accuracy = ((lcsTokens.size.toDouble() / standardTokens.size) * 100.0 * 100).roundToInt() / 100.0

        val suggestion = when {
            accuracy >= 95 -> "背诵非常准确，继续保持。"
            missingWords.isNotEmpty() -> "优先补全漏读词：${missingWords.take(6).joinToString("、")}"
            wrongWords.isNotEmpty() -> "注意易混词：${wrongWords.take(6).joinToString("、")}"
            else -> "整体良好，继续练习语速与停顿。"
        }

        return ReciteComparisonResult(
            accuracy = accuracy,
            missingWords = missingWords.distinct(),
            wrongWords = wrongWords.distinct(),
            suggestion = suggestion
        )
    }

    private fun longestCommonSubsequence(a: List<String>, b: List<String>): List<String> {
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 1..a.size) {
            for (j in 1..b.size) {
                dp[i][j] = if (a[i - 1] == b[j - 1]) {
                    dp[i - 1][j - 1] + 1
                } else {
                    maxOf(dp[i - 1][j], dp[i][j - 1])
                }
            }
        }

        var i = a.size
        var j = b.size
        val lcs = mutableListOf<String>()
        while (i > 0 && j > 0) {
            when {
                a[i - 1] == b[j - 1] -> {
                    lcs += a[i - 1]
                    i--
                    j--
                }

                dp[i - 1][j] >= dp[i][j - 1] -> i--
                else -> j--
            }
        }

        return lcs.reversed()
    }
}

