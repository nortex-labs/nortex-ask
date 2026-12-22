package app.nortex.ask

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject

enum class Phase { Idle, Listening, Thinking, Answering }

/** Экран карточки: через него уходим в другое приложение. */
interface Card {
    /** false: телефон не дал открыть. */
    fun go(intent: Intent, stay: Boolean): Boolean
    fun close()
}

/** Что вышло из команды телефону. В разговор не попадает: нейросеть о командах не знает. */
class Reply(val question: String, val text: String = "", val picks: List<Pick> = emptyList())
class Pick(val label: String, val act: () -> Unit)

/** Ход разговора. Один на приложение, поэтому свёрнутая карточка ничего не теряет. */
class AskViewModel(private val app: App) : Speech.Listener {
    private val prefs = app.prefs
    private val http = app.http
    private val scope = MainScope()
    private val speech = Speech(app, http, this)
    private val cues = Cues(app)
    private val history = app.history
    private val phone = Phone(app)
    val photos = Photos(app)

    private var talk by mutableStateOf(Talk())
    val turns get() = talk.turns

    /** Прошлый разговор, который ещё можно продолжить. */
    var past by mutableStateOf<Talk?>(null)
        private set

    private var listening by mutableStateOf(false)
    val phase: Phase
        get() {
            val t = turns.lastOrNull()
            return when {
                listening -> Phase.Listening
                // Ждём, пока человек выберет валюту: сами ничего не делаем, экран может гаснуть.
                t == null || t.done || t.currencies.isNotEmpty() -> Phase.Idle
                t.text.isEmpty() -> Phase.Thinking
                else -> Phase.Answering
            }
        }
    var partial by mutableStateOf("")
        private set
    var hint by mutableStateOf<Hint?>(null)
        private set
    /** Набранное, но не отправленное: карточку легко закрыть случайно. */
    var unsent = ""
    var level by mutableFloatStateOf(0f)
        private set
    val hasKey get() = prefs.geminiKey.isNotEmpty()
    /** Карточку открыли, чтобы печатать: нажали на слово в виджете. */
    var typeNow by mutableStateOf(false)
    val keyboardFirst get() = typeNow || prefs.start == Start.Keyboard

    /** Фото, про которое сейчас спросят. */
    var shot by mutableStateOf<Shot?>(null)
        private set
    /** Выделенный в другом приложении текст, про который сейчас спросят. */
    var quote by mutableStateOf<String?>(null)
        private set
    /** Выделили больше, чем помещается: взяли только начало. */
    var clipped = false
        private set
    var reply by mutableStateOf<Reply?>(null)
        private set
    private var acting: Job? = null

    /** Растёт, когда карточка сделала своё и может закрыться сама. */
    var farewell by mutableIntStateOf(0)
        private set

    /** Палец тянет волну от края экрана: слушаем, пока он не отпустит. */
    var held by mutableStateOf(false)
        private set
    private var heldAt = 0L
    private var heldHere = false
    private var heldSession = 0
    /** Когда человек передумал раньше, чем карточка успела открыться. */
    private var droppedAt = 0L

    /** Растёт с каждым новым вызовом карточки: поле ввода по нему очищается. */
    var session by mutableIntStateOf(0)
        private set

    /** Растёт с каждым вопросом: экран снова идёт за ответом. */
    var asked by mutableIntStateOf(0)
        private set

    /** Экран, который сейчас показывает карточку. Закрытый может доживать ещё несколько секунд, его сигналы не слушаем. */
    private var screen: Card? = null
    private var run: Run? = null
    private var pastRun: Run? = null
    /** Ответ, который ищется, пока человек молчит, но запись ещё не закончена. */
    private var early: Run? = null
    private var earlyLeft = 0
    private var how = ""

    /** Открываем соединения, пока человек говорит: к первому запросу они уже готовы. */
    fun warmUp() {
        val hosts = listOfNotNull(Endpoints.gemini, Endpoints.exa.takeIf { prefs.exaKey.isNotEmpty() && prefs.search != Search.Never })
        hosts.forEach { h ->
            scope.launch(Dispatchers.IO) {
                runCatching { http.newCall(Request.Builder().url(h).head().build()).execute().close() }
            }
        }
        scope.launch {
            runCatching {
                // Город вписали без интернета: страну узнаём сейчас.
                if (prefs.city.isNotEmpty() && prefs.countryCode.isEmpty()) locate(prefs.city)
                if (prefs.currency.isNotEmpty()) app.rates.of(prefs.currency)
            }
        }
    }

    private suspend fun locate(city: String) = http.findPlace(city)?.let {
        prefs.country = it.country
        prefs.countryCode = it.code
    }

