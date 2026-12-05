package org.example.front.pages.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.example.front.ui.theme.UiTokens

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class BulletItem(val text: String) : MarkdownBlock
    data class NumberedItem(val index: String, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    data object Divider : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

private val HtmlLineBreakRegex = Regex("[ \\t]*<br\\s*/?>[ \\t]*", RegexOption.IGNORE_CASE)
private val CodeFenceOpenRegex = Regex("^```([^`]*)\\s*$")
private val CodeFenceCloseRegex = Regex("^```\\s*$")
private val HorizontalRuleRegex = Regex("^([-*_])(\\s*\\1){2,}$")

internal fun normalizeHtmlLineBreaks(text: String): String =
    text.replace(HtmlLineBreakRegex, "\n")

/**
 * Normalizes line breaks and repairs legacy glued Chinese markdown lists
 * (e.g. "进展- **制定计划**") caused by earlier newline-dropped streams.
 */
internal fun normalizeAssistantMarkdown(raw: String): String {
    if (raw.isBlank()) return raw.trim()
    return raw
        .replace("\r\n", "\n")
        .replace(Regex("(?<=[\\u4e00-\\u9fa5。！？：）\\)])(?=-\\s+\\*\\*)"), "\n")
        .replace(Regex("(?<=[\\u4e00-\\u9fa5。！？：）\\)])(?=[1-9]\\.\\s+\\*\\*)"), "\n")
        .trim()
}

private val MarkdownTableSeparatorRegex = Regex("^\\|?(\\s*:?-{2,}:?\\s*\\|)+\\s*:?-{2,}:?\\s*\\|?$")

private fun parseMarkdownTableRow(line: String): List<String>? {
    val trimmed = line.trim()
    if (!trimmed.contains('|')) return null
    val unwrapped = trimmed.removePrefix("|").removeSuffix("|")
    val cells = unwrapped.split('|').map { normalizeHtmlLineBreaks(it.trim()).trim() }
    return cells.takeIf { it.size >= 2 }
}

private fun isMarkdownTableSeparator(line: String, expectedCols: Int): Boolean {
    val trimmed = line.trim()
    if (!MarkdownTableSeparatorRegex.matches(trimmed)) return false
    val cells = parseMarkdownTableRow(trimmed) ?: return false
    return cells.size >= 2 && (expectedCols <= 0 || cells.size >= minOf(2, expectedCols))
}

internal fun parseAssistantMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val normalized = normalizeAssistantMarkdown(raw)
    if (normalized.isEmpty()) return emptyList()

    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphBuffer = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuffer.isNotEmpty()) {
            blocks += MarkdownBlock.Paragraph(
                normalizeHtmlLineBreaks(paragraphBuffer.joinToString("\n"))
            )
            paragraphBuffer.clear()
        }
    }

    val headingRegex = Regex("^(#{1,6})\\s+(.+)$")
    val bulletRegex = Regex("^[-*•]\\s+(.+)$")
    val orderedRegex = Regex("^(\\d+)[\\.、)]\\s+(.+)$")
    val quoteRegex = Regex("^>\\s?(.*)$")

    val lines = normalized.lines()
    var index = 0
    while (index < lines.size) {
        val rawLine = lines[index]
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) {
            flushParagraph()
            index += 1
            continue
        }

        val codeFence = CodeFenceOpenRegex.matchEntire(trimmed)
        if (codeFence != null) {
            flushParagraph()
            val language = codeFence.groupValues[1].trim().takeIf { it.isNotEmpty() }
            val codeLines = mutableListOf<String>()
            var cursor = index + 1
            while (cursor < lines.size) {
                if (CodeFenceCloseRegex.matches(lines[cursor].trim())) {
                    cursor += 1
                    break
                }
                codeLines += lines[cursor]
                cursor += 1
            }
            blocks += MarkdownBlock.CodeBlock(
                language = language,
                code = codeLines.joinToString("\n"),
            )
            index = cursor
            continue
        }

        val headerCells = parseMarkdownTableRow(trimmed)
        if (headerCells != null &&
            index + 1 < lines.size &&
            isMarkdownTableSeparator(lines[index + 1], headerCells.size)
        ) {
            flushParagraph()
            val bodyRows = mutableListOf<List<String>>()
            var cursor = index + 2
            while (cursor < lines.size) {
                val rowTrimmed = lines[cursor].trim()
                if (rowTrimmed.isEmpty()) break
                val rowCells = parseMarkdownTableRow(rowTrimmed) ?: break
                val padded = List(headerCells.size) { col -> rowCells.getOrElse(col) { "" } }
                bodyRows += padded
                cursor += 1
            }
            blocks += MarkdownBlock.Table(headers = headerCells, rows = bodyRows)
            index = cursor
            continue
        }

        if (HorizontalRuleRegex.matches(trimmed)) {
            flushParagraph()
            blocks += MarkdownBlock.Divider
            index += 1
            continue
        }

        val heading = headingRegex.matchEntire(trimmed)
        if (heading != null) {
            flushParagraph()
            blocks += MarkdownBlock.Heading(
                level = heading.groupValues[1].length,
                text = normalizeHtmlLineBreaks(heading.groupValues[2].trim()),
            )
            index += 1
            continue
        }
        val bullet = bulletRegex.matchEntire(trimmed)
        if (bullet != null) {
            flushParagraph()
            blocks += MarkdownBlock.BulletItem(
                normalizeHtmlLineBreaks(bullet.groupValues[1].trim())
            )
            index += 1
            continue
        }
        val ordered = orderedRegex.matchEntire(trimmed)
        if (ordered != null) {
            flushParagraph()
            blocks += MarkdownBlock.NumberedItem(
                index = ordered.groupValues[1],
                text = normalizeHtmlLineBreaks(ordered.groupValues[2].trim()),
            )
            index += 1
            continue
        }
        val quote = quoteRegex.matchEntire(trimmed)
        if (quote != null) {
            flushParagraph()
            blocks += MarkdownBlock.Quote(
                normalizeHtmlLineBreaks(quote.groupValues[1].trim())
            )
            index += 1
            continue
        }
        paragraphBuffer += trimmed
        index += 1
    }
    flushParagraph()
    return blocks
}

