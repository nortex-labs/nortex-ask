package app.nortex.ask

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

enum class Pause { Fast, Smart, Long, Manual }

/** Auto — распознавание Google, Gemini — своя запись и расшифровка нейросетью. */
enum class Ears { Auto, Gemini }

/** Сколько ждать тишины после этих слов. null — не заканчивать самому. */
fun pauseMs(mode: Pause, text: String): Long? = when (mode) {
    Pause.Fast -> 1200
    Pause.Smart -> if (unfinished(text)) 4000 else 2000
    Pause.Long -> 4500
    Pause.Manual -> null
}

/**
 * Когда считать, что человек договорил. Текст приходит позже голоса, поэтому паузу считаем от голоса,
 * но если уровень звука явно врёт (шум или очень тихая речь), верим тексту.
 */
fun deadline(textAt: Long, voiceAt: Long, pause: Long): Long =
    if (voiceAt < textAt - 1500) textAt + pause else (voiceAt + pause).coerceIn(textAt + 700, textAt + pause + 1500)

private val WORD = Regex("""[\p{L}\p{N}]+(?:[-'’][\p{L}\p{N}]+)*""")
private val FILLER = Regex("э+|м+|а{2,}|у+м+|э+м+|а+м+|хм+|u+h+|u+m+|e+r+m*|h+m+")

/** На этих словах фраза почти никогда не заканчивается. */
private val OPEN = (
    "в во на с со к ко о об обо от ото до из изо у за по под подо над при про для без безо через между перед передо " +
        "из-за из-под ради насчет кроме среди сквозь согласно благодаря " +
        "и а но или либо если чтобы чтоб потому поэтому хотя будто словно причем также не ни бы ли даже лишь " +
        "который которая которое которые которого которой которому которую которых которым которыми котором " +
        "самый самая самое самые самого самой самую самых очень более менее " +
        "ну типа короче например допустим скажем блин " +
        "і й та але що щоб якщо з із зі від біля під чи або який яка яке які дуже найбільш наприклад типу " +
        "și sau dar că să în la de pe cu din pentru prin despre dacă între spre fără un o al ale cel cea cei cele mai foarte adică " +
        "and or but the a an of to for with from at by into than if because is are my your very most like"
    ).split(' ').toSet()

/** Эти слова бывают и коротким вопросом («а почему?»), поэтому смотрим ещё на длину фразы. */
private val ASKING_SHORT = (
    "как чем какой какая какое какие какого каким какую каких какому насколько чей чья чье чьи як чому ce care cum cât how which what"
    ).split(' ').toSet()
private val ASKING = "что кто где когда куда откуда почему зачем сколько хто де коли куди скільки unde când who where when why".split(' ').toSet()

private val OPEN_PAIRS = setOf(
    "что такое", "кто такой", "кто такая", "кто такие", "то есть", "как бы", "в общем", "это самое", "що таке", "хто такий",
)

fun unfinished(text: String): Boolean {
    val t = text.trim().lowercase().replace('ё', 'е')
    if (t.endsWith("…") || t.endsWith("...") || t.endsWith(",")) return true
    if (t.endsWith("?") || t.endsWith(".") || t.endsWith("!")) return false
    val words = WORD.findAll(t).map { it.value }.toList()
    val last = words.lastOrNull() ?: return false
    return FILLER.matches(last) || last in OPEN ||
        (last in ASKING_SHORT && words.size >= 2) || (last in ASKING && words.size >= 3) ||
        words.takeLast(2).joinToString(" ") in OPEN_PAIRS
}

/** Склеивает куски, на которые служба делит речь на паузах. */
class Phrase {
    private val pieces = mutableListOf<List<String>>()

    var partial = ""
        private set

    val count get() = pieces.size + if (partial.isEmpty()) 0 else 1

    fun hear(text: String) {
        val t = fresh(text)
        if (t.isNotEmpty()) partial = t
    }

    /** Кусок закончен. Если окончательный вариант пустой, остаётся то, что слышали по ходу. */
    fun commit(variants: List<String> = emptyList()) {
        val v = variants.map(::fresh).filter { it.isNotEmpty() }.distinct().ifEmpty { listOf(partial).filter { it.isNotEmpty() } }
        if (v.isNotEmpty()) pieces += v
        partial = ""
    }

    fun drop() { partial = "" }

    fun text(variant: Int = 0): String =
        (pieces.map { it.getOrElse(variant) { _ -> it[0] } } + partial).filter { it.isNotEmpty() }.joinToString(" ")

