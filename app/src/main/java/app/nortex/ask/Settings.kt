package app.nortex.ask

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.LocalDate
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Вариант настройки. [about] объясняет его, [brief] стоит в списке разделов среди других значений. */
private class Variant<T>(val value: T, val name: String, val about: String? = null, val brief: String = name.replaceFirstChar(Char::lowercase))

private fun <T> List<Variant<T>>.of(value: T) = find { it.value == value } ?: first()

private val Pauses = listOf(
    Variant(Pause.Fast, "Быстро", "Отправляю почти сразу, через секунду тишины"),
    Variant(Pause.Smart, "Умно", "Жду две секунды, а если фраза явно не закончена, то четыре"),
    Variant(Pause.Long, "Долго", "Жду четыре-пять секунд, можно спокойно думать посреди фразы"),
    Variant(Pause.Manual, "По кнопке", "Слушаю до кнопки на карточке, но не дольше двух минут"),
)
private val Signals = listOf(
    Variant(Feedback.SoundAndVibration, "Вибрация и звук", "В беззвучном режиме звука нет"),
    Variant(Feedback.Vibration, "Только вибрация", "Телефон коротко дрогнет, когда пора говорить"),
    Variant(Feedback.None, "Ничего", "Когда пора говорить, видно только на карточке", "без сигнала"),
)
private val Languages = listOf(
    Variant("ru-RU", "Русский"), Variant("ro-RO", "Română"), Variant("uk-UA", "Українська"), Variant("en-US", "English", brief = "English"),
)
private val Starts = listOf(Variant(Start.Voice, "С микрофона"), Variant(Start.Keyboard, "С клавиатуры"))
private val Hearing = listOf(
    Variant(Ears.Auto, "Google", "Текст виден, пока говоришь", "Google"),
    Variant(
        Ears.Gemini, "Gemini", "Без звукового сигнала Google, но текст появляется только на паузах. Хватает примерно на 100 вопросов в день. " +
            "Запись голоса уходит в Google, на бесплатном тарифе он может использовать её для улучшения своих продуктов", "Gemini"
    ),
)
private val Lengths = listOf(
    Variant(Length.Short, "Коротко", "Только прямой ответ, одно-два предложения"),
    Variant(Length.Normal, "Обычно", "Прямой ответ и короткий разбор"),
    Variant(Length.Long, "Подробно", "Развёрнутый разбор, ждать дольше"),
)
private val WithPhotos = listOf(Variant(true, "Да", brief = "с фото"), Variant(false, "Нет", brief = "без фото"))
private val Searches = listOf(
    Variant(Search.Auto, "Когда нужно", "Ищу, если вопрос про свежее или есть сомнения", "поиск когда нужно"),
    Variant(Search.Always, "Всегда", "Каждый вопрос тратит поиск Exa, и ответ приходит чуть позже", "поиск всегда"),
    Variant(Search.Never, "Никогда", "Отвечаю по памяти, свежего не знаю", "без поиска"),
)
private val Timings = listOf(Variant(true, "Показывать", "Нажми на время в карточке, чтобы увидеть шаги"), Variant(false, "Не показывать"))
private val Sides = listOf(Variant(EdgeSide.Right, "Справа"), Variant(EdgeSide.Left, "Слева"))
private val Places = listOf(
    Variant(EdgePlace.High, "Выше", "Здесь меньше спорит с жестом «Назад»"), Variant(EdgePlace.Middle, "Посередине", "Удобно большому пальцу"),
    Variant(EdgePlace.Low, "Ниже", "На Xiaomi здесь обычно срабатывает «Назад»"),
)
private val Sights = listOf(Variant(EdgeLook.Bright, "Ярко"), Variant(EdgeLook.Faint, "Едва видна"), Variant(EdgeLook.Hidden, "Не видна", "Жест работает, полоски не видно"))
private val Rests = listOf(Variant(true, "Прячется"), Variant(false, "Всегда видна"))
private val Looks = listOf(Variant(Look.System, "Как в телефоне"), Variant(Look.Light, "Светлая"), Variant(Look.Dark, "Тёмная"))
private val Sizes = listOf(Variant(TextSize.Small, "Мелкий"), Variant(TextSize.Normal, "Обычный"), Variant(TextSize.Large, "Крупный"))

private val Keeps = listOf(
    Variant(Keep.Never, "Не хранить", "Разговор можно продолжить пять минут, потом он стирается вместе с фото"),
    Variant(Keep.Week, "Неделю", "Старше недели стираются сами вместе с фото"),
    Variant(Keep.Month, "Месяц", "Старше месяца стираются сами вместе с фото"),
    Variant(Keep.Year, "Год", "Старше года стираются сами вместе с фото"),
)
private val Checks = listOf(Variant(true, "Раз в день", "Спрашиваю GitHub, нет ли новой версии. О тебе ничего не отправляю"), Variant(false, "Только по кнопке"))

private const val FREE_SEARCHES = 2500
private val Months = "январе феврале марте апреле мае июне июле августе сентябре октябре ноябре декабре".split(" ")
private val month get() = "в " + Months[LocalDate.now().monthValue - 1]

