package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.ClickableText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ui.feice.mochi.theme.MochiTheme

/**
 * Minimal Markdown renderer for module descriptions (the Module Repo / module detail screens).
 * Supported: headings (#..####), paragraphs, `-`/`*`/`1.` list items, `>` quotes, ``` code fences,
 * horizontal rules, and the inline forms **bold**, *italic*, `code`, ~~strikethrough~~,
 * [text](url) links (tappable) and ![alt](url) images (block-level display). Underscore emphasis
 * is deliberately not supported so module ids like `my_module_name` are never mangled.
 *
 * Deliberately tiny on purpose: a full Markdown/HTML stack would outweigh the benefit for module
 * descriptions, which use a handful of forms in practice.
 */

private const val TAG_LINK = "MD_LINK"

/**
 * Module descriptions are served by magiskmodule.com, which writes its images as root-relative
 * paths (`/uploads/screenshots/...`). Resolution has to be relative to that host, otherwise Coil
 * receives a path that cannot be fetched and no image ever appears.
 */
private const val IMAGE_HOST = "https://www.magiskmodule.com"

/** Makes a description image URL absolute; already-absolute (and data) URLs pass through. */
private fun resolveImageUrl(url: String): String = when {
    url.startsWith("http://") || url.startsWith("https://") || url.startsWith("data:") -> url
    url.startsWith("//") -> "https:$url"
    url.startsWith("/") -> IMAGE_HOST + url
    else -> "$IMAGE_HOST/$url"
}

/** A table cell that consists solely of one Markdown image. */
private val CELL_IMAGE = Regex("^!\\[([^\\]]*)]\\(([^)\\s]+)\\)$")

/**
 * Group map of [INLINE] (each alternative keeps only its inner content, no wrapper group):
 * 1 image-alt, 2 image-url, 3 link-text, 4 link-url, 5 bold, 6 code, 7 strike, 8 italic.
 * The image alternative comes first so `![alt](url)` is not mistaken for a `[alt](url)` link.
 */
private const val G_IMAGE_ALT = 1
private const val G_IMAGE_URL = 2
private const val G_LINK_TEXT = 3
private const val G_LINK_URL = 4
private const val G_BOLD = 5
private const val G_CODE = 6
private const val G_STRIKE = 7
private const val G_ITALIC = 8

private val INLINE = Regex(
    "!\\[([^\\]]*)]\\(([^)\\s]+)\\)" +
        "|\\[([^\\]]+)]\\(([^)\\s]+)\\)" +
        "|\\*\\*([^*]+)\\*\\*" +
        "|`([^`]+)`" +
        "|~~([^~]+)~~" +
        "|\\*([^*\\s][^*]*)\\*",
)

