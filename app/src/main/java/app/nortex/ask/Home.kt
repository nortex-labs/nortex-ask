package app.nortex.ask

import android.content.Intent
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Чего не хватает приложению: пока не сделано, лежит в списке, потом стоит на воде с галочкой. */
private class Task(
    val name: String, val done: Boolean, val why: String,
    /** Без этого вопроса голосом не будет, «Больше не напоминать» его не прячет. */
    val must: Boolean,
    /** Что сделать руками, если система не помогла. */
    val note: String?,
    /** Надпись на кнопке и как её прочитает TalkBack. Без надписи кнопки нет. */
    val button: String?, val say: String,
    val act: () -> Unit,
)

/** Главный экран. Волна тем выше, чем больше готово, нажимается вся вода. */
@Composable
fun HomeScreen(go: (Screen) -> Unit) {
    val context = LocalContext.current
    val app = context.nortex
    val prefs = app.prefs
    val mic = rememberMic()
    val tile = rememberTile()
    var recent by remember { mutableStateOf(app.ask.recentQuestion()) }
    // Число файлов узнаётся сразу, поэтому лист не выскакивает после открытия.
    val talks = remember(app.history.version.intValue, prefs.keep) { if (prefs.keep == Keep.Never) 0 else app.history.count() }
    LifecycleResumeEffect(Unit) {
        recent = app.ask.recentQuestion()
        app.updates.checkDaily()
        onPauseOrDispose {}
    }

    val key = prefs.geminiKey.isNotEmpty()
    val tasks = listOf(
        Task(tr("Ключ Gemini", "Gemini key"), key, tr("Нейросеть, которая отвечает. Ключ бесплатный, карта не нужна", "The AI that answers. The key is free, no card needed"), true, null, tr("Добавить", "Add"), tr("Добавить ключ Gemini", "Add a Gemini key")) { go(Screen.Keys) },
        Task(
            tr("Микрофон", "Microphone"), mic.done, tr("Чтобы спрашивать голосом", "To ask by voice"), true, mic.note,
            if (mic.note == null) tr("Включить", "Turn on") else tr("Открыть", "Open"), if (mic.note == null) tr("Включить микрофон", "Turn on the microphone") else tr("Открыть настройки телефона", "Open phone settings"), mic::request
        ),
        Task(tr("Ключ Exa", "Exa key"), prefs.exaKey.isNotEmpty(), tr("Без него нет новостей и цен", "No news or prices without it"), false, null, tr("Добавить", "Add"), tr("Добавить ключ Exa", "Add an Exa key")) { go(Screen.Keys) },
        Task(
            tr("Кнопка в шторке", "Quick settings tile"), tile.done, tr("Чтобы спрашивать из любого приложения", "To ask from any app"), false, tile.note,
            // До Android 13 система кнопку не ставит, повторное нажатие ничего бы не дало.
            tr("Добавить", "Add").takeIf { tile.note == null || Build.VERSION.SDK_INT >= 33 }, tr("Добавить кнопку в шторку", "Add the quick settings tile"), tile::request
        ),
    )
    val left = tasks.filter { !it.done && (it.must || !prefs.quiet) }

    val tight = isTight()
    val window = LocalWindowInfo.current.containerDpSize
    val wide = window.width > window.height
    val sheet = (recent != null || talks > 0) && key && (left.isEmpty() || !tight)
    NavBarOn(sea = !sheet)

    val swell = when {
        !key || wide -> 14.dp
        left.isEmpty() -> if (tight) 26.dp else 42.dp
        else -> if (tight) 14.dp else 18.dp
    }
    val level = animateDpAsState(window.height * (if (!key) 0.18f else if (left.isEmpty()) 0.603f else 0.331f), tween(SURGE), label = "level")
    val sway = rememberSway(left.size)

    val press = remember { MutableInteractionSource() }
    val say = if (key) tr("Спросить", "Ask") else tr("Сначала ключ Gemini", "Gemini key first")

    Shore(
        swell, sway,
        // Прямоугольная подсветка на волне смотрелась бы чужой, вместо неё поддаётся круг.
        tap = Modifier.clickable(press, null, role = Role.Button) {
            if (key) context.startActivity(Intent(context, AskActivity::class.java)) else go(Screen.Keys)
        }.semantics { contentDescription = say },
        sky = {
            Sky(crestRoom(swell)) {
                Header { go(Screen.Settings) }
                app.updates.found?.takeIf { it.version != prefs.updateSkip }?.let { r ->
                    LinkButton(tr("Вышла версия ${r.version}. Обновить", "Version ${r.version} is out. Update"), { go(Screen.Update) }, Modifier.padding(horizontal = Edge))
                }
                if (left.isNotEmpty()) {
                    Text(
                        if (key) tr("Спросить уже можно.\nОсталось ", "You can ask already.\nLeft to do: ") + deals(left.size) else tr("Спросить пока нельзя.\nНужен ключ Gemini", "Can't ask yet.\nA Gemini key is needed"),
                        Modifier.padding(start = Edge, end = Edge, top = 8.dp, bottom = 24.dp), style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(Modifier.weight(1f))
                    if (!tight) FullLevel(if (left.size > 2 || sheet) 16.dp else 42.dp)
                    tasks.forEach { t ->
                        AnimatedVisibility(t in left) { TaskRow(t, window.width / LocalDensity.current.fontScale < 340.dp) }
                    }
                    if (left.any { !it.must }) LinkButton(tr("Больше не напоминать", "Don't remind me"), { prefs.quiet = true }, Modifier.padding(horizontal = Edge).padding(bottom = 4.dp))
                    if (!key) Spacer(Modifier.weight(1f))
                }
            }
        }
    ) {
        Column(Modifier.atLeast(level), verticalArrangement = Afloat) {
            val room = if (!sheet) Modifier.navigationBarsPadding().padding(bottom = 20.dp) else Modifier.padding(bottom = 21.dp)
            if (!key) Row(Modifier.sides().padding(start = Edge, end = Edge, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    say, Modifier.weight(1f).padding(end = 16.dp).clearAndSetSemantics {}, color = MaterialTheme.sea.on,
                    style = MaterialTheme.typography.run { if (tight) headlineSmall else headlineLarge }.copy(lineBreak = LineBreak.Heading)
                )
                AskDisc(72.dp, press, false)
            }
            // Набок телефон низкий: слово и круг встают в одну строку.
            else if (wide) Row(Modifier.sides().padding(end = Edge, top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Word(Modifier.weight(1f), 64.dp)
                AskDisc(80.dp, press)
            }
            else Word(Modifier.padding(top = 7.dp).fillMaxWidth(), 96.dp)

            Row(room.sides().fillMaxWidth().padding(horizontal = Edge), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    AnimatedVisibility(left.isNotEmpty() && !wide, enter = fadeIn(), exit = fadeOut()) {
                        Column { tasks.forEach { if (it.done) SeaCheck(it.name) } }
                    }
                }
                if (key && !wide) AskDisc(if (tight) 80.dp else 104.dp, press)
            }
            if (sheet) Recent(recent, talks, sway, onHistory = { go(Screen.History) }) {
                context.startActivity(Intent(context, AskActivity::class.java).putExtra("resume", true))
            }
        }
    }
}

/** «21 разговор» */
fun talks(n: Int) = count(n, "разговор", "разговора", "разговоров", "chat", "chats")

private fun deals(n: Int) = if (Lang.en) "$n" else listOf("одно дело", "два дела", "три дела", "четыре дела")[n - 1]

@Composable
private fun Header(onSettings: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Edge), verticalAlignment = Alignment.CenterVertically
) {
    // При крупном шрифте имя ужимается, чтобы «Настройки» остались рядом.
    Text(
        "Nortex Ask", Modifier.weight(1f).padding(end = 12.dp).semantics { heading() }, maxLines = 1,
        autoSize = TextAutoSize.StepBased(15.sp, 34.sp, 1.sp), style = MaterialTheme.typography.headlineLarge.copy(lineHeight = 1.18.em)
    )
    LinkButton(tr("Настройки", "Settings"), onSettings)
}