/** «Цены в …» */
private val PricesIn = mapOf(
    "MDL" to "леях", "RON" to "румынских леях", "UAH" to "гривнах", "EUR" to "евро", "USD" to "долларах", "RUB" to "рублях",
    "PLN" to "злотых", "KZT" to "тенге", "BYN" to "белорусских рублях", "GEL" to "лари", "TRY" to "лирах", "GBP" to "фунтах",
)

private fun searchWord(n: Int) = when {
    n % 100 in 11..14 -> "поисков"
    n % 10 == 1 -> "поиск"
    n % 10 in 2..4 -> "поиска"
    else -> "поисков"
}

@Composable
fun SettingsScreen(go: (Screen) -> Unit) {
    val prefs = LocalContext.current.nortex.prefs
    val gemini = prefs.geminiKey.isNotEmpty()
    val exa = prefs.exaKey.isNotEmpty()
    val groq = prefs.groqKey.isNotEmpty()
    val tile = rememberTile().done
    val mic = rememberMic().done
    val helper = rememberAssistant().done

    Page("Настройки", go, Screen.Home, aside = "Версия ${BuildConfig.VERSION_NAME}", scroll = rememberScrollState()) {
        val spent = if (exa) ", ${prefs.searches}\u00A0из $FREE_SEARCHES поисков $month" else ""
        Entry(
            "Ключи", when {
                gemini && exa -> "Gemini и Exa готовы"
                gemini -> "Gemini готов, нет ключа Exa"
                exa -> "Нужен ключ Gemini, Exa готов"
                else -> "Нужен ключ Gemini, ключа Exa тоже нет"
            } + (if (groq) ", есть запасной Groq" else "") + spent, { go(Screen.Keys) }
        ) { Marks { Mark(gemini); Mark(exa); Mark(groq, optional = true) } }
        Entry(
            "Вызов", when {
                tile && mic -> "Кнопка в шторке и микрофон готовы"
                mic -> "Нет кнопки в шторке, микрофон готов"
                tile -> "Нет доступа к микрофону, кнопка в шторке готова"
                else -> "Нет кнопки в шторке и доступа к микрофону"
            } + if (helper) ", помощник выбран" else ", помощник не выбран", { go(Screen.Call) }
        ) { Marks { Mark(tile); Mark(mic); Mark(helper, optional = true) } }
        Entry(
            "Голос", listOf(
                Pauses.of(prefs.pause).name, Signals.of(prefs.feedback).brief, Languages.of(prefs.speechLang).brief,
                Starts.of(prefs.start).brief, Hearing.of(prefs.ears).brief
            ).joinToString(), { go(Screen.Voice) }
        ) { Drawing(pauseBadge(prefs.pause), MaterialTheme.colorScheme.primary) }
        Entry(
            "Ответ", listOfNotNull(
                Lengths.of(prefs.length).name, WithPhotos.of(prefs.photos).brief, Searches.of(prefs.search).brief,
                prefs.city.ifEmpty { "город не указан" }, prefs.currency.ifEmpty { null }?.let { "цены в ${PricesIn[it] ?: it}" }
            ).joinToString(), { go(Screen.Answer) }
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Drawing(lengthSketch(prefs.length, 32), MaterialTheme.colorScheme.primary)
                if (prefs.photos) PhotoBadge()
            }
        }
        Entry("Вид", "Тема ${Looks.of(prefs.look).brief}, ${Sizes.of(prefs.textSize).brief} текст", { go(Screen.View) }) {
            Drawing(lookSketch(prefs.look), MaterialTheme.colorScheme.primary)
        }
        Entry("Данные", (if (prefs.keep == Keep.Never) "История не хранится" else "История за ${Keeps.of(prefs.keep).brief}") + ", что уходит в интернет, очистка", { go(Screen.Data) })
        val updates = LocalContext.current.nortex.updates
        Entry("Обновление", updates.found?.let { "Вышла версия ${it.version}" } ?: if (updates.state == Updates.State.Latest) "Установлена последняя версия" else "Проверить, нет ли новой версии", { go(Screen.Update) })
        Entry("Сообщить о проблеме", "Соберу всё нужное, тебе останется рассказать, что случилось", { go(Screen.Report) })
    }
}

@Composable
fun SectionScreen(screen: Screen, go: (Screen) -> Unit) = when (screen) {
    Screen.Keys -> KeysPage(go)
    Screen.Call -> CallPage(go)
    Screen.Voice -> VoicePage(go)
    Screen.Answer -> AnswerPage(go)
    Screen.View -> ViewPage(go)
    Screen.Data -> DataPage(go)
    Screen.Update -> UpdatePage(go)
    Screen.Report -> ReportPage(go)
    Screen.Spare -> KeysPage(go, spare = true)
    else -> Unit
}

