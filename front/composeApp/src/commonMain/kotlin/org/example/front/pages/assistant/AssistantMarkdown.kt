package org.example.front.pages.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.example.front.ui.theme.UiTokens

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class BulletItem(val text: String) : MarkdownBlock
    data class NumberedItem(val index: String, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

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

internal fun parseAssistantMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val normalized = normalizeAssistantMarkdown(raw)
    if (normalized.isEmpty()) return emptyList()

    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphBuffer = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuffer.isNotEmpty()) {
            blocks += MarkdownBlock.Paragraph(paragraphBuffer.joinToString("\n"))
            paragraphBuffer.clear()
        }
    }

    val headingRegex = Regex("^(#{1,3})\\s+(.+)$")
    val bulletRegex = Regex("^[-*•]\\s+(.+)$")
    val orderedRegex = Regex("^(\\d+)[\\.、)]\\s+(.+)$")
    val quoteRegex = Regex("^>\\s?(.*)$")

    normalized.lines().forEach { rawLine ->
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) {
            flushParagraph()
            return@forEach
        }
        val heading = headingRegex.matchEntire(trimmed)
        if (heading != null) {
            flushParagraph()
            blocks += MarkdownBlock.Heading(
                level = heading.groupValues[1].length,
                text = heading.groupValues[2].trim()
            )
            return@forEach
        }
        val bullet = bulletRegex.matchEntire(trimmed)
        if (bullet != null) {
            flushParagraph()
            blocks += MarkdownBlock.BulletItem(bullet.groupValues[1].trim())
            return@forEach
        }
        val ordered = orderedRegex.matchEntire(trimmed)
        if (ordered != null) {
            flushParagraph()
            blocks += MarkdownBlock.NumberedItem(
                index = ordered.groupValues[1],
                text = ordered.groupValues[2].trim()
            )
            return@forEach
        }
        val quote = quoteRegex.matchEntire(trimmed)
        if (quote != null) {
            flushParagraph()
            blocks += MarkdownBlock.Quote(quote.groupValues[1].trim())
            return@forEach
        }
        paragraphBuffer += trimmed
    }
    flushParagraph()
    return blocks
}

internal fun parseInlineMarkdown(
    text: String,
    strongColor: Color,
    codeColor: Color,
    codeBackground: Color,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    val length = text.length
    while (cursor < length) {
        when {
            text.startsWith("**", cursor) -> {
                val close = text.indexOf("**", cursor + 2)
                if (close > cursor + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = strongColor)) {
                        append(text.substring(cursor + 2, close))
                    }
                    cursor = close + 2
                } else {
                    append("**")
                    cursor += 2
                }
            }

            text[cursor] == '`' -> {
                val close = text.indexOf('`', cursor + 1)
                if (close > cursor + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = codeColor,
                            background = codeBackground,
                        )
                    ) {
                        append(" ${text.substring(cursor + 1, close)} ")
                    }
                    cursor = close + 1
                } else {
                    append('`')
                    cursor += 1
                }
            }

            else -> {
                val nextBold = text.indexOf("**", cursor).takeIf { it >= 0 } ?: length
                val nextCode = text.indexOf('`', cursor).takeIf { it >= 0 } ?: length
                val nextSpecial = minOf(nextBold, nextCode).coerceAtLeast(cursor + 1)
                append(text.substring(cursor, nextSpecial))
                cursor = nextSpecial
            }
        }
    }
}

@Composable
internal fun AssistantMarkdownText(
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
                    Text(
                        text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                        style = style,
                        fontWeight = FontWeight.Bold,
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
                            .clip(RoundedCornerShape(UiTokens.Radius.radius8))
                            .background(UiTokens.Colors.background)
                            .padding(horizontal = UiTokens.Spacing.space10, vertical = UiTokens.Spacing.space8),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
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

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = parseInlineMarkdown(block.text, strongColor, codeColor, codeBackground),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }
            }
        }
    }
}