    /** Карточку вызвали заново. Прошлый разговор не теряем: его можно продолжить кнопкой. */
    fun open() {
        silence()
        val now = System.currentTimeMillis()
        // Закрыли и сразу открыли снова: скорее всего, промахнулись. Набранный вопрос и фото возвращаем.
        val slip = !held && (screen != null || now - hiddenAt < SLIP_MS)
        if (!slip) { unsent = ""; shot = null }
        // Обведённое верно, только пока карточка стоит над тем же экраном: теперь под ней может быть другое приложение.
        else if (left && shot?.piece != null) shot = null
        typeNow = false
        session++
        hint = null
        quote = null
        reply = null
        val old = latest(now)
        pastRun = if (old === talk) run else if (old === past) pastRun else old?.let { going(it.id) }
        if (old?.closedAt == 0L) old.closedAt = now
        past = old?.takeIf { it.fresh(now) }
        talk = Talk()
        run = null
    }

    private fun latest(now: Long): Talk? = talk.takeIf { it.started } ?: past ?: history.recent(now)?.let { going(it.id)?.talk ?: it }

    /** Последний вопрос разговора, который ещё можно продолжить. Сам разговор не трогает. */
    fun recentQuestion(): String? {
        val now = System.currentTimeMillis()
        return latest(now)?.takeIf { it.fresh(now) }?.topic
    }

    fun resumePast() {
        val old = past ?: return
        early?.cancel()
        early = null
        past = null
        talk = old
        talk.closedAt = 0L
        run = pastRun
        hint = null
        reply = null
    }

    /** Разговор из истории. Ещё дописывается или закрыт только что: берём его из памяти, а не с диска. */
    fun openTalk(id: String) {
        if (past?.id != id) {
            val live = going(id)
            past = live?.talk ?: history.load(id) ?: return
            pastRun = live
        }
        resumePast()
    }

    /** Вопросы, на которые ещё пишется ответ, в том числе в разговорах, которых уже нет на экране. */
    private val running = mutableListOf<Run>()

    private fun going(talkId: String) = running.lastOrNull { it.talk.id == talkId && it.onScreen }

    /** Только что удалённый разговор: несколько секунд его можно вернуть. */
    var removed by mutableStateOf<JSONObject?>(null)
        private set
    private var removing: Job? = null

    /** Удаляет разговор из истории. Фото стираются, когда вернуть его уже нельзя, даже если экран закрыли. */
    fun remove(id: String, undoMs: Long) {
        // Второе быстрое нажатие попало бы в соседний разговор: строки уже сдвинулись.
        val now = SystemClock.elapsedRealtime()
        if (now - removedAt < 400) return
        removedAt = now
        dropTalk(id)
        scope.launch {
            val json = withContext(disk) { history.delete(id) } ?: return@launch
            val before = removed
            removing?.cancel()
            removed = json
            if (before != null) scope.launch { wipePhotos(before) }
            removing = scope.launch {
                delay(undoMs)
                removed = null
                scope.launch { wipePhotos(json) }
            }
        }
    }

    /** Избранное. Разговор может быть и на карточке, и в памяти, и только на диске. */
    fun star(id: String, on: Boolean) {
        (listOfNotNull(talk, past) + running.map { it.talk }).filter { it.id == id }.forEach { it.starred = on }
        scope.launch(disk) { history.star(id, on) }
    }

    /** Разговор на карточке уже сохранён, его можно отметить. */
    val starred get() = talk.starred
    fun star(on: Boolean) = star(talk.id, on)

    private var removedAt = -1_000L
    /** Записи на диск идут по очереди: старая версия разговора не ляжет поверх новой. */
    private val disk = Dispatchers.IO.limitedParallelism(1)

    fun putBack() {
        val json = removed ?: return
        removing?.cancel()
        removed = null
        scope.launch(disk) { history.restore(json) }
    }

    private suspend fun wipePhotos(talk: JSONObject) = withContext(Dispatchers.IO) {
        talk.optJSONArray("turns").objects().mapNotNull { it.text("photo").ifEmpty { null } }.forEach(photos::delete)
    }

    /** «Удалить все разговоры»: вместе с фото и картинками из ответов. */
    fun removeAll() {
        stop()
        running.toList().forEach { it.forget() }
        run = null
        pastRun = null
        past = null
        talk = Talk()
        shot = null
        removing?.cancel()
        removed = null
        history.forget()
        photos.wipe()
        app.forgetPictures()
    }

    /** Разговор удалили из истории: продолжать его тоже нельзя. */
    private fun dropTalk(id: String) {
        running.filter { it.talk.id == id }.forEach { it.forget() }
        if (talk.id == id) {
            run = null
            talk = Talk()
        }
        if (past?.id == id) {
            pastRun = null
            past = null
        }
    }

    /** Телефон закрыл приложение, пока человек снимал: возвращаем разговор, который был на карточке. */
    fun restore() {
        if (session > 0) return
        open()
        resumePast()
    }

    fun shown(by: Card) {
        screen = by
        // Давно оставленный разговор не оживляем: сразу после этого карточку могут открыть заново.
        if (System.currentTimeMillis() - talk.closedAt <= Talk.KEEP_MS) talk.closedAt = 0L
    }

    private var hiddenAt = 0L
    /** Карточка уходила с экрана после того, как на нём обвели место. */
    private var left = false

