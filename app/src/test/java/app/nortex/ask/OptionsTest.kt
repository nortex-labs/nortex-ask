package app.nortex.ask

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Настройки ответа: длина, фото, поиск. И «Очистить всё». */
class OptionsTest {
    private fun prompt(search: Search = Search.Auto, length: Length = Length.Normal, hasSearch: Boolean = true, photos: Boolean = true) =
        systemPrompt("22 декабря 2026", "Кишинёв", "Молдова", "MDL", hasSearch, search, length, photos)

    @Test fun `длина меняет только разбор, первый абзац всегда прямой ответ`() {
        Length.entries.forEach { assertTrue("$it", "прямой ответ, одно-два коротких предложения" in prompt(length = it)) }
        val (short, normal, long) = Length.entries.map { prompt(length = it) }
        assertTrue("Только один абзац" in short && "150 слов" !in short)
        assertTrue("Обычно до 150 слов" in normal && "настройк" !in normal)
        assertTrue("250–400 слов" in long && "150 слов" !in long)
        // Просьба в разговоре сильнее настройки.
        listOf(short, long).forEach { assertTrue("важнее настройки" in it) }
        // Вставки не сбили отступы.
        Length.entries.forEach { l -> assertFalse("$l", prompt(length = l).lines().any { it.startsWith(" ") }) }
    }

    @Test fun `модель знает, как настроен поиск`() {
        assertTrue("проверяй через web_search" in prompt(Search.Auto))
        assertTrue("обязательно вызови web_search" in prompt(Search.Always))
        prompt(Search.Never, hasSearch = false).let { assertTrue("выключен в настройках" in it && "web_search" !in it) }
        // Без ключа «всегда» ничем не отличается от «сам решает».
        assertEquals(prompt(Search.Auto, hasSearch = false), prompt(Search.Always, hasSearch = false))
        assertTrue("Поиска по интернету сейчас нет" in prompt(Search.Auto, hasSearch = false))
        assertTrue("Фото выключены" in prompt(photos = false) && "Фото" !in prompt())
    }

    @Test fun `когда искать, не спрашивая модель`() {
        fun first(q: String, s: Search) = ToolBox.searchFirst(q, s, first = true)
        listOf("столица Перу", "как выглядит капибара", "последние новости Молдовы", "какая дата выхода новой книги").forEach {
            assertTrue(it, first(it, Search.Always))
            assertFalse(it, first(it, Search.Never))
            assertEquals(it, ToolBox.needsFresh(it), first(it, Search.Auto))
        }
        // Для этого есть свои инструменты.
        listOf("какая погода завтра", "курс доллара", "который час", "сколько сейчас времени", "сколько времени в Токио?", "какой сегодня день").forEach {
            assertFalse(it, first(it, Search.Always))
            assertFalse(it, first(it, Search.Auto))
        }
        assertTrue(first("сколько времени варить яйца", Search.Always))
        // Уточнение без разговора искать бессмысленно.
        Search.entries.forEach { assertFalse(ToolBox.searchFirst("а сегодня?", it, first = false)) }
    }

