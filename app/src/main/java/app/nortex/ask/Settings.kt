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
import java.time.format.TextStyle
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Вариант настройки. [about] объясняет его, [brief] стоит в списке разделов среди других значений. */
private class Variant<T>(val value: T, val name: String, val about: String? = null, val brief: String = name.replaceFirstChar(Char::lowercase))

private fun <T> List<Variant<T>>.of(value: T) = find { it.value == value } ?: first()

private val Pauses get() = listOf(
    Variant(Pause.Fast, tr("Быстро", "Fast"), tr("Отправляю почти сразу, через секунду тишины", "Sends almost at once, after a second of silence")),
    Variant(Pause.Smart, tr("Умно", "Smart"), tr("Жду две секунды, а если фраза явно не закончена, то четыре", "Waits two seconds, or four if the phrase is clearly unfinished")),
    Variant(Pause.Long, tr("Долго", "Slow"), tr("Жду четыре-пять секунд, можно спокойно думать посреди фразы", "Waits four to five seconds, so you can think mid-sentence")),
    Variant(Pause.Manual, tr("По кнопке", "By button"), tr("Слушаю до кнопки на карточке, но не дольше двух минут", "Listens until you tap the button, up to two minutes")),
)
private val Signals get() = listOf(
    Variant(Feedback.SoundAndVibration, tr("Вибрация и звук", "Vibration and sound"), tr("В беззвучном режиме звука нет", "No sound in silent mode")),
    Variant(Feedback.Vibration, tr("Только вибрация", "Vibration only"), tr("Телефон коротко дрогнет, когда пора говорить", "A short buzz when it's time to speak")),
    Variant(Feedback.None, tr("Ничего", "Nothing"), tr("Когда пора говорить, видно только на карточке", "Only the card shows when it's time to speak"), tr("без сигнала", "no signal")),
)
private val Languages = listOf(
    Variant("ru-RU", "Русский"), Variant("ro-RO", "Română"), Variant("uk-UA", "Українська"), Variant("en-US", "English", brief = "English"),
)
private val Starts get() = listOf(Variant(Start.Voice, tr("С микрофона", "With the mic")), Variant(Start.Keyboard, tr("С клавиатуры", "With the keyboard")))
private val Hearing get() = listOf(
    Variant(Ears.Auto, "Google", tr("Текст виден, пока говоришь", "Text appears as you speak"), "Google"),
    Variant(
        Ears.Gemini, "Gemini", tr("Без звукового сигнала Google, но текст появляется только на паузах. Хватает примерно на 100 вопросов в день. ", "No Google beep, but text appears only when you pause. Enough for about 100 questions a day. ") +
            tr("Запись голоса уходит в Google, на бесплатном тарифе он может использовать её для улучшения своих продуктов", "The recording goes to Google, which may use it to improve its products on the free tier"), "Gemini"
    ),
)
private val Lengths get() = listOf(
    Variant(Length.Short, tr("Коротко", "Short"), tr("Только прямой ответ, одно-два предложения", "Just the direct answer, one or two sentences")),
    Variant(Length.Normal, tr("Обычно", "Normal"), tr("Прямой ответ и короткий разбор", "A direct answer and a short explanation")),
    Variant(Length.Long, tr("Подробно", "Detailed"), tr("Развёрнутый разбор, ждать дольше", "A full explanation, takes longer")),
)
private val WithPhotos get() = listOf(Variant(true, tr("Да", "Yes"), brief = tr("с фото", "with photos")), Variant(false, tr("Нет", "No"), brief = tr("без фото", "no photos")))
private val Searches get() = listOf(
    Variant(Search.Auto, tr("Когда нужно", "When needed"), tr("Ищу, если вопрос про свежее или есть сомнения", "Searches if the question is about something recent or the answer is uncertain"), tr("поиск когда нужно", "search when needed")),
    Variant(Search.Always, tr("Всегда", "Always"), tr("Каждый вопрос тратит поиск Exa, и ответ приходит чуть позже", "Every question uses an Exa search, and answers take a bit longer"), tr("поиск всегда", "always search")),
    Variant(Search.Never, tr("Никогда", "Never"), tr("Отвечаю по памяти, свежего не знаю", "Answers from memory, knows nothing recent"), tr("без поиска", "no search")),
)
private val Timings get() = listOf(Variant(true, tr("Показывать", "Show"), tr("Нажми на время в карточке, чтобы увидеть шаги", "Tap the time on the card to see the steps")), Variant(false, tr("Не показывать", "Hide")))
private val Sides get() = listOf(Variant(EdgeSide.Right, tr("Справа", "Right")), Variant(EdgeSide.Left, tr("Слева", "Left")))
private val Places get() = listOf(
    Variant(EdgePlace.High, tr("Выше", "Higher"), tr("Здесь меньше спорит с жестом «Назад»", "Clashes less with the Back gesture here")), Variant(EdgePlace.Middle, tr("Посередине", "Middle"), tr("Удобно большому пальцу", "Easy to reach with your thumb")),
    Variant(EdgePlace.Low, tr("Ниже", "Lower"), tr("На Xiaomi здесь обычно срабатывает «Назад»", "On Xiaomi, Back usually fires here")),
)
private val Sights get() = listOf(Variant(EdgeLook.Bright, tr("Ярко", "Bright")), Variant(EdgeLook.Faint, tr("Едва видна", "Barely visible")), Variant(EdgeLook.Hidden, tr("Не видна", "Invisible"), tr("Жест работает, полоски не видно", "The gesture works, the strip is hidden")))
private val Rests get() = listOf(Variant(true, tr("Прячется", "Hides")), Variant(false, tr("Всегда видна", "Always visible")))
private val Looks get() = listOf(Variant(Look.System, tr("Как в телефоне", "Same as phone")), Variant(Look.Light, tr("Светлая", "Light")), Variant(Look.Dark, tr("Тёмная", "Dark")))
private val Sizes get() = listOf(Variant(TextSize.Small, tr("Мелкий", "Small")), Variant(TextSize.Normal, tr("Обычный", "Normal")), Variant(TextSize.Large, tr("Крупный", "Large")))