private fun isAsciiDigit(ch: Char): Boolean = ch in '0'..'9'

private fun isAsciiLetterOrDigit(ch: Char): Boolean =
    ch in '0'..'9' || ch in 'a'..'z' || ch in 'A'..'Z'

private fun canOpenSingleItalic(text: String, starIndex: Int): Boolean {
    if (starIndex + 1 >= text.length) return false
    val next = text[starIndex + 1]
    if (next == '*' || next.isWhitespace()) return false
    val prev = text.getOrNull(starIndex - 1) ?: return true
    if (isAsciiLetterOrDigit(prev) && isAsciiLetterOrDigit(next)) return false
    return true
}

private fun findClosingSingleItalic(text: String, openStarIndex: Int): Int {
    var i = openStarIndex + 1
    while (i < text.length) {
        val ch = text[i]
        if (ch == '\n') return -1
        if (ch == '*') {
            if (i + 1 < text.length && text[i + 1] == '*') {
                while (i < text.length && text[i] == '*') i += 1
                continue
            }
            val prev = text[i - 1]
            val next = text.getOrNull(i + 1)
            val isMathOrIntraword = isAsciiDigit(prev) && next != null && isAsciiLetterOrDigit(next)
            if (i > openStarIndex + 1 && !prev.isWhitespace() && !isMathOrIntraword) {
                return i
            }
        }
        i += 1
    }
    return -1
}

internal fun parseInlineMarkdown(
    text: String,
    strongColor: Color,
    codeColor: Color,
    codeBackground: Color,
): AnnotatedString = buildAnnotatedString {
    val source = normalizeHtmlLineBreaks(text)
    var cursor = 0
    val length = source.length
    while (cursor < length) {
        when {
            source.startsWith("***", cursor) -> {
                val close = source.indexOf("***", cursor + 3)
                if (close > cursor + 3) {
                    withStyle(
                        SpanStyle(
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = FontStyle.Italic,
                            color = strongColor,
                        )
                    ) {
                        append(source.substring(cursor + 3, close))
                    }
                    cursor = close + 3
                } else {
                    append("***")
                    cursor += 3
                }
            }

            source.startsWith("**", cursor) -> {
                val close = source.indexOf("**", cursor + 2)
                if (close > cursor + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = strongColor)) {
                        append(source.substring(cursor + 2, close))
                    }
                    cursor = close + 2
                } else {
                    append("**")
                    cursor += 2
                }
            }

            source[cursor] == '*' -> {
                val close = if (canOpenSingleItalic(source, cursor)) {
                    findClosingSingleItalic(source, cursor)
                } else {
                    -1
                }
                if (close > cursor + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(source.substring(cursor + 1, close))
                    }
                    cursor = close + 1
                } else {
                    append('*')
                    cursor += 1
                }
            }

            source[cursor] == '`' -> {
                val close = source.indexOf('`', cursor + 1)
                if (close > cursor + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = codeColor,
                            background = codeBackground,
                        )
                    ) {
                        append(" ${source.substring(cursor + 1, close)} ")
                    }
                    cursor = close + 1
                } else {
                    append('`')
                    cursor += 1
                }
            }

            else -> {
                val nextStar = source.indexOf('*', cursor).takeIf { it >= 0 } ?: length
                val nextCode = source.indexOf('`', cursor).takeIf { it >= 0 } ?: length
                val nextSpecial = minOf(nextStar, nextCode).coerceAtLeast(cursor + 1)
                append(source.substring(cursor, nextSpecial))
                cursor = nextSpecial
            }
        }
    }
}

