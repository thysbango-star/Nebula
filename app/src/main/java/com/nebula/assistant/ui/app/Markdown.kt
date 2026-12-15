package com.nebula.assistant.ui.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Markdown blocks Nebula renders natively (no WebView): headings, paragraphs, lists, quotes, code, tables, rules. */
sealed class Md {
    data class Heading(val level: Int, val text: String) : Md()
    data class Para(val text: String) : Md()
    data class Items(val ordered: Boolean, val items: List<Pair<Int, String>>) : Md()
    data class Code(val lang: String, val code: String) : Md()
    data class Table(val head: List<String>, val rows: List<List<String>>) : Md()
    data class Quote(val text: String) : Md()
    object Rule : Md()
}

object MdParser {
    private val bullet = Regex("^(\\s*)[-*•]\\s+(.*)")
    private val number = Regex("^(\\s*)\\d+[.)]\\s+(.*)")

    fun parse(src: String): List<Md> {
        val lines = src.replace("\r", "").split("\n")
        val out = mutableListOf<Md>()
        var i = 0
        val para = StringBuilder()
        fun flush() { if (para.isNotBlank()) out += Md.Para(para.toString().trim()); para.clear() }
        while (i < lines.size) {
            val l = lines[i]
            val t = l.trim()
            when {
                t.startsWith("```") -> {
                    flush()
                    val lang = t.removePrefix("```").trim()
                    val code = StringBuilder(); i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
                    out += Md.Code(lang, code.toString().trimEnd()) // an unfinished block (still streaming) shows as code too
                }
                t.isEmpty() -> flush()
                Regex("^#{1,6}\\s").containsMatchIn(t) -> { flush(); out += Md.Heading(t.takeWhile { it == '#' }.length, t.dropWhile { it == '#' }.trim()) }
                t == "---" || t == "***" || t == "___" -> { flush(); out += Md.Rule }
                t.startsWith(">") -> { flush(); out += Md.Quote(t.removePrefix(">").trim()) }
                t.startsWith("|") && i + 1 < lines.size && Regex("^\\|?\\s*:?-{2,}").containsMatchIn(lines[i + 1].trim()) -> {
                    flush()
                    fun cells(s: String) = s.trim().trim('|').split("|").map { it.trim() }
                    val head = cells(t); i += 2
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) { rows += cells(lines[i]); i++ }
                    out += Md.Table(head, rows); continue
                }
                bullet.matches(l) || number.matches(l) -> {
                    flush()
                    val ordered = number.matches(l)
                    val items = mutableListOf<Pair<Int, String>>()
                    while (i < lines.size) {
                        val m = (if (ordered) number else bullet).matchEntire(lines[i]) ?: (if (ordered) bullet else number).matchEntire(lines[i]) ?: break
                        items += (m.groupValues[1].length / 2) to m.groupValues[2]; i++
                    }
                    out += Md.Items(ordered, items); continue
                }
                else -> para.append(if (para.isEmpty()) t else " $t")
            }
            i++
        }
        flush()
        return out
    }

    private val inline = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?!\\*)|(https?://[^\\s)]+)")

    fun inline(text: String, link: SpanStyle, code: SpanStyle): AnnotatedString = buildAnnotatedString {
        var at = 0
        for (m in inline.findAll(text)) {
            append(text.substring(at, m.range.first))
            val g = m.groupValues
            when {
                g[1].isNotEmpty() || g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[1].ifEmpty { g[2] }) }
                g[3].isNotEmpty() -> withStyle(code) { append(" ${g[3]} ") }
                g[4].isNotEmpty() -> withLink(LinkAnnotation.Url(g[5], TextLinkStyles(link))) { append(g[4]) }
                g[6].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[6]) }
                g[7].isNotEmpty() -> withLink(LinkAnnotation.Url(g[7], TextLinkStyles(link))) { append(g[7].removePrefix("https://").take(40)) }
            }
            at = m.range.last + 1
        }
        if (at < text.length) append(text.substring(at))
    }
}