@Composable
private fun KeysPage(go: (Screen) -> Unit, spare: Boolean = false) {
    val prefs = LocalContext.current.nortex.prefs
    val field = remember { FocusRequester() }
    // «Сначала ключ Gemini» ведёт сюда же, поэтому здесь сразу ставит курсор в поле.
    Page("Ключи", go, onNoKey = typeInto(field)) {
        val gemini = rememberGeminiForm()
        Block("Gemini", if (gemini.saved) "готов" else "нужен ключ", gemini.saved, "Нейросеть, которая отвечает. Ключ бесплатный, карта не нужна") {
            KeyEditor(gemini, prefs.geminiKey, "Вставь ключ Gemini", field)
            Small("Google может использовать вопросы и фото, чтобы улучшать свои продукты: личное не отправляй", Modifier.padding(top = 8.dp))
        }
        val exa = rememberExaForm()
        Block(
            "Exa", if (exa.saved) "готов" else "нет ключа", exa.saved, "Поиск по интернету: новости, цены, свежие факты. " +
                "Без него ответы идут из памяти нейросети, работают только погода, курсы и фото"
        ) {
            KeyEditor(exa, prefs.exaKey, "Вставь ключ Exa", remember { FocusRequester() })
            if (exa.saved) Spent(prefs.searches)
        }
        val groq = rememberGroqForm()
        val here = remember { BringIntoViewRequester() }
        if (spare) LaunchedEffect(Unit) { delay(350); here.bringIntoView() }
        Column(Modifier.bringIntoViewRequester(here)) { Block(
            "Groq", if (groq.saved) "готов" else "по желанию", groq.saved, "Запасная нейросеть. Отвечает, когда Gemini перегружен или его лимит на сегодня кончился. " +
                "Ключ бесплатный, хватает примерно на 100 вопросов в день", optional = true
        ) {
            KeyEditor(groq, prefs.groqKey, "Вставь ключ Groq", remember { FocusRequester() })
            Small("Тогда вопрос и фото уходят в Groq, это компания в США. Она пишет, что вопросы не хранит, кроме разбора сбоев и нарушений", Modifier.padding(top = 8.dp))
        } }
    }
}

@Composable
private fun KeyEditor(form: KeyForm, saved: String, hint: String, field: FocusRequester) {
    val uri = LocalUriHandler.current
    val focus = LocalFocusManager.current
    val edit = typeInto(field)
    AboveKeyboard(KEYBOARD_MS, form.problem) {
        Field(
            form.value, form::type, hint, Modifier.padding(top = 12.dp).focusRequester(field), secret = true,
            note = form.problem, error = form.problem != null, onDone = { if (form.canSubmit) form.submit() else focus.clearFocus() }
        )
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(20.dp)) {
            if (saved.isNotEmpty() && form.value == saved) {
                LinkButton("Заменить", { form.type(""); edit() })
                Confirm("Удалить ключ", "Да, удалить", form::delete)
            } else {
                SoftButton(if (form.busy) "Проверяю…" else "Проверить и сохранить", { form.submit() }, enabled = form.canSubmit)
                LinkButton("Получить ключ", { runCatching { uri.openUri(form.link) } })
                if (saved.isNotEmpty()) LinkButton("Оставить прежний", { form.type(saved); focus.clearFocus() })
            }
        }
        if (saved.isEmpty()) Small(form.how, Modifier.padding(top = 4.dp))
    }
}

/** Ставит курсор в поле и открывает клавиатуру, даже если курсор там уже был, а её закрыли. */
@Composable
private fun typeInto(field: FocusRequester): () -> Unit {
    val keyboard = LocalSoftwareKeyboardController.current
    return { field.requestFocus(); keyboard?.show() }
}