/** Языки подписаны на самих себе: выбравший чужой по ошибке найдёт дорогу назад. */
private val Tongues get() = listOf(Variant(Tongue.System, tr("Как в телефоне", "Same as phone")), Variant(Tongue.Russian, "Русский"), Variant(Tongue.English, "English", brief = "English"))

private val Keeps get() = listOf(
    Variant(Keep.Never, tr("Не хранить", "Don't keep"), tr("Разговор можно продолжить пять минут, потом он стирается вместе с фото", "You can continue a chat for five minutes, then it's erased with its photos")),
    Variant(Keep.Week, tr("Неделю", "A week"), tr("Старше недели стираются сами вместе с фото", "Older than a week are erased with their photos")),
    Variant(Keep.Month, tr("Месяц", "A month"), tr("Старше месяца стираются сами вместе с фото", "Older than a month are erased with their photos")),
    Variant(Keep.Year, tr("Год", "A year"), tr("Старше года стираются сами вместе с фото", "Older than a year are erased with their photos")),
)
private val Checks get() = listOf(Variant(true, tr("Раз в день", "Once a day"), tr("Спрашиваю GitHub, нет ли новой версии. О тебе ничего не отправляю", "Asks GitHub whether there's a new version. Sends nothing about you")), Variant(false, tr("Только по кнопке", "Only when I tap")))

private const val FREE_SEARCHES = 2500
private val Months = "январе феврале марте апреле мае июне июле августе сентябре октябре ноябре декабре".split(" ")
private val month get() = LocalDate.now().let { if (Lang.en) "in " + it.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) else "в " + Months[it.monthValue - 1] }

/** «Цены в …» */
private val PricesIn = mapOf(
    "MDL" to "леях", "RON" to "румынских леях", "UAH" to "гривнах", "EUR" to "евро", "USD" to "долларах", "RUB" to "рублях",
    "PLN" to "злотых", "KZT" to "тенге", "BYN" to "белорусских рублях", "GEL" to "лари", "TRY" to "лирах", "GBP" to "фунтах",
)