/** Removes the common Markdown markers so a one-line teaser never shows raw asterisks. */
fun stripMarkdown(text: String): String = text
    .replace(INLINE) { match ->
        val g = match.groups
        when {
            g[G_IMAGE_URL] != null -> g[G_IMAGE_ALT]!!.value     // image: keep the alt text
            g[G_LINK_URL] != null -> g[G_LINK_TEXT]!!.value      // link: keep its text
            g[G_BOLD] != null -> g[G_BOLD]!!.value
            g[G_CODE] != null -> g[G_CODE]!!.value
            g[G_STRIKE] != null -> g[G_STRIKE]!!.value
            g[G_ITALIC] != null -> g[G_ITALIC]!!.value
            else -> match.value
        }
    }
    .replace(Regex("(?m)^#{1,6}\\s+"), "")
    .replace(Regex("(?m)^\\s*[-*]\\s+"), "")

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class ListItem(val text: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val text: String) : MdBlock
    data class Image(val url: String, val alt: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

/** Splits a GFM table row into its cells (`|`-trimmed). */
private fun tableCells(line: String): List<String> =
    line.removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

/** A GFM separator row like `| --- | :--: |` under the header line. */
private fun isTableSeparator(line: String): Boolean {
    val cells = tableCells(line)
    return cells.isNotEmpty() && cells.all { it.matches(Regex(":?-{2,}:?")) }
}

/** Splits the source into blocks; single pass with a small lookahead for tables. */
private fun parseBlocks(markdown: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val paragraph = StringBuilder()
    val lines = markdown.replace("\r\n", "\n").split('\n')

    fun flushParagraph() {
        val text = paragraph.toString().trim()
        if (text.isNotEmpty()) blocks += MdBlock.Paragraph(text)
        paragraph.clear()
    }

    var inFence = false
    val fence = StringBuilder()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val line = raw.trimEnd()
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            if (inFence) {
                blocks += MdBlock.Code(fence.toString().trim())
                fence.clear()
                inFence = false
            } else {
                flushParagraph()
                inFence = true
            }
            i++
            continue
        }
        if (inFence) {
            fence.appendLine(raw)
            i++
            continue
        }
        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }
        // GFM table: a `|`-line followed by a `---` separator row. Without the separator it is an
        // ordinary paragraph (single `|` lines are common in prose).
        if (trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim())) {
            var j = i
            val tableLines = mutableListOf<String>()
            while (j < lines.size && lines[j].trim().startsWith("|")) {
                tableLines += lines[j].trim()
                j++
            }
            flushParagraph()
            val headers = tableCells(tableLines[0])
            val rows = tableLines.drop(2).map(::tableCells)
            blocks += MdBlock.Table(headers, rows)
            i = j
            continue
        }
        // A line that is only an image becomes its own display block; images inside a paragraph
        // fall back to a tappable image link (handled by the inline parser).
        val image = Regex("^!\\[([^\\]]*)]\\(([^)\\s]+)\\)$").find(trimmed)
        if (image != null) {
            flushParagraph()
            blocks += MdBlock.Image(image.groupValues[2], image.groupValues[1])
            i++
            continue
        }
        val heading = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)
        if (heading != null) {
            flushParagraph()
            blocks += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
            i++
            continue
        }
        if (Regex("^(-{3,}|\\*{3,})$").matches(trimmed)) {
            flushParagraph()
            blocks += MdBlock.Rule
            i++
            continue
        }
        val list = Regex("^([-*+]|\\d+[.)])\\s+(.*)$").find(trimmed)
        if (list != null) {
            flushParagraph()
            blocks += MdBlock.ListItem(list.groupValues[2].trim())
            i++
            continue
        }
        if (trimmed.startsWith(">")) {
            flushParagraph()
            blocks += MdBlock.Quote(trimmed.removePrefix(">").trim())
            i++
            continue
        }
        if (paragraph.isNotEmpty()) paragraph.append('\n')
        paragraph.append(trimmed)
        i++
    }
    if (inFence && fence.isNotEmpty()) blocks += MdBlock.Code(fence.toString().trim())
    flushParagraph()
    return blocks
}

