package app.nortex.ask

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Heading(val text: String) : Block
    /** [level]: вложенность, 0 — внешний список. */
    data class Item(val marker: String, val text: String, val level: Int = 0) : Block
    data class Code(val text: String) : Block
}

// Текста после метки может ещё не быть: пока ответ печатается, она приходит первой.
private val HEADING = Regex("""^#{1,6}(?:\s+(.*))?$""")
private val BULLET = Regex("""^(\s*)[-*•](?:\s+(.*))?$""")
private val NUMBERED = Regex("""^(\s*)(\d{1,3})[.)](?:\s+(.*))?$""")
private val RULE = Regex("""^\s*([-*_])(?:\s*\1){2,}\s*$""")

/** Краткий ответ — первый абзац, всё остальное — разбор. */
fun splitAnswer(text: String): Pair<String, String> {
    val t = text.trim()
    val cut = t.indexOf("\n\n")
    return if (cut < 0) t to "" else t.substring(0, cut) to t.substring(cut).trim('\n')
}

fun parseBlocks(text: String): List<Block> {
    val out = mutableListOf<Block>()
    val para = StringBuilder()
    var code: StringBuilder? = null
    /** Отступы открытых уровней списка. */
    val steps = mutableListOf<Int>()
    var gap = false
    fun flush() {
        if (para.isNotBlank()) out += Block.Paragraph(para.toString().trim())
        para.clear()
    }
    fun item(indent: String, marker: String, body: String) {
        flush()
        val w = indent.fold(0) { n, c -> n + if (c == '\t') 4 else 1 }
        while (steps.isNotEmpty() && w < steps.last()) steps.removeAt(steps.lastIndex)
        // Один лишний пробел — небрежность, а не новый уровень.
        if (steps.isEmpty() || w - steps.last() >= 2) steps += w
        out += Block.Item(marker, body, steps.lastIndex)
    }
    for (line in text.lines()) {
        val c = code
        if (line.trimStart().startsWith("```")) {
            if (c == null) { flush(); code = StringBuilder() } else { out += Block.Code(c.toString().trimEnd()); code = null }
            continue
        }
        if (c != null) { c.append(line).append('\n'); continue }
        val h = HEADING.find(line)
        val b = BULLET.find(line)
        val n = NUMBERED.find(line)
        val last = out.lastOrNull()
        when {
            line.isBlank() -> flush()
            RULE.matches(line) -> { flush(); steps.clear() }
            h != null -> { flush(); steps.clear(); out += Block.Heading(h.groupValues[1]) }
            b != null -> item(b.groupValues[1], "•", b.groupValues[2])
            n != null -> item(n.groupValues[1], "${n.groupValues[2]}.", n.groupValues[3])
            // Строка с отступом сразу после пункта — его продолжение.
            para.isEmpty() && last is Block.Item && line[0].isWhitespace() ->
                out[out.lastIndex] = last.copy(text = last.text + (if (gap) "\n" else " ") + line.trim())
            else -> { steps.clear(); para.append(if (para.isEmpty()) "" else " ").append(line.trim()) }
        }
        gap = line.isBlank()
    }
    code?.let { out += Block.Code(it.toString().trimEnd()) }
    flush()
    return out
}

private val INLINE = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\s?\[(\d{1,3}(?:\s*,\s*\d{1,3})*)]|\[([^\]]+)]\((https?://[^)\s]+)\)|(?<![*\w])\*([^*\s][^*]*?)\*(?![*\w])""")

fun inline(text: String, sources: Map<Int, Source>, accent: Color): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in INLINE.findAll(text)) {
        append(text.substring(at, m.range.first).replace("**", ""))
        at = m.range.last + 1
        val (bold, code, cites, label, _, italic) = m.destructured
        when {
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inline(bold, sources, accent)) }
            code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(code) }
            cites.isNotEmpty() -> cites.split(',').mapNotNull { sources[it.trim().toInt()] }.forEach { s ->
                val look = SpanStyle(color = accent, fontSize = 11.sp, baselineShift = BaselineShift(0.35f), fontWeight = FontWeight.Medium)
                append('\u202F')
                withLink(LinkAnnotation.Url(s.url, TextLinkStyles(look))) { append(s.n.toString()) }
            }
            label.isNotEmpty() -> append(label)
            italic.isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
        }
    }
    // Незакрытая разметка бывает, пока ответ ещё печатается.
    append(text.substring(at).replace("**", ""))
}

/** Разметка с памятью: пока ответ печатается, готовые абзацы заново не разбираем. */
@Composable
fun rich(text: String, sources: Map<Int, Source>): AnnotatedString {
    val accent = MaterialTheme.colorScheme.primary
    return remember(text, sources, accent) { inline(text, sources, accent) }
}

@Composable
fun Markdown(text: String, sources: Map<Int, Source>, modifier: Modifier = Modifier) {
    val body = MaterialTheme.typography.bodyLarge
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val blocks = remember(text) { parseBlocks(text) }
    // Место под маркер на каждом уровне списка: вложенный пункт встаёт ровно под текст старшего.
    var columns = emptyList<Dp>()
    Column(modifier) {
        blocks.forEachIndexed { i, b ->
            val prev = blocks.getOrNull(i - 1)
            val space = Modifier.padding(
                top = when {
                    b is Block.Heading -> if (prev == null) 8.dp else 16.dp
                    prev == null -> 0.dp
                    b is Block.Item && prev is Block.Item -> 6.dp
                    else -> 8.dp
                }
            )
            when (b) {
                is Block.Paragraph -> Text(rich(b.text, sources), space, style = body)
                is Block.Heading -> Text(rich(b.text, sources), space.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                is Block.Item -> {
                    if (prev !is Block.Item) columns = columns(blocks.drop(i).takeWhile { it is Block.Item }.filterIsInstance<Block.Item>(), body)
                    val level = b.level.coerceAtMost(columns.lastIndex)
                    Row(space.padding(start = columns.take(level).fold(0.dp, Dp::plus))) {
                        Text(if (b.marker == "•" && level > 0) "–" else b.marker, Modifier.width(columns[level]).then(if (b.marker == "•") Modifier.clearAndSetSemantics {} else Modifier), style = body, color = muted)
                        Text(rich(b.text, sources), style = body)
                    }
                }
                is Block.Code -> Text(
                    b.text,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = space.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp))
                        .horizontalScroll(rememberScrollState()).padding(12.dp)
                )
            }
        }
    }
}

/** Под номера сразу оставляем место на две цифры: иначе весь список сдвинулся бы, когда допечатается десятый пункт. */
@Composable
private fun columns(items: List<Block.Item>, style: TextStyle): List<Dp> {
    val digits = items.maxOf { it.marker.length - 1 }.coerceAtLeast(2)
    val measurer = rememberTextMeasurer()
    val number = with(LocalDensity.current) { remember(measurer, digits, style) { measurer.measure("0".repeat(digits) + ".", style).size.width }.toDp() } + 6.dp
    return (0..2).map { l -> if (items.any { it.level == l && it.marker != "•" }) number else 20.dp }
}
