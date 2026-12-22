package app.nortex.ask

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Side = 20.dp

/** Карточка идёт за пальцем: тянуть можно за любое место, если текст прокручен к началу. */
private class Drag(private val scope: CoroutineScope, private val threshold: Float, private val fling: Float, private val session: () -> Int, private val onClose: () -> Unit) : NestedScrollConnection {
    private val shift = Animatable(0f)
    private var closing = false
    val y get() = shift.value
    var height by mutableIntStateOf(1)
    /** Палец лёг, когда выше текста уже не было. Иначе быстрая прокрутка вверх закрывала бы карточку. */
    var fromTop = true

    fun by(dy: Float) {
        if (closing) return
        val to = (shift.value + dy).coerceAtLeast(0f)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { shift.snapTo(to) }
    }

    fun release(velocity: Float) {
        if (closing || shift.value == 0f) return
        if (velocity > fling || shift.value > threshold && velocity > -fling) close(velocity)
        else scope.launch { shift.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow), velocity) }
    }

    fun close(velocity: Float = 0f) {
        if (closing) return
        closing = true
        val was = session()
        leaving = scope.launch {
            val left = (height - shift.value).coerceAtLeast(1f)
            val ms = if (velocity > fling) (left / velocity * 1000).toInt().coerceIn(90, 200) else 200
            shift.animateTo(height.toFloat(), tween(ms, easing = LinearOutSlowInEasing))
            if (session() == was) onClose() else { closing = false; shift.snapTo(0f) }
        }
    }

    private var leaving: Job? = null

    /** Карточку вызвали снова, пока она уезжала вниз: остаётся. */
    fun stay() {
        if (!closing) return
        leaving?.cancel()
        closing = false
        scope.launch { shift.snapTo(0f) }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || shift.value == 0f || available.y >= 0) return Offset.Zero
        val used = available.y.coerceAtLeast(-shift.value)
        by(used)
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || !fromTop || available.y <= 0) return Offset.Zero
        by(available.y)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (shift.value == 0f) return Velocity.Zero
        release(available.y)
        return available
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskSheet(vm: AskViewModel, onMic: () -> Unit, onPaste: () -> Unit, onCircled: (typing: Boolean) -> Unit, onCamera: (typing: Boolean) -> Unit, onGallery: (typing: Boolean) -> Unit, onClose: () -> Unit, onPage: (Screen) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val drag = remember { with(density) { Drag(scope, 110.dp.toPx(), 900.dp.toPx(), vm::session, onClose) } }
    BackHandler { drag.close() }
    LaunchedEffect(vm.session) { drag.stay() }
    val farewell = remember { vm.farewell }
    LaunchedEffect(vm.farewell) { if (vm.farewell != farewell) drag.close() }
    // Экран не гаснет, пока человек говорит или ждёт ответ: погасший экран выключает микрофон.
    val view = LocalView.current
    val busy = vm.phase != Phase.Idle
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val draft = remember(vm.session) { TextFieldState(vm.unsent) }
    LaunchedEffect(draft) { snapshotFlow { draft.text.toString() }.collect { vm.unsent = it } }
    var choosing by remember(vm.session) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    LaunchedEffect(vm.session, vm.hasKey, vm.typeNow) {
        val type = vm.hasKey && vm.keyboardFirst && vm.turns.isEmpty() && vm.phase == Phase.Idle
        if (!type) return@LaunchedEffect focusManager.clearFocus()
        // Пока закрывается шторка, окно ещё не главное, и клавиатура просьбу пропустит.
        snapshotFlow { window.isWindowFocused }.first { it }
        focus.requestFocus()
        keyboard?.show()
    }

    NavBarOn(sea = false)
    // Ответ печатается по слогам, поэтому TalkBack узнаёт о нём один раз, в конце.
    val writing = vm.phase == Phase.Thinking || vm.phase == Phase.Answering
    LaunchedEffect(writing) { if (!writing && vm.turns.lastOrNull()?.run { done && error == null && text.isNotEmpty() } == true) view.say(tr("Ответ готов", "Answer ready")) }
    // Страницы открываются своей задачей, а не внутри карточки: иначе новый вызов карточки закрыл бы их.
    val context = LocalContext.current
    val links = remember { object : UriHandler { override fun openUri(uri: String) {
        // Адреса приходят из поиска: открываем только обычные страницы. Без браузера в телефоне открыть нечем, но падать не из-за чего.
        if (uri.startsWith("https://", true) || uri.startsWith("http://", true)) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    } } }
    CompositionLocalProvider(LocalContentColor provides colors.onSurface, LocalUriHandler provides links) {
        val typing = WindowInsets.isImeVisible
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val limit = maxHeight * 0.9f
            val ime by rememberUpdatedState(typing)
            val circle = remember { Circle(vm, scope, view, density.density) { onCircled(draft.text.isNotBlank()) } }
            // Промах мимо поля не должен стоить набранного вопроса: первое касание только прячет клавиатуру.
            fun aside() { if (ime && draft.text.isNotBlank()) focusManager.clearFocus() else drag.close() }
            val dim = { enter.value * (1f - drag.y / drag.height).coerceIn(0f, 1f) }
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = if (circle.on) 0f else dim() }
                    .background(Color.Black.copy(alpha = 0.45f))
            )
            if (!circle.on) vm.shot?.piece?.let { PieceGlow(it, dim) }
            CircleDrawing(circle)
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(draft) {
                        tapOrCircle(
                            circle, free = { (vm.hasKey && AssistantService.ready).also { if (it && ime) focusManager.clearFocus() } }, ime = { ime }, tap = ::aside,
                            denied = { if (vm.hasKey && AssistantService.possible) vm.cannotCircle() else aside() }
                        )
                    }
                    .semantics { contentDescription = tr("Закрыть карточку", "Close the card"); onClick(tr("Закрыть", "Close")) { aside(); true } }
            )
            Column(
                Modifier.align(Alignment.BottomCenter).statusBarsPadding()
                    .widthIn(max = 640.dp).fillMaxWidth()
                    .onSizeChanged { drag.height = it.height.coerceAtLeast(1) }
                    .graphicsLayer { translationY = (1f - enter.value) * 300f + drag.y; alpha = if (circle.on) 0f else enter.value }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            drag.fromTop = !list.canScrollBackward
                            vm.stay()
                        }
                    }
                    .nestedScroll(drag)
                    .draggable(rememberDraggableState(drag::by), Orientation.Vertical, onDragStopped = { drag.release(it) })
            ) {
                VoiceEdge(vm.phase, { vm.level }, Modifier.fillMaxWidth().height(34.dp))
                Column(
                    Modifier.fillMaxWidth().background(colors.surface)
                        .navigationBarsPadding().imePadding()
                ) {
                    if (!vm.hasKey && vm.turns.isEmpty()) {
                        Notice(tr("Чтобы отвечать, мне нужен твой бесплатный ключ Gemini.", "To answer, I need your free Gemini key."), tr("Добавить ключ", "Add key")) { onPage(Screen.Keys) }
                    } else {
                        Conversation(vm, list, onPage, onPaste, Modifier.weight(1f, fill = false).heightIn(max = limit)) { q ->
                            // Уже печатают другой вопрос: не затираем.
                            if (draft.text.isBlank()) draft.setTextAndPlaceCursorAtEnd(q)
                            focus.requestFocus()
                        }
                        AnimatedVisibility(choosing, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                            Row(Modifier.padding(horizontal = 14.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Chip(tr("Снять", "Take a photo"), Modifier.weight(1f)) { choosing = false; onCamera(draft.text.isNotBlank()) }
                                Chip(tr("Из галереи", "From gallery"), Modifier.weight(1f)) { choosing = false; onGallery(draft.text.isNotBlank()) }
                            }
                        }
                        if (vm.hasKey) InputBar(vm, draft, focus, onMic) { vm.typing(); choosing = !choosing }
                        else Action(tr("Чтобы спросить ещё, добавь ключ Gemini", "To ask more, add a Gemini key")) { onPage(Screen.Keys) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResumePast(past: Talk, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.padding(horizontal = 14.dp).padding(bottom = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(start = 16.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr("Продолжить прошлый разговор", "Continue the last chat"), style = MaterialTheme.typography.labelLarge, color = colors.primary)
            Text(
                past.topic, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Icon(painterResource(R.drawable.ic_resume), null, Modifier.size(20.dp), tint = colors.primary)
    }
}

/**
 * Верхний край карточки — это голос: он колышется от громкости, пока ты говоришь,
 * бежит, пока ищется ответ, и выпрямляется, когда ответ готов.
 */
@Composable
private fun VoiceEdge(phase: Phase, level: () -> Float, modifier: Modifier) {
    val surface = MaterialTheme.colorScheme.surface
    val front = MaterialTheme.colorScheme.primary
    val back = MaterialTheme.colorScheme.secondary
    val moving = phase == Phase.Listening || phase == Phase.Thinking
    var shift by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving, phase) {
        if (!moving) return@LaunchedEffect
        val speed = if (phase == Phase.Thinking) 5.5f else 2.6f
        var last = withFrameNanos { it }
        while (true) withFrameNanos { shift += (it - last) / 1e9f * speed; last = it }
    }
    val target = when (phase) {
        Phase.Listening -> 0.22f + 0.78f * level()
        Phase.Thinking -> 0.35f
        else -> 0f
    }
    val amp by animateFloatAsState(target, tween(if (moving) 110 else 420), label = "edge")
    Canvas(modifier) {
        val rest = size.height - 4.dp.toPx()
        crest(rest, amp, shift * 0.7f + 2f, 1.3f, 11.dp.toPx(), back)
        crest(rest, amp, shift, 1.7f, 6.dp.toPx(), front)
        crest(rest, amp, shift + 0.5f, 1.7f, 0f, surface)
    }
}

private fun DrawScope.crest(rest: Float, amp: Float, shift: Float, waves: Float, lift: Float, color: Color) {
    val height = 9.dp.toPx() * amp
    val path = Path().apply {
        moveTo(0f, size.height)
        var x = 0f
        while (x <= size.width + 8f) {
            // Последний шаг ровно по краю: когда карточка уже экрана, лишнее торчало бы сбоку.
            val at = x.coerceAtMost(size.width)
            val t = at / size.width
            val y = rest - lift * amp.coerceAtMost(0.6f) - height -
                height * sin(t * waves * 2 * PI.toFloat() + shift) * (0.6f + 0.4f * sin(t * 5f - shift * 0.6f))
            lineTo(at, y)
            x += 8f
        }
        lineTo(size.width, size.height)
        close()
    }
    drawPath(path, color)
    // Перекрываем стык с карточкой, чтобы не было щели в один пиксель.
    if (lift == 0f) drawRect(color, topLeft = Offset(0f, size.height - 1f), size = Size(size.width, 1f))
}

@Composable
private fun Conversation(vm: AskViewModel, list: LazyListState, onPage: (Screen) -> Unit, onPaste: () -> Unit, modifier: Modifier, onEdit: (String) -> Unit) {
    val listening = vm.phase == Phase.Listening
    var seen by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(vm.turns, vm.asked, listening, vm.hint, vm.shot, vm.quote, vm.reply) {
        if (seen !== vm.turns) {
            seen = vm.turns
            list.scrollToItem(vm.turns.lastIndex.coerceAtLeast(0))
        }
        val lead = launch { list.follow(toEnd = listening || vm.shot != null || vm.quote != null || vm.reply != null) }
        // Человек взялся за текст сам: до следующего вопроса прокрутку не трогаем.
        list.interactionSource.interactions.first { it is DragInteraction.Start }
        lead.cancel()
    }
    val surface = MaterialTheme.colorScheme.surface
    val more by animateFloatAsState(if (list.canScrollForward) 1f else 0f, label = "more")
    LazyColumn(
        modifier.fillMaxWidth()
            // Текст растворяется у поля ввода, если ниже есть ещё.
            .drawWithContent {
                drawContent()
                val h = minOf(48.dp.toPx(), size.height / 2)
                val top = size.height - h
                if (more > 0f) drawRect(Brush.verticalGradient(listOf(surface.copy(alpha = 0f), surface), top, size.height), Offset(0f, top), Size(size.width, h), alpha = more)
            }
            .animateContentSize(),
        list, contentPadding = PaddingValues(top = 6.dp, bottom = 14.dp)
    ) {
        // В списке, а не над ним: с клавиатурой на низком экране строка уедет вверх, а поле ввода останется целым.
        vm.past?.let { item { ResumePast(it, vm::resumePast) } }
        itemsIndexed(vm.turns) { i, t -> TurnView(t, i == vm.turns.lastIndex, vm, { vm.morePhotos(i) }, onPage, onEdit) }
        vm.shot?.let { s -> item { Attached(s, vm::detach) { vm.ask(it) } } }
        vm.quote?.let { q -> item { Quoted(q, vm.clipped, vm::unquote) { vm.ask(it) } } }
        vm.reply?.let { r -> item { ReplyView(r) } }
        if (vm.copied && vm.quote == null && vm.shot == null && vm.turns.isEmpty() && vm.partial.isEmpty())
            item { Chip(tr("Спросить про скопированное", "Ask about copied text"), Modifier.padding(horizontal = Side, vertical = 6.dp), onPaste) }
        if (listening || vm.turns.isEmpty() && vm.hint == null && vm.reply == null) item {
            val tip = vm.circleTip && vm.partial.isEmpty() && vm.turns.isEmpty() && vm.shot == null && vm.quote == null
            Text(
                vm.partial.ifEmpty { if (vm.held) tr("Говори и отпусти", "Speak, then let go") else if (listening) tr("Говори", "Speak") else if (vm.shot != null) tr("Спрашивай про фото", "Ask about the photo") else if (vm.quote != null) tr("Спрашивай про текст", "Ask about the text") else tr("Спрашивай", "Ask away") },
                style = MaterialTheme.typography.headlineSmall,
                color = if (vm.partial.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().heightIn(min = if (tip) 0.dp else 72.dp).padding(horizontal = Side, vertical = 8.dp)
            )
            if (tip) Text(
                tr("Или обведи пальцем место на экране", "Or circle something on the screen"), Modifier.padding(start = Side, end = Side, bottom = 14.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium
            )
        }
        vm.hint?.let { h ->
            item {
                Text(
                    h.text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = Side, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }
                )
                val context = LocalContext.current
                h.help?.let { to ->
                    Action(tr("Открыть настройки", "Open settings")) {
                        if (to == Help.Phone) runCatching {
                            context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } else if (to == Help.Screen) context.openAssistants()
                        else onPage(when (to) { Help.Voice -> Screen.Voice; Help.Call -> Screen.Helper; else -> Screen.Keys })
                    }
                }
            }
        }
    }
}

/**
 * Плавно поднимает последнюю реплику вместе с растущим текстом, пока её начало не дойдёт до верха.
 * Дальше экран стоит, текст растёт вниз. [toEnd]: идти за концом, это слова, которые человек говорит прямо сейчас.
 */
private suspend fun LazyListState.follow(toEnd: Boolean) {
    fun rise(): Int {
        val info = layoutInfo
        val item = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 } ?: return 0
        val hidden = item.offset + item.size + info.afterContentPadding - info.viewportEndOffset
        return if (toEnd) hidden else minOf(hidden, item.offset)
    }
    withFrameNanos {} // Новая реплика появится в списке со следующим кадром.
    val last = layoutInfo.totalItemsCount - 1
    if (last > 0 && layoutInfo.visibleItemsInfo.none { it.index == last }) animateScrollToItem(last)
    while (true) {
        snapshotFlow { rise() }.first { it > 0 }
        var then = withFrameNanos { it }
        while (rise() > 0) {
            val now = withFrameNanos { it }
            scrollBy((rise() * (1 - exp((then - now) / 9e7f))).coerceAtLeast(1f))
            then = now
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnView(t: Turn, last: Boolean, vm: AskViewModel, onMorePhotos: () -> Unit, onPage: (Screen) -> Unit, onEdit: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    val (summary, details) = splitAnswer(t.text)
    var open by rememberSaveable(t.question) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        t.quote?.let { Extract(it, 2, Modifier.padding(start = Side, end = Side, top = 6.dp)) }
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = tr("Исправить вопрос", "Edit question")) { onEdit(t.question) }.padding(horizontal = Side, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (t.photo != null) Snapshot(File(t.photo), Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
            Text(t.question, Modifier.weight(1f), color = muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (t.currencies.isNotEmpty()) AskCurrency(t.currencies, vm::chooseCurrency)
        else if (t.text.isEmpty() && !t.done) Text(
            t.status ?: tr("Думаю", "Thinking"), style = MaterialTheme.typography.headlineSmall, color = muted,
            modifier = Modifier.padding(horizontal = Side, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }
        )
        SelectionContainer {
            Column {
                if (summary.isNotEmpty()) Text(
                    rich(summary, t.sources),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = Side, vertical = 2.dp)
                )
                Pictures(t.pictures, t.photosSoon, t.shown, onMorePhotos)
                if (details.isNotEmpty()) Markdown(details, t.sources, Modifier.padding(horizontal = Side).padding(top = 12.dp))
            }
        }
        t.note?.let { Text(it, style = small, color = muted, modifier = Modifier.padding(horizontal = Side, vertical = 8.dp)) }
        t.error?.let { e ->
            Text(e, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = Side).padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
            t.code?.let { Text(tr("Код: $it", "Code: $it"), style = small, color = muted, modifier = Modifier.clickable(onClickLabel = tr("Показать шаги", "Show steps")) { open = !open }.padding(horizontal = Side, vertical = 6.dp)) }
            if (last) when (t.fix) {
                Fix.Settings -> Action(tr("Открыть настройки", "Open settings")) { onPage(Screen.Keys) }
                Fix.Retry -> Action(tr("Повторить", "Try again"), vm::retry)
                Fix.Spare -> Action(tr("Добавить ключ Groq", "Add a Groq key")) { onPage(Screen.Spare) }
                Fix.Update -> Action(tr("Проверить обновление", "Check for updates")) { onPage(Screen.Update) }
                Fix.Report -> FlowRow {
                    Action(tr("Повторить", "Try again"), vm::retry)
                    Action(tr("Сообщить о проблеме", "Report a problem")) { onPage(Screen.Report) }
                }
                Fix.None -> {}
            }
        }
        if (last && t.done && t.error == null && t.fix == Fix.Retry) Action(tr("Повторить", "Try again"), vm::retry)
        if (t.sources.isNotEmpty()) Sources(t.sources.values.sortedBy { it.n })
        if (t.done && t.text.isNotEmpty()) FlowRow(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Row {
                // Просить короче или подробнее можно только последний ответ: нейросеть меняет именно его.
                if (last && t.error == null && vm.hasKey) wishes(t).forEach { w ->
                    TextButton({ vm.wish(w) }) { Text(w.label, style = MaterialTheme.typography.labelLarge) }
                }
            }
            Row(Modifier.padding(end = 4.dp)) {
                // Отмечается весь разговор, поэтому звезда одна, под последним ответом.
                if (last) StarIcon(vm.starred) { vm.star(!vm.starred) }
                CopyIcon { plainAnswer(t.text) }
                IconAction(R.drawable.ic_share, tr("Поделиться", "Share")) { vm.share(t) }
            }
        }
        if (t.done && t.text.isNotEmpty()) t.timing?.let {
            Text(
                it, style = small, color = muted,
                modifier = Modifier.padding(horizontal = Side - 6.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = tr("Показать шаги", "Show steps")) { open = !open }.padding(vertical = 8.dp, horizontal = 6.dp)
            )
        }
        if (open && t.steps.isNotEmpty()) Column(Modifier.padding(horizontal = Side, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            t.steps.forEach { Text(it, style = small, color = muted) }
            CopyButton(tr("Скопировать замер", "Copy timing"), Modifier.offset(x = (-12).dp)) { (listOfNotNull(t.timing, t.code) + t.steps).joinToString("\n") }
        }
    }
}

/** Что предложить под ответом. Короткий ответ короче уже не сделать, а длинный и так подробный. */
private fun wishes(t: Turn): List<Wish> = listOfNotNull(
    Wish.Shorter.takeIf { t.wish != it && t.text.length > 220 },
    Wish.Longer.takeIf { t.wish != it && t.text.length < 1200 },
)

/** Кусок выделенного текста с чертой слева, как цитата. */
@Composable
private fun Extract(text: String, lines: Int, modifier: Modifier = Modifier) {
    val bar = MaterialTheme.colorScheme.secondary
    Text(
        text, modifier.drawBehind { drawRoundRect(bar, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(2.dp.toPx())) }.padding(start = 14.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = lines, overflow = TextOverflow.Ellipsis
    )
}

/** Текст выделили в другом приложении, вопроса ещё нет. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Quoted(text: String, clipped: Boolean, onRemove: () -> Unit, onAsk: (String) -> Unit) = Column(Modifier.fillMaxWidth().padding(start = Side, top = 6.dp, bottom = 6.dp)) {
    Row(verticalAlignment = Alignment.Top) {
        Extract(text, 4, Modifier.weight(1f).padding(top = 10.dp))
        IconAction(R.drawable.ic_close, tr("Убрать текст", "Remove text"), onRemove)
    }
    if (clipped) Text(
        tr("Текст длинный, взял первые 8 тысяч знаков", "The text is long, I took the first 8,000 characters"), Modifier.padding(top = 8.dp, end = Side),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
    )
    FlowRow(Modifier.padding(top = 12.dp, end = Side), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(tr("Объясни", "Explain") to tr("Объясни", "Explain"), tr("Переведи", "Translate") to tr("Переведи", "Translate"), tr("Коротко", "Summarize") to tr("Перескажи коротко", "Summarize it briefly")).forEach { (label, q) -> Chip(label) { onAsk(q) } }
    }
}

/** Фото, про которое спрашивают. Пока оно уменьшается, на его месте ровная плашка. */
@Composable
private fun Snapshot(file: File?, modifier: Modifier, whole: Boolean = false) =
    AsyncImage(file, tr("Твоё фото", "Your photo"), modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentScale = if (whole) ContentScale.Fit else ContentScale.Crop)

/** Фото приложено, вопроса ещё нет: частые вопросы можно задать одним нажатием. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Attached(shot: Shot, onRemove: () -> Unit, onAsk: (String) -> Unit) = Row(
    Modifier.padding(horizontal = Side, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
) {
    Box {
        Snapshot(shot.file, Modifier.size(104.dp).clip(RoundedCornerShape(16.dp)), whole = shot.piece != null)
        Box(Modifier.align(Alignment.TopEnd).size(48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onRemove), contentAlignment = Alignment.Center) {
            Box(Modifier.size(26.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_close), tr("Убрать фото", "Remove photo"), Modifier.size(16.dp), tint = Color.White)
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(tr("Что это?", "What is this?"), tr("Реши", "Solve it"), tr("Переведи", "Translate"), tr("Сколько стоит?", "How much is it?")).forEach { q -> Chip(q) { onAsk(q) } }
    }
}

/** Ответ на команду телефону. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyView(r: Reply) = Column(Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 6.dp).animateContentSize()) {
    Text(r.question, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    if (r.text.isNotEmpty()) Text(
        r.text, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineSmall
    )
    if (r.picks.isNotEmpty()) FlowRow(
        Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { r.picks.forEach { p -> Chip(p.label, onClick = p.act) } }
}

@Composable
private fun Chip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    contentAlignment = Alignment.Center
) { Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskCurrency(codes: List<String>, onPick: (String?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var all by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = Side, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("В какой валюте показывать цены?", "Which currency should I show prices in?"), style = MaterialTheme.typography.headlineSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (all) codes + (Money.COMMON - codes.toSet()) else codes).forEach { Chip(Money.name(it).replaceFirstChar(Char::uppercase)) { onPick(it) } }
            if (!all) Chip(tr("Другая", "Other")) { all = true }
            Chip(tr("Как на сайте", "As on the site")) { onPick(null) }
        }
        Text(tr("Спрошу один раз. Поменять можно в настройках.", "I'll ask only once. You can change it in settings."), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun CopyButton(label: String, modifier: Modifier = Modifier, text: () -> String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    TextButton({
        scope.launch { clipboard.setClipEntry(ClipData.newPlainText(AskActivity.OWN_CLIP, text()).toClipEntry()) }
        copied = true
    }, modifier) { Text(if (copied) tr("Скопировано", "Copied") else label, style = MaterialTheme.typography.labelMedium) }
}

/** Действие значком. Нажимается квадрат 48 на 48. */
@Composable
private fun IconAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center
) { Icon(painterResource(icon), label, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
fun StarIcon(on: Boolean, name: String = "", onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center
) {
    Icon(
        painterResource(if (on) R.drawable.ic_star_on else R.drawable.ic_star), (if (on) tr("Убрать из избранного", "Remove from favorites") else tr("В избранное", "Add to favorites")) + name,
        Modifier.size(22.dp), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun CopyIcon(text: () -> String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2_000); copied = false } }
    IconAction(if (copied) R.drawable.ic_check else R.drawable.ic_copy, if (copied) tr("Скопировано", "Copied") else tr("Скопировать ответ", "Copy answer")) {
        scope.launch { clipboard.setClipEntry(ClipData.newPlainText(AskActivity.OWN_CLIP, text()).toClipEntry()) }
        copied = true
    }
}

private fun open(uri: UriHandler, url: String) {
    runCatching { uri.openUri(url) }
}

@Composable
private fun Pictures(pics: List<Picture>, soon: Boolean, count: Int, onMore: () -> Unit) {
    val uri = LocalUriHandler.current
    // Не загрузилось — на его место встаёт следующее из уже найденных.
    var broken by remember { mutableStateOf(emptySet<String>()) }
    val good = pics.filter { it.thumb !in broken }
    // Место раскрывается, как только модель решила показать фото, то есть до текста. Готовые проявляются уже в нём.
    AnimatedVisibility(soon || good.isNotEmpty(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Column(Modifier.padding(horizontal = Side).padding(top = 12.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val frame = Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            good.take(count).chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { p ->
                        key(p.thumb) {
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { open(uri, p.page) }) {
                                AsyncImage(
                                    p.thumb, contentDescription = p.title.ifBlank { tr("Фото", "Photo") }, contentScale = ContentScale.Crop, onError = { broken = broken + p.thumb },
                                    modifier = Modifier.fillMaxWidth().height(if (pair.size == 1) 200.dp else 132.dp).then(frame)
                                )
                                Text(
                                    p.caption, Modifier.padding(horizontal = 4.dp, vertical = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
            if (good.isEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(2) { Box(Modifier.weight(1f).height(132.dp).then(frame)) } }
                Spacer(Modifier.height(48.dp)) // Здесь будет «Ещё фото».
            }
            if (good.size > count) TextButton(onMore, Modifier.offset(x = (-12).dp)) { Text(tr("Ещё фото", "More photos"), style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
private fun Sources(list: List<Source>) {
    val uri = LocalUriHandler.current
    LazyRow(
        Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = Side),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(list) { s ->
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { open(uri, s.url) }.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(s.n.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(s.site, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
            }
        }
    }
}

@Composable
private fun Notice(text: String, action: String, onClick: () -> Unit) = Column(Modifier.padding(vertical = 12.dp)) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = Side))
    Action(action, onClick)
}

@Composable
private fun Action(label: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.padding(horizontal = 8.dp)) { Text(label, style = MaterialTheme.typography.labelLarge) }

@Composable
private fun InputBar(vm: AskViewModel, draft: TextFieldState, focus: FocusRequester, onMic: () -> Unit, onPhoto: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalFocusManager.current
    val busy = vm.phase == Phase.Thinking || vm.phase == Phase.Answering
    val typed = draft.text.isNotBlank()
    val camera = vm.shot == null && vm.quote == null
    fun send() {
        if (!typed) return
        vm.ask(draft.text.toString())
        keyboard.clearFocus()
        draft.clearText()
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp, top = 4.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(colors.surfaceContainerHigh),
            verticalAlignment = Alignment.Bottom
        ) {
          Box(Modifier.weight(1f).padding(start = 18.dp, top = 14.dp, bottom = 14.dp, end = if (camera) 0.dp else 18.dp), contentAlignment = Alignment.CenterStart) {
            val prompt = if (vm.turns.isNotEmpty()) tr("Уточнить", "Follow up") else if (vm.phase == Phase.Listening) tr("Или напиши вопрос", "Or type a question") else tr("Напиши вопрос", "Type a question")
            if (draft.text.isEmpty()) Text(
                prompt, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.clearAndSetSemantics {}
            )
            BasicTextField(
                draft, Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) vm.typing() }.semantics { if (draft.text.isEmpty()) contentDescription = prompt },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                onKeyboardAction = { send() }
            )
          }
          if (camera) Box(Modifier.size(52.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onPhoto), contentAlignment = Alignment.Center) {
              Icon(painterResource(R.drawable.ic_camera), tr("Спросить по фото", "Ask about a photo"), tint = colors.onSurfaceVariant)
          }
        }
        val listening = vm.phase == Phase.Listening
        val (icon, label) = when {
            typed -> R.drawable.ic_send to tr("Спросить", "Ask")
            busy -> R.drawable.ic_stop to tr("Остановить", "Stop")
            listening -> R.drawable.ic_send to tr("Готово, искать ответ", "Done, get the answer")
            else -> R.drawable.ic_mic to tr("Говорить", "Speak")
        }
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(colors.primary).clickable(role = Role.Button) {
                when {
                    typed -> send()
                    busy -> vm.stop()
                    listening -> vm.finishListening()
                    else -> { keyboard.clearFocus(); onMic() }
                }
            },
            contentAlignment = Alignment.Center
        ) { Icon(painterResource(icon), label, tint = colors.onPrimary) }
    }
}