/** Досюда вода поднимется, когда всё готово. */
@Composable
private fun FullLevel(swell: Dp) {
    val ring = MaterialTheme.sea.ring
    // Нижний изгиб у этой волны вдвое мельче верхнего.
    Canvas(Modifier.fillMaxWidth().height(swell * 1.55f + 2.dp)) { dottedWave(swell.toPx() + 1.dp.toPx(), swell.toPx(), ring) }
}

@Composable
private fun TaskRow(t: Task, narrow: Boolean) {
    val button: @Composable (Modifier) -> Unit = { m ->
        if (t.button != null) SoftButton(t.button, t.act, m.semantics { contentDescription = t.say })
    }
    // Подсказке, что сделать руками, нужна вся ширина.
    val below = narrow || t.note != null
    Row(
        Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 24.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Mark(false, Modifier.padding(top = 2.dp))
        Column(Modifier.weight(1f)) {
            Text(t.name, style = MaterialTheme.typography.titleMedium.full)
            Text(
                t.note ?: t.why, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium.full.copy(lineBreak = LineBreak.Heading)
            )
            if (below) button(Modifier.padding(top = 10.dp))
        }
        if (!below) button(Modifier.padding(top = 10.dp))
    }
}

/** Главное слово: занимает всю ширину, поэтому размер берёт от экрана, а не от настроек шрифта. */
@Composable
private fun Word(modifier: Modifier, most: Dp) {
    val size = with(LocalDensity.current) { TextAutoSize.StepBased(24.dp.toSp(), most.toSp(), 0.5.sp) }
    Text(
        // Поля меньше на 4: у букв С и Ь есть свой пустой край.
        tr("Спросить", "Ask"), modifier.padding(horizontal = Edge - 4.dp).clearAndSetSemantics {}, color = MaterialTheme.sea.on,
        maxLines = 1, softWrap = false, autoSize = size,
        style = MaterialTheme.typography.headlineLarge.copy(letterSpacing = (-0.035).em, lineHeight = 1.08.em)
    )
}

