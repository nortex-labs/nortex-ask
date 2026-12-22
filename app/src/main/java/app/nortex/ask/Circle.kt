package app.nortex.ask

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * «Обвести на экране». Палец пошёл по затемнённому экрану: карточка прячется, снимаем то, что под ней, и дальше человек
 * рисует уже по снимку, поэтому видео под пальцем не убегает. Отпустил: обведённый кусок прикладывается к вопросу, как фото.
 */

/** Обведённый кусок экрана: сама картинка, её место на экране карточки и линия пальца. */
class Piece(val image: Bitmap, val at: Rect, val line: List<Offset>)

/** Прямоугольник вокруг линии. Обводят неточно, поэтому берём с запасом, а подчёркнутую строку расширяем до [least]. */
fun around(line: List<Offset>, room: Rect, margin: Float, least: Float): Rect {
    val l = line.minOf { it.x }; val r = line.maxOf { it.x }
    val t = line.minOf { it.y }; val b = line.maxOf { it.y }
    val dx = maxOf(margin, (least - (r - l)) / 2)
    val dy = maxOf(margin, (least - (b - t)) / 2)
    return Rect((l - dx).coerceAtLeast(room.left), (t - dy).coerceAtLeast(room.top), (r + dx).coerceAtMost(room.right), (b + dy).coerceAtMost(room.bottom))
}

@Stable
class Circle(private val vm: AskViewModel, private val scope: CoroutineScope, private val view: View, private val density: Float, private val onDone: () -> Unit) {
    /** Палец на экране или снимок ещё режется: карточки в это время не видно. */
    var on by mutableStateOf(false)
        private set
    /** Замерший экран под линией. Пока его нет, линию не рисуем: она попала бы в снимок. */
    var screen by mutableStateOf<ImageBitmap?>(null)
        private set
    val line = mutableStateListOf<Offset>()

    private var lifted = CompletableDeferred<Boolean>()

    /** [ime]: клавиатура ещё на экране, на снимке ей не место. */
    fun start(from: Offset, ime: () -> Boolean) {
        if (on) return
        line.clear()
        line += from
        screen = null
        on = true
        lifted = CompletableDeferred()
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        vm.circling()
        scope.launch {
            var piece: Piece? = null
            var failed = false
            try {
                withTimeoutOrNull(700) { while (ime()) withFrameNanos {} }
                // Карточка исчезает со следующим кадром, и ещё кадр он идёт до экрана.
                repeat(3) { withFrameNanos {} }
                val asked = System.nanoTime()
                val shot = AssistantService.shoot()?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
                screen = shot?.asImageBitmap()
                if (BuildConfig.DEBUG) android.util.Log.i("NortexAsk", "Снимок экрана за ${(System.nanoTime() - asked) / 1_000_000} мс")
                val whole = lifted.await()
                failed = shot == null
                if (shot != null && whole && !small()) piece = cut(shot)
            } finally {
                on = false
                screen = null
                line.clear()
                vm.circled(piece, failed)
                onDone()
            }
        }
    }

    fun to(p: Offset) { if (on) line += p }

    /** [whole] = false: жест прервала система, обведённого нет. */
    fun end(whole: Boolean) { lifted.complete(whole) }

    private fun small() = line.maxOf { it.x } - line.minOf { it.x } < LEAST * density && line.maxOf { it.y } - line.minOf { it.y } < LEAST * density

    /** Снимок всего экрана, а карточка могла занимать только его половину. */
    fun map(shot: ImageBitmap): Pair<Float, Offset> {
        val full = view.context.getSystemService(WindowManager::class.java).let { if (AssistantService.possible) it.maximumWindowMetrics.bounds.width() else view.rootView.width }
        val at = IntArray(2).also(view::getLocationOnScreen)
        return shot.width.toFloat() / full to Offset(at[0].toFloat(), at[1].toFloat())
    }

