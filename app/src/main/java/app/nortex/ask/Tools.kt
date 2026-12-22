package app.nortex.ask

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class Source(val n: Int, val title: String, val url: String) {
    val site: String
        get() = runCatching { url.toHttpUrl().host.removePrefix("www.") }.getOrDefault(url)
}

/** [credit]: автор и лицензия. Подписывать их просят и лицензии Creative Commons, и правила Openverse. */
data class Picture(val thumb: String, val page: String, val title: String, val credit: String = "") {
    /** Что стоит под фото. У картинок со страниц автора мы не знаем, называем сайт. */
    val caption get() = credit.ifEmpty { Source(0, "", page).site }

    companion object {
        /** «Имя, CC BY-SA 4.0». Без автора остаётся одна лицензия, а общественное достояние подписано только автором: так имя помещается. */
        fun credit(j: JSONObject): String {
            val name = j.text("license").lowercase()
            val creator = j.text("creator").trim()
            if (name == "pdm" && creator.isNotEmpty()) return creator
            val license = when (name) {
                "" -> ""
                "pdm" -> tr("общественное достояние", "public domain")
                "cc0" -> "CC0"
                else -> "CC ${name.uppercase()} ${j.text("license_version")}".trim()
            }
            return listOf(creator, license).filter(String::isNotEmpty).joinToString()
        }
    }
}

/** Нумерует источники сквозь весь разговор, чтобы сноски [n] не путались в уточнениях. */
class SourceBook {
    private val all = mutableListOf<Source>()

    @Synchronized
    fun add(title: String, url: String): Source =
        all.find { it.url == url } ?: Source(all.size + 1, title.ifBlank { url }, url).also { all += it }

    @Synchronized
    fun get(n: Int): Source? = all.getOrNull(n - 1)

    @Synchronized
    fun list(): List<Source> = all.toList()
}

/** Где находится человек. Помогает поиску и ценам. */
data class Where(val country: String = "", val code: String = "", val currency: String = "")

