package app.nortex.ask

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/*
 * Волна с карточки ответа под увеличением: бирюза, край, вода. На ней стоит главное действие экрана,
 * а её высота показывает, насколько приложение готово. Карточка рисует свою волну сама (VoiceEdge).
 */

/** Сколько места сверху занимает сама волна высотой [swell]: ниже этой границы уже сплошной цвет. */
fun crestRoom(swell: Dp): Dp = swell * 2.36f + 11.dp

/**
 * Фон-волна: гребень занимает верхние [crestRoom] элемента, остальное залито до самого низа.
 * [sway] берётся из [rememberSway], читается только при рисовании, экран от качания не пересобирается.
 */
@Composable
fun Modifier.sea(swell: Dp, sway: State<Float>): Modifier {
    val c = MaterialTheme.sea
    return drawBehind {
        val a = swell.toPx()
        val rest = a * 1.36f + 11.dp.toPx()
        wave(rest - 9.dp.toPx() - a * 0.36f, a + 2.dp.toPx(), 0.95f, 3.4f + sway.value * 0.6f, c.back)
        wave(rest - 6.dp.toPx(), a, 1.1f, -0.16f + sway.value, c.edge)
        wave(rest, a, 1.1f, -0.16f + sway.value, c.body)
    }
}

/** Заливка от волнистой линии до низа. [rest] — средняя высота линии от верха элемента. */
fun DrawScope.wave(rest: Float, height: Float, waves: Float, shift: Float, color: Color) {
    val path = line(rest, height, waves, shift)
    path.lineTo(size.width, size.height)
    path.lineTo(0f, size.height)
    path.close()
    drawPath(path, color)
}

/** Пунктир из точек по той же волне: уровень, до которого вода ещё не поднялась. */
fun DrawScope.dottedWave(rest: Float, height: Float, color: Color) = drawPath(
    line(rest, height, 1.1f, -0.16f), color,
    style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 7.dp.toPx())))
)

private fun DrawScope.line(rest: Float, height: Float, waves: Float, shift: Float) = Path().apply {
    val step = 6.dp.toPx()
    var x = 0f
    while (true) {
        val t = x / size.width
        val y = rest - height * sin(t * waves * 2 * PI.toFloat() + shift) * (0.6f + 0.4f * sin(t * 5f - shift * 0.6f))
        if (x == 0f) moveTo(0f, y) else lineTo(x, y)
        if (x >= size.width) break
        x = (x + step).coerceAtMost(size.width)
    }
}

/** Волна качнётся и успокоится. Новый [key] качнёт её ещё раз. Анимации в телефоне выключены: стоит на месте. */
@Composable
fun rememberSway(key: Any? = Unit): State<Float> {
    val sway = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(key) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val from = withFrameNanos { it }
        var sec = 0f
        while (sec < 4.5f) {
            withFrameNanos { sec = (it - from) / 1e9f }
            sway.floatValue = 0.55f * sin(sec * 2.2f) * exp(-sec * 0.9f) * (1f - sec / 4.5f).coerceAtLeast(0f)
        }
        sway.floatValue = 0f
    }
    return sway
}