private fun searchWord(n: Int) = when {
    n % 100 in 11..14 -> "поисков"
    n % 10 == 1 -> tr("поиск", "search")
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

    Page(tr("Настройки", "Settings"), go, Screen.Home, aside = tr("Версия ${BuildConfig.VERSION_NAME}", "Version ${BuildConfig.VERSION_NAME}"), scroll = rememberScrollState()) {
        val spent = if (exa) tr(", ${prefs.searches}\u00A0из $FREE_SEARCHES поисков $month", ", ${prefs.searches}\u00A0of $FREE_SEARCHES searches used $month") else ""
        Entry(
            tr("Ключи", "Keys"), when {
                gemini && exa -> tr("Gemini и Exa готовы", "Gemini and Exa are ready")
                gemini -> tr("Gemini готов, нет ключа Exa", "Gemini is ready, no Exa key")
                exa -> tr("Нужен ключ Gemini, Exa готов", "Gemini key needed, Exa is ready")
                else -> tr("Нужен ключ Gemini, ключа Exa тоже нет", "Gemini key needed, no Exa key either")
            } + (if (groq) tr(", есть запасной Groq", ", Groq as backup") else "") + spent, { go(Screen.Keys) }
        ) { Marks { Mark(gemini); Mark(exa); Mark(groq, optional = true) } }
        Entry(
            tr("Вызов", "Launch"), when {
                tile && mic -> tr("Кнопка в шторке и микрофон готовы", "Tile and microphone are ready")
                mic -> tr("Нет кнопки в шторке, микрофон готов", "No tile, microphone is ready")
                tile -> tr("Нет доступа к микрофону, кнопка в шторке готова", "No microphone access, tile is ready")
                else -> tr("Нет кнопки в шторке и доступа к микрофону", "No tile and no microphone access")
            } + if (helper) tr(", помощник выбран", ", set as assistant") else tr(", помощник не выбран", ", not set as assistant"), { go(Screen.Call) }
        ) { Marks { Mark(tile); Mark(mic); Mark(helper, optional = true) } }
        Entry(
            tr("Голос", "Voice"), listOf(
                Pauses.of(prefs.pause).name, Signals.of(prefs.feedback).brief, Languages.of(prefs.speechLang).brief,
                Starts.of(prefs.start).brief, Hearing.of(prefs.ears).brief
            ).joinToString(), { go(Screen.Voice) }
        ) { Drawing(pauseBadge(prefs.pause), MaterialTheme.colorScheme.primary) }
        Entry(
            tr("Ответ", "Answer"), listOfNotNull(
                Lengths.of(prefs.length).name, WithPhotos.of(prefs.photos).brief, Searches.of(prefs.search).brief,
                prefs.city.ifEmpty { tr("город не указан", "no city set") }, prefs.currency.ifEmpty { null }?.let { tr("цены в ${PricesIn[it] ?: it}", "prices in $it") }
            ).joinToString(), { go(Screen.Answer) }
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Drawing(lengthSketch(prefs.length, 32), MaterialTheme.colorScheme.primary)
                if (prefs.photos) PhotoBadge()
            }
        }
        Entry(tr("Вид", "Look"), tr("Тема ${Looks.of(prefs.look).brief}, ${Sizes.of(prefs.textSize).brief} текст", "Theme: ${Looks.of(prefs.look).brief}, ${Sizes.of(prefs.textSize).brief} text"), { go(Screen.View) }) {
            Drawing(lookSketch(prefs.look), MaterialTheme.colorScheme.primary)
        }
        Entry(tr("Данные", "Data"), (if (prefs.keep == Keep.Never) tr("История не хранится", "History isn't kept") else tr("История за ${Keeps.of(prefs.keep).brief}", "History kept for ${Keeps.of(prefs.keep).brief}")) + tr(", что уходит в интернет, очистка", ", what goes online, erasing"), { go(Screen.Data) })
        val updates = LocalContext.current.nortex.updates
        Entry(tr("Обновление", "Update"), updates.found?.let { tr("Вышла версия ${it.version}", "Version ${it.version} is out") } ?: if (updates.state == Updates.State.Latest) tr("Установлена последняя версия", "You have the latest version") else tr("Проверить, нет ли новой версии", "Check for a new version"), { go(Screen.Update) })
        Entry(tr("Сообщить о проблеме", "Report a problem"), tr("Соберу всё нужное, тебе останется рассказать, что случилось", "I'll collect the details, you just say what happened"), { go(Screen.Report) })
    }
}