/** Сколько поисков ушло и сколько ещё бесплатно. */
@Composable
private fun Spent(count: Int) {
    val c = MaterialTheme.colorScheme
    Text("$count ${searchWord(count)} $month, бесплатно до $FREE_SEARCHES".glued(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium.full)
    Canvas(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(4.dp)) {
        val r = size.height / 2
        fun line(color: Color, part: Float) = drawLine(color, Offset(r, r), Offset(r + (size.width - 2 * r) * part, r), size.height, StrokeCap.Round)
        line(c.secondaryContainer, 1f)
        if (count > 0) line(c.primary, (count.toFloat() / FREE_SEARCHES).coerceAtMost(1f))
    }
    Small("Считаю сам, только на этом телефоне")
}

@Composable
private fun CallPage(go: (Screen) -> Unit) = Page("Вызов", go) {
    val tile = rememberTile()
    AccessBlock(
        "Кнопка в шторке", tile, "готова", "не добавлена", "Добавить кнопку",
        if (tile.done) "Опусти шторку, нажми «Спросить» и говори" else "Чтобы спрашивать из любого приложения",
        byHand = Build.VERSION.SDK_INT < 33
    )
    val mic = rememberMic()
    AccessBlock(
        "Микрофон", mic, "готов", "нет доступа", if (mic.note == null) "Разрешить" else "Открыть настройки",
        if (mic.done) "Слушаю, только пока открыта карточка" else "Чтобы спрашивать голосом"
    )
    WaveBlock()
    val helper = rememberAssistant()
    AccessBlock(
        "Помощник по умолчанию", helper, "выбран", "не выбран", "Выбрать",
        if (helper.done) "Проведи из нижнего угла экрана или удержи кнопку питания. Не сработало: найди в настройках телефона «кнопка питания» и выбери запуск помощника"
        else "Тогда Nortex Ask открывается жестом или кнопкой, которой сейчас вызывается Google" + if (AssistantService.possible) ", и можно обвести место на экране" else "", optional = true,
        hint = "Это по желанию. Нажми «Цифровой помощник» и выбери Nortex Ask. «Окей, Google» после этого может не откликаться"
    )
    if (AssistantService.possible && helper.done) Column(Modifier.padding(start = Edge, end = Edge, bottom = 32.dp)) {
        Heading("Обвести на экране")
        Note(
            if (AssistantService.ready) "Открой карточку поверх любого приложения и обведи пальцем задачу, вещь или текст. Кусок экрана приложится к вопросу. Экран читаю, только когда ты обводишь"
            else "Телефон ещё не отдал экран. Открой выбор помощника, поставь другого, а потом снова Nortex Ask"
        )
        if (!AssistantService.ready) SoftButton("Открыть настройки", { helper.request() }, Modifier.padding(top = 12.dp))
    }
    Heading("Вопрос про чужой текст", Modifier.padding(start = Edge, end = Edge, top = 24.dp))
    Note(
        "Скопируй текст, открой карточку и нажми «Спросить про скопированное»: кнопка видна пять минут. Работает везде, и в Телеграме, и в заметках. " +
            "Ещё есть «Поделиться», а во многих приложениях и пункт «Спросить Nortex Ask» в меню выделенного текста, он бывает спрятан за тремя точками",
        Modifier.padding(start = Edge, end = Edge, top = 4.dp, bottom = 24.dp)
    )
}

/** Жест «Волна»: пока выключен, это одна кнопка. Полоска появляется у края сразу, попробовать можно прямо здесь. */
@Composable
private fun WaveBlock() {
    val app = LocalContext.current.nortex
    val prefs = app.prefs
    val wave = rememberWave()
    val opened = remember { mutableStateOf<String?>(null) }
    AccessBlock(
        "Волна у края экрана", wave, "включена", "выключена", "Включить",
        "Потяни её пальцем от края и говори, пока держишь. Отпустишь палец, начну искать ответ. Чтобы отменить, верни палец к краю", optional = true,
    )
    if (!wave.done) return
    val popups = rememberMiui(Miui::popups, Miui::permissions)
    val autostart = rememberMiui(Miui::autostart) { Miui.autostartList() }
    if (popups?.done == false) AccessBlock(
        "Окна из фона", popups, "готово", "нет доступа", "Открыть настройки",
        "Без этого Xiaomi не откроет карточку по жесту. В списке разрешений включи пункт про окна в фоновом режиме"
    )
    if (autostart?.done == false) AccessBlock(
        "Автозапуск", autostart, "готово", "выключен", "Открыть настройки",
        "Иначе Xiaomi уберёт волну, когда закроет приложение или перезагрузится. Найди в списке Nortex Ask"
    )
    val battery = rememberMiui(Miui::battery, Miui::batteryScreen)
    if (battery?.done == false) AccessBlock(
        "Работа ночью", battery, "готово", "ограничена", "Разрешить",
        "Иначе Xiaomi может убрать волну, пока телефон лежит без дела. На батарею это почти не влияет: волна ничего не делает, пока её не тронешь"
    )
    fun set(f: () -> Unit) { f(); app.edge.wake(); app.edge.sync() }
    Toggle("Сторона", Sides, prefs.edgeSide) { set { prefs.edgeSide = it } }
    Setting("Высота", Places, prefs.edgePlace, opened, { set { prefs.edgePlace = it } })
    Setting("Как видна", Sights, prefs.edgeLook, opened, { set { prefs.edgeLook = it } })
    Toggle("Без дела", Rests, prefs.edgeRests) { set { prefs.edgeRests = it } }
    if (prefs.edgeRests) Note("Через минуту тускнеет, через 5 уходит за край. Чтобы вернуть, потяни от края там же", Modifier.padding(horizontal = Edge))
    Note("В играх, в видео на весь экран и когда телефон лежит набок, волна прячется", Modifier.padding(horizontal = Edge, vertical = 8.dp))
    LinkButton("Выключить волну", { set { prefs.edge = false } }, Modifier.padding(start = Edge, bottom = 24.dp))
}

@Composable
private fun VoicePage(go: (Screen) -> Unit) = Page("Голос", go) {
    val context = LocalContext.current
    val prefs = context.nortex.prefs
    val cues = remember { Cues(context) }
    val opened = remember { mutableStateOf<String?>(null) }
    val width = if (LocalConfiguration.current.screenWidthDp < 380) 132.dp else 168.dp

    Main("Пауза в конце вопроса", Pauses, prefs.pause, { prefs.pause = it }) { pause, color -> Drawing(pauseSketch(pause), color, width = width) }
    Setting("Сигнал", Signals, prefs.feedback, opened, { prefs.feedback = it; cues.listening(it) })
    Setting("На каком языке говоришь", Languages, prefs.speechLang, opened, { prefs.speechLang = it })
    Toggle("Начинать", Starts, prefs.start) { prefs.start = it }
    Toggle("Кто распознаёт речь", Hearing, prefs.ears) { prefs.ears = it }
    Heading("Команды", Modifier.padding(start = Edge, end = Edge, top = 24.dp))
    Note("«Открой ютуб», «громче», «таймер на 10 минут»: выполняю сразу, без ожидания ответа", Modifier.padding(horizontal = Edge))
}

@Composable
private fun AnswerPage(go: (Screen) -> Unit) = Page("Ответ", go) {
    val prefs = LocalContext.current.nortex.prefs
    val uri = LocalUriHandler.current
    val focus = LocalFocusManager.current
    val opened = remember { mutableStateOf<String?>(null) }

    Main("Длина", Lengths, prefs.length, { prefs.length = it }) { length, color -> Drawing(lengthSketch(length, 80), color) }
    Toggle("Фото", WithPhotos, prefs.photos) { prefs.photos = it }
    Setting(
        "Поиск в интернете", Searches, prefs.search, opened, { prefs.search = it },
        note = if (prefs.exaKey.isEmpty() && prefs.search != Search.Never) "Сейчас не работает: нужен ключ Exa" else null
    )

    val city = rememberCityForm()
    Column(Modifier.padding(horizontal = Edge, vertical = 16.dp)) {
        Text("Город")
        AboveKeyboard(KEYBOARD_MS, city.note) {
            Field(
                city.city, { city.city = it }, "Напиши свой город", Modifier.padding(top = 8.dp), error = city.problem, onDone = { focus.clearFocus() },
                note = city.note ?: if (city.city.isBlank()) "Нужен для погоды, цен и новостей рядом" else "Ищу страну…"
            )
        }
    }

    val choice = prefs.currencyChoice
    val byCity = prefs.currency.takeIf { choice.isEmpty() && it.isNotEmpty() }
    val currencies = remember(choice) {
        listOf(Variant("", "По городу")) + (Money.COMMON + choice).filter { it.isNotEmpty() }.distinct()
            .map { Variant(it, Money.name(it).replaceFirstChar(Char::uppercase)) }
    }
    Setting(
        "Валюта цен", currencies, choice, opened, { prefs.currencyChoice = it },
        value = currencies.of(choice).name + byCity?.let { ", ${Money.name(it)}" }.orEmpty(),
        note = if (prefs.currency.isEmpty()) "Укажи город, и цены будут в твоей валюте" else "Рядом с ценой оставляю исходную"
    )
    LinkButton("Курсы: exchangerate-api.com", { runCatching { uri.openUri("https://www.exchangerate-api.com") } }, Modifier.padding(horizontal = Edge))
    Toggle("За сколько пришёл ответ", Timings, prefs.showTiming) { prefs.showTiming = it }
}

@Composable
private fun ViewPage(go: (Screen) -> Unit) = Page("Вид", go) {
    val app = LocalContext.current.nortex
    val prefs = app.prefs
    val opened = remember { mutableStateOf<String?>(null) }

    Main("Тема", Looks, prefs.look, app::applyLook) { look, color -> Drawing(lookSketch(look), color) }
    Setting("Размер текста", Sizes, prefs.textSize, opened, { prefs.textSize = it }) { size, color ->
        // Образец показывает размер, который будет, поэтому нынешний из него вычитаем.
        Text("Аа", Modifier.clearAndSetSemantics {}, color = color, fontSize = (22 * size.scale / prefs.textSize.scale).sp)
    }
}

@Composable
private fun DataPage(go: (Screen) -> Unit) = Page("Данные", go) {
    val app = LocalContext.current.nortex
    val uri = LocalUriHandler.current
    val prefs = app.prefs
    val gap = Modifier.padding(horizontal = Edge)
    val opened = remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    /** Срок короче прежнего стёр бы часть разговоров: сначала спрашиваем. */
    var doomed by remember { mutableStateOf<Pair<Keep, Int>?>(null) }
    fun set(keep: Keep) {
        doomed = null
        prefs.keep = keep
        scope.launch { app.ask.tidy() }
    }
    Setting("Хранить разговоры", Keeps, prefs.keep, opened, { keep ->
        scope.launch {
            val n = withContext(Dispatchers.IO) { app.history.wouldGo(System.currentTimeMillis(), keep) }
            if (n == 0) set(keep) else doomed = keep to n
        }
    })
    doomed?.let { (keep, n) ->
        var here by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { here = true }
        Column(Modifier.reveal(here).then(gap).padding(bottom = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text("«${Keeps.of(keep).name}»: сотру ${talks(n)}. Вернуть их будет нельзя")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LinkButton("Отмена", { doomed = null })
                MaterialTheme(MaterialTheme.colorScheme.run { copy(primary = error) }) { LinkButton("Да, стереть", { set(keep) }) }
            }
        }
    }
    if (prefs.keep != Keep.Never) LinkButton("Открыть историю", { go(Screen.History) }, gap.padding(bottom = 16.dp))
    Heading("На этом телефоне", gap)
    Fact("Ключи", "зашифрованы")
    Fact("Настройки", "пока не сотрёшь")
    Fact("Разговоры и твои фото", when (prefs.keep) { Keep.Never -> "5 минут"; Keep.Week -> "неделю"; Keep.Month -> "месяц"; Keep.Year -> "год" })
    Fact("Список приложений", "никуда не уходит")
    Heading("Уходит в интернет", gap.padding(top = 24.dp))
    Fact("Вопросы, голос, фото, выделенный текст, город", "Google")
    if (prefs.groqKey.isNotEmpty()) Fact("Они же, когда Gemini не ответил", "Groq")
    Fact("Поиск", "Exa")
    Fact("Фото к ответу", "Openverse, Exa и сайты с фото")
    Fact("Погода и город", "Open-Meteo")
    Fact("Курсы валют", "ExchangeRate-API")
    Fact("Проверка обновлений", "GitHub")
    Small(
        "Google хранит разговор сутки, чтобы отвечать на уточнения, и до 55 дней, чтобы искать нарушения. Отсюда это не стереть. " +
            "Google и Exa могут использовать присланное, чтобы улучшать свои продукты: личное не отправляй", gap.padding(top = 4.dp)
    )
    Small("Приложение сделано с помощью Openverse, но проект Openverse его не проверял и не одобрял", gap.padding(top = 8.dp))
    LinkButton("Подробнее о данных", { runCatching { uri.openUri(Updates.PRIVACY) } }, gap)
    Heading("Очистить всё", gap.padding(top = 32.dp))
    Note("Сотру ключи, все разговоры с фото и настройки. Вернуть их будет нельзя", gap)
    FlowRow(gap, Arrangement.spacedBy(20.dp)) {
        Confirm("Очистить", "Да, стереть всё") { app.forgetAll(); go(Screen.Setup) }
    }
}

@Composable
private fun UpdatePage(go: (Screen) -> Unit) = Page("Обновление", go) {
    val app = LocalContext.current.nortex
    val prefs = app.prefs
    val updates = app.updates
    val uri = LocalUriHandler.current
    val gap = Modifier.padding(horizontal = Edge)
    LifecycleResumeEffect(Unit) {
        updates.resumed()
        onPauseOrDispose {}
    }
    val found = updates.found
    val state = updates.state
    Column(gap.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (found == null) {
            Heading("Версия ${BuildConfig.VERSION_NAME}")
            Note(
                when (state) {
                    Updates.State.Checking -> "Проверяю…"
                    Updates.State.Latest -> "Это последняя версия"
                    else -> "Новые версии выходят на GitHub"
                }
            )
        } else {
            Heading("Вышла версия ${found.version}")
            Note("Сейчас стоит ${BuildConfig.VERSION_NAME}. Ключи, настройки и история останутся")
        }
        updates.problem?.let { Text(it.glued(), Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium.full) }
        if (state is Updates.State.Ready && updates.needsAccess) Text(
            "Файл скачан и проверен. Телефон просит разрешение ставить приложения из Nortex Ask, это нужно один раз".glued(), Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium.full
        )
    }
    if (state is Updates.State.Loading) {
        val c = MaterialTheme.colorScheme
        Canvas(gap.padding(top = 20.dp, bottom = 8.dp).fillMaxWidth().height(6.dp).semantics { contentDescription = "Скачано ${(state.part * 100).toInt()}%" }) {
            val r = size.height / 2
            fun line(color: Color, part: Float) = drawLine(color, Offset(r, r), Offset(r + (size.width - 2 * r) * part, r), size.height, StrokeCap.Round)
            line(c.secondaryContainer, 1f)
            line(c.primary, state.part)
        }
    }
    FlowRow(gap.padding(top = 12.dp), Arrangement.spacedBy(20.dp)) {
        when (state) {
            is Updates.State.Found -> {
                val size = if (state.release.size > 0) ", ${String.format(java.util.Locale("ru"), "%.1f", state.release.size / 1e6)}\u00A0МБ" else ""
                SoftButton("Скачать и установить$size", updates::download)
            }
            is Updates.State.Loading -> LinkButton("Отмена", updates::cancel)
            is Updates.State.Ready -> SoftButton(if (updates.needsAccess) "Разрешить" else "Установить", if (updates.needsAccess) updates::askAccess else updates::install)
            else -> SoftButton("Проверить", { updates.check() }, enabled = state != Updates.State.Checking)
        }
        if (state is Updates.State.Found && prefs.updateSkip != state.release.version) LinkButton("Не напоминать о ней", { prefs.updateSkip = state.release.version })
    }
    if (found != null && found.notes.isNotEmpty()) {
        Heading("Что нового", gap.padding(top = 28.dp, bottom = 4.dp))
        Markdown(found.notes, emptyMap(), gap)
    }
    Column(Modifier.padding(top = 20.dp)) { Toggle("Проверять", Checks, prefs.updateCheck) { prefs.updateCheck = it } }
    LinkButton("Все версии на GitHub", { runCatching { uri.openUri(Updates.PAGE) } }, gap.padding(bottom = 16.dp))
}

/** Человек видит всё, что уйдёт, до отправки. Само приложение никуда ничего не шлёт. */
@Composable
private fun ReportPage(go: (Screen) -> Unit) = Page("Сообщить о проблеме", go) {
    val context = LocalContext.current
    val report = context.nortex.report
    val uri = LocalUriHandler.current
    val gap = Modifier.padding(horizontal = Edge)
    val text = remember { report.text() }
    Note("Добавлю к твоему рассказу то, что ниже. Вопросов, ответов, ключей и города здесь нет", gap)
    Text(
        text, gap.padding(vertical = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
        style = MaterialTheme.typography.bodySmall
    )
    FlowRow(gap, Arrangement.spacedBy(20.dp)) {
        SoftButton("Отправить", { report.send(context) })
        LinkButton("Написать на GitHub", { runCatching { uri.openUri(report.link().toString()) } })
    }
    Small("«Отправить» откроет Телеграм, почту или другое приложение на выбор. На GitHub нужен аккаунт, и сообщение увидят все", gap.padding(top = 8.dp, bottom = 16.dp))
}

/* Общее для всех разделов */

val Swell = 9.dp

/** Длинное название раздела на узком экране с крупным шрифтом ужимается, а не обрезается. */
val TitleSize = TextAutoSize.StepBased(18.sp, 34.sp, 1.sp)

/** Столько выезжает клавиатура. */
private const val KEYBOARD_MS = 300

/** Короткие слова не остаются в конце строки. */
private fun String.glued() = replace(Regex("(?<![\\p{L}\\p{N}])(\\p{L}{1,2}) "), "$1\u00A0")

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium.full)

@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Text(
    text.glued(), modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium.full.copy(lineBreak = LineBreak.Heading)
)

@Composable
private fun Small(text: String, modifier: Modifier = Modifier) =
    Text(text.glued(), modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall.full)

/** Экран с волной внизу. Содержимое прокручивается под гребень и не прячется под сплошной водой. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Page(
    title: String, go: (Screen) -> Unit, back: Screen = Screen.Settings, aside: String? = null,
    scroll: ScrollState = remember { ScrollState(0) }, onNoKey: () -> Unit = { go(Screen.Keys) }, content: @Composable ColumnScope.() -> Unit,
) {
    val typing = WindowInsets.isImeVisible
    val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    NavBarOn(sea = !typing)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground, contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (!typing) AskBar(onNoKey)
        }
    ) { room ->
        Box(
            Modifier.fillMaxSize().semantics { paneTitle = title }.then(sides).statusBarsPadding().imePadding()
                .padding(bottom = (room.calculateBottomPadding() - crestRoom(Swell)).coerceAtLeast(0.dp)).verticalScroll(scroll),
            Alignment.TopCenter
        ) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(bottom = crestRoom(Swell))) {
                BackButton({ go(back) }, Modifier.padding(start = 12.dp, top = 4.dp))
                Ends(
                    { Text(title, Modifier.semantics { heading() }, maxLines = 1, softWrap = false, autoSize = TitleSize, style = MaterialTheme.typography.headlineLarge.full) },
                    { if (aside != null) Note(aside) }, Modifier.padding(start = Edge, end = Edge, bottom = if (aside != null) 4.dp else 16.dp)
                )
                ProvideTextStyle(LocalTextStyle.current.full) { content() }
            }
        }
    }
}

/** Нижняя волна с кнопкой «Спросить», одна на все экраны, кроме главного. */
@Composable
fun AskBar(onNoKey: () -> Unit) {
    val context = LocalContext.current
    Box(
        Modifier.sea(Swell, rememberSway()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(top = crestRoom(Swell), bottom = 4.dp)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets(bottom = 24.dp)).only(WindowInsetsSides.Bottom))
    ) {
        if (context.nortex.prefs.geminiKey.isNotEmpty()) SeaAction("Спросить", R.drawable.ic_mic, { context.ask() }, disc = 48.dp, iconSize = 24.dp)
        else SeaAction("Сначала ключ Gemini", R.drawable.ic_mic, onNoKey, disc = 48.dp, iconSize = 24.dp, filled = false)
    }
}

