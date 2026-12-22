package app.nortex.ask

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Рисунки, которые показывают значение настройки. Контуры из макета,
 * одна единица равна 1 dp. Линия у всех одинаковая, цвет задаёт строка, в которой рисунок стоит.
 */

/** Контуры в записи SVG: [lines] линии, [dots] пунктир, [fill] залитое. */
data class Sketch(val width: Int, val height: Int, val lines: String = "", val dots: String = "", val fill: String = "")

@Composable
fun Drawing(sketch: Sketch, color: Color, modifier: Modifier = Modifier, width: Dp = sketch.width.dp) {
    val (lines, dots, fill) = remember(sketch) {
        listOf(sketch.lines, sketch.dots, sketch.fill).map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(modifier.size(width, width * sketch.height / sketch.width)) {
        scale(size.width / sketch.width, Offset.Zero) {
            drawPath(lines, color, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(dots, color, style = Stroke(2.4f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 6f))))
            drawPath(fill, color)
        }
    }
}

private fun circle(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

private const val VOICE = "M2 16C5 4 8 4 11 16S17 28 20 16S26 8 29 16S34 21 38 18S44 16 50 16"

/** Голос, тишина, точка. Точка: вопрос ушёл, кружок: если фраза не закончена, кнопка: ждёт нажатия. */
fun pauseSketch(pause: Pause) = when (pause) {
    Pause.Fast -> Sketch(168, 32, VOICE + "H64", fill = circle(74f, 16f, 5f))
    Pause.Smart -> Sketch(168, 32, VOICE + "H78" + circle(124f, 16f, 4f), dots = "M99 16H114", fill = circle(88f, 16f, 5f))
    Pause.Long -> Sketch(168, 32, VOICE + "H124", fill = circle(134f, 16f, 5f))
    Pause.Manual -> Sketch(168, 32, VOICE + circle(156f, 16f, 9f), dots = "M57 16H140", fill = circle(156f, 16f, 4f))
}

private const val SHORT_VOICE = "M2 20C5 8 8 8 11 20S17 32 20 20S25 15 29 18S33 20 37 20"
private const val ONE_WAVE = "M2 20C5 8 8 8 11 20S17 28 21 22S25 20 28 20"

/** То же в ширину списка разделов: чтобы долгая тишина поместилась, голос там короче. */
fun pauseBadge(pause: Pause) = when (pause) {
    Pause.Fast -> Sketch(56, 40, SHORT_VOICE + "H39", fill = circle(50f, 20f, 5f))
    Pause.Smart -> Sketch(68, 40, SHORT_VOICE + "H51", fill = circle(62f, 20f, 5f))
    Pause.Long -> Sketch(68, 40, ONE_WAVE + "H51", fill = circle(62f, 20f, 5f))
    Pause.Manual -> Sketch(68, 40, ONE_WAVE + circle(58f, 20f, 8.8f), dots = "M34 20H41", fill = circle(58f, 20f, 3.8f))
}

/** Ответ строками длиной [line]. */
fun lengthSketch(length: Length, line: Int): Sketch {
    val (count, step) = when (length) { Length.Short -> 2 to 9f; Length.Normal -> 3 to 9f; Length.Long -> 5 to 7f }
    val top = 20 - step * (count - 1) / 2
    return Sketch(line + 4, 40, (0 until count).joinToString("") { "M2 ${top + it * step}h${if (it < count - 1) line else line * 5 / 8}" })
}

/** Половина круга: как в телефоне. Солнце и луна: всегда светлая и всегда тёмная. */
fun lookSketch(look: Look) = when (look) {
    Look.System -> Sketch(26, 40, circle(13f, 20f, 11.8f), fill = "M13 8a12 12 0 0 1 0 24z")
    Look.Light -> Sketch(
        26, 40, circle(13f, 20f, 5.2f) + "M13 8.2v2.4M13 29.4v2.4M1.2 20h2.4M22.4 20h2.4" +
            "M4.7 11.7l1.7 1.7M19.6 26.6l1.7 1.7M4.7 28.3l1.7-1.7M19.6 13.4l1.7-1.7"
    )
    Look.Dark -> Sketch(26, 40, fill = "M13 8.75a7.5 7.5 0 0 0 11.25 11.25a11.25 11.25 0 1 1 -11.25 -11.25z")
}

private val Frame = Sketch(26, 26, fill = "M6 0H20a6 6 0 0 1 6 6V20a6 6 0 0 1 -6 6H6a6 6 0 0 1 -6 -6V6a6 6 0 0 1 6 -6z")
private val Hills = Sketch(26, 26, fill = "M0 19C5 10 9 11 13 16S21 20 26 16V20a6 6 0 0 1 -6 6H6a6 6 0 0 1 -6 -6z")

@Composable
fun PhotoBadge(modifier: Modifier = Modifier) = Box(modifier) {
    Drawing(Frame, MaterialTheme.colorScheme.secondary)
    Drawing(Hills, MaterialTheme.colorScheme.primary)
}