@Composable
fun AssistantMarkdownText(
    markdown: String,
    textColor: Color,
    strongColor: Color = UiTokens.Colors.text,
    accentColor: Color = UiTokens.Colors.primary,
    codeColor: Color = UiTokens.Colors.primaryStrong,
    codeBackground: Color = UiTokens.Colors.primarySoft,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseAssistantMarkdownBlocks(markdown) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val style = if (block.level <= 2) {
                        MaterialTheme.typography.titleSmall
                    } else {
                        MaterialTheme.typography.bodyMedium
                    }
                    val weight = if (block.level <= 3) FontWeight.Bold else FontWeight.SemiBold
                    Text(
                        text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                        style = style,
                        fontWeight = weight,
                        color = strongColor,
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                        )
                        Text(
                            text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "${block.index}.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                        )
                        Text(
                            text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(UiTokens.Radius.radius8))
                            .background(UiTokens.Colors.background)
                            .padding(horizontal = UiTokens.Spacing.space10, vertical = UiTokens.Spacing.space8),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(accentColor, RoundedCornerShape(UiTokens.Radius.pill))
                        )
                        Text(
                            text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    AssistantMarkdownCodeBlock(block = block)
                }

                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = UiTokens.Spacing.space4),
                        thickness = UiTokens.Sizes.hairline,
                        color = UiTokens.Colors.border,
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }

                is MarkdownBlock.Table -> {
                    AssistantMarkdownTable(
                        table = block,
                        textColor = textColor,
                        strongColor = strongColor,
                        codeColor = codeColor,
                        codeBackground = codeBackground,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMarkdownCodeBlock(block: MarkdownBlock.CodeBlock) {
    val shape = RoundedCornerShape(UiTokens.Radius.radius12)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(UiTokens.Colors.surface, shape)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, shape),
    ) {
        block.language?.let { lang ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(UiTokens.Colors.surfaceMuted)
                    .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space6),
            ) {
                Text(
                    text = lang,
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
            HorizontalDivider(thickness = UiTokens.Sizes.hairline, color = UiTokens.Colors.border)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = UiTokens.Spacing.space12, vertical = UiTokens.Spacing.space10),
        ) {
            Text(
                text = block.code,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = UiTokens.Colors.text,
            )
        }
    }
}

@Composable
private fun AssistantMarkdownTable(
    table: MarkdownBlock.Table,
    textColor: Color,
    strongColor: Color,
    codeColor: Color,
    codeBackground: Color,
) {
    val firstHeader = table.headers.firstOrNull().orEmpty()
    val useNarrowLeading = table.headers.size == 2 && (
        firstHeader.contains("时间") ||
            firstHeader.contains("日期") ||
            firstHeader.contains("序号") ||
            firstHeader.contains("阶段") ||
            firstHeader.contains("状态") ||
            firstHeader.contains("时长")
        )
    val columnWeights = if (useNarrowLeading) {
        listOf(0.38f, 0.62f)
    } else {
        List(table.headers.size) { 1f }
    }
    val shape = RoundedCornerShape(UiTokens.Radius.radius12)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(UiTokens.Colors.surface, shape)
            .border(UiTokens.Sizes.hairline, UiTokens.Colors.border, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(UiTokens.Colors.primarySoft)
                .padding(horizontal = UiTokens.Spacing.space10, vertical = UiTokens.Spacing.space8),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            table.headers.forEachIndexed { col, header ->
                Text(
                    text = parseInlineMarkdown(header, strongColor, codeColor, codeBackground),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.primaryStrong,
                    modifier = Modifier.weight(columnWeights.getOrElse(col) { 1f }),
                )
            }
        }
        table.rows.forEach { rowCells ->
            HorizontalDivider(thickness = UiTokens.Sizes.hairline, color = UiTokens.Colors.border)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiTokens.Spacing.space10, vertical = UiTokens.Spacing.space8),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                verticalAlignment = Alignment.Top,
            ) {
                table.headers.indices.forEach { col ->
                    val cell = rowCells.getOrElse(col) { "" }
                    Text(
                        text = parseInlineMarkdown(cell, strongColor, codeColor, codeBackground),
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor,
                        modifier = Modifier.weight(columnWeights.getOrElse(col) { 1f }),
                    )
                }
            }
        }
    }
}
