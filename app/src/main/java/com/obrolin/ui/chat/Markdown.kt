package com.obrolin.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obrolin.ui.theme.CodeBg
import com.obrolin.ui.theme.CodeHeader
import com.obrolin.ui.theme.CodeText

/** Blok markdown hasil parsing (fungsi murni, juga dipakai tes). */
sealed interface MdBlock {
    data class Text(val text: String) : MdBlock
    /** closed = false: pagar penutup ``` belum ada (jawaban masih ditulis). */
    data class Code(val lang: String, val code: String, val closed: Boolean = true) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Math(val tex: String) : MdBlock
    object Rule : MdBlock
}

object MdParser {
    private val tableSep = Regex("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$")

    fun cells(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    fun parse(src: String): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        val lines = src.replace("\r\n", "\n").split('\n')
        val text = StringBuilder()
        fun flush() {
            if (text.isNotBlank()) out.add(MdBlock.Text(text.toString().trimEnd()))
            text.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trimStart()
            when {
                t.startsWith("```") -> {
                    flush()
                    val lang = t.removePrefix("```").trim()
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
                    out.add(MdBlock.Code(lang, code.toString().trimEnd('\n'), closed = i < lines.size))
                    i++
                }
                t.startsWith("$$") -> {
                    flush()
                    val rest = t.removePrefix("$$")
                    if (rest.trimEnd().endsWith("$$") && rest.isNotBlank()) {
                        out.add(MdBlock.Math(rest.trimEnd().removeSuffix("$$").trim())); i++
                    } else {
                        val tex = StringBuilder(rest)
                        i++
                        while (i < lines.size && !lines[i].trimEnd().endsWith("$$")) { tex.append('\n').append(lines[i]); i++ }
                        if (i < lines.size) tex.append('\n').append(lines[i].trimEnd().removeSuffix("$$"))
                        out.add(MdBlock.Math(tex.toString().trim()))
                        i++
                    }
                }
                t.startsWith("|") && i + 1 < lines.size && tableSep.matches(lines[i + 1]) -> {
                    flush()
                    val header = cells(t)
                    i += 2
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) { rows.add(cells(lines[i])); i++ }
                    out.add(MdBlock.Table(header, rows))
                }
                t.startsWith(">") -> {
                    flush()
                    val q = StringBuilder()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                        q.append(lines[i].trimStart().removePrefix(">").removePrefix(" ")).append('\n'); i++
                    }
                    out.add(MdBlock.Quote(q.toString().trimEnd()))
                }
                t.trim().let { it == "---" || it == "***" || it == "___" } -> { flush(); out.add(MdBlock.Rule); i++ }
                else -> { text.append(line).append('\n'); i++ }
            }
        }
        flush()
        return out
    }
}

/** Aksi dari blok markdown ke layar chat: isi draf "Perbaiki", buka pratinjau HTML. */
class MdActions(
    val onFix: ((String) -> Unit)? = null,
    val onPreview: ((String) -> Unit)? = null
)

val LocalMdActions = compositionLocalOf { MdActions() }

private val visualLangs = setOf("chart", "mermaid")
private val htmlLangs = setOf("html", "htm", "xhtml")

private val urlRegex = Regex("https?://[^\\s)\\]>\"']+")

/** Format inline: **tebal**, *miring*, `kode`, [teks](url), dan URL polos yang bisa diketuk. */
private fun inline(line: String, codeBg: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
    val linkStyle = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    var i = 0
    while (i < line.length) {
        when {
            line.startsWith("**", i) -> {
                val end = line.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inline(line.substring(i + 2, end), codeBg, linkColor)) }
                    i = end + 2
                } else { append("**"); i += 2 }
            }
            line[i] == '`' -> {
                val end = line.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 13.5.sp)) { append(line.substring(i + 1, end)) }
                    i = end + 1
                } else { append('`'); i++ }
            }
            line[i] == '[' -> {
                val close = line.indexOf("](", i)
                val endParen = if (close > i) line.indexOf(')', close + 2) else -1
                if (close > i && endParen > close) {
                    val label = line.substring(i + 1, close)
                    val url = line.substring(close + 2, endParen)
                    if (url.startsWith("http")) {
                        withLink(LinkAnnotation.Url(url, linkStyle)) { append(label) }
                    } else append(label)
                    i = endParen + 1
                } else { append('['); i++ }
            }
            line.startsWith("http://", i) || line.startsWith("https://", i) -> {
                val m = urlRegex.find(line, i)
                if (m != null && m.range.first == i) {
                    val url = m.value.trimEnd('.', ',', ';', ':')
                    withLink(LinkAnnotation.Url(url, linkStyle)) { append(url) }
                    i += url.length
                } else { append(line[i]); i++ }
            }
            line[i] == '*' && i + 1 < line.length && line[i + 1] != ' ' -> {
                val end = line.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(line.substring(i + 1, end)) }
                    i = end + 1
                } else { append('*'); i++ }
            }
            else -> { append(line[i]); i++ }
        }
    }
}