private fun Context.ask() = startActivity(Intent(this, AskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** [left] слева, [right] справа на той же строке. Вместе не помещаются: правое уходит под левое. */
@Composable
fun Ends(left: @Composable () -> Unit, right: @Composable () -> Unit, modifier: Modifier = Modifier) = Layout({ left(); right() }, modifier) { parts, room ->
    val loose = room.copy(minWidth = 0, minHeight = 0)
    val a = parts[0].measure(loose)
    val b = parts.getOrNull(1)?.measure(loose)
    val beside = b == null || a.width + 16.dp.roundToPx() + b.width <= room.maxWidth
    val drop = if (b == null) 0 else if (beside) a[FirstBaseline] - b[FirstBaseline] else a.height
    val top = max(0, -drop)
    layout(room.maxWidth, max(top + a.height, top + drop + (b?.height ?: 0))) {
        a.place(0, top)
        b?.place(if (beside) room.maxWidth - b.width else 0, top + drop)
    }
}

/** Раздел в списке: название, текущие значения словами и рисунком. */
@Composable
private fun Entry(title: String, state: String, onClick: () -> Unit, picture: (@Composable () -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = Edge, vertical = 13.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium.full)
        Note(state)
    }
    if (picture != null) Box(Modifier.width(68.dp).clearAndSetSemantics {}, Alignment.CenterEnd) { picture() }
}

@Composable
private fun Marks(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { content() }

/** Главная настройка раздела: все варианты сразу на виду, под названием пояснение к выбранному. */
@Composable
private fun <T> Main(name: String, variants: List<Variant<T>>, chosen: T, onChoose: (T) -> Unit, picture: @Composable (T, Color) -> Unit) {
    Column(Modifier.padding(horizontal = Edge)) {
        Heading(name)
        About(variants, chosen)
    }
    Choices(variants, chosen, onChoose, Modifier.padding(vertical = 12.dp), picture)
}

/** Настройка строкой, варианты раскрываются под ней. [opened] одна на раздел: открылась новая, прежняя закрылась. */
@Composable
private fun <T> Setting(
    name: String, variants: List<Variant<T>>, chosen: T, opened: MutableState<String?>, onChoose: (T) -> Unit,
    value: String = variants.of(chosen).name, note: String? = null, picture: @Composable (T, Color) -> Unit = { _, _ -> },
) {
    val open = opened.value == name
    val enter = expandVertically(tween(OPENING)) + fadeIn(tween(OPENING))
    val exit = shrinkVertically(tween(OPENING)) + fadeOut(tween(OPENING))
    Column(Modifier.reveal(open)) {
        Line(
            name, value, if (open) "свернуть" else "показать варианты", { opened.value = if (open) null else name },
            Modifier.semantics { stateDescription = if (open) "раскрыто" else "свёрнуто" }
        ) {
            if (note != null) Note(note)
            AnimatedVisibility(open, enter = enter, exit = exit) { About(variants, chosen) }
        }
        AnimatedVisibility(open, enter = enter, exit = exit) { Choices(variants, chosen, onChoose, Modifier.padding(bottom = 12.dp), picture) }
    }
}

/** Настройка из двух значений: нажатие сразу меняет одно на другое. */
@Composable
private fun <T> Toggle(name: String, variants: List<Variant<T>>, chosen: T, onChoose: (T) -> Unit) {
    val now = variants.of(chosen)
    val next = variants.first { it !== now }
    Box(Modifier.reveal(chosen)) {
        Line(
            name, now.name, "выбрать «${next.name}»", { onChoose(next.value) },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }.animateContentSize(tween(OPENING))
        ) { now.about?.let { Note(it) } }
    }
}

@Composable
private fun Line(name: String, value: String, action: String, onClick: () -> Unit, modifier: Modifier, below: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(onClickLabel = action, role = Role.Button, onClick = onClick).then(modifier).padding(horizontal = Edge, vertical = 16.dp)
) {
    Ends({ Text(name) }, { Text(value, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium) })
    below()
}

/** Пояснение к выбранному. Место держит самое длинное, чтобы список под ним не прыгал. */
@Composable
private fun <T> About(variants: List<Variant<T>>, chosen: T) = Box {
    variants.forEach { v ->
        val alpha by animateFloatAsState(if (v.value == chosen) 1f else 0f, tween(180), label = "about")
        if (v.about != null) Note(v.about, Modifier.graphicsLayer { this.alpha = alpha }.then(if (v.value == chosen) Modifier else Modifier.clearAndSetSemantics {}))
    }
}

@Composable
private fun <T> Choices(variants: List<Variant<T>>, chosen: T, onChoose: (T) -> Unit, modifier: Modifier, picture: @Composable (T, Color) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier.padding(horizontal = 12.dp).selectableGroup()) {
        variants.forEach { v ->
            val on = v.value == chosen
            val plate by animateColorAsState(c.secondaryContainer.copy(alpha = if (on) 1f else 0f), tween(180), label = "plate")
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(plate)
                    .selectable(on, role = Role.RadioButton) { onChoose(v.value) }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    v.name, Modifier.weight(1f).padding(end = 8.dp), if (on) c.onSecondaryContainer else c.onBackground,
                    fontWeight = if (on) FontWeight.SemiBold else null
                )
                picture(v.value, if (on) c.onSecondaryContainer else MaterialTheme.sea.ring)
            }
        }
    }
}