    fun variants() = (0..2).map(::text).filter { it.isNotEmpty() }.distinct()

    /** Некоторые службы присылают вместе с новым куском и всё прежнее: его отрезаем. */
    private fun fresh(text: String): String {
        val t = text.trim().replace(SPACES, " ")
        val said = pieces.joinToString(" ") { it[0] }
        val repeats = said.isNotEmpty() && t.startsWith(said, ignoreCase = true) && t.getOrElse(said.length) { ' ' } == ' '
        return if (repeats) t.substring(said.length).trim() else t
    }

    private companion object { val SPACES = Regex("\\s+") }
}

/** Голос в текст. Все вызовы и ответы только на главном потоке. */
class Speech(private val context: Context, private val http: OkHttpClient, private val listener: Listener) {
    interface Listener {
        /** Можно говорить. Возвращает, сколько миллисекунд играет сигнал об этом. */
        fun onReady(): Long
        fun onLevel(level: Float)
        /** Весь услышанный текст, уже склеенный из кусков. */
        fun onPartial(text: String)
        /** Человек замолчал, но пауза ещё не вышла: можно заранее искать ответ. */
        fun onQuiet(text: String)
        /** Первый вариант основной, остальные помогают нейросети понять, если телефон ослышался. [how] — для замера. */
        fun onFinal(variants: List<String>, how: String)
        fun onFail(message: String, help: Help?)
        /** Сменился способ слушать, и начало фразы пропало: нужно повторить. */
        fun onAgain()
    }

    private val main = Handler(Looper.getMainLooper())
    private val memory = context.getSharedPreferences("nortex_ask_speech", Context.MODE_PRIVATE)
    private var take: Take? = null

    fun start(language: String, pause: Pause, ears: Ears, geminiKey: String) {
        cancel()
        take = (if (ears == Ears.Gemini) GeminiTake(language, pause, geminiKey) else GoogleTake(language, pause)).also { it.begin() }
    }

    /** Палец отпустили сразу: дальше ждём паузу, как обычно. */
    fun waitFor(pause: Pause) { take?.pause = pause }

    /** Голос уже звучал, даже если текста ещё нет. */
    val voiced get() = take?.voiced == true

    /** Кнопка: отправить сразу, не дожидаясь паузы. */
    fun finishNow() { take?.finish(byButton = true) }

    fun cancel() {
        val t = take
        take = null
        t?.close()
    }

    /** Одна запись вопроса: от «Говори» до готового текста. */
    private abstract inner class Take(var pause: Pause) : Mic.Listener {
        protected var born = now()
        protected var mic: Mic? = null
        protected var button = false
        val voiced get() = (mic?.voicedMs ?: 0) > 300
        protected var ready = false
        private val ticker = object : Runnable {
            override fun run() {
                if (take !== this@Take) return
                tick(now())
                main.postDelayed(this, TICK_MS)
            }
        }

        open fun begin() { main.postDelayed(ticker, TICK_MS) }
        abstract fun tick(now: Long)
        abstract fun finish(byButton: Boolean)
        open fun close() { mic?.stop(); mic = null }
        protected open fun micBroken() = fail(NO_MIC)

        protected fun record() { mic = Mic(this).also { it.start() } }

        /** Выполнить на главном потоке, если этот вопрос ещё слушают. */
        protected fun ui(delay: Long = 0, f: () -> Unit) { main.postDelayed({ if (take === this) f() }, delay) }

        protected fun ready() { if (!ready) { ready = true; val cue = listener.onReady(); mic?.ignore(cue) } }

        override fun onStart() = ui { ready() }
        override fun onLevel(level: Float) = ui { if (mic != null) listener.onLevel(level) }
        override fun onBroken() = ui { micBroken() }

        protected fun fail(message: String, help: Help? = if (message == NO_MIC) Help.Phone else null) { cancel(); listener.onFail(message, help) }

        protected fun done(variants: List<String>, how: String) {
            cancel()
            if (variants.isEmpty()) listener.onFail(NOT_HEARD, null)
            else listener.onFinal(variants, how + if (button) tr(", кнопка", ", button") else tr(", пауза ${seconds(pauseMs(pause, variants[0]))}", ", pause ${seconds(pauseMs(pause, variants[0]))}"))
        }

        protected val limit get() = if (pause == Pause.Manual) 120_000L else 60_000L

        /** Человек молчит с самого начала, или шумно, а слов нет. */
        protected fun silent(now: Long): Boolean {
            val wait = if (pause == Pause.Manual) 30_000L else 7_000L
            return now - maxOf(born, mic?.voiceAt ?: 0) > wait || now - born > wait * 3
        }
    }