class ToolBox(
    http: OkHttpClient,
    private val exaKey: String,
    private val book: SourceBook,
    private val rates: Rates,
    private val where: Where = Where(),
    private val photos: Boolean = true,
    /** Ждём здесь перед запросом к Exa: пока человек не договорил, поиски можно не тратить. */
    private val beforeSearch: suspend () -> Unit = {},
    /** Энциклопедия ключа не просит. Выключена вместе с поиском, когда человек выбрал «Никогда». */
    private val wiki: Boolean = true,
    /** Exa ответила, значит, засчитала поиск. */
    private val onSearch: () -> Unit = {},
    /** Фото ищутся отдельно, чтобы текст ответа их не ждал. */
    private val onImages: (query: String, queryEn: String) -> Unit = { _, _ -> },
) : Tools {
    private val http = http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()

    val hasSearch get() = exaKey.isNotEmpty()

    override fun declarations(): JSONArray = JSONArray().apply {
        if (hasSearch) put(
            fn(
                "web_search",
                "Поиск по интернету. Нужен для новостей, цен, дат выхода, результатов матчей, недавних событий и любых фактов, в которых ты не уверен.",
                "query" to "Полный самодостаточный запрос, без местоимений"
            )
        )
        if (wiki) put(
            fn(
                "wikipedia",
                "Статьи Википедии: люди, места, история, наука, техника, книги, фильмы. Для точных дат, чисел и определений, когда " +
                    (if (hasSearch) "поиска мало или он не ответил. Для новостей и цен не годится." else "не уверен в факте. Для новостей и цен не годится."),
                "query" to "О чём статья, коротко, на языке раздела",
                "lang" to "Раздел: ru, en, ro, uk. Обычно язык вопроса, а если тема зарубежная и узкая, то en"
            )
        )
        if (photos) put(
            fn(
                "show_images",
                "Показать пользователю картинки. Вызывай, когда важно увидеть предмет: как выглядит, что это за место, животное, блюдо, вещь.",
                "query" to "Что показать, на русском",
                "query_en" to "То же на английском"
            )
        )
        put(fn("weather", "Погода сейчас и прогноз на 5 дней.", "place" to "Город или место на русском"))
        put(
            fn(
                "currency",
                "Курс валют на сегодня.",
                "from" to "Код валюты ISO, например USD",
                "to" to "Код валюты ISO, например MDL"
            )
        )
    }

    override suspend fun run(call: ToolCall): String = try {
        fun arg(name: String) = call.args.optString(name).trim()
        when (call.name) {
            // Модель помнит инструменты из начала разговора, а настройку могли поменять посередине.
            "web_search" -> if (hasSearch) webSearch(arg("query")) else "Поиска сейчас нет. Ответь по своим знаниям и предупреди, что данные могли устареть."
            "wikipedia" -> if (wiki) wikipedia(arg("query"), arg("lang").lowercase()) else "Википедия выключена в настройках. Ответь по своим знаниям."
            "show_images" -> if (!photos) "Фото выключены в настройках." else {
                onImages(arg("query"), arg("query_en"))
                "Фото появятся рядом с ответом сами. Отвечай, не дожидаясь их и не описывая, что на них."
            }
            "weather" -> weather(arg("place"))
            "currency" -> currency(arg("from"), arg("to"))
            else -> "Такого инструмента нет."
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "$FAILED: ${e.message ?: e.javaClass.simpleName}. Ответь по своим знаниям и предупреди, что данные могут быть неточными."
    }

    private suspend fun exa(query: String, count: Int): List<JSONObject> {
        val body = JSONObject()
            .put("query", query)
            .put("type", "lite")
            .put("numResults", count)
            .put("contents", JSONObject().put("highlights", JSONObject().put("maxCharacters", 700)))
        if (where.code.isNotEmpty()) body.put("userLocation", where.code.uppercase())
        suspend fun send() = fetch(
            Request.Builder().url("${Endpoints.exa}/search").header("x-api-key", exaKey)
                .post(body.toString().toRequestBody(Gemini.JSON)).build()
        )
        beforeSearch()
        val answer = try {
            send()
        } catch (e: ApiError) {
            // Тип lite отклоняет незнакомые параметры. Страна полезна, но ответ важнее.
            if (e.http != 400 || body.remove("userLocation") == null) throw e
            send()
        }
        onSearch()
        return JSONObject(answer).optJSONArray("results").objects()
    }

    suspend fun webSearch(query: String): String = coroutineScope {
        // Цены ищем в стране пользователя, иначе приходят магазины со всего мира.
        val place = if (where.country.isNotEmpty() && Money.isPrice(query) && !query.contains(where.country, true)) ", ${where.country}" else ""
        val table = async {
            if (where.currency.isEmpty()) null
            else withTimeoutOrNull(2_000) { runCatching { rates.of(where.currency) }.getOrNull() }
        }
        val results = exa(query + place, 6)
        if (results.isEmpty()) return@coroutineScope "Ничего не найдено."
        val known = table.await()
        var converted = false
        val text = results.joinToString("\n\n") { r ->
            val s = book.add(r.text("title"), r.optString("url"))
            val date = r.optString("publishedDate").take(10)
            val raw = r.optJSONArray("highlights")?.let { h -> (0 until h.length()).joinToString(" … ") { h.optString(it) } }.orEmpty()
            val text = if (known == null) raw else Money.annotate(raw, where.currency, known.rates)
            if (text != raw) converted = true
            "[${s.n}] ${s.title} (${s.site}${if (date.isNotEmpty()) ", $date" else ""})\n$text"
        }
        if (!converted) text
        else "$text\n\n[${rateSource().n}] Пересчёт после знака ≈ сделан по среднему курсу на сегодня."
    }

    /** Начала трёх подходящих статей. */
    private suspend fun wikipedia(query: String, lang: String): String {
        val url = url(
            "${Endpoints.wiki(lang)}/w/api.php", "action" to "query", "generator" to "search", "gsrsearch" to query, "gsrlimit" to "3",
            "prop" to "extracts|info", "exintro" to "1", "explaintext" to "1", "exchars" to "1200", "exlimit" to "3", "inprop" to "url",
            "redirects" to "1", "format" to "json", "formatversion" to "2",
        )
        // Правила Википедии: программа называет себя и адрес, где найти автора.
        val answer = fetch(Request.Builder().url(url).header("User-Agent", "NortexAsk/${BuildConfig.VERSION_NAME} (https://github.com/${Updates.REPO})").build())
        val pages = (JSONObject(answer).optJSONObject("query")?.optJSONArray("pages")).objects().sortedBy { it.optInt("index") }.filter { it.text("extract").isNotBlank() }
        if (pages.isEmpty()) return "В Википедии ничего не нашлось."
        return pages.joinToString("\n\n") { p ->
            val s = book.add("${p.text("title")} — ${tr("Википедия", "Wikipedia")}", p.optString("fullurl"))
            // Знаки ударения мешают и читать, и искать.
            "[${s.n}] ${s.title}\n${p.text("extract").replace("\u0301", "")}"
        }
    }

    private fun rateSource() = book.add("Exchange Rate API", "https://www.exchangerate-api.com")

    suspend fun findImages(query: String, queryEn: String): List<Picture> {
        val photos = runCatching { openverse(queryEn.ifEmpty { query }) }.getOrDefault(emptyList())
        // У Openverse 10 бесплатных поисков в день, дальше берём картинки со страниц из Exa.
        val more = if (photos.size >= 2 || !hasSearch) emptyList() else runCatching { exaImages(query) }.getOrDefault(emptyList())
        return (photos + more).distinctBy { it.thumb }.take(12)
    }

    private suspend fun openverse(query: String): List<Picture> =
        JSONObject(fetch(get(url("${Endpoints.photos}/v1/images/", "q" to query, "page_size" to "20", "mature" to "false"))))
            .optJSONArray("results").objects()
            .filter { it.optInt("width") >= 480 }
            .map { Picture(it.optString("thumbnail"), it.optString("foreign_landing_url"), it.text("title"), Picture.credit(it)) }

    private suspend fun exaImages(query: String): List<Picture> =
        exa(query, 10).filter { it.optString("image").startsWith("https://") }
            .map { Picture(it.optString("image"), it.optString("url"), it.text("title")) }
            .distinctBy { it.thumb }

    private suspend fun weather(place: String): String {
        val p = http.findPlace(place) ?: return "Место «$place» не найдено."
        val url = url(
            "${Endpoints.weather}/v1/forecast",
            "latitude" to p.lat.toString(), "longitude" to p.lon.toString(),
            "current" to "temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m",
            "daily" to "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max",
            "wind_speed_unit" to "ms", "timezone" to "auto", "forecast_days" to "5",
        )
        val w = JSONObject(fetch(get(url)))
        val c = w.getJSONObject("current")
        val d = w.getJSONObject("daily")
        val s = book.add("Open-Meteo", "https://open-meteo.com/")
        val days = d.getJSONArray("time")
        return buildString {
            append("[${s.n}] ${p.name}, ${p.country}. Сейчас ${c.optDouble("temperature_2m")}°, ")
            append("ощущается ${c.optDouble("apparent_temperature")}°, ${sky(c.optInt("weather_code"))}, ")
            append("ветер ${c.optDouble("wind_speed_10m")} м/с, влажность ${c.optInt("relative_humidity_2m")}%.\n")
            for (i in 0 until days.length()) {
                append("${days.getString(i)}: ${d.getJSONArray("temperature_2m_min").optDouble(i)}…")
                append("${d.getJSONArray("temperature_2m_max").optDouble(i)}°, ${sky(d.getJSONArray("weather_code").optInt(i))}, ")
                append("осадки ${d.getJSONArray("precipitation_probability_max").optInt(i)}%\n")
            }
        }
    }

    private suspend fun currency(from: String, to: String): String {
        val a = from.uppercase()
        val b = to.uppercase()
        require(a.matches(Regex("[A-Z]{3}")) && b.matches(Regex("[A-Z]{3}"))) { "нужны коды валют ISO" }
        val t = rates.of(a)
        val rate = t.rates[b] ?: return "Курс $a к $b не найден."
        return "[${rateSource().n}] 1 $a = $rate $b, обновлено ${t.updated}. Это средний рыночный курс, в банке будет немного другой."
    }

    /** Почему поиск сегодня уже не заработает. Человек увидит это под ответом. */
    @Volatile var trouble: String? = null
        private set

    private suspend fun fetch(req: Request): String {
        val (code, text) = http.text(req)
        if (code !in 200..299) {
            if (req.url.toString().startsWith(Endpoints.exa)) when (code) {
                401, 403 -> trouble = tr("Поиск не сработал: ключ Exa не подошёл", "Search failed: the Exa key didn't work")
                402 -> trouble = tr("Поиск не сработал: закончился месячный лимит Exa", "Search failed: the monthly Exa limit is used up")
            }
            throw ApiError("http_$code", explain(req, code), code)
        }
        return text
    }

    private fun explain(req: Request, code: Int) = when {
        !req.url.toString().startsWith(Endpoints.exa) -> "сервис ответил ошибкой $code"
        code == 401 || code == 403 -> "ключ Exa не подошёл"
        code == 402 -> "закончился месячный лимит Exa"
        else -> "поиск ответил ошибкой $code"
    }

    companion object {
        const val FAILED = "Не получилось"

        // \b не годится: на части версий Java он не видит границ русских слов.
        private val FRESH = Regex(
            "сегодня|сейчас|новост|последн|свеж|вчера|завтра|актуальн|" +
                "(?<!\\p{L})(today|tonight|now|news|latest|newest|recent|recently|yesterday|tomorrow|currently|current|release date|who won|score)(?!\\p{L})|when (does|will|did|is) .*(come out|release|launch)|" +
                "когда (выйдет|выходит)|вышл?[аио]?(?!\\p{L})|вышел|релиз|кто (выиграл|победил)|сч[её]т матча|20(2[5-9]|3\\d)",
            RegexOption.IGNORE_CASE
        )
        private val OWN_TOOL = Regex(
            "погод|температур|дожд|курс|weather|temperature|(?<!\\p{L})rain|exchange rate|what time|what day|what date|который час|сколько (сейчас )?врем(я|ени)( сейчас)?( в [\\p{L}-]+)?[\\s?.!]*$|" +
                "какое (сегодня )?число|какая сегодня дата|какой (сегодня|сейчас) (день|месяц|год)|день недели",
            RegexOption.IGNORE_CASE
        )

        /** Вопрос явно про свежее: ищем сразу, не тратя лишний запрос к модели. */
        fun needsFresh(q: String) = (FRESH.containsMatchIn(q) || Money.isPrice(q)) && !OWN_TOOL.containsMatchIn(q)

        /** Искать ли, не спрашивая модель. Уточнение ([first] = false) без разговора непонятно, запрос для него составит она. */
        fun searchFirst(q: String, search: Search, first: Boolean) = first && when (search) {
            Search.Auto -> needsFresh(q)
            Search.Always -> !OWN_TOOL.containsMatchIn(q)
            Search.Never -> false
        }

        private fun fn(name: String, description: String, vararg params: Pair<String, String>) = JSONObject()
            .put("type", "function").put("name", name).put("description", description)
            .put(
                "parameters", JSONObject().put("type", "object")
                    .put("properties", JSONObject().apply {
                        params.forEach { (n, d) -> put(n, JSONObject().put("type", "string").put("description", d)) }
                    })
                    .put("required", JSONArray(params.map { it.first }))
            )

        private fun sky(code: Int) = when (code) {
            0 -> "ясно"
            1, 2 -> "малооблачно"
            3 -> "пасмурно"
            45, 48 -> "туман"
            in 51..57 -> "морось"
            in 61..67 -> "дождь"
            in 71..77 -> "снег"
            in 80..82 -> "ливень"
            85, 86 -> "снегопад"
            in 95..99 -> "гроза"
            else -> String.format(Locale.ROOT, "код погоды %d", code)
        }
    }
}
