package app.nortex.ask

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Шаги по порядку: как называется на воде с галочкой и как в строке «Дальше …». */
private val STEPS = listOf(
    "Ключ Gemini" to "ключ Gemini", "Ключ Exa" to "ключ Exa", "Микрофон" to "микрофон", "Кнопка в шторке" to "кнопка в шторке", "Город" to "город"
)

/** Главное действие шага. [ready] = false: круг пустой, нажать ещё нельзя. */
private class Act(val label: String, @DrawableRes val icon: Int, val ready: Boolean = true, val run: () -> Unit)

/** Первый запуск. Шаг лежит в настройках: приложение закроют посередине, а продолжим с того же места. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupScreen(go: (Screen) -> Unit) {
    val prefs = LocalContext.current.nortex.prefs
    if (prefs.setupStep == 0) return Welcome { prefs.setupStep = 1 }
    val focus = LocalFocusManager.current
    val gemini = rememberGeminiForm()
    val exa = rememberExaForm()
    val mic = rememberMic()
    val tile = rememberTile()
    val city = rememberCityForm()

    // Что телефон уже разрешил, второй раз не просим. Шаг считается сразу, поэтому пропущенный не мелькает.
    fun given(n: Int) = n == 3 && mic.done || n == 4 && tile.done
    val step = (prefs.setupStep.coerceIn(1, STEPS.size)..STEPS.size).first { !given(it) }
    LaunchedEffect(step) { if (prefs.setupStep < step) prefs.setupStep = step }

    fun to(n: Int) {
        focus.clearFocus()
        prefs.setupStep = n
    }
    // Проверка ключа могла закончиться, когда человек уже ушёл с этого шага.
    fun leave(n: Int) {
        if (prefs.setupStep != n) return
        if (n < STEPS.size) to(n + 1) else {
            to(Prefs.SETUP_DONE)
            go(Screen.Home)
        }
    }
    val back = (step - 1 downTo 1).firstOrNull { !given(it) }
    BackHandler(back != null && prefs.setupStep != Prefs.SETUP_DONE) { back?.let(::to) }

    fun keyAct(form: KeyForm, n: Int) = when {
        form.busy -> Act("Проверяю", R.drawable.ic_check, false) {}
        form.canSubmit || !form.saved -> Act("Проверить и сохранить", R.drawable.ic_check, form.canSubmit) { form.submit { leave(n) } }
        else -> Act("Дальше", R.drawable.ic_next) { leave(n) }
    }
    val act = when (step) {
        1 -> keyAct(gemini, 1)
        2 -> keyAct(exa, 2)
        3 -> Act(if (mic.note == null) "Разрешить микрофон" else "Открыть настройки", R.drawable.ic_mic, run = mic::request)
        4 -> if (tile.note == null) Act("Добавить кнопку", R.drawable.ic_plus, run = tile::request) else Act("Дальше", R.drawable.ic_next) { leave(4) }
        else -> Act("Готово", R.drawable.ic_check, city.city.isNotBlank()) { leave(5) }
    }
    val done = (step - 1 downTo 1).filter {
        when (it) { 1 -> gemini.saved; 2 -> exa.saved; else -> given(it) }
    }

    NavBarOn(sea = true)
    val typing = WindowInsets.isImeVisible
    val tight = isTight()
    // Над клавиатурой места мало: от воды остаётся одно действие.
    val swell = if (typing) 8.dp else if (tight) 12.dp else 18.dp + 2.dp * step
    val height = LocalWindowInfo.current.containerDpSize.height
    val level = if (typing) 0.dp else height * (0.228f + 0.051f * (step - 1)) * if (tight) 0.8f else 1f

    Shore(
        swell, rememberSway(step), overlap = !typing,
        sky = {
            AnimatedContent(step, label = "step", transitionSpec = { fadeIn(tween(220, 90)) togetherWith fadeOut(tween(90)) }) { n ->
                val crest = if (typing) 0.dp else crestRoom(swell)
                when (n) {
                    1 -> Page(crest, "Ключ Gemini", "Нейросеть, которая отвечает. Ключ бесплатный, карта не нужна.", Sign.Name) {
                        KeyInput(gemini, typing, "Google может использовать вопросы и фото, чтобы улучшать свои продукты: личное не отправляй", "Позже") { leave(1) }
                    }
                    2 -> Page(crest, "Ключ Exa", "Поиск по интернету: новости, цены, свежие факты. Бесплатно до 2500 поисков в месяц, карта не нужна.", Sign.Search) {
                        KeyInput(exa, typing, null, "Пропустить") { leave(2) }
                    }
                    3 -> Page(crest, "Микрофон", mic.note ?: "Чтобы спрашивать голосом. Включается, только когда открыта карточка с вопросом.", Sign.Mic) {
                        LinkButton("Пропустить", { leave(3) }, Modifier.padding(top = 12.dp))
                    }
                    4 -> Page(crest, "Кнопка в шторке", tile.note ?: "Чтобы спрашивать из любого приложения: опусти шторку, нажми и говори.", null) {
                        if (tile.note == null) LinkButton("Пропустить", { leave(4) }, Modifier.padding(top = 12.dp))
                    }
                    else -> Page(crest, "Город", "Для погоды, цен и вопросов «где рядом».", Sign.Place) {
                        AboveKeyboard(SURGE, city.note) {
                            Field(city.city, { city.city = it }, "Твой город", Modifier.padding(top = 24.dp), note = city.note, error = city.problem) { focus.clearFocus() }
                        }
                        if (city.city.isBlank() || city.problem) LinkButton("Пропустить", { leave(5) }, Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    ) {
        Column(
            Modifier.fillMaxWidth().animateContentSize(tween(SURGE)).heightIn(min = level)
                .sides().navigationBarsPadding().padding(top = 14.dp, bottom = if (typing) 8.dp else 20.dp)
        ) {
            SeaAction(act.label, act.icon, act.run, filled = act.ready, enabled = act.ready)
            if (!typing) {
                val next = (step + 1..STEPS.size).filter { !given(it) }.map { STEPS[it - 1].second.replace(' ', '\u00A0') }
                val rest = when {
                    next.isEmpty() -> "Это последний"
                    next.size == 1 -> "Останется " + next[0]
                    else -> "Дальше " + next.dropLast(1).joinToString() + " и\u00A0" + next.last()
                }
                Text(
                    "Шаг $step из ${STEPS.size}" + if (tight) "" else ". $rest", Modifier.padding(start = Edge, end = Edge, top = 14.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.sea.deep
                )
                if (!tight && done.isNotEmpty()) Column(Modifier.padding(start = Edge, end = Edge, top = 16.dp)) {
                    done.forEach { SeaCheck(STEPS[it - 1].first) }
                }
            }
        }
    }
}

/** До первого шага: возраст, что уходит в интернет и что нейросеть ошибается. Условия сервисов: `docs/services.md`. */
@Composable
private fun Welcome(onAgree: () -> Unit) {
    val swell = if (isTight()) 12.dp else 18.dp
    NavBarOn(sea = true)
    Shore(
        swell, rememberSway(),
        sky = {
            Page(crestRoom(swell), "Прежде чем начать", "Nortex Ask отвечает через нейросеть Google с твоим личным ключом.", Sign.Name) {
                Point("Только с 18 лет", "Это условие Google для ключей Gemini.")
                Point("Вопросы уходят в интернет", "Голос, текст и фото получает Google, поисковые запросы — Exa. Они могут использовать присланное, чтобы улучшать свои продукты: личное не отправляй.")
                Point("Нейросеть ошибается", "Про здоровье, деньги и документы проверяй ответ по источникам.")
                Point("ЕС, Швейцария, Великобритания", "По правилам Google там нужен ключ с платным тарифом.")
            }
        }
    ) {
        Column(Modifier.fillMaxWidth().sides().navigationBarsPadding().padding(top = 14.dp, bottom = 20.dp)) {
            SeaAction("Мне есть 18, понятно", R.drawable.ic_next, onAgree)
        }
    }
}