private const val OPENING = 220

/** Строка выросла, а низ экрана занят волной: доматываем, чтобы новое было видно целиком. */
@Composable
private fun Modifier.reveal(key: Any?): Modifier {
    val view = remember { BringIntoViewRequester() }
    val seen = remember { mutableStateOf(key) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val crest = with(LocalDensity.current) { crestRoom(Swell).toPx() }
    LaunchedEffect(key) {
        if (key == seen.value) return@LaunchedEffect
        seen.value = key
        delay(OPENING + 50L)
        view.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + crest))
    }
    return bringIntoViewRequester(view).onSizeChanged { size = it }
}

/** Ключ или доступ: название, готово ли, зачем нужен и что сделать. */
@Composable
private fun Block(
    name: String, state: String, done: Boolean, about: String, optional: Boolean = false, content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxWidth().padding(start = Edge, end = Edge, bottom = 32.dp)) {
    Ends({ Heading(name) }, {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                state, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                if (done || optional) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                fontWeight = if (done || optional) null else FontWeight.Medium, style = MaterialTheme.typography.bodyMedium.full
            )
            Mark(done, Modifier.clearAndSetSemantics {}, optional = optional)
        }
    })
    Note(about)
    content()
}

@Composable
private fun AccessBlock(
    name: String, access: Access, yes: String, no: String, action: String, about: String, optional: Boolean = false, hint: String? = null,
    /** Подсказка появилась, а кнопка больше ничего не сделает. */
    byHand: Boolean = false,
) = Block(name, if (access.done) yes else no, access.done, about, optional) {
    if (!access.done) {
        (access.note ?: hint)?.let { Text(it.glued(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium.full) }
        if (!byHand || access.note == null) SoftButton(action, access::request, Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun Fact(name: String, value: String) = Ends(
    { Text(name) }, { Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant) },
    Modifier.fillMaxWidth().padding(horizontal = Edge, vertical = 6.dp).semantics(mergeDescendants = true) {}
)

/** Стирает со второго нажатия. «Отмена» встаёт на место первой кнопки: быстрое двойное нажатие ничего не сотрёт. */
@Composable
fun Confirm(label: String, sure: String, onSure: () -> Unit) {
    var asked by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    LinkButton(if (asked) "Отмена" else label, { asked = !asked; if (asked) view.say("Точно? $sure") })
    if (asked) MaterialTheme(c.copy(primary = c.error)) { LinkButton(sure, { asked = false; onSure() }) }
}