    private fun cut(shot: Bitmap): Piece? {
        val (scale, at) = map(shot.asImageBitmap())
        val box = around(line, Rect(0f, 0f, view.width.toFloat(), view.height.toFloat()), 14 * density, 56 * density)
        val x = floor((box.left + at.x) * scale).toInt().coerceIn(0, shot.width - 1)
        val y = floor((box.top + at.y) * scale).toInt().coerceIn(0, shot.height - 1)
        val w = ceil(box.width * scale).toInt().coerceIn(1, shot.width - x)
        val h = ceil(box.height * scale).toInt().coerceIn(1, shot.height - y)
        return runCatching { Piece(Bitmap.createBitmap(shot, x, y, w, h), box, line.toList()) }.getOrNull()
    }

    companion object {
        /** Короче этого — не обвели, а промахнулись. */
        const val LEAST = 24
    }
}

/**
 * Касание мимо карточки: [tap] закрывает её, а движение пальца обводит. [free] = false: обводить сейчас нельзя,
 * тогда о длинном движении узнаёт [denied].
 */
suspend fun PointerInputScope.tapOrCircle(circle: Circle, free: () -> Boolean, ime: () -> Boolean, tap: () -> Unit, denied: () -> Unit) = awaitEachGesture {
    val down = awaitFirstDown()
    val first = awaitTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
    if (first == null) {
        val e = currentEvent.changes.find { it.id == down.id }
        if (e != null && e.changedToUp()) { e.consume(); tap() }
        return@awaitEachGesture
    }
    val may = free()
    // Круг кончается там же, где начался, поэтому меряем не концы, а самую дальнюю точку.
    var far = 0f
    if (may) { circle.start(down.position, ime); circle.to(first.position) }
    val whole = drag(first.id) { c ->
        if (may) { c.historical.forEach { circle.to(it.position) }; circle.to(c.position) }
        far = maxOf(far, (c.position - down.position).getDistance())
        c.consume()
    }
    if (may) circle.end(whole)
    else if (whole) if (far < Circle.LEAST.dp.toPx()) tap() else denied()
}

/** Замерший экран и линия, пока палец ведёт её. */
@Composable
fun CircleDrawing(circle: Circle) {
    if (!circle.on) return
    val c = MaterialTheme.sea
    Canvas(Modifier.fillMaxSize()) {
        val shot = circle.screen ?: return@Canvas
        val (scale, at) = circle.map(shot)
        drawImage(
            shot, IntOffset((at.x * scale).toInt(), (at.y * scale).toInt()),
            IntSize((size.width * scale).toInt().coerceAtMost(shot.width), (size.height * scale).toInt().coerceAtMost(shot.height)),
            dstSize = IntSize(size.width.toInt(), size.height.toInt())
        )
        drawRect(Color.Black.copy(alpha = 0.18f))
        trail(circle.line, c.edge, c.back)
    }
}

/** Обведённое остаётся ярким поверх затемнения, пока вопрос не задан. */
@Composable
fun PieceGlow(piece: Piece, alpha: () -> Float) {
    val c = MaterialTheme.sea
    val image = remember(piece) { piece.image.asImageBitmap() }
    Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }) {
        clipPath(path(piece.line).apply { close() }) {
            drawImage(image, dstOffset = IntOffset(piece.at.left.toInt(), piece.at.top.toInt()), dstSize = IntSize(piece.at.width.toInt(), piece.at.height.toInt()))
        }
        trail(piece.line, c.edge, c.back)
    }
}

/** Сглаженная линия: палец присылает точки, а не кривую. */
private fun path(line: List<Offset>) = Path().apply {
    if (line.isEmpty()) return@apply
    moveTo(line[0].x, line[0].y)
    for (i in 1 until line.size) {
        val a = line[i - 1]
        val b = line[i]
        quadraticTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
    }
    lineTo(line.last().x, line.last().y)
}

/** Белая подложка: линию видно и на светлом, и на тёмном. */
private fun DrawScope.trail(line: List<Offset>, front: Color, back: Color) {
    if (line.size < 2) return
    val p = path(line)
    fun pen(color: Color, width: Float) = drawPath(p, color, style = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    pen(Color.White, 10f)
    pen(back, 7f)
    pen(front, 4f)
}