@Composable
private fun Point(title: String, text: String) = Column(Modifier.padding(top = 18.dp).semantics(mergeDescendants = true) {}) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Содержимое шага над водой. Без [sign] сверху стоит кусочек шторки. */
@Composable
private fun Page(crest: Dp, title: String, text: String, sign: Sign?, content: @Composable ColumnScope.() -> Unit) {
    val tight = isTight()
    val named = Modifier.semantics { paneTitle = title }
    Column(Modifier.fillMaxSize()) {
        // Полоска под часами стоит на месте, когда шторка прокручена.
        if (sign == null) Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.surfaceContainerHigh))
        Sky(crest, if (sign == null) named.consumeWindowInsets(WindowInsets.statusBars) else named) {
            if (sign == null) Shade(tight)
            Column(Modifier.padding(horizontal = Edge)) {
                if (sign != null) Picture(sign, if (tight) 44.dp else 64.dp, Modifier.padding(top = if (tight) 12.dp else 24.dp))
                Text(
                    title, Modifier.padding(top = if (tight) 20.dp else if (sign == null) 44.dp else 32.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge
                )
                Text(text, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                content()
            }
        }
    }
}

@Composable
private fun KeyInput(form: KeyForm, typing: Boolean, terms: String?, skip: String, onDone: () -> Unit) {
    val links = LocalUriHandler.current
    // Без браузера в телефоне ссылку открыть нечем.
    SoftButton("Получить ключ", { runCatching { links.openUri(form.link) } }, Modifier.padding(top = 24.dp))
    if (!typing) Text(form.how, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    AboveKeyboard(SURGE, form.problem) {
        Field(
            form.value, form::type, "Вставь ключ сюда", Modifier.padding(top = 16.dp),
            secret = true, note = form.problem, error = form.problem != null
        ) { form.submit(onDone) }
    }
    if (terms != null) Text(
        terms, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (!form.saved) LinkButton(skip, onDone, Modifier.padding(top = 8.dp))
}

/** Рисунки шагов из тех же частей, что и иконка: толстая линия и бирюзовая точка. Высота у всех 64. */
private enum class Sign(val width: Float, val stroke: Float, val line: String, val dot: Offset, val fill: String = "") {
    Name(84f, 11.5f, "M6.2,57.8 V25 C6.2,1.6 24.2,0 28.1,19.5 L34.3,44.5 C38.2,64 56.2,62.4 56.2,39 V6.2", Offset(75.7f, 55.4f)),
    Search(64f, 10.5f, "M6,27 a21,21 0 1 0 42,0 a21,21 0 1 0 -42,0 M43,43 L58,58", Offset(27f, 27f)),
    Mic(56f, 8f, "M6,19 a22,22 0 0 0 44,0", Offset(28f, 57f), "M28,0 a10,10 0 0 1 10,10 v9 a10,10 0 0 1 -20,0 v-9 a10,10 0 0 1 10,-10 z"),
    Place(52f, 10.5f, "M26,58 C15,46 6,38 6,26 a20,20 0 0 1 40,0 C46,38 37,46 26,58 Z", Offset(26f, 26f)),
}

@Composable
private fun Picture(sign: Sign, height: Dp, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    val teal = MaterialTheme.colorScheme.secondary
    val (line, fill) = remember(sign) { listOf(sign.line, sign.fill).map { PathParser().parsePathString(it).toPath() } }
    Canvas(modifier.size(height * (sign.width / 64f), height)) {
        scale(size.height / 64f, Offset.Zero) {
            drawPath(line, ink, style = Stroke(sign.stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(fill, ink)
            drawCircle(teal, if (sign == Sign.Name) 8.6f else 7.5f, sign.dot)
        }
    }
}

/** Кусочек шторки: где искать кнопку. Только картинка, TalkBack её пропускает. */
@Composable
private fun Shade(tight: Boolean) = Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
        .padding(start = 18.dp, end = 18.dp, top = if (tight) 12.dp else 28.dp, bottom = if (tight) 20.dp else 42.dp).clearAndSetSemantics {}
) {
    Toggle("Wi-Fi", R.drawable.ic_wifi, Modifier.weight(1f))
    Toggle("Спросить", R.drawable.ic_tile, Modifier.weight(1f), ours = true)
    Toggle("Bluetooth", R.drawable.ic_bluetooth, Modifier.weight(1f))
    Toggle("Фонарик", R.drawable.ic_flashlight, Modifier.weight(1f))
}

@Composable
private fun Toggle(name: String, @DrawableRes icon: Int, modifier: Modifier, ours: Boolean = false) {
    val c = MaterialTheme.colorScheme
    val sea = MaterialTheme.sea
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(60.dp).background(if (ours) sea.body else c.outline, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(if (ours) 28.dp else 24.dp), tint = if (ours) sea.on else c.onBackground)
        }
        Text(
            name, Modifier.fillMaxWidth().padding(horizontal = 2.dp), color = if (ours) c.onBackground else c.onSurfaceVariant, textAlign = TextAlign.Center,
            maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(8.sp, 13.sp, 0.5.sp),
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (ours) FontWeight.SemiBold else FontWeight.Normal)
        )
    }
}