    /** Карточку не видно: микрофон выключаем, начатый ответ дописывается. */
    fun hidden(by: Card) {
        if (screen !== by) return
        screen = null
        // Часы показали таймер поверх карточки: возвращаться к ней уже незачем.
        if (acting?.isActive == true && turns.isEmpty()) by.close()
        silence()
        hiddenAt = System.currentTimeMillis()
        left = true
        talk.closedAt = hiddenAt
        save()
        scope.launch(Dispatchers.IO) {
            delay(Talk.KEEP_MS + 1_000)
            withContext(Dispatchers.Main) {
                // Фото и текст без вопроса живут не дольше разговора, который можно продолжить.
                if (screen == null) { shot = null; quote = null; unsent = "" }
            }
            tidy()
        }
    }

    /** Старые разговоры и фото, которые больше никому не нужны, удаляются. */
    suspend fun tidy() {
        val now = System.currentTimeMillis()
        val live = withContext(Dispatchers.Main) { (listOfNotNull(talk, past).filter { it.fresh(now) || it === talk && screen != null } + running.map { it.talk }).distinct() }
        val kept = withContext(Dispatchers.IO) { history.prune(now, prefs.keep, live.map { it.id }.toSet()) }
        val held = withContext(Dispatchers.Main) { 
            val back = removed?.optJSONArray("turns").objects().map { it.text("photo") }
            live.flatMap { it.turns }.mapNotNull { it.photo } + (running.map { it.shot } + shot).mapNotNull { it?.file?.path } + back
        }
        withContext(Dispatchers.IO) { photos.sweep(kept + held, now) }
    }

    private fun save(t: Talk = talk, era: Int = history.era) {
        if (t.turns.none { it.done && it.text.isNotEmpty() }) return
        val json = t.toJson(t.closedAt.takeIf { it > 0 } ?: System.currentTimeMillis())
        scope.launch(disk) { history.save(json, era) }
    }

    /** «Очистить всё»: ни запись, ни ответ, ни фото из фона не должны это пережить. */
    fun forget() {
        silence()
        scope.coroutineContext.cancelChildren()
        running.clear()
        run = null
        pastRun = null
        past = null
        talk = Talk()
        hint = null
        shot = null
        quote = null
        reply = null
        removed = null
        unsent = ""
        how = ""
        session++
        history.forget()
    }

    fun listen() {
        stop()
        hint = null
        listening = true
        earlyLeft = 2
        heldAt = SystemClock.elapsedRealtime()
        speech.start(prefs.speechLang, if (held) Pause.Manual else prefs.pause, prefs.ears, prefs.geminiKey)
    }

    /** Волну вытянули от края. true: карточка на экране и уже слушает уточнение. false: её нужно открыть. */
    fun hold(): Boolean {
        held = true
        heldSession = session
        droppedAt = 0L
        heldHere = screen != null && hasKey && app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (heldHere) listen()
        return heldHere
    }

    /** Палец отпустили. Вопрос прозвучал: он закончен. Ещё нет: слушаем дальше и ждём паузу, как обычно. */
    fun release() {
        if (!held) return
        held = false
        if (!listening) return
        if ((partial.isNotEmpty() || speech.voiced) && SystemClock.elapsedRealtime() - heldAt > FLICK_MS) finishListening()
        else speech.waitFor(prefs.pause.takeIf { it != Pause.Manual } ?: Pause.Smart)
    }

    /** Палец вернули к краю: человек передумал. */
    fun giveUp() {
        if (!held) return
        held = false
        silence()
        if (heldHere) return
        // Карточка ещё только открывается: закроется, как только появится.
        if (session == heldSession) droppedAt = SystemClock.elapsedRealtime() else farewell++
    }

    /** true: эту карточку уже не ждут. */
    fun dropped(): Boolean = (droppedAt > 0 && SystemClock.elapsedRealtime() - droppedAt < 5_000).also { droppedAt = 0L }

    /** Текст, выделенный в другом приложении. Сам по себе ничего не запускает: вопрос задаёт человек. */
    fun quote(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        early?.cancel()
        early = null
        shot = null
        unsent = ""
        reply = null
        quote = t.take(MAX_QUOTE)
        clipped = t.length > MAX_QUOTE
        hint = null
    }

    /** Кнопка «Спросить про скопированное»: только если текст скопировали за последние пять минут. */
    var copied by mutableStateOf(false)
        private set

    fun copied(may: Boolean) {
        copied = hasKey && may
    }

    fun takeCopied(text: String) {
        if (text.isBlank()) hint = Hint(tr("Скопированного текста нет. Сначала скопируй его, потом нажми эту кнопку", "No copied text. Copy it first, then tap this button")) else quote(text)
    }

    fun unquote() {
        early?.cancel()
        early = null
        quote = null
        hint = null
    }

    /** Фото снято или выбрано. Пока оно уменьшается, вопрос уже можно говорить. */
    fun attach(source: Uri) {
        val s = Shot()
        early?.cancel()
        early = null
        shot = s
        quote = null
        hint = null
        reply = null
        scope.launch {
            val f = runCatching { photos.shrink(source) }.getOrNull()
            s.ready(f)
            if (f == null && shot === s) {
                silence()
                shot = null
                hint = Hint(tr("Не получилось открыть это фото. Попробуй другое.", "Couldn't open this photo. Try another one."))
            }
        }
    }