    // ---------- Google ----------

    private class Route(val service: ComponentName, val label: String, val own: Boolean, val key: String)

    private inner class GoogleTake(private val lang: String, pause: Pause) : Take(pause) {
        private val phrase = Phrase()
        private val routes = findRoutes()
        private var at = -1
        private var session: Session? = null
        private var textAt = 0L
        private var quietFor = ""
        private var finishBy = 0L
        private var retries = 0
        /** Место в записи, с которого продолжит следующая служба. */
        private var resumeFrom = 0
        private var lastError = SpeechRecognizer.ERROR_CLIENT

        override fun begin() {
            if (routes.isEmpty()) return fail(tr("На телефоне нет распознавания речи. Обнови приложение Google или выбери распознавание Gemini.", "This phone has no speech recognition. Update the Google app or switch to Gemini recognition."), Help.Voice)
            super.begin()
            next()
        }

        /** Следующий способ слушать. Своя запись при этом не теряется, пока он её принимает. */
        private fun next(unfit: Boolean = false) {
            if (unfit) routes.getOrNull(at)?.let { memory.edit().putInt(it.key, UNFIT).apply() }
            // Другому способу своё время: тишину считаем заново.
            if (at >= 0) born = now()
            at++
            retries = 0
            val route = routes.getOrNull(at) ?: return if (phrase.count > 0) deliver() else fail(explain(lastError))
            if (route.own) {
                if (mic == null) record()
                open()
            } else if (mic != null) {
                phrase.commit()
                if (phrase.count == 0 && (mic?.voicedMs ?: 0) > 200) listener.onAgain()
                ready = false
                mic?.stop()
                mic = null
                reopen(200) // Микрофону нужно время, чтобы освободиться.
            } else open()
        }

        private fun open() {
            closeSession()
            phrase.drop()
            session = Session(routes[at]).also { it.open() }
        }

        private fun reopen(delay: Long) {
            closeSession()
            val route = at
            ui(delay) { if (session == null && finishBy == 0L && at == route) open() }
        }

        private fun closeSession() { session?.close(); session = null }

        override fun close() { closeSession(); super.close() }

        /** Микрофон занят или не открылся: пробуем отдать запись самой службе. */
        override fun micBroken() {
            mic = null
            closeSession()
            val classic = routes.indexOfFirst { !it.own }
            if (finishBy > 0) deliver() else if (classic >= 0 && at < classic) { at = classic - 1; next() } else fail(NO_MIC)
        }

        override fun tick(now: Long) {
            if (finishBy > 0) { if (now >= finishBy) deliver(); return }
            session?.let { s ->
                val f = s.feed
                val recorded = (mic?.size ?: 0) - resumeFrom > Mic.RATE
                if (f != null && recorded && s.readyAt > 0 && now - s.readyAt > 1200 && f.taken == 0) return next(unfit = true)
                if (s.readyAt == 0L && now - s.openedAt > 4000) return next()
            }
            val text = phrase.text()
            if (text.isEmpty()) {
                if (silent(now)) fail(NOT_HEARD)
                return
            }
            if (now - born > limit) return finish(byButton = false)
            val wait = pauseMs(pause, text) ?: return
            if (now >= deadline(textAt, mic?.voiceAt ?: 0, wait)) return finish(byButton = false)
            // Кусок уже окончательный — служба сама услышала тишину, ждать 700 мс незачем.
            val early = if (unfinished(text)) now - textAt >= 2000 else phrase.partial.isEmpty() || now - textAt >= QUIET_MS
            if (text != quietFor && early) {
                quietFor = text
                listener.onQuiet(text)
            }
        }

        override fun finish(byButton: Boolean) {
            if (finishBy > 0) return
            button = byButton
            val now = now()
            val talking = mic?.let { now - it.voiceAt < 400 } ?: false
            mic?.stop()
            listener.onLevel(0f)
            session?.end()
            finishBy = now + if (phrase.count == 0) 2500 else if (talking) 700 else 400
            if (session == null || (!byButton && phrase.partial.isEmpty())) deliver()
        }

        private fun deliver() {
            val route = routes.getOrNull(at.coerceAtMost(routes.lastIndex))
            if (route?.own == true && phrase.count > 0) memory.edit().remove(route.key).apply()
            val pieces = phrase.count.let { if (it > 1) tr(", кусков $it", ", pieces: $it") else "" }
            done(phrase.variants(), (if (route?.own == true) tr("своя запись", "own recording") else tr("запись службы", "service recording")) + ", ${route?.label}$pieces")
        }

        private fun heard(edit: () -> Unit, settled: Boolean = false) {
            val before = phrase.text()
            edit()
            val text = phrase.text()
            if (text == before || text.isEmpty()) return
            // Окончательный вариант куска лишь уточняет слова: паузу заново не отсчитываем.
            if (!settled || textAt == 0L) textAt = now()
            listener.onPartial(text)
        }

        private inner class Session(private val route: Route) : RecognitionListener {
            val feed = mic?.takeIf { route.own }?.let { Feed(it, resumeFrom) }
            val openedAt = now()
            var readyAt = 0L
            private var ended = false
            private val recognizer = SpeechRecognizer.createSpeechRecognizer(context, route.service)

            fun open() {
                recognizer.setRecognitionListener(this)
                recognizer.startListening(request())
                feed?.start()
            }

            fun end() { if (feed != null) feed.end() else recognizer.stopListening() }

            fun close() {
                recognizer.setRecognitionListener(null)
                recognizer.cancel()
                recognizer.destroy()
                feed?.close()
            }

            private fun request(): Intent {
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                if (Build.VERSION.SDK_INT >= 33 && feed != null) {
                    // Служба слушает нашу запись, пока мы её не закроем: паузы фразу не обрывают, писка нет.
                    i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, feed.input)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Mic.RATE)
                        .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                } else {
                    // С запасом: заканчиваем мы сами, а не служба на первой паузе. Часть служб эту просьбу слушает.
                    val wait = if (pause == Pause.Manual) 60_000 else 6_000
                    i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, wait)
                        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, wait)
                }
                return i
            }

            private fun live(f: () -> Unit) { if (session === this) f() }

            override fun onReadyForSpeech(params: Bundle?) = live {
                readyAt = now()
                if (feed == null) ready()
            }

            override fun onBeginningOfSpeech() = live {
                if (ended) { ended = false; heard({ phrase.commit() }, settled = true) }
            }

            override fun onEndOfSpeech() = live {
                ended = true
                skipHeard()
            }

            override fun onRmsChanged(rms: Float) = live { if (feed == null && finishBy == 0L) listener.onLevel(((rms + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(results: Bundle?) = live {
                results.variants().firstOrNull()?.let { t -> heard({ phrase.hear(t) }, settled = ended) }
            }

            override fun onSegmentResults(results: Bundle) = live {
                ended = false
                retries = 0
                heard({ phrase.commit(results.variants()) }, settled = true)
            }

            override fun onResults(results: Bundle?) = live {
                retries = 0
                heard({ phrase.commit(results.variants()) }, settled = true)
                over()
            }

            override fun onEndOfSegmentedSession() = live { heard({ phrase.commit() }, settled = true); over() }

            /** Служба закончила сама. Если пауза ещё не вышла, слушаем дальше и потом склеиваем. */
            private fun over() {
                if (finishBy > 0) return deliver()
                if (!ended) skipHeard()
                reopen(if (now() - openedAt < 500) 500 else 0)
            }

            private fun skipHeard() { feed?.let { resumeFrom = it.position } }

            override fun onError(error: Int) = live {
                lastError = error
                val nothing = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                val hopeless = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || error == ERROR_LANGUAGE || error == ERROR_LANGUAGE + 1
                // Этот звук второй раз не услышим, поэтому оставляем то, что успели разобрать.
                if (!nothing && (feed == null || ended)) heard({ phrase.commit() }, settled = true)
                when {
                    finishBy > 0 -> if (phrase.count > 0) deliver() else fail(explain(error))
                    nothing && (feed != null || phrase.count > 0) -> { heard({ phrase.commit() }, settled = true); skipHeard(); reopen(100) }
                    nothing -> fail(NOT_HEARD)
                    hopeless -> next()
                    retries++ < (if (error in NETWORK) 1 else 2) -> reopen(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 300 else 150)
                    error in NETWORK -> if (phrase.count > 0) deliver() else fail(explain(error))
                    feed != null -> {
                        // Служба ни разу не взяла звук и трижды отказала: через две такие неудачи больше её не мучаем.
                        if (feed.taken == 0) memory.edit().putInt(route.key, memory.getInt(route.key, 0) + 1).apply()
                        next()
                    }
                    phrase.count > 0 -> deliver()
                    else -> next()
                }
            }

            private fun Bundle?.variants(): List<String> =
                this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
        }
    }

    /**
     * Сначала способы со своей записью (Android 13+): без писка и без обрыва на паузах.
     * Потом обычные, где микрофон включает сама служба. На Xiaomi по умолчанию бывает выбран чужой сервис,
     * поэтому Google ставим первым.
     */
    private fun findRoutes(): List<Route> {
        val pm = context.packageManager
        val system = Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            ?.let(ComponentName::unflattenFromString)
        // Голос отдаём только Google, тому, что выбрано в телефоне, и тому, что стояло в нём с завода. Любое другое приложение могло назваться распознаванием.
        val found = pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).filter { r ->
            r.serviceInfo.packageName.let { it == TTS || it == SEARCH || it == system?.packageName } || r.serviceInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
        }.map { r ->
            val pkg = r.serviceInfo.packageName
            val name = ComponentName(pkg, r.serviceInfo.name)
            val version = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L)
            val label = if (pkg.startsWith("com.google.")) "Google" else runCatching { r.serviceInfo.applicationInfo.loadLabel(pm).toString() }.getOrDefault(pkg)
            Triple(name, label, "${name.flattenToShortString()}@$version")
        }
        fun rank(first: String, second: String) = { c: ComponentName ->
            when {
                c.packageName == first -> 0
                c.packageName == second -> 1
                c == system -> 2
                c.packageName.startsWith("com.google.") -> 3
                else -> 4
            }
        }
        val own = if (Build.VERSION.SDK_INT < 33) emptyList()
        else found.filter { memory.getInt(it.third, 0) < UNFIT }.sortedBy { rank(TTS, SEARCH)(it.first) }
        val classic = found.sortedBy { rank(SEARCH, TTS)(it.first) }
        return own.map { Route(it.first, it.second, true, it.third) } + classic.map { Route(it.first, it.second, false, it.third) }
    }

    private fun explain(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NOT_HEARD
        in NETWORK -> tr("Распознаванию речи нужен интернет. Проверь связь.", "Speech recognition needs internet. Check your connection.")
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> NO_MIC
        else -> tr("Распознавание речи не запустилось (код $error). Напиши вопрос или попробуй ещё раз.", "Speech recognition didn't start (code $error). Type your question or try again.")
    }

    // ---------- Gemini ----------

    private inner class GeminiTake(private val lang: String, pause: Pause, private val key: String) : Take(pause) {
        private val scope: CoroutineScope = MainScope()
        private val client = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
        private var job: Job? = null
        @Volatile private var call: Call? = null
        private var text = ""
        /** До какого голоса дошла расшифровка: сказал что-то ещё — она устарела. */
        private var textFor = 0L
        private var askedFor = 0L
        private var drafts = 0
        private var finishing = false

        override fun begin() { super.begin(); record() }

        override fun tick(now: Long) {
            if (finishing) return
            val m = mic ?: return
            if (m.voicedMs == 0) { if (silent(now)) fail(NOT_HEARD); return }
            if (now - born > limit) return finish(byButton = false)
            val known = if (textFor == m.voiceAt) text else ""
            val wait = pauseMs(pause, known) ?: return
            val quiet = now - m.voiceAt
            if (quiet >= wait) return finish(byButton = false)
            // Расшифровываем, пока идёт пауза: к её концу текст уже готов. Не больше трёх раз, лимит 300 в день.
            if (quiet >= QUIET_MS && askedFor != m.voiceAt && drafts < 3) { drafts++; transcribe(m) }
        }

        override fun finish(byButton: Boolean) {
            if (finishing) return
            val m = mic ?: return
            button = byButton
            finishing = true
            m.stop()
            listener.onLevel(0f)
            when {
                m.voicedMs == 0 && !byButton -> fail(NOT_HEARD)
                textFor == m.voiceAt && text.isNotEmpty() -> deliver()
                askedFor != m.voiceAt || job?.isActive != true -> transcribe(m)
            }
        }

        private fun transcribe(m: Mic) {
            drop()
            val upTo = m.voiceAt
            askedFor = upTo
            job = scope.launch {
                try {
                    val heard = request(m.wav())
                    textFor = upTo
                    if (heard.isNotEmpty() && heard != text) { text = heard; listener.onPartial(heard) }
                    if (finishing) deliver()
                    else if (m.voiceAt == upTo && text.isNotEmpty() && pause != Pause.Manual) listener.onQuiet(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Черновик не удался — не страшно, в конце попробуем ещё раз.
                    if (finishing) fail(explain(e), when ((e as? ApiError)?.trouble) { Trouble.Key -> Help.Keys; Trouble.DayLimit, Trouble.MinuteLimit -> Help.Voice; else -> null })
                }
            }
        }

        private suspend fun request(wav: ByteArray): String = withContext(Dispatchers.IO) {
            val audio = JSONObject().put("type", "audio").put("mime_type", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP))
            val body = JSONObject().put("model", "gemini-transcribe-1").put("store", false).put("input", JSONArray().put(audio))
                .put("generation_config", JSONObject().put("transcription_config", JSONObject().put("language_codes", JSONArray().put(lang))))
            val req = Request.Builder().url("${Endpoints.gemini}/v1beta/interactions")
                .header("x-goog-api-key", key).post(body.toString().toRequestBody(Gemini.JSON)).build()
            client.newCall(req).also { call = it }.execute().use { r ->
                val answer = r.body.string()
                if (!r.isSuccessful) throw Gemini.errorFrom(r.code, answer)
                transcript(answer)
            }
        }

        private fun deliver() = done(listOf(text).filter { it.isNotEmpty() }, tr("своя запись, Gemini, расшифровок ${drafts.coerceAtLeast(1)}", "own recording, Gemini, transcripts: ${drafts.coerceAtLeast(1)}"))

        private fun explain(e: Exception) = when {
            e is ApiError && e.code == VERIFY -> VERIFY_HELP
            e is ApiError && e.code == "authentication" -> tr("Ключ Gemini не подошёл для расшифровки голоса. Проверь его.", "The Gemini key didn't work for transcribing speech. Check it.")
            e is ApiError && (e.code == "quota_exceeded" || "limit" in e.code || "exhausted" in e.code || "too_many" in e.code) ->
                tr("Закончился лимит расшифровки голоса у Gemini. Выбери распознавание Google или напиши вопрос.", "Gemini's speech limit is used up. Switch to Google recognition or type your question.")
            e is ApiError -> tr("Не получилось разобрать голос (код ${e.code}). Повтори или напиши вопрос.", "Couldn't make out the speech (code ${e.code}). Say it again or type.")
            e is IOException -> tr("Нет связи с сервером. Проверь интернет.", "Can't reach the server. Check your internet.")
            else -> tr("Не получилось разобрать голос. Повтори или напиши вопрос.", "Couldn't make out the speech. Say it again or type.")
        }

        private fun drop() { job?.cancel(); call?.cancel() }

        override fun close() { drop(); scope.cancel(); super.close() }
    }

    companion object {
        private const val TICK_MS = 60L
        private const val QUIET_MS = 700L
        private const val UNFIT = 2
        private const val TTS = "com.google.android.tts"
        private const val SEARCH = "com.google.android.googlequicksearchbox"
        /** ERROR_LANGUAGE_NOT_SUPPORTED, следом идёт ERROR_LANGUAGE_UNAVAILABLE (обе с Android 12). */
        private const val ERROR_LANGUAGE = 12
        private val NETWORK = setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
        val NOT_HEARD get() = tr("Не расслышал. Нажми на микрофон и повтори или напиши вопрос.", "Didn't hear you. Tap the mic and try again, or type your question.")
        val NO_MIC get() = tr("Нет доступа к микрофону. Возможно, он занят звонком. Если нет, разреши его в настройках телефона для Nortex Ask и для приложения Google.", "No access to the microphone. A call may be using it. If not, allow it in the phone settings for Nortex Ask and for the Google app.")

        private fun now() = SystemClock.elapsedRealtime()

        private fun seconds(ms: Long?) = if (ms == null) tr("вручную", "manual") else String.format(Lang.locale, tr("%.1f с", "%.1f s"), ms / 1000f)

        /** Текст из ответа Interactions API без потока. */
        fun transcript(json: String): String {
            val steps = JSONObject(json).optJSONArray("steps") ?: return ""
            return (0 until steps.length()).mapNotNull { steps.optJSONObject(it) }
                .filter { it.optString("type") == "model_output" }
                .mapNotNull { it.optJSONArray("content") }
                .flatMap { c -> (0 until c.length()).mapNotNull { c.optJSONObject(it) } }
                .filter { it.optString("type") == "text" }
                .joinToString(" ") { it.optString("text").trim() }.replace(Regex("\\s+"), " ").trim()
        }
    }
}
