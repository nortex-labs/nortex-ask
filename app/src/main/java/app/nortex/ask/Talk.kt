package app.nortex.ask

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Подсказка на карточке. [help]: куда пойти, чтобы это исправить. */
class Hint(val text: String, val help: Help? = null)

/** [Phone]: настройки телефона для этого приложения, [Voice], [Keys] и [Call]: разделы наших. */
enum class Help { Phone, Voice, Keys, Call, Screen }

/** Кнопка под ошибкой. [Spare]: добавить ключ запасной нейросети. [Report]: причина непонятна, кроме «Повторить» предложим о ней сообщить. */
enum class Fix { None, Settings, Retry, Spare, Update, Report }

data class Turn(
    val question: String,
    val text: String = "",
    val status: String? = null,
    val note: String? = null,
    val pictures: List<Picture> = emptyList(),
    /** Фото ещё ищутся: место под них держим заранее, чтобы текст потом не прыгал. */
    val photosSoon: Boolean = false,
    /** Сколько фото открыто: «Ещё фото» добавляет по два. */
    val shown: Int = 2,
    val sources: Map<Int, Source> = emptyMap(),
    /** Непустой список: ждём, пока человек выберет валюту. */
    val currencies: List<String> = emptyList(),
    val error: String? = null,
    val code: String? = null,
    val fix: Fix = Fix.None,
    val timing: String? = null,
    val steps: List<String> = emptyList(),
    val done: Boolean = false,
    /** Файл фото, о котором спросили. */
    val photo: String? = null,
    /** Текст, выделенный в другом приложении. */
    val quote: String? = null,
    /** Кнопка под прошлым ответом. */
    val wish: Wish? = null,
)

/** «Короче» и «Подробнее» под ответом. [hint] видит только нейросеть. */
enum class Wish(private val ru: String, private val en: String, val hint: String) {
    Shorter(
        "Короче", "Shorter", "Дай свой прошлый ответ короче: только главное, одно-два предложения, без списков и разбора. " +
            "Инструменты не вызывай, всё нужное уже есть в разговоре."
    ),
    Longer(
        "Подробнее", "More detail", "Раскрой свой прошлый ответ подробнее: добавь причины, детали и примеры, которых в нём не было, а сказанное не повторяй. " +
            "Это важнее длины из настроек. Не хватает фактов: поищи."
    );

    val label get() = tr(ru, en)
    /** Язык приложения могли сменить уже после вопроса. */
    fun asked(question: String) = question == ru || question == en
}

/** Один разговор. Живёт дольше карточки и лежит в [History]: MIUI любит закрывать приложения. */
class Talk(val id: String = UUID.randomUUID().toString()) {
    val turns = mutableStateListOf<Turn>()
    val book = SourceBook()
    /** Последний целый ответ на сервере Gemini: от него продолжаются уточнения. */
    var lastId: String? = null
    /** Сколько первых реплик сервер знает. Остановленные и оборванные он не помнит, их досылаем текстом. */
    var known = 0
    /** Когда свернули карточку. 0: она сейчас открыта. */
    var closedAt = 0L
    /** Когда задан последний вопрос. Просмотр из истории это время не меняет. */
    var askedAt = 0L

    /** В избранном: сам не удаляется, сколько бы ни хранилась история. */
    var starred by mutableStateOf(false)

    /** Есть что продолжать: ответ получен или ещё идёт. */
    val started get() = turns.any { it.text.isNotEmpty() || !it.done }

    /** О чём разговор в конце: «Короче» и «Подробнее» сами ничего не говорят. */
    val topic get() = (turns.lastOrNull { t -> Wish.entries.none { it.asked(t.question) } } ?: turns.last()).let { topic(it.question, it.quote) }

    /** Последнее фото разговора, начиная с реплики [from]. */
    fun photo(from: Int = 0): String? = turns.drop(from).lastOrNull { it.photo != null }?.photo

    /** Карточка открыта или закрыта недавно. */
    fun fresh(now: Long) = closedAt == 0L || now - closedAt <= KEEP_MS

    /** Разговор текстом, начиная с реплики [from]: сервер эту часть забыл или не видел. */
    fun history(from: Int = 0): String {
        val told = turns.drop(from).filter { it.done && it.text.isNotEmpty() }.takeLast(4)
        if (told.isEmpty()) return ""
        return told.joinToString("\n\n", "<прошлый_разговор>\n", "\n</прошлый_разговор>\n\n") {
            val about = it.quote?.let { q -> "Выделенный текст: ${q.take(1500)}\n" }.orEmpty()
            "${about}Вопрос${if (it.photo != null) " по фото" else ""}: ${it.question}\nОтвет: ${it.text}"
        }
    }

    fun toJson(closedAt: Long): JSONObject = JSONObject()
        .put("id", id).put("askedAt", askedAt).put("closedAt", closedAt).put("lastId", lastId).put("starred", starred)
        .put("known", turns.take(known).count { it.done && it.text.isNotEmpty() })
        .put("sources", JSONArray(book.list().map { JSONObject().put("title", it.title).put("url", it.url) }))
        .put("turns", JSONArray(turns.filter { it.done && it.text.isNotEmpty() }.map { t ->
            JSONObject().put("question", t.question).put("photo", t.photo).put("quote", t.quote).put("text", t.text).put("shown", t.shown)
                .put("cited", JSONArray(t.sources.keys.toList()))
                .put("pictures", JSONArray(t.pictures.map {
                    JSONObject().put("thumb", it.thumb).put("page", it.page).put("title", it.title).put("credit", it.credit)
                }))
        }))

    companion object {
        const val KEEP_MS = 5 * 60_000L

        /** Вопрос для списков. «Объясни» без текста, о котором спросили, ничего не напомнит. */
        fun topic(question: String, quote: String?) = if (quote.isNullOrEmpty()) question else question + (if (question.last().isLetter()) ":" else "") + " «${quote.replace(Regex("\\s+"), " ").let { if (it.length > 80) it.take(80).trimEnd() + "…" else it }}»"

        fun fromJson(j: JSONObject) = Talk(j.optString("id").ifEmpty { UUID.randomUUID().toString() }).apply {
            closedAt = j.optLong("closedAt")
            askedAt = j.optLong("askedAt")
            lastId = j.optString("lastId").ifEmpty { null }
            known = j.optInt("known")
            starred = j.optBoolean("starred")
            j.optJSONArray("sources").objects().forEach { book.add(it.optString("title"), it.optString("url")) }
            j.optJSONArray("turns").objects().forEach { t ->
                val cited = t.optJSONArray("cited")
                turns += Turn(
                    question = t.optString("question"), photo = t.optString("photo").ifEmpty { null }, quote = t.optString("quote").ifEmpty { null }, text = t.optString("text"), shown = t.optInt("shown", 2),
                    pictures = t.optJSONArray("pictures").objects().map { Picture(it.optString("thumb"), it.optString("page"), it.optString("title"), it.optString("credit")) },
                    sources = (0 until (cited?.length() ?: 0)).mapNotNull { book.get(cited!!.optInt(it)) }.associateBy { it.n },
                    done = true,
                )
            }
        }
    }
}
