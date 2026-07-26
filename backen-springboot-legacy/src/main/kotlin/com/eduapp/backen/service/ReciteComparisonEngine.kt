package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ReciteComparisonResult
import com.eduapp.backen.util.TextCleaner
import org.springframework.stereotype.Component
import kotlin.math.roundToInt

/** 背诵比对引擎，基于LCS最长公共子序列计算准确率，提取缺漏词和错词并生成分级建议。 */
@Component
class ReciteComparisonEngine {
    // 基于LCS最长公共子序列比对标准文本与识别文本。
    fun compare(standardText: String, asrText: String): ReciteComparisonResult {
        val standardTokens = TextCleaner.tokenize(standardText)
        val recitedTokens = TextCleaner.tokenize(asrText)

        if (standardTokens.isEmpty()) {
            return ReciteComparisonResult(
                accuracy = 0.0,
                missingWords = emptyList(),
                wrongWords = emptyList(),
                suggestion = "\u6807\u51c6\u6587\u672c\u4e3a\u7a7a\uff0c\u65e0\u6cd5\u8bc4\u5206\u3002"
            )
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

        val accuracy = ((lcsTokens.size.toDouble() / standardTokens.size) * 100.0 * 10.0).roundToInt() / 10.0

        val suggestion = when {
            accuracy >= 95.0 -> "\u80cc\u8bf5\u975e\u5e38\u51c6\u786e\uff0c\u7ee7\u7eed\u4fdd\u6301\u3002"
            missingWords.isNotEmpty() -> "\u4f18\u5148\u8865\u5168\u6f0f\u8bfb\u8bcd\uff1a${missingWords.take(6).joinToString("\u3001")}"
            wrongWords.isNotEmpty() -> "\u6ce8\u610f\u6613\u6df7\u8bcd\uff1a${wrongWords.take(6).joinToString("\u3001")}"
            else -> "\u6574\u4f53\u8f83\u597d\uff0c\u7ee7\u7eed\u7ec3\u4e60\u8bed\u901f\u4e0e\u505c\u987f\u3002"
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
