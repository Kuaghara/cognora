package org.example.front.pages.photo

/**
 * 轻量级数学公式可读预览转换器：
 * 编辑框仍保留原始 LaTeX 便于精确修改和提交后端，
 * 展示层通过此工具将常见 LaTeX 符号转换为直观可读的 Unicode 数学表达。
 */
internal fun containsMathMarkup(text: String): Boolean {
    if (text.isBlank()) return false
    return text.contains('$') ||
        text.contains("\\frac") ||
        text.contains("\\sqrt") ||
        text.contains("\\times") ||
        text.contains("\\div") ||
        text.contains("\\pm") ||
        text.contains("\\leq") ||
        text.contains("\\geq") ||
        text.contains("\\neq") ||
        text.contains("\\pi")
}

internal fun formatMathPreview(raw: String): String {
    if (raw.isBlank()) return raw
    var text = raw.replace("\r\n", "\n")

    // Strip display and inline math delimiters while keeping line structure.
    text = text.replace(Regex("\\$\\$(.*?)\\$\\$", RegexOption.DOT_MATCHES_ALL)) { match ->
        match.groupValues[1].trim()
    }
    text = text.replace(Regex("\\$([^$\\n]+)\\$")) { match ->
        match.groupValues[1].trim()
    }
    // Replace LaTeX non-breaking space (~) with a regular space so \sqrt{2 ~} formats cleanly as √2.
    text = text.replace("~", " ")

    // Remove sizing directives and font style wrappers (iterate for nested wrappers).
    text = text.replace(Regex("\\\\(left|right|displaystyle|textstyle|scriptstyle|limits)\\b"), "")
    val styleWrapperRegex = Regex("\\\\(?:text|mathrm|mathbf|mathit|boldsymbol|mathcal|mathbb|operatorname|rm|bf)\\{([^{}]*)\\}")
    repeat(3) {
        val updated = styleWrapperRegex.replace(text) { it.groupValues[1] }
        if (updated == text) return@repeat
        text = updated
    }

    // Convert \frac{a}{b} and \dfrac{a}{b} (iterate for nested fractions).
    val fracRegex = Regex("\\\\[dt]?frac\\{([^{}]+)\\}\\{([^{}]+)\\}")
    repeat(3) {
        val updated = fracRegex.replace(text) { m ->
            val num = m.groupValues[1].trim()
            val den = m.groupValues[2].trim()
            val numFormatted = if (needsParens(num)) "($num)" else num
            val denFormatted = if (needsParens(den)) "($den)" else den
            "$numFormatted/$denFormatted"
        }
        if (updated == text) return@repeat
        text = updated
    }

    // Convert \sqrt[n]{x} and \sqrt{x}.
    text = text.replace(Regex("\\\\sqrt\\[([^\\]]+)\\]\\{([^{}]+)\\}")) { m ->
        "${toSuperscript(m.groupValues[1].trim())}√(${m.groupValues[2].trim()})"
    }
    val sqrtRegex = Regex("\\\\sqrt\\{([^{}]+)\\}")
    repeat(2) {
        val updated = sqrtRegex.replace(text) { m ->
            val inner = m.groupValues[1].trim()
            if (inner.length <= 2 && inner.all { it.isLetterOrDigit() }) "√$inner" else "√($inner)"
        }
        if (updated == text) return@repeat
        text = updated
    }

    // Common math operators & Greek letters.
    val symbolReplacements = listOf(
        "\\times" to "×",
        "\\div" to "÷",
        "\\cdot" to "·",
        "\\pm" to "±",
        "\\mp" to "∓",
        "\\leq" to "≤",
        "\\leqslant" to "≤",
        "\\le" to "≤",
        "\\geq" to "≥",
        "\\geqslant" to "≥",
        "\\ge" to "≥",
        "\\neq" to "≠",
        "\\ne" to "≠",
        "\\approx" to "≈",
        "\\equiv" to "≡",
        "\\infty" to "∞",
        "\\varpi" to "π",
        "\\pi" to "π",
        "\\alpha" to "α",
        "\\beta" to "β",
        "\\gamma" to "γ",
        "\\delta" to "δ",
        "\\Delta" to "Δ",
        "\\varepsilon" to "ε",
        "\\epsilon" to "ε",
        "\\vartheta" to "θ",
        "\\theta" to "θ",
        "\\varphi" to "φ",
        "\\phi" to "φ",
        "\\varrho" to "ρ",
        "\\rho" to "ρ",
        "\\lambda" to "λ",
        "\\mu" to "μ",
        "\\sigma" to "σ",
        "\\omega" to "ω",
        "\\angle" to "∠",
        "\\triangle" to "△",
        "\\perp" to "⊥",
        "\\parallel" to "∥",
        "\\circ" to "°",
        "\\degree" to "°",
        "\\because" to "∵",
        "\\therefore" to "∴",
        "\\in" to "∈",
        "\\notin" to "∉",
        "\\subset" to "⊂",
        "\\subseteq" to "⊆",
        "\\cup" to "∪",
        "\\cap" to "∩",
        "\\rightarrow" to "→",
        "\\Rightarrow" to "⇒",
        "\\leftrightarrow" to "↔",
        "\\Leftrightarrow" to "⇔",
        "\\ldots" to "…",
        "\\cdots" to "⋯",
        "\\," to " ",
        "\\;" to " ",
        "\\:" to " ",
        "\\!" to ""
    )
    for ((token, symbol) in symbolReplacements) {
        if (token.last().isLetter()) {
            text = text.replace(Regex("${Regex.escape(token)}(?![A-Za-z])"), symbol)
        } else {
            text = text.replace(token, symbol)
        }
    }

    // Superscripts & subscripts: ^{...} / ^x and _{...} / _x.
    text = text.replace(Regex("\\^\\{([^{}]+)\\}")) { m ->
        val inner = m.groupValues[1].trim()
        toSuperscriptOrFallback(inner)
    }
    text = text.replace(Regex("\\^([0-9n+\\-])")) { m ->
        toSuperscriptOrFallback(m.groupValues[1])
    }
    text = text.replace(Regex("_\\{([^{}]+)\\}")) { m ->
        val inner = m.groupValues[1].trim()
        toSubscriptOrFallback(inner)
    }
    text = text.replace(Regex("_([0-9])")) { m ->
        toSubscriptOrFallback(m.groupValues[1])
    }

    // Clean up redundant spaces around newlines.
    return text.replace(Regex("[ \\t]{2,}"), " ").trim()
}

private fun needsParens(expr: String): Boolean {
    return expr.any { it == '+' || it == '-' || it == ' ' || it == '×' || it == '÷' }
}

private val SUPERSCRIPT_MAP = mapOf(
    '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
    '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
    '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
    'n' to 'ⁿ', 'i' to 'ⁱ', '°' to '°'
)

private val SUBSCRIPT_MAP = mapOf(
    '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
    '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
    '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎'
)

private fun toSuperscript(value: String): String {
    return buildString {
        for (ch in value) {
            append(SUPERSCRIPT_MAP[ch] ?: ch)
        }
    }
}

private fun toSuperscriptOrFallback(value: String): String {
    if (value == "°") return "°"
    return if (value.all { it in SUPERSCRIPT_MAP }) {
        toSuperscript(value)
    } else {
        "^($value)"
    }
}

private fun toSubscriptOrFallback(value: String): String {
    return if (value.all { it in SUBSCRIPT_MAP }) {
        buildString { value.forEach { append(SUBSCRIPT_MAP[it] ?: it) } }
    } else {
        "_$value"
    }
}