@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { MdParser.parse(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val link = MaterialTheme.colorScheme.primary
    val actions = LocalMdActions.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MdBlock.Code -> {
                    val lang = b.lang.lowercase().substringBefore(' ')
                    when {
                        lang in visualLangs -> VisualBlock(
                            if (lang == "chart") VisualKind.CHART else VisualKind.MERMAID, b.code, b.closed, actions.onFix
                        )
                        lang in htmlLangs && b.closed && actions.onPreview != null -> CodeBlock(b.lang, b.code) {
                            PreviewBuilder.build(blocks)?.let { actions.onPreview?.invoke(it) }
                        }
                        else -> CodeBlock(b.lang, b.code)
                    }
                }
                is MdBlock.Table -> TableBlock(b, codeBg, link)
                is MdBlock.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
                    Spacer(Modifier.width(10.dp))
                    StyledText(b.text, codeBg, link, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
                is MdBlock.Math -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(codeBg).padding(10.dp)
                ) {
                    Text("rumus", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(b.tex, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                        modifier = Modifier.horizontalScroll(rememberScrollState()), softWrap = false)
                }
                MdBlock.Rule -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                is MdBlock.Text -> StyledText(b.text, codeBg, link)
            }
        }
    }
}

@Composable
private fun StyledText(src: String, codeBg: Color, link: Color, color: Color = Color.Unspecified, modifier: Modifier = Modifier) {
    val styled = remember(src, codeBg, link) {
        buildAnnotatedString {
            src.split('\n').forEachIndexed { idx, raw ->
                if (idx > 0) append('\n')
                val t = raw.trimEnd()
                val trimmed = t.trimStart()
                val indent = t.length - trimmed.length
                when {
                    t.startsWith("### ") -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp)) { append(inline(t.removePrefix("### "), codeBg, link)) }
                    t.startsWith("## ") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp)) { append(inline(t.removePrefix("## "), codeBg, link)) }
                    t.startsWith("# ") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 19.sp)) { append(inline(t.removePrefix("# "), codeBg, link)) }
                    trimmed.startsWith("- [ ] ") -> { append("    ".repeat(indent / 2)); append("☐  "); append(inline(trimmed.drop(6), codeBg, link)) }
                    trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") -> { append("    ".repeat(indent / 2)); append("☑  "); append(inline(trimmed.drop(6), codeBg, link)) }
                    trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                        append("    ".repeat(indent / 2)); append(if (indent >= 2) "◦  " else "•  "); append(inline(trimmed.drop(2), codeBg, link))
                    }
                    Regex("^\\d+[.)] ").containsMatchIn(trimmed) -> {
                        val num = trimmed.substringBefore(' ')
                        append("    ".repeat(indent / 2))
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(num) }
                        append(" "); append(inline(trimmed.substringAfter(' '), codeBg, link))
                    }
                    else -> append(inline(t, codeBg, link))
                }
            }
        }
    }
    SelectionContainer(modifier) {
        Text(styled, color = color, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 23.sp))
    }
}

@Composable
private fun TableBlock(t: MdBlock.Table, codeBg: Color, link: Color) {
    val cols = maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
    // Lebar kolom dari panjang teks terpanjang, dibatasi 80–240 dp.
    val widths = (0 until cols).map { c ->
        val longest = (listOf(t.header) + t.rows).maxOfOrNull { r -> r.getOrNull(c)?.length ?: 0 } ?: 0
        (longest * 7.5f + 24f).coerceIn(80f, 240f).dp
    }
    val border = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Column(Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, border, RoundedCornerShape(10.dp))) {
            Row(Modifier.background(codeBg)) {
                (0 until cols).forEach { c ->
                    Text(
                        inline(t.header.getOrNull(c).orEmpty(), codeBg, link),
                        Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 8.dp),
                        fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp
                    )
                }
            }
            t.rows.forEach { r ->
                HorizontalDivider(color = border)
                Row {
                    (0 until cols).forEach { c ->
                        Text(
                            inline(r.getOrNull(c).orEmpty(), codeBg, link),
                            Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 8.dp),
                            fontSize = 13.5.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String, onPreview: (() -> Unit)? = null) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CodeBg)) {
        Row(
            Modifier.fillMaxWidth().background(CodeHeader).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(lang.ifBlank { "kode" }, color = CodeText.copy(alpha = 0.8f), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.weight(1f))
            if (onPreview != null) TextButton(onClick = onPreview) {
                Icon(Icons.Outlined.PlayArrow, null, tint = CodeText.copy(alpha = 0.9f), modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Pratinjau", color = CodeText.copy(alpha = 0.9f), fontSize = 12.sp)
            }
            TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                Icon(Icons.Outlined.ContentCopy, null, tint = CodeText.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("Salin", color = CodeText.copy(alpha = 0.8f), fontSize = 12.sp)
            }
        }
        SelectionContainer {
            Text(
                code, color = CodeText, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 19.sp,
                softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)
            )
        }
    }
}