@Composable
fun Markdown(text: String, modifier: Modifier = Modifier) {
    val p = Pal
    val blocks = remember(text) { MdParser.parse(text) }
    val link = SpanStyle(color = p.flame, textDecoration = TextDecoration.Underline)
    val code = SpanStyle(fontFamily = FontFamily.Monospace, background = p.surface2, fontSize = 13.5.sp)
    val body = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 25.sp)
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEach { b ->
                when (b) {
                    is Md.Heading -> Text(MdParser.inline(b.text, link, code), color = p.text, modifier = Modifier.padding(top = 4.dp),
                        style = if (b.level <= 2) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                    is Md.Para -> Text(MdParser.inline(b.text, link, code), style = body, color = p.text)
                    is Md.Quote -> Row {
                        Box(Modifier.width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(p.flame))
                        Spacer(Modifier.width(10.dp))
                        Text(MdParser.inline(b.text, link, code), style = body.copy(fontStyle = FontStyle.Italic), color = p.dim)
                    }
                    is Md.Items -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        var n = 0
                        b.items.forEach { (depth, t) ->
                            if (depth == 0) n++
                            Row(Modifier.padding(start = (depth * 18).dp)) {
                                Text(if (b.ordered && depth == 0) "$n." else "•", style = body, color = p.dim, modifier = Modifier.width(if (b.ordered) 24.dp else 16.dp))
                                Text(MdParser.inline(t, link, code), style = body, color = p.text)
                            }
                        }
                    }
                    is Md.Code -> CodeBlock(b)
                    is Md.Table -> TableBlock(b, link, code)
                    Md.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(b: Md.Code) {
    val p = Pal
    val clip = LocalClipboardManager.current
    var copied by remember(b.code) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (p.dark) androidx.compose.ui.graphics.Color(0xFF101012) else androidx.compose.ui.graphics.Color(0xFFF1F1F3))
        .border(1.dp, p.line, RoundedCornerShape(16.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(b.lang.ifBlank { "code" }, style = MaterialTheme.typography.labelMedium, color = p.faint, modifier = Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(10.dp)).pressable({ clip.setText(AnnotatedString(b.code)); copied = true }).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ContentCopy, null, tint = p.dim, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelMedium, color = p.dim)
            }
        }
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = 2.dp)) {
            Text(b.code, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = p.text)
        }
    }
}

@Composable
private fun TableBlock(b: Md.Table, link: SpanStyle, code: SpanStyle) {
    val p = Pal
    val cols = maxOf(b.head.size, b.rows.maxOfOrNull { it.size } ?: 0)
    val w = if (cols <= 2) 170.dp else 140.dp
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, p.line, RoundedCornerShape(16.dp)).horizontalScroll(rememberScrollState())) {
        Column {
            Row(Modifier.background(p.surface2.copy(alpha = 0.6f))) {
                for (c in 0 until cols) Text(MdParser.inline(b.head.getOrElse(c) { "" }, link, code), style = MaterialTheme.typography.titleSmall,
                    color = p.text, modifier = Modifier.width(w).padding(horizontal = 12.dp, vertical = 10.dp))
            }
            b.rows.forEachIndexed { r, row ->
                Row(Modifier.background(if (r % 2 == 1) p.surface.copy(alpha = 0.35f) else androidx.compose.ui.graphics.Color.Transparent)) {
                    for (c in 0 until cols) Text(MdParser.inline(row.getOrElse(c) { "" }, link, code), style = MaterialTheme.typography.bodyMedium,
                        color = p.text, modifier = Modifier.width(w).padding(horizontal = 12.dp, vertical = 9.dp))
                }
            }
        }
    }
}

/** A picture from Nebula's files, decoded off the main thread at a sensible size. */
@Composable
fun LocalImage(path: String, modifier: Modifier = Modifier, maxPx: Int = 1400) {
    var img by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path) {
        img = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > maxPx) s *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }
    val p = Pal
    img?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = modifier) }
        ?: Box(modifier.background(p.surface2))
}