    /** Сеть, в которой есть только подставные ответы: адрес → код и тело. */
    private class Net(val answer: (url: String, body: String) -> Pair<Int, String>) {
        val asked = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = req.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()
            asked += req.url.host
            val (code, text) = answer(req.url.toString(), body)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("").body(text.toResponseBody()).build()
        }.build()
        val exa get() = asked.count { "exa" in it }
    }

    private val found = """{"results":[{"title":"Сайт","url":"https://a.md/x","image":"https://a.md/1.jpg","highlights":["текст"]}]}"""
    private var searches = 0
    private fun box(net: Net, key: String = "test", photos: Boolean = true, where: Where = Where(), before: suspend () -> Unit = {}, wiki: Boolean = true, onImages: (String, String) -> Unit = { _, _ -> }) =
        ToolBox(net.http, key, SourceBook(), Rates(net.http), where, photos, before, wiki, { searches++ }, onImages)
    private fun ToolBox.names() = declarations().objects().map { it.getString("name") }
    private fun call(name: String) = ToolCall("1", name, JSONObject().put("query", "капибара").put("query_en", "capybara"))

    @Test fun `выключенных инструментов у модели нет`() = runBlocking {
        val net = Net { _, _ -> 200 to found }
        assertEquals(listOf("web_search", "wikipedia", "show_images", "weather", "currency"), box(net).names())
        assertEquals(listOf("web_search", "wikipedia", "weather", "currency"), box(net, photos = false).names())
        assertEquals(listOf("wikipedia", "show_images", "weather", "currency"), box(net, key = "").names())
        // Модель может вспомнить инструмент из начала разговора.
        val off = box(net, key = "", photos = false, wiki = false, onImages = { _, _ -> error("фото выключены") })
        assertTrue("Поиска сейчас нет" in off.run(call("web_search")))
        assertTrue("выключены" in off.run(call("show_images")))
        assertTrue("выключена" in off.run(call("wikipedia")))
        assertEquals(0, net.asked.size)
    }

    private val article = """{"query":{"pages":[{"index":2,"title":"Пустая","extract":" ","fullurl":"https://ru.wikipedia.org/wiki/0"},{"index":1,"title":"Капибара","extract":"Капиба\u0301ра — грызун.","fullurl":"https://ru.wikipedia.org/wiki/1"}]}}"""

    @Test fun `Википедия отвечает без ключа и попадает в источники`() = runBlocking {
        val urls = mutableListOf<String>()
        val net = Net { url, _ -> urls += url; 200 to article }
        val text = box(net, key = "").run(ToolCall("1", "wikipedia", JSONObject().put("query", "капибара").put("lang", "ru")))
        assertTrue(text, "Капибара — грызун." in text && text.startsWith("[1] Капибара — Википедия"))
        assertFalse("пустые статьи не берём", "Пустая" in text)
        assertEquals("ru.wikipedia.org", net.asked.single())
        assertEquals("поиски Exa не тратим", 0, searches)
        // Язык приходит от нейросети: чужой адрес из него не собрать.
        box(net).run(ToolCall("2", "wikipedia", JSONObject().put("query", "x").put("lang", "evil.com/?")))
        assertTrue(net.asked.last(), net.asked.last().endsWith(".wikipedia.org"))
    }

    @Test fun `считаем только засчитанные поиски`() = runBlocking {
        box(Net { _, _ -> 200 to found }).webSearch("капибара")
        assertEquals(1, searches)
        // Страну отклонили, повторили без неё: это один поиск.
        val picky = Net { _, body -> if ("userLocation" in body) 400 to "{}" else 200 to found }
        box(picky, where = Where(code = "MD")).webSearch("капибара")
        assertEquals(2, picky.exa)
        assertEquals(2, searches)
        assertTrue(box(Net { _, _ -> 402 to "{}" }).run(call("web_search")).startsWith(ToolBox.FAILED))
        assertEquals(2, searches)
    }

    @Test fun `фото из Exa тоже идут в счёт`() = runBlocking {
        val photo = """{"width":800,"thumbnail":"https://b.md/%d","foreign_landing_url":"p","title":"t"}"""
        val enough = Net { _, _ -> 200 to """{"results":[${photo.format(1)},${photo.format(2)}]}""" }
        assertEquals(2, box(enough).findImages("капибара", "capybara").size)
        assertEquals(0, searches)
        val over = Net { url, _ -> if ("exa" in url) 200 to found else 429 to "{}" }
        assertEquals("https://a.md/1.jpg", box(over).findImages("капибара", "capybara").single().thumb)
        assertEquals(1, searches)
        assertTrue(box(over, key = "").findImages("капибара", "capybara").isEmpty())
        assertEquals(1, over.exa)
    }

    @Test fun `пока человек не договорил, поиск ждёт`() = runBlocking {
        val net = Net { _, _ -> 200 to found }
        val sure = CompletableDeferred<Unit>()
        val box = box(net, before = { sure.await() })
        val dropped = async { box.webSearch("капиб") }
        val real = async { box.webSearch("капибара") }
        delay(50)
        assertEquals(0, net.exa)
        dropped.cancel()
        sure.complete(Unit)
        assertTrue("[1]" in real.await())
        assertEquals(1, net.exa)
        assertEquals(1, searches)
    }

    private fun talk(at: Long) = Talk().apply { turns += Turn("вопрос", "ответ", done = true); closedAt = at }

    @Test fun `сколько разговор можно продолжить`() {
        assertTrue(talk(0).fresh(9_000_000))
        assertTrue(talk(1_000).fresh(1_000 + Talk.KEEP_MS))
        assertFalse(talk(1_000).fresh(1_001 + Talk.KEEP_MS))
        assertFalse(Talk().started)
        assertFalse(Talk().apply { turns += Turn("в", error = "нет связи", done = true) }.started)
        assertTrue(Talk().apply { turns += Turn("ещё отвечает") }.started)
    }

    @Test fun `волна без дела тускнеет через минуту и уходит через 5`() {
        val minute = 60_000L
        listOf(0L to "Awake", minute - 1 to "Awake", minute to "Dim", 5 * minute - 1 to "Dim", 5 * minute to "Gone", 600 * minute to "Gone")
            .forEach { (idle, want) -> assertEquals("$idle", want, WaveEdge.restOf(idle).name) }
    }

    @Test fun `волну возвращает только потягивание, а не нажатие`() {
        listOf(0f to 0f, 5f to 3f, 12f to 0f, 15f to 60f, 15f to -60f).forEach { (inward, along) -> assertFalse("$inward $along", WaveEdge.pulls(inward, along)) }
        listOf(13f to 0f, 30f to 10f, 30f to -10f).forEach { (inward, along) -> assertTrue("$inward $along", WaveEdge.pulls(inward, along)) }
    }
}