/** Поддаётся, когда нажимают на воду. */
@Composable
private fun AskDisc(size: Dp, press: InteractionSource, filled: Boolean = true) {
    val pressed by press.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.93f else 1f, tween(120), label = "disc")
    Disc(R.drawable.ic_mic, size, size * 0.42f, Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }, filled)
}

/** Прошлый разговор и история: лист с волнистым краем поверх воды. Продолжать уже нечего: весь лист ведёт в историю. */
@Composable
private fun Recent(question: String?, talks: Int, sway: State<Float>, onHistory: () -> Unit, onResume: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().drawBehind { wave(7.dp.toPx(), 7.dp.toPx(), 1.5f, 1f + sway.value, c.surface) }
            .padding(top = 14.dp).clickable(null, ripple(color = c.primary), role = Role.Button, onClick = if (question != null) onResume else onHistory)
            .navigationBarsPadding().sides().padding(start = Edge, end = Edge, top = 13.dp, bottom = 16.dp).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (question != null) tr("Продолжить прошлый разговор", "Continue the last chat") else tr("История", "History"), style = MaterialTheme.typography.labelLarge.full, color = c.primary)
            Text(question ?: talks(talks), style = MaterialTheme.typography.bodyLarge.full, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (question != null && talks > 0) LinkButton(tr("История", "History"), onHistory)
        else Icon(painterResource(R.drawable.ic_up), null, Modifier.size(24.dp), tint = c.primary)
    }
}

/** Слово чуть ниже гребня, всё остальное у дна. */
private object Afloat : Arrangement.Vertical {
    override val spacing = 12.dp

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var y = totalSize
        for (i in sizes.indices.reversed()) { y -= sizes[i]; outPositions[i] = y }
        outPositions[0] = y * 16 / 100
    }
}

/** Не ниже [level]. Уровень читается при раскладке: пока вода поднимается, экран не пересобирается. */
private fun Modifier.atLeast(level: State<Dp>) = layout { content, c ->
    val p = content.measure(c.copy(minHeight = level.value.roundToPx().coerceIn(0, c.maxHeight)))
    layout(p.width, p.height) { p.place(0, 0) }
}

/* Общее с первым запуском. */

/** За сколько поднимается вода. */
const val SURGE = 600

/** Экран низкий или шрифт очень крупный: оставляем только то, без чего нельзя. */
@Composable
fun isTight() = LocalWindowInfo.current.containerDpSize.height / LocalDensity.current.fontScale < 660.dp

/**
 * Вода внизу, её высота от содержимого [water], над ней остальное. Гребень лежит поверх [sky], и прокрутка уходит
 * под волну: в конце ей нужен запас, см. [Sky]. [overlap] = false: места мало, пусть под волной ничего не прячется.
 * [tap] вешается на всю воду.
 */
@Composable
fun Shore(swell: Dp, sway: State<Float>, tap: Modifier = Modifier, overlap: Boolean = true, sky: @Composable () -> Unit, water: @Composable () -> Unit) {
    val s by animateDpAsState(swell, tween(SURGE), label = "swell")
    val crest = crestRoom(s)
    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { sky() }
        Box(
            Modifier.fillMaxWidth().layout { content, c ->
                val up = if (overlap) crest.roundToPx() else 0
                val p = content.measure(c.copy(maxHeight = c.maxHeight + up))
                layout(p.width, (p.height - up).coerceAtLeast(0)) { p.place(0, -up) }
            }.sea(s, sway)
        ) {
            Box(Modifier.matchParentSize().padding(top = s * 1.2f).then(tap))
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.sea.on) {
                Box(Modifier.padding(top = crest)) { water() }
            }
        }
    }
}

/** То, что над водой. Прокручивается, а если места хватает, то `weight` внутри работает как обычно. */
@Composable
fun Sky(crest: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxSize().statusBarsPadding().sides().verticalScroll(rememberScrollState())
) {
    content()
    Spacer(Modifier.height(crest))
}

/** Вырез камеры и системные кнопки сбоку, когда телефон лежит набок. */
@Composable
fun Modifier.sides() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

/** Готовое дело на воде. */
@Composable
fun SeaCheck(name: String) = Row(
    Modifier.heightIn(min = 36.dp).semantics(mergeDescendants = true) {},
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    Mark(true, onSea = true)
    Text(name, color = MaterialTheme.sea.deep)
}