/** Builds one paragraph's [AnnotatedString] with the inline spans and link annotations applied. */
private fun inlineMarkdown(
    text: String,
    linkColor: Color,
    codeBackground: Color,
): AnnotatedString = buildAnnotatedString {
    var index = 0
    for (match in INLINE.findAll(text)) {
        if (match.range.first > index) append(text.substring(index, match.range.first))
        val start = length
        val g = match.groups
        when {
            g[G_IMAGE_URL] != null -> {
                // Inline image: rendered as a tappable image link (block images display for real).
                val alt = g[G_IMAGE_ALT]!!.value
                append(if (alt.isBlank()) "\uD83D\uDDBC" else "\uD83D\uDDBC $alt")
                addStyle(
                    SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    start,
                    length,
                )
                addStringAnnotation(TAG_LINK, g[G_IMAGE_URL]!!.value, start, length)
            }

            g[G_LINK_URL] != null -> {
                append(g[G_LINK_TEXT]!!.value)
                addStyle(
                    SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    start,
                    length,
                )
                addStringAnnotation(TAG_LINK, g[G_LINK_URL]!!.value, start, length)
            }

            g[G_BOLD] != null -> {
                append(g[G_BOLD]!!.value)
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
            }

            g[G_CODE] != null -> {
                append(g[G_CODE]!!.value)
                addStyle(
                    SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground),
                    start,
                    length,
                )
            }

            g[G_STRIKE] != null -> {
                append(g[G_STRIKE]!!.value)
                addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
            }

            g[G_ITALIC] != null -> {
                append(g[G_ITALIC]!!.value)
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
            }
        }
        index = match.range.last + 1
    }
    if (index < text.length) append(text.substring(index))
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MochiTheme.textStyles.bodyMedium,
    color: Color = MochiTheme.colorScheme.onSurface,
) {
    val scheme = MochiTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    // Never let a malformed description crash the render pass: fall back to plain paragraphs.
    val blocks = remember(markdown) {
        runCatching { parseBlocks(markdown) }.getOrElse {
            listOf(MdBlock.Paragraph(stripMarkdown(markdown)))
        }
    }

    // Plain, non-composable: converts one block's text to a styled AnnotatedString.
    fun styled(text: String) = inlineMarkdown(text, scheme.primary, scheme.surfaceContainerHigh)

    // All text blocks render through this (links included): the click handler opens tagged URLs.
    @Composable
    fun MdText(text: AnnotatedString, blockStyle: TextStyle, blockModifier: Modifier = Modifier) {
        ClickableText(
            text = text,
            style = blockStyle,
            modifier = blockModifier,
            onClick = { offset ->
                text.getStringAnnotations(TAG_LINK, offset, offset).firstOrNull()?.let { link ->
                    runCatching { uriHandler.openUri(link.item) }
                }
            },
        )
    }

    // A table cell: an image-only cell (common in module descriptions, `| ![shot](url) | ... |`)
    // renders the picture itself; other cells stay text. The caller passes the `weight` modifier
    // because it lives in a Row scope this local helper cannot see.
    @Composable
    fun MdTableCell(cell: String, header: Boolean, cellModifier: Modifier) {
        val image = CELL_IMAGE.find(cell.trim())
        if (image == null) {
            MdText(
                styled(cell),
                blockStyle = style.copy(
                    fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                    color = color,
                ),
                blockModifier = cellModifier.padding(10.dp),
            )
        } else {
            val alt = image.groupValues[1]
            val url = resolveImageUrl(image.groupValues[2])
            coil3.compose.AsyncImage(
                model = url,
                contentDescription = alt.ifBlank { "module image" },
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                modifier = cellModifier
                    .padding(6.dp)
                    .heightIn(max = 220.dp)
                    .background(scheme.surfaceContainerHigh, MochiTheme.shapes.small)
                    .clickable { runCatching { uriHandler.openUri(url) } }
                    .padding(4.dp),
            )
        }
    }

    Column(modifier) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> MdText(
                    styled(block.text),
                    blockStyle = when (block.level) {
                        1 -> style.copy(fontSize = style.fontSize * 1.35f, fontWeight = FontWeight.Bold, color = color)
                        2 -> style.copy(fontSize = style.fontSize * 1.2f, fontWeight = FontWeight.Bold, color = color)
                        else -> style.copy(fontWeight = FontWeight.SemiBold, color = color)
                    },
                    blockModifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )

                is MdBlock.Paragraph -> MdText(
                    styled(block.text),
                    blockStyle = style.copy(color = color),
                    blockModifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                )

                is MdBlock.ListItem -> MdText(
                    buildAnnotatedString {
                        append("•  ")
                        append(styled(block.text))
                    },
                    blockStyle = style.copy(color = color),
                    blockModifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                )

                is MdBlock.Table -> Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 6.dp)
                        .clip(MochiTheme.shapes.medium)
                        .background(scheme.surfaceContainerLow),
                ) {
                    Row(Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh)) {
                        block.headers.forEach { cell ->
                            MdTableCell(cell, header = true, cellModifier = Modifier.weight(1f))
                        }
                    }
                    block.rows.forEach { row ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(scheme.outlineVariant.copy(alpha = 0.4f)),
                        )
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { cell ->
                                MdTableCell(cell, header = false, cellModifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                is MdBlock.Quote -> Row(Modifier.padding(top = 2.dp, bottom = 2.dp)) {
                    Box(
                        Modifier
                            .padding(top = 2.dp, bottom = 2.dp)
                            .width(3.dp)
                            .height(18.dp)
                            .background(scheme.outlineVariant, MochiTheme.shapes.small),
                    )
                    MdText(
                        styled(block.text),
                        blockStyle = style.copy(color = scheme.onSurfaceVariant, fontStyle = FontStyle.Italic),
                        blockModifier = Modifier.padding(start = 10.dp),
                    )
                }

                is MdBlock.Image -> {
                    val url = resolveImageUrl(block.url)
                    coil3.compose.AsyncImage(
                        model = url,
                        contentDescription = block.alt.ifBlank { "module image" },
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 6.dp)
                            .background(scheme.surfaceContainerHigh, MochiTheme.shapes.medium)
                            .clickable { runCatching { uriHandler.openUri(url) } }
                            .padding(6.dp)
                            .heightIn(max = 320.dp),
                    )
                }

                is MdBlock.Code -> MdText(
                    AnnotatedString(block.text),
                    blockStyle = style.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = style.fontSize * 0.9f,
                        color = color,
                    ),
                    blockModifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp)
                        .background(scheme.surfaceContainerHigh, MochiTheme.shapes.medium)
                        .padding(10.dp),
                )

                MdBlock.Rule -> Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 6.dp)
                        .height(1.dp)
                        .background(scheme.outlineVariant.copy(alpha = 0.5f)),
                )
            }
        }
    }
}