    fun detach() {
        early?.cancel()
        early = null
        shot = null
    }

    /** Палец обводит место на экране. Вопрос, договорённый за это время, ждёт обведённое в [spoken]. */
    private var circling = false
    private var spoken: List<String>? = null

    fun circling() {
        circling = true
        spoken = null
        early?.cancel()
        early = null
        hint = null
        reply = null
    }

    /** [piece] = null: палец прошёл слишком мало или снимка нет ([failed]). */
    fun circled(piece: Piece?, failed: Boolean) {
        circling = false
        val said = spoken
        spoken = null
        if (piece != null) {
            prefs.circled = true
            val s = Shot()
            s.piece = piece
            shot = s
            left = screen == null // Закрыли, пока кусок вырезался.
            quote = null
            hint = null
            scope.launch { s.ready(runCatching { photos.keep(piece.image) }.getOrNull()) }
        }
        if (said != null) ask(said.first(), said.drop(1))
        else if (failed) { silence(); hint = Hint(tr("Телефон не отдал снимок экрана. Включи помощнику доступ к экрану. Если он включён, значит, приложение не даёт себя снимать: так делают банки.", "The phone didn't share the screen. Turn on screen access for the assistant. If it's already on, this app doesn't allow screenshots, as banks often do."), Help.Screen) }
    }

    /** Обводить пытаются, а Nortex Ask не помощник: без этого экран не прочитать. */
    fun cannotCircle() {
        hint = Hint(
            // Сразу после обновления и перезагрузки система подключает помощника не мгновенно.
            if (app.isAssistant()) tr("Телефон ещё подключает помощника. Обведи ещё раз через пару секунд. Не помогло: выбери Nortex Ask помощником заново.", "The phone is still connecting the assistant. Try circling again in a couple of seconds. If that doesn't help, choose Nortex Ask as the assistant again.")
            else tr("Чтобы обвести место на экране, выбери Nortex Ask помощником по умолчанию.", "To circle things on the screen, make Nortex Ask your default assistant."), Help.Call
        )
    }

    /** Подсказка про обводку: пока человек не попробовал. */
    val circleTip get() = AssistantService.ready && !prefs.circled

    fun noCamera() { hint = Hint(tr("На телефоне не нашлась камера. Выбери фото из галереи.", "No camera app found. Pick a photo from the gallery.")) }

    fun finishListening() = speech.finishNow()

    /** Человек решил печатать: чужая речь рядом не должна уйти вопросом. */
    fun typing() { if (listening) silence() }

    private fun silence() {
        acting?.cancel()
        speech.cancel()
        listening = false
        level = 0f
        partial = ""
        early?.cancel()
        early = null
    }

    fun stop() {
        silence()
        reply = null
        run?.cancel()
    }

    fun micDenied() {
        listening = false
        hint = Hint(tr("Без микрофона вопрос можно написать. Доступ включается в настройках телефона.", "Without the microphone you can still type. Access is in the phone settings."), Help.Phone)
    }

    fun retry() {
        val old = turns.lastOrNull() ?: return
        val last = run
        run?.forget()
        run = null
        turns.removeAt(turns.lastIndex)
        // Фото могло ещё уменьшаться, когда нажали «Стоп»: тогда в реплике его нет, но оно есть у вопроса.
        question(old.question, last?.variants.orEmpty(), last?.shot ?: old.photo?.let { Shot(File(it)) }, old.quote, old.wish)
    }

    /** «Короче» и «Подробнее» под последним ответом. */
    fun wish(w: Wish) = question(w.label, emptyList(), null, wish = w)