@Composable
fun SectionScreen(screen: Screen, go: (Screen) -> Unit) = when (screen) {
    Screen.Keys -> KeysPage(go)
    Screen.Call -> CallPage(go)
    Screen.Helper -> CallPage(go, toHelper = true)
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
    Page(tr("Ключи", "Keys"), go, onNoKey = typeInto(field)) {
        val gemini = rememberGeminiForm()
        Block("Gemini", if (gemini.saved) tr("готов", "ready") else tr("нужен ключ", "key needed"), gemini.saved, tr("Нейросеть, которая отвечает. Ключ бесплатный, карта не нужна", "The AI that answers. The key is free, no card needed")) {
            KeyEditor(gemini, prefs.geminiKey, tr("Вставь ключ Gemini", "Paste the Gemini key"), field)
            Small(tr("Google может использовать вопросы и фото, чтобы улучшать свои продукты: личное не отправляй", "Google may use your questions and photos to improve its products, so don't send anything private"), Modifier.padding(top = 8.dp))
        }
        val exa = rememberExaForm()
        Block(
            "Exa", if (exa.saved) tr("готов", "ready") else tr("нет ключа", "no key"), exa.saved, tr("Поиск по интернету: новости, цены, свежие факты. ", "Web search: news, prices, fresh facts. ") +
                tr("Без него ответы идут из памяти нейросети, работают только Википедия, погода, курсы и фото", "Without it, answers come from the AI's memory; only Wikipedia, weather, exchange rates and photos work")
        ) {
            KeyEditor(exa, prefs.exaKey, tr("Вставь ключ Exa", "Paste the Exa key"), remember { FocusRequester() })
            if (exa.saved) Spent(prefs.searches)
        }
        val groq = rememberGroqForm()
        val here = remember { BringIntoViewRequester() }
        if (spare) LaunchedEffect(Unit) { delay(350); here.bringIntoView() }
        Column(Modifier.bringIntoViewRequester(here)) { Block(
            "Groq", if (groq.saved) tr("готов", "ready") else tr("по желанию", "optional"), groq.saved, tr("Запасная нейросеть. Отвечает, когда Gemini перегружен или его лимит на сегодня кончился. ", "Backup AI. Answers when Gemini is overloaded or out of its daily limit. ") +
                tr("Ключ бесплатный, хватает примерно на 100 вопросов в день", "The key is free, enough for about 100 questions a day"), optional = true
        ) {
            KeyEditor(groq, prefs.groqKey, tr("Вставь ключ Groq", "Paste the Groq key"), remember { FocusRequester() })
            Small(tr("Тогда вопрос и фото уходят в Groq, это компания в США. Она пишет, что вопросы не хранит, кроме разбора сбоев и нарушений", "The question and photo then go to Groq, a US company. It says it doesn't store questions except to investigate failures and abuse"), Modifier.padding(top = 8.dp))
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
                LinkButton(tr("Заменить", "Replace"), { form.type(""); edit() })
                Confirm(tr("Удалить ключ", "Delete key"), tr("Да, удалить", "Yes, delete"), form::delete)
            } else {
                SoftButton(if (form.busy) tr("Проверяю…", "Checking…") else tr("Проверить и сохранить", "Check and save"), { form.submit() }, enabled = form.canSubmit)
                LinkButton(tr("Получить ключ", "Get a key"), { runCatching { uri.openUri(form.link) } })
                if (saved.isNotEmpty()) LinkButton(tr("Оставить прежний", "Keep the old one"), { form.type(saved); focus.clearFocus() })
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
    Text(tr("$count ${searchWord(count)} $month, бесплатно до $FREE_SEARCHES", "$count ${if (count == 1) "search" else "searches"} $month, free up to $FREE_SEARCHES").glued(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium.full)
    Canvas(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(4.dp)) {
        val r = size.height / 2
        fun line(color: Color, part: Float) = drawLine(color, Offset(r, r), Offset(r + (size.width - 2 * r) * part, r), size.height, StrokeCap.Round)
        line(c.secondaryContainer, 1f)
        if (count > 0) line(c.primary, (count.toFloat() / FREE_SEARCHES).coerceAtMost(1f))
    }
    Small(tr("Считаю сам, только на этом телефоне", "Counted by the app, on this phone only"))
}

@Composable
private fun CallPage(go: (Screen) -> Unit, toHelper: Boolean = false) = Page(tr("Вызов", "Launch"), go) {
    val tile = rememberTile()
    AccessBlock(
        tr("Кнопка в шторке", "Quick settings tile"), tile, tr("готова", "ready"), tr("не добавлена", "not added"), tr("Добавить кнопку", "Add tile"),
        if (tile.done) tr("Опусти шторку, нажми «Спросить» и говори", "Pull down quick settings, tap “Ask” and speak") else tr("Чтобы спрашивать из любого приложения", "To ask from any app"),
        byHand = Build.VERSION.SDK_INT < 33
    )
    val mic = rememberMic()
    AccessBlock(
        tr("Микрофон", "Microphone"), mic, tr("готов", "ready"), tr("нет доступа", "no access"), if (mic.note == null) tr("Разрешить", "Allow") else tr("Открыть настройки", "Open settings"),
        if (mic.done) tr("Слушаю, только пока открыта карточка", "Listens only while the card is open") else tr("Чтобы спрашивать голосом", "To ask by voice")
    )
    WaveBlock()
    val helper = rememberAssistant()
    val here = remember { BringIntoViewRequester() }
    if (toHelper) LaunchedEffect(Unit) { delay(350); here.bringIntoView() }
    Box(Modifier.bringIntoViewRequester(here)) { AccessBlock(
        tr("Помощник по умолчанию", "Default assistant"), helper, tr("выбран", "chosen"), tr("не выбран", "not chosen"), tr("Выбрать", "Choose"),
        if (helper.done) tr("Проведи из нижнего угла экрана или удержи кнопку питания. Не сработало: найди в настройках телефона «кнопка питания» и выбери запуск помощника", "Swipe from a bottom corner or hold the power button. If that doesn't work, search the phone settings for “power button” and choose the assistant")
        else tr("Тогда Nortex Ask открывается жестом или кнопкой, которой сейчас вызывается Google", "Nortex Ask will open with the gesture or button that now opens Google") + if (AssistantService.possible) tr(", и можно обвести место на экране", ", and you can circle things on the screen") else "", optional = true,
        hint = (if (AssistantService.possible) tr("Это по желанию. Нажми «Цифровой помощник», выбери Nortex Ask и включи доступ к экрану. ", "Optional. Tap “Digital assistant app”, pick Nortex Ask and turn on screen access. ")
            else tr("Это по желанию. Нажми «Цифровой помощник» и выбери Nortex Ask. ", "Optional. Tap “Digital assistant app” and pick Nortex Ask. ")) +
            tr("«Окей, Google» после этого может не откликаться", "“OK Google” may stop responding after that")
    ) }
    if (helper.done) LinkButton(tr("Вернуть прежнего помощника", "Switch back to another assistant"), { helper.request() }, Modifier.padding(start = Edge, end = Edge, bottom = 20.dp))
    if (AssistantService.possible && helper.done) Column(Modifier.padding(start = Edge, end = Edge, bottom = 32.dp)) {
        Heading(tr("Обвести на экране", "Circle on screen"))
        Note(
            if (AssistantService.ready) tr("Открой карточку поверх любого приложения и обведи пальцем задачу, вещь или текст. Кусок экрана приложится к вопросу. Экран читаю, только когда ты обводишь", "Open the card over any app and circle a problem, an object or some text. That piece of the screen is attached to your question. The screen is read only when you circle")
            else tr("Телефон ещё не отдал экран. Открой выбор помощника, поставь другого, а потом снова Nortex Ask", "The phone hasn't shared the screen yet. Open the assistant choice, pick another one, then Nortex Ask again")
        )
        if (!AssistantService.ready) SoftButton(tr("Открыть настройки", "Open settings"), { helper.request() }, Modifier.padding(top = 12.dp))
    }
    val widget = rememberWidget()
    AccessBlock(
        tr("Виджет", "Widget"), widget, tr("стоит", "added"), tr("не поставлен", "not added"), tr("Поставить на рабочий стол", "Add to home screen"),
        tr("Строка на рабочем столе: спросить голосом, текстом или по фото", "A bar on your home screen: ask by voice, text or photo"), optional = true
    )
    Heading(tr("Вопрос про чужой текст", "Asking about any text"), Modifier.padding(start = Edge, end = Edge, top = 24.dp))
    Note(
        tr("Скопируй текст, открой карточку и нажми «Спросить про скопированное»: кнопка видна пять минут. Работает везде, и в Телеграме, и в заметках. ", "Copy the text, open the card and tap “Ask about copied text”: the button stays for five minutes. Works everywhere, including Telegram and notes. ") +
            tr("Ещё есть «Поделиться», а во многих приложениях и пункт «Спросить Nortex Ask» в меню выделенного текста, он бывает спрятан за тремя точками", "You can also use “Share”, and many apps have “Ask Nortex Ask” in the text selection menu, sometimes behind the three dots"),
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
        tr("Волна у края экрана", "Wave at the screen edge"), wave, tr("включена", "on"), tr("выключена", "off"), tr("Включить", "Turn on"),
        tr("Потяни её пальцем от края и говори, пока держишь. Отпустишь палец, начну искать ответ. Чтобы отменить, верни палец к краю", "Pull it from the edge and speak while holding. Let go to get the answer. To cancel, move your finger back to the edge"), optional = true,
    )
    if (!wave.done) return
    val popups = rememberMiui(Miui::popups, Miui::permissions)
    val autostart = rememberMiui(Miui::autostart) { Miui.autostartList() }
    if (popups?.done == false) AccessBlock(
        tr("Окна из фона", "Background windows"), popups, tr("готово", "ready"), tr("нет доступа", "no access"), tr("Открыть настройки", "Open settings"),
        tr("Без этого Xiaomi не откроет карточку по жесту. В списке разрешений включи пункт про окна в фоновом режиме", "Without this Xiaomi won't open the card from the gesture. In the permission list, allow pop-up windows while running in the background")
    )
    if (autostart?.done == false) AccessBlock(
        tr("Автозапуск", "Autostart"), autostart, tr("готово", "ready"), tr("выключен", "off"), tr("Открыть настройки", "Open settings"),
        tr("Иначе Xiaomi уберёт волну, когда закроет приложение или перезагрузится. Найди в списке Nortex Ask", "Otherwise Xiaomi removes the wave when it closes the app or restarts. Find Nortex Ask in the list")
    )
    val battery = rememberMiui(Miui::battery, Miui::batteryScreen)
    if (battery?.done == false) AccessBlock(
        tr("Работа ночью", "Running overnight"), battery, tr("готово", "ready"), tr("ограничена", "restricted"), tr("Разрешить", "Allow"),
        tr("Иначе Xiaomi может убрать волну, пока телефон лежит без дела. На батарею это почти не влияет: волна ничего не делает, пока её не тронешь", "Otherwise Xiaomi may remove the wave while the phone is idle. It barely affects the battery: the wave does nothing until you touch it")
    )
    fun set(f: () -> Unit) { f(); app.edge.wake(); app.edge.sync() }
    Toggle(tr("Сторона", "Side"), Sides, prefs.edgeSide) { set { prefs.edgeSide = it } }
    Setting(tr("Высота", "Height"), Places, prefs.edgePlace, opened, { set { prefs.edgePlace = it } })
    Setting(tr("Как видна", "Visibility"), Sights, prefs.edgeLook, opened, { set { prefs.edgeLook = it } })
    Toggle(tr("Без дела", "When idle"), Rests, prefs.edgeRests) { set { prefs.edgeRests = it } }
    if (prefs.edgeRests) Note(tr("Через минуту тускнеет, через 5 уходит за край. Чтобы вернуть, потяни от края там же", "Fades after a minute, slides off after 5. To bring it back, pull from the same spot"), Modifier.padding(horizontal = Edge))
    Note(tr("В играх, в видео на весь экран и когда телефон лежит набок, волна прячется", "The wave hides in games, full-screen video and landscape"), Modifier.padding(horizontal = Edge, vertical = 8.dp))
    LinkButton(tr("Выключить волну", "Turn off the wave"), { set { prefs.edge = false } }, Modifier.padding(start = Edge, bottom = 24.dp))
}

@Composable
private fun VoicePage(go: (Screen) -> Unit) = Page(tr("Голос", "Voice"), go) {
    val context = LocalContext.current
    val prefs = context.nortex.prefs
    val cues = remember { Cues(context) }
    val opened = remember { mutableStateOf<String?>(null) }
    val width = if (LocalConfiguration.current.screenWidthDp < 380) 132.dp else 168.dp

    Main(tr("Пауза в конце вопроса", "Pause at the end of a question"), Pauses, prefs.pause, { prefs.pause = it }) { pause, color -> Drawing(pauseSketch(pause), color, width = width) }
    Setting(tr("Сигнал", "Signal"), Signals, prefs.feedback, opened, { prefs.feedback = it; cues.listening(it) })
    Setting(tr("На каком языке говоришь", "Language you speak"), Languages, prefs.speechLang, opened, { prefs.speechLang = it })
    Toggle(tr("Начинать", "Start"), Starts, prefs.start) { prefs.start = it }
    Toggle(tr("Кто распознаёт речь", "Speech recognition by"), Hearing, prefs.ears) { prefs.ears = it }
    Heading(tr("Команды", "Commands"), Modifier.padding(start = Edge, end = Edge, top = 24.dp))
    Note(tr("«Открой ютуб», «громче», «таймер на 10 минут»: выполняю сразу, без ожидания ответа", "“Open YouTube”, “louder”, “timer for 10 minutes”: done at once, no waiting for an answer"), Modifier.padding(horizontal = Edge))
}

@Composable
private fun AnswerPage(go: (Screen) -> Unit) = Page(tr("Ответ", "Answer"), go) {
    val prefs = LocalContext.current.nortex.prefs
    val uri = LocalUriHandler.current
    val focus = LocalFocusManager.current
    val opened = remember { mutableStateOf<String?>(null) }

    Main(tr("Длина", "Length"), Lengths, prefs.length, { prefs.length = it }) { length, color -> Drawing(lengthSketch(length, 80), color) }
    Toggle(tr("Фото", "Photos"), WithPhotos, prefs.photos) { prefs.photos = it }
    Setting(
        tr("Поиск в интернете", "Web search"), Searches, prefs.search, opened, { prefs.search = it },
        note = if (prefs.exaKey.isEmpty() && prefs.search != Search.Never) tr("Сейчас не работает: нужен ключ Exa", "Not working now: an Exa key is needed") else null
    )

    val city = rememberCityForm()
    Column(Modifier.padding(horizontal = Edge, vertical = 16.dp)) {
        Text(tr("Город", "City"))
        AboveKeyboard(KEYBOARD_MS, city.note) {
            Field(
                city.city, { city.city = it }, tr("Напиши свой город", "Type your city"), Modifier.padding(top = 8.dp), error = city.problem, onDone = { focus.clearFocus() },
                note = city.note ?: if (city.city.isBlank()) tr("Нужен для погоды, цен и новостей рядом", "Used for weather, prices and local news") else tr("Ищу страну…", "Looking up the country…")
            )
        }
    }

    val choice = prefs.currencyChoice
    val byCity = prefs.currency.takeIf { choice.isEmpty() && it.isNotEmpty() }
    val currencies = remember(choice) {
        listOf(Variant("", tr("По городу", "By city"))) + (Money.COMMON + choice).filter { it.isNotEmpty() }.distinct()
            .map { Variant(it, Money.name(it).replaceFirstChar(Char::uppercase)) }
    }
    Setting(
        tr("Валюта цен", "Price currency"), currencies, choice, opened, { prefs.currencyChoice = it },
        value = currencies.of(choice).name + byCity?.let { ", ${Money.name(it)}" }.orEmpty(),
        note = if (prefs.currency.isEmpty()) tr("Укажи город, и цены будут в твоей валюте", "Set your city to see prices in your currency") else tr("Рядом с ценой оставляю исходную", "The original price stays next to it")
    )
    LinkButton(tr("Курсы: exchangerate-api.com", "Rates: exchangerate-api.com"), { runCatching { uri.openUri("https://www.exchangerate-api.com") } }, Modifier.padding(horizontal = Edge))
    Toggle(tr("За сколько пришёл ответ", "How long the answer took"), Timings, prefs.showTiming) { prefs.showTiming = it }
}

@Composable
private fun ViewPage(go: (Screen) -> Unit) = Page(tr("Вид", "Look"), go) {
    val app = LocalContext.current.nortex
    val prefs = app.prefs
    val opened = remember { mutableStateOf<String?>(null) }

    Main(tr("Тема", "Theme"), Looks, prefs.look, app::applyLook) { look, color -> Drawing(lookSketch(look), color) }
    Setting(tr("Размер текста", "Text size"), Sizes, prefs.textSize, opened, { prefs.textSize = it }) { size, color ->
        // Образец показывает размер, который будет, поэтому нынешний из него вычитаем.
        Text(tr("Аа", "Aa"), Modifier.clearAndSetSemantics {}, color = color, fontSize = (22 * size.scale / prefs.textSize.scale).sp)
    }
    Setting(tr("Язык", "Language"), Tongues, prefs.tongue, opened, {
        app.speak(it)
        thread { Shortcuts.put(app) }
    })
}

@Composable
private fun DataPage(go: (Screen) -> Unit) = Page(tr("Данные", "Data"), go) {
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
    Setting(tr("Хранить разговоры", "Keep chats"), Keeps, prefs.keep, opened, { keep ->
        scope.launch {
            val n = withContext(Dispatchers.IO) { app.history.wouldGo(System.currentTimeMillis(), keep) }
            if (n == 0) set(keep) else doomed = keep to n
        }
    }, note = tr("Избранные остаются, пока не удалишь их сам", "Favorites stay until you delete them"))
    doomed?.let { (keep, n) ->
        var here by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { here = true }
        Column(Modifier.reveal(here).then(gap).padding(bottom = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(tr("«${Keeps.of(keep).name}»: сотру ${talks(n)}. Вернуть их будет нельзя", "“${Keeps.of(keep).name}”: this erases ${talks(n)}. It can't be undone"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LinkButton(tr("Отмена", "Cancel"), { doomed = null })
                MaterialTheme(MaterialTheme.colorScheme.run { copy(primary = error) }) { LinkButton(tr("Да, стереть", "Yes, erase"), { set(keep) }) }
            }
        }
    }
    LinkButton(tr("Открыть историю", "Open history"), { go(Screen.History) }, gap.padding(bottom = 16.dp))
    Heading(tr("На этом телефоне", "On this phone"), gap)
    Fact(tr("Ключи", "Keys"), tr("зашифрованы", "encrypted"))
    Fact(tr("Настройки", "Settings"), tr("пока не сотрёшь", "until you erase them"))
    Fact(tr("Разговоры и твои фото", "Chats and your photos"), when (prefs.keep) { Keep.Never -> tr("5 минут", "5 minutes"); Keep.Week -> tr("неделю", "a week"); Keep.Month -> tr("месяц", "a month"); Keep.Year -> tr("год", "a year") })
    Fact(tr("Список приложений", "List of apps"), tr("никуда не уходит", "never leaves the phone"))
    Heading(tr("Уходит в интернет", "Goes online"), gap.padding(top = 24.dp))
    Fact(tr("Вопросы, голос, фото, выделенный текст, город", "Questions, voice, photos, selected text, city"), "Google")
    if (prefs.groqKey.isNotEmpty()) Fact(tr("Они же, когда Gemini не ответил", "The same, when Gemini doesn't answer"), "Groq")
    Fact(tr("Поиск", "Search"), "Exa")
    Fact(tr("Фото к ответу", "Photos for answers"), tr("Openverse, Exa и сайты с фото", "Openverse, Exa and photo sites"))
    Fact(tr("Статьи", "Articles"), tr("Википедия", "Wikipedia"))
    Fact(tr("Погода и город", "Weather and city"), "Open-Meteo")
    Fact(tr("Курсы валют", "Exchange rates"), "ExchangeRate-API")
    Fact(tr("Проверка обновлений", "Update checks"), "GitHub")
    Small(
        tr("Google хранит разговор сутки, чтобы отвечать на уточнения, и до 55 дней, чтобы искать нарушения. Отсюда это не стереть. ", "Google keeps a chat for a day to answer follow-ups, and up to 55 days to look for abuse. It can't be erased from here. ") +
            tr("Google и Exa могут использовать присланное, чтобы улучшать свои продукты: личное не отправляй", "Google and Exa may use what you send to improve their products, so don't send anything private"), gap.padding(top = 4.dp)
    )
    Small(tr("Приложение сделано с помощью Openverse, но проект Openverse его не проверял и не одобрял", "This app uses Openverse but is not endorsed or certified by Openverse"), gap.padding(top = 8.dp))
    LinkButton(tr("Подробнее о данных", "More about data"), { runCatching { uri.openUri(Updates.PRIVACY) } }, gap)
    Heading(tr("Очистить всё", "Erase everything"), gap.padding(top = 32.dp))
    Note(tr("Сотру ключи, все разговоры с фото и настройки. Вернуть их будет нельзя", "Erases keys, all chats with photos, and settings. It can't be undone"), gap)
    FlowRow(gap, Arrangement.spacedBy(20.dp)) {
        Confirm(tr("Очистить", "Erase"), tr("Да, стереть всё", "Yes, erase everything")) { app.forgetAll(); go(Screen.Setup) }
    }
}

@Composable
private fun UpdatePage(go: (Screen) -> Unit) = Page(tr("Обновление", "Update"), go) {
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
            Heading(tr("Версия ${BuildConfig.VERSION_NAME}", "Version ${BuildConfig.VERSION_NAME}"))
            Note(
                when (state) {
                    Updates.State.Checking -> tr("Проверяю…", "Checking…")
                    Updates.State.Latest -> tr("Это последняя версия", "This is the latest version")
                    else -> tr("Новые версии выходят на GitHub", "New versions come out on GitHub")
                }
            )
        } else {
            Heading(tr("Вышла версия ${found.version}", "Version ${found.version} is out"))
            Note(tr("Сейчас стоит ${BuildConfig.VERSION_NAME}. Ключи, настройки и история останутся", "You have ${BuildConfig.VERSION_NAME}. Your keys, settings and history will stay"))
        }
        updates.problem?.let { Text(it.glued(), Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium.full) }
        if (state is Updates.State.Ready && updates.needsAccess) Text(
            tr("Файл скачан и проверен. Телефон просит разрешение ставить приложения из Nortex Ask, это нужно один раз", "The file is downloaded and verified. The phone needs permission to install apps from Nortex Ask, just once").glued(), Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium.full
        )
    }
    if (state is Updates.State.Loading) {
        val c = MaterialTheme.colorScheme
        Canvas(gap.padding(top = 20.dp, bottom = 8.dp).fillMaxWidth().height(6.dp).semantics { contentDescription = tr("Скачано ${(state.part * 100).toInt()}%", "Downloaded ${(state.part * 100).toInt()}%") }) {
            val r = size.height / 2
            fun line(color: Color, part: Float) = drawLine(color, Offset(r, r), Offset(r + (size.width - 2 * r) * part, r), size.height, StrokeCap.Round)
            line(c.secondaryContainer, 1f)
            line(c.primary, state.part)
        }
    }
    FlowRow(gap.padding(top = 12.dp), Arrangement.spacedBy(20.dp)) {
        when (state) {
            is Updates.State.Found -> {
                val size = if (state.release.size > 0) ", ${String.format(Lang.locale, "%.1f", state.release.size / 1e6)}\u00A0${tr("МБ", "MB")}" else ""
                SoftButton(tr("Скачать и установить$size", "Download and install$size"), updates::download)
            }
            is Updates.State.Loading -> LinkButton(tr("Отмена", "Cancel"), updates::cancel)
            is Updates.State.Ready -> SoftButton(if (updates.needsAccess) tr("Разрешить", "Allow") else tr("Установить", "Install"), if (updates.needsAccess) updates::askAccess else updates::install)
            else -> SoftButton(tr("Проверить", "Check"), { updates.check() }, enabled = state != Updates.State.Checking)
        }
        if (state is Updates.State.Found && prefs.updateSkip != state.release.version) LinkButton(tr("Не напоминать о ней", "Skip this version"), { prefs.updateSkip = state.release.version })
    }
    if (found != null && found.notes.isNotEmpty()) {
        Heading(tr("Что нового", "What's new"), gap.padding(top = 28.dp, bottom = 4.dp))
        Markdown(found.notes, emptyMap(), gap)
    }
    Column(Modifier.padding(top = 20.dp)) { Toggle(tr("Проверять", "Check"), Checks, prefs.updateCheck) { prefs.updateCheck = it } }
    LinkButton(tr("Все версии на GitHub", "All versions on GitHub"), { runCatching { uri.openUri(Updates.PAGE) } }, gap.padding(bottom = 16.dp))
}

/** Человек видит всё, что уйдёт, до отправки. Само приложение никуда ничего не шлёт. */
@Composable
private fun ReportPage(go: (Screen) -> Unit) = Page(tr("Сообщить о проблеме", "Report a problem"), go) {
    val context = LocalContext.current
    val report = context.nortex.report
    val uri = LocalUriHandler.current
    val gap = Modifier.padding(horizontal = Edge)
    val text = remember { report.text() }
    Note(tr("Добавлю к твоему рассказу то, что ниже. Вопросов, ответов, ключей и города здесь нет", "I'll add the text below to your report. It has no questions, answers, keys or city"), gap)
    Text(
        text, gap.padding(vertical = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
        style = MaterialTheme.typography.bodySmall
    )
    FlowRow(gap, Arrangement.spacedBy(20.dp)) {
        SoftButton(tr("Отправить", "Send"), { report.send(context) })
        LinkButton(tr("Написать на GitHub", "Write on GitHub"), { runCatching { uri.openUri(report.link().toString()) } })
    }
    Small(tr("«Отправить» откроет Телеграм, почту или другое приложение на выбор. На GitHub нужен аккаунт, и сообщение увидят все", "“Send” opens Telegram, email or another app you pick. GitHub needs an account, and everyone will see the message"), gap.padding(top = 8.dp, bottom = 16.dp))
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
        if (context.nortex.prefs.geminiKey.isNotEmpty()) SeaAction(tr("Спросить", "Ask"), R.drawable.ic_mic, { context.ask() }, disc = 48.dp, iconSize = 24.dp)
        else SeaAction(tr("Сначала ключ Gemini", "Gemini key first"), R.drawable.ic_mic, onNoKey, disc = 48.dp, iconSize = 24.dp, filled = false)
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
            name, value, if (open) tr("свернуть", "collapse") else tr("показать варианты", "show options"), { opened.value = if (open) null else name },
            Modifier.semantics { stateDescription = if (open) tr("раскрыто", "expanded") else tr("свёрнуто", "collapsed") }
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
            name, now.name, tr("выбрать «${next.name}»", "choose “${next.name}”"), { onChoose(next.value) },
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
    LinkButton(if (asked) tr("Отмена", "Cancel") else label, { asked = !asked; if (asked) view.say(tr("Точно? $sure", "Are you sure? $sure")) })
    if (asked) MaterialTheme(c.copy(primary = c.error)) { LinkButton(sure, { asked = false; onSure() }) }
}