    /** false: телефон не дал открыть. */
    fun share(t: Turn): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText(t))
        return screen?.go(Intent.createChooser(send, null), stay = true) == true
    }

    fun morePhotos(index: Int) { turns[index] = turns[index].let { it.copy(shown = it.shown + 2) } }

    /** null: оставить цены как на сайте. */
    fun chooseCurrency(code: String?) {
        prefs.currencyAsked = true
        if (code != null) prefs.currencyChoice = code
        run?.currency?.complete(Unit)
    }

    fun ask(question: String, variants: List<String> = emptyList()) {
        val q = question.trim()
        if (q.isEmpty()) return
        val s = shot
        val about = quote
        val command = if (s == null && about == null) parseCommand(q) else null
        if (command != null) return perform(q, variants, command)
        shot = null
        s?.piece = null
        quote = null
        question(q, variants, s, about)
    }

    /** Команда телефону: нейросеть не нужна, ответ идёт сразу. */
    private fun perform(q: String, variants: List<String>, command: Command) = act(q, variants) { phone.run(command) }

    private fun act(q: String, variants: List<String> = emptyList(), what: suspend () -> Phone.Result?) {
        silence()
        how = ""
        hint = null
        reply = Reply(q)
        asked++
        acting = scope.launch {
            val r = what()
            fun failed(text: String, vararg picks: Pick) { reply = Reply(q, text, picks.toList()) }
            when (r) {
                null -> question(q, variants, null)
                is Phone.Result.Done -> {
                    val louder = Pick(tr("Громче", "Louder")) { perform(q, variants, Command.Volume(Command.Turn.Up)) }
                    val quieter = Pick(tr("Тише", "Quieter")) { perform(q, variants, Command.Volume(Command.Turn.Down)) }
                    done(Reply(q, r.said, listOf(quieter, louder)))
                }
                is Phone.Result.Go -> when {
                    screen?.go(r.intent, stay = r.said != null) != true -> failed(tr("Не получилось открыть «${r.title}»", "Couldn't open “${r.title}”"))
                    r.said != null -> done(Reply(q, r.said))
                }
                is Phone.Result.Choose -> failed(tr("Какое открыть?", "Which one?"), *r.apps.map { a -> Pick(a.label) { act(q) { phone.launch(a) } } }.toTypedArray())
                is Phone.Result.Missing ->
                    if (r.store != null) failed(tr("На телефоне нет приложения ${r.title}", "${r.title} isn't installed"), Pick(tr("Найти в Google Play", "Find on Google Play")) { screen?.go(Intent(Intent.ACTION_VIEW, r.store).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), stay = false) })
                    else failed(tr("Не нашёл приложение «${r.title}»", "Couldn't find the app “${r.title}”"), Pick(tr("Задать как вопрос", "Ask it as a question")) { question(q, variants, null) })
            }
        }
    }

    /** Сделано. Разговора на карточке нет: через пару секунд она закроется сама, если её не трогать. */
    private suspend fun done(r: Reply) {
        reply = r
        cues.answered(prefs.feedback)
        delay(DONE_MS)
        // С TalkBack до кнопок за пару секунд не добраться.
        val slow = app.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (turns.isEmpty() && !slow) farewell++
    }

    /** Карточки коснулись: сама она уже не закроется. */
    fun stay() { if (reply?.text?.isNotEmpty() == true) acting?.cancel() }

    private fun question(q: String, variants: List<String>, shot: Shot?, quote: String? = null, wish: Wish? = null) {
        val ready = early?.takeIf { wish == null && it.fits(q) && it.shot === shot && it.quote == quote }
        if (ready != null) early = null
        stop()
        hint = null
        unsent = ""
        if (past != null) {
            // Прошлый ответ допишется и останется в истории. Историю не ведём: он уже никому не нужен.
            // Не выбрали валюту и ушли к другому вопросу: ждать выбора больше незачем.
            if (prefs.keep == Keep.Never || pastRun?.waits == true) pastRun?.cancel()
            pastRun = null
            past = null
        }
        talk.closedAt = 0L
        talk.askedAt = System.currentTimeMillis()
        run = (ready ?: Run(talk, q, variants, shot, quote, wish)).also { it.show(q) }
        asked++
        how = ""
    }

    /**
     * Один вопрос от начала до конца. Может начаться заранее, пока человек молчит:
     * тогда его не видно, а [show] ставит на экран уже готовое.
     */
    private inner class Run(
        val talk: Talk, private val question: String, val variants: List<String>, val shot: Shot?, val quote: String? = null, private val wish: Wish? = null,
    ) {
        private val trace = Trace(SystemClock::elapsedRealtime)
        private var turn = Turn(question, photo = shot?.file?.path, quote = quote, wish = wish)
        private var index = -1
        val onScreen get() = index >= 0
        val waits get() = turn.currencies.isNotEmpty()
        /** Историю стёрли, пока ответ писался: сохранять его уже нельзя. */
        private val era = history.era
        private var firstMs = -1L
        private var photos: Job? = null
        private var answerId: String? = null
        val currency = CompletableDeferred<Unit>()
        /** Вопрос на экране и уже не изменится. */
        private val settled = CompletableDeferred<Unit>()
        private val job = scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val (text, fix) = explain(e)
                val cut = if (turn.text.isEmpty()) "" else tr("Ответ не дописан. ", "The answer was cut short. ")
                val code = if (e is Both) "${e.first.short()}, Groq: ${e.second.short()}" else e.short()
                edit { it.copy(error = cut + text, code = code, fix = fix, status = null, note = null, done = true, steps = trace.lines()) }
            }
            if (index >= 0) finished()
        }

        init {
            running += this
            scope.launch {
                job.join()
                photos?.join()
                running -= this@Run
            }
        }

        fun fits(q: String) = plain(q) == plain(question) && turn.error == null

        fun show(q: String) {
            settled.complete(Unit)
            trace.sent()
            if (how.isNotEmpty()) voice = how
            firstMs = if (turn.text.isEmpty()) -1 else 0
            turn = turn.copy(question = q)
            talk.turns += turn
            index = talk.turns.lastIndex
            if (firstMs == 0L) cue()
            if (turn.done) finished()
        }

        private var voice = ""

        fun cancel() {
            job.cancel()
            // Ответ уже готов, а фото к нему ещё ищутся: пусть найдутся.
            if (turn.done && index >= 0) return
            photos?.cancel()
            edit {
                val nothing = it.text.isEmpty()
                it.copy(
                    done = true, status = null, note = if (nothing) tr("Остановлено", "Stopped") else null, fix = if (nothing) Fix.Retry else Fix.None,
                    currencies = emptyList(), photosSoon = false
                )
            }
        }

        /** Реплику убрали с экрана, её место займёт новая. */
        fun forget() {
            cancel()
            photos?.cancel()
            index = -1
        }

        private fun edit(f: (Turn) -> Turn) {
            // Пока ответ печатался, человек мог открыть ещё фото: берём то, что на экране.
            if (index in talk.turns.indices) turn = talk.turns[index]
            turn = f(turn)
            if (index in talk.turns.indices) talk.turns[index] = turn
        }

        private fun cue() { if (screen != null && !listening && talk === this@AskViewModel.talk) cues.answered(prefs.feedback) }

        private fun finished() {
            // Только здесь: черновик, который не показали, в разговор попасть не должен.
            answerId?.let { talk.lastId = it; talk.known = index + 1 }
            if (turn.error != null) app.report.failed(turn.code.orEmpty())
            if (turn.error == null && prefs.showTiming) edit {
                it.copy(timing = timing(firstMs), steps = listOfNotNull(voice.ifEmpty { null }?.let { v -> tr("Голос: $v", "Voice: $v") }) + trace.lines())
            }
            save(talk, era)
        }

        private suspend fun work() {
            if (Money.isPrice(question) && prefs.currency.isEmpty() && !prefs.currencyAsked) {
                edit { it.copy(currencies = suggested()) }
                currency.await()
                edit { it.copy(currencies = emptyList()) }
                trace.sent()
            }
            val where = Where(prefs.country, prefs.countryCode, prefs.currency)
            val search = prefs.search
            // Искать всегда — это поиск на каждый вопрос, поэтому на недоговорённые их не тратим.
            suspend fun sure() { if (search == Search.Always) settled.await() }
            lateinit var tools: ToolBox
            tools = ToolBox(
                http, if (search == Search.Never) "" else prefs.exaKey, talk.book, app.rates, where, prefs.photos,
                wiki = search != Search.Never, beforeSearch = { sure() }, onSearch = prefs::countSearch
            ) { ru, en ->
                edit { it.copy(photosSoon = true) }
                photos = scope.launch {
                    val found = tools.findImages(ru, en)
                    ensureActive()
                    edit { it.copy(pictures = found, photosSoon = false) }
                    if (index >= 0 && turn.done) save(talk, era)
                }
            }
            val missed = talk.history(talk.known)
            var asked = quote?.let { "<выделенный_текст>\n${it.replace("</выделенный_текст>", "")}\n</выделенный_текст>\n\n" }.orEmpty() + question
            if (wish != null) asked += "\n\n(${wish.hint})"
            val other = variants.filter { !it.equals(question, true) }
            if (other.isNotEmpty()) asked += "\n\n(Другие варианты распознавания речи: ${other.joinToString("; ")})"

            // Фото, которого сервер ещё не видел: приложено сейчас или осталось от вопроса без ответа.
            val own = shot?.let { it.await()?.path ?: throw NoPhoto() }
            if (own != null && !File(own).exists()) throw NoPhoto()
            if (own != null) edit { it.copy(photo = own) }
            val picture = own ?: talk.photo(talk.known)
            // Без фото искать нечего: «сколько это стоит» модель сначала должна увидеть.
            if (picture == null && quote == null && wish == null && tools.hasSearch && ToolBox.searchFirst(question, search, first = talk.lastId == null && missed.isEmpty())) {
                edit { it.copy(status = Answerer.STATUS["web_search"]) }
                sure()
                val step = trace.begin(tr("поиск", "search"))
                val found = withTimeoutOrNull(SEARCH_MS) { tools.run(ToolCall("", "web_search", JSONObject().put("query", question))) }
                    ?: "${ToolBox.FAILED}: поиск не ответил вовремя. Если без свежих данных никак, вызови web_search ещё раз."
                step.end(if (found.startsWith(ToolBox.FAILED)) found.lineSequence().first() else "")
                asked += "\n\n<результаты_поиска>\n${found.replace("</результаты_поиска>", "")}\n</результаты_поиска>"
            }

            val show = { d: Draft ->
                if (d.text.isNotEmpty() && firstMs < 0) {
                    firstMs = trace.since()
                    if (index >= 0) cue()
                }
                edit { it.copy(text = d.text, status = d.status, note = d.note, sources = cited(d.text)) }
            }
            val answerer = Answerer(Gemini(http, prefs.geminiKey), tools, app.spent, trace, backup = prefs.groqKey.isNotEmpty(), show = show)
            val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("d MMMM yyyy, EEEE, HH:mm", Locale("ru")))
            val system = systemPrompt(now, prefs.city, prefs.country, prefs.currency, tools.hasSearch, search, prefs.length, prefs.photos, seen = picture != null || talk.photo() != null, quoted = quote != null || talk.turns.any { it.quote != null })
            val photo = picture?.let { Photos.encode(it) }
            var by: String? = null
            val text = try {
                answerer.answer(system, missed + asked, talk.lastId, talk.history(), photo) { talk.photo()?.let { Photos.encode(it) } }.also { answerId = it.id }.text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (prefs.groqKey.isEmpty() || !Groq.rescues(e)) throw e
                by = tr("Ответил запасной Groq: ${reason(e)}", "Answered by backup Groq: ${reason(e)}")
                spare(e, system, asked, photo ?: talk.photo()?.let { Photos.encode(it) }, tools, show)
            }
            edit { it.copy(text = text, sources = cited(text), status = null, note = by ?: tools.trouble, done = true) }
        }

        /** Обе модели Gemini не ответили. Groq разговора не знает, поэтому рассказываем ему всё с начала. */
        private suspend fun spare(first: Exception, system: String, asked: String, photo: String?, tools: Tools, show: (Draft) -> Unit): String {
            val kept = turn.text
            edit { it.copy(status = if (kept.isEmpty()) tr("Gemini не ответил, спрашиваю Groq", "Gemini didn't answer, asking Groq") else null, note = if (kept.isEmpty()) null else tr("Gemini не ответил, спрашиваю Groq", "Gemini didn't answer, asking Groq")) }
            val spent = if (photo == null) app.groqSpent else app.groqSpent.only(Groq.SEEING)
            return try {
                Answerer(Groq(http, prefs.groqKey), tools, spent, trace, kept, name = "Groq", show = show).answer(system, talk.history().takeLast((GROQ_ROOM - asked.length).coerceIn(0, GROQ_PAST)) + asked, null, "", photo).text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw Both(first, e)
            }
        }

        private fun cited(text: String): Map<Int, Source> =
            CITE.findAll(text).flatMap { m -> m.groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull() } }
                .distinct().mapNotNull { talk.book.get(it) }.associateBy { it.n }

        private fun timing(first: Long): String {
            fun s(ms: Long) = Trace.sec(ms.coerceAtLeast(0)) + tr("\u00A0с", "\u00A0s")
            return tr("Начало ${if (first <= 0) "сразу" else s(first)}, всего ${s(trace.since())}", "First words ${if (first <= 0) "at once" else s(first)}, total ${s(trace.since())}")
        }
    }

    /** Валюта страны из сим-карты, а рядом две самые ходовые. */
    private fun suggested(): List<String> {
        val phone = app.getSystemService(TelephonyManager::class.java)
        val country = phone?.simCountryIso.orEmpty().ifEmpty { phone?.networkCountryIso.orEmpty() }.ifEmpty { Locale.getDefault().country }
        return listOfNotNull(Money.ofCountry(country), "EUR", "USD").distinct()
    }

    private class NoPhoto : Exception()

    /** Не ответили ни Gemini, ни запасная. */
    private class Both(val first: Exception, val second: Exception) : Exception(first)

    /** Почему Gemini промолчал, коротко. */
    private fun reason(e: Exception) = when (e.trouble) {
        Trouble.Key -> tr("ключ Gemini не подошёл", "the Gemini key didn't work")
        Trouble.DayLimit -> tr("у Gemini кончился дневной лимит", "Gemini's daily limit is used up")
        Trouble.MinuteLimit -> tr("Gemini просит подождать минуту", "Gemini asks to wait a minute")
        Trouble.Busy -> tr("Gemini перегружен", "Gemini is overloaded")
        else -> tr("у Gemini ошибка", "Gemini had an error")
    }

    private fun explain(e: Exception): Pair<String, Fix> = if (e is Both) {
        val why = when (e.second.trouble) {
            Trouble.Key -> tr("Ключ запасного Groq не подошёл, проверь его в настройках.", "The backup Groq key didn't work, check it in settings.")
            Trouble.DayLimit -> tr("У запасного Groq лимит на сегодня тоже закончился.", "Backup Groq is out of its daily limit too.")
            else -> if ((e.second as? ApiError)?.code == "too_large") tr("Запасному Groq такой длинный текст не по силам.", "This text is too long for backup Groq.") else tr("Запасной Groq тоже не ответил, попробуй через минуту.", "Backup Groq didn't answer either, try in a minute.")
        }
        val key = e.first.trouble == Trouble.Key || e.second.trouble == Trouble.Key
        "${reason(e.first).replaceFirstChar(Char::uppercase)}. $why" to if (key) Fix.Settings else if (Trouble.Other in listOf(e.first.trouble, e.second.trouble)) Fix.Report else Fix.Retry
    } else if (e is NoPhoto) tr("Фото не открылось. Сними его или выбери ещё раз.", "The photo didn't open. Take or pick it again.") to Fix.None
    else when (e.trouble) {
        Trouble.Key -> if ((e as? ApiError)?.code == VERIFY) VERIFY_HELP to Fix.Retry else tr("Ключ Gemini не подошёл. Проверь его в настройках.", "The Gemini key didn't work. Check it in settings.") to Fix.Settings
        Trouble.DayLimit -> if (prefs.groqKey.isNotEmpty()) tr("Дневной лимит Gemini закончился. Он обновится ${quotaReset()}.", "Gemini's daily limit is used up. It resets ${quotaReset()}.") to Fix.None
            else tr("Дневной лимит Gemini закончился. Он обновится ${quotaReset()}. С бесплатным ключом Groq отвечала бы запасная нейросеть.", "Gemini's daily limit is used up. It resets ${quotaReset()}. With a free Groq key, a backup AI would answer instead.") to Fix.Spare
        Trouble.MinuteLimit -> tr("Слишком много вопросов за минуту. Подожди минуту и повтори.", "Too many questions in one minute. Wait a minute and try again.") to Fix.Retry
        Trouble.Busy -> tr("Gemini сейчас перегружен, запасная модель тоже. Обычно это проходит за минуту.", "Gemini is overloaded, and so is the backup model. It usually passes within a minute.") to Fix.Retry
        Trouble.Blocked -> tr("Gemini отказался отвечать на этот вопрос. Попробуй спросить иначе.", "Gemini declined to answer this. Try asking differently.") to Fix.None
        Trouble.Network -> tr("Нет связи. Проверь интернет.", "No connection. Check your internet.") to Fix.Retry
        Trouble.Gone -> tr("Google отключил эту модель. Нужна новая версия Nortex Ask.", "Google has retired this model. You need a newer version of Nortex Ask.") to Fix.Update
        Trouble.Other -> tr("Не получилось ответить. Попробуй ещё раз.", "Couldn't answer. Try again.") to Fix.Report
    }

    /** Дневные лимиты Gemini сбрасываются в полночь по Калифорнии. */
    private fun quotaReset(): String {
        val at = ZonedDateTime.now(ZoneId.of("America/Los_Angeles"))
            .toLocalDate().plusDays(1).atStartOfDay(ZoneId.of("America/Los_Angeles")).withZoneSameInstant(ZoneId.systemDefault())
        val today = at.toLocalDate() == ZonedDateTime.now(ZoneId.systemDefault()).toLocalDate()
        return (if (today) tr("сегодня в ", "today at ") else tr("завтра в ", "tomorrow at ")) + at.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    override fun onReady() = cues.listening(prefs.feedback)
    override fun onLevel(level: Float) { this.level = level }

    /** Телефон перешёл на другой способ слушать, начало фразы могло пропасть. */
    override fun onAgain() { hint = Hint(tr("Не всё расслышал. Повтори, пожалуйста.", "Didn't catch all of it. Please say it again.")) }

    override fun onPartial(text: String) {
        partial = text
        hint = null
        early?.let { if (!it.fits(text)) { it.cancel(); early = null } }
    }

    /** Человек замолчал, но пауза ещё не вышла: ищем ответ заранее. Не договорил — выбросим. */
    override fun onQuiet(text: String) {
        if (early != null || earlyLeft == 0 || text.length < 4 || circling) return
        // Команду раньше времени не выполняем, только узнаём, какие есть приложения.
        if (shot == null && quote == null) parseCommand(text)?.let { c -> if (c is Command.Open) scope.launch { phone.installed() }; return }
        earlyLeft--
        early = Run(talk, text.trim(), emptyList(), shot, quote)
    }

    override fun onFinal(variants: List<String>, how: String) {
        this.how = how
        if (circling) spoken = variants
        else ask(variants.first(), variants.drop(1))
    }

    override fun onFail(message: String, help: Help?) {
        silence()
        if (message != Speech.NOT_HEARD && message != Speech.NO_MIC) app.report.failed(tr("Голос: $message", "Voice: $message"))
        hint = Hint(message, help)
    }

    companion object {
        val CITE = Regex("""\[(\d{1,3}(?:\s*,\s*\d{1,3})*)]""")
        private const val SEARCH_MS = 3_500L
        private const val DONE_MS = 2_500L
        /** Открыли карточку так скоро, что закрыли её, видимо, случайно. */
        private const val SLIP_MS = 60_000L
        /** Палец отпущен раньше: это был короткий жест, а не удержание. */
        private const val FLICK_MS = 600L
        /** Больше за раз человек не выделяет, а нейросеть отвечает заметно дольше. */
        private const val MAX_QUOTE = 8_000
        /** Прошлый разговор для Groq короче: у него тесный минутный лимит. */
        private const val GROQ_PAST = 5_000
        private const val GROQ_ROOM = 9_000

        /** При запуске: старые разговоры и лишние фото. До 0.5 последний разговор лежал отдельным файлом. */
        fun tidy(app: App) {
            File(app.noBackupFilesDir, "last_talk.json").delete()
            val now = System.currentTimeMillis()
            Photos(app).sweep(app.history.prune(now, app.prefs.keep), now)
            Updates.tidy(app)
        }

        /** Всё, что лежит на диске. Работает и тогда, когда карточку ещё не открывали. */
        fun wipe(app: App) {
            app.history.forget()
            Photos(app).wipe()
            app.getSharedPreferences("nortex_ask_speech", Context.MODE_PRIVATE).edit { clear() }
        }

        /** Для сравнения вопросов: распознавание любит менять регистр и точки в последний момент. */
        fun plain(q: String) = q.lowercase().filter { it.isLetterOrDigit() }
    }
}
