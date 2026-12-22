package app.nortex.ask

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class AnswererTest {
    private val first = "первая"
    private val second = "вторая"
    private val busy = ApiError("service_unavailable", "", 503)

    /** Один заход к модели: что она сделает. */
    private class Script(val steps: MutableList<suspend ((String) -> Unit) -> Round>) : Model {
        val asked = mutableListOf<String>()
        val inputs = mutableListOf<String>()
        val previous = mutableListOf<String?>()
        override suspend fun ask(model: String, system: String, input: JSONArray, previousId: String?, tools: JSONArray?, onText: (String) -> Unit): Round {
            asked += model
            inputs += input.toString()
            previous += previousId
            return steps.removeAt(0)(onText)
        }
    }

    private class NoTools : Tools {
        val ran = mutableListOf<String>()
        override fun declarations() = JSONArray()
        override suspend fun run(call: ToolCall): String { ran += call.name; return "данные" }
    }

    private val drafts = mutableListOf<Draft>()
    private var day = LocalDate.of(2026, 12, 22)
    private val spent = Spent(listOf(first, second)) { day }
    private val tools = NoTools()

    private fun script(vararg s: suspend ((String) -> Unit) -> Round) = Script(s.toMutableList())
    private suspend fun TestScope.ask(model: Model, previous: String? = null, history: String = "") =
        Answerer(model, tools, spent, Trace { currentTime }, show = drafts::add).answer("", "вопрос", previous, history)

    private fun ok(text: String, id: String = "id"): suspend ((String) -> Unit) -> Round = { say -> say(text); Round(id, emptyList()) }

    @Test fun `обрыв на полуслове лечит запасная модель, текст не пропадает`() = runTest {
        val m = script({ say -> say("Капибара — самый"); throw ApiError("cut", "") }, { say -> say("Это"); say(" самый крупный грызун в мире."); Round("b", emptyList()) })
        val a = ask(m)
        assertEquals("Это самый крупный грызун в мире.", a.text)
        assertEquals("b", a.id)
        assertEquals(listOf(first, second), m.asked)
        // После первых слов экран ни разу не пустел и текст не становился короче.
        val lengths = drafts.map { it.text.length }
        assertEquals(lengths.sorted(), lengths)
        assertTrue(drafts.any { it.text == "Капибара — самый" && it.note != null })
        assertEquals(null, drafts.last().note)
    }

    @Test fun `пропала связь посреди ответа, повторяет та же модель`() = runTest {
        val m = script({ say -> say("Начало"); throw IOException("reset") }, { throw IOException("нет сети") }, ok("Начало и конец."))
        assertEquals("Начало и конец.", ask(m).text)
        assertEquals(listOf(first, first, first), m.asked)
        assertTrue(drafts.drop(1).all { it.text.startsWith("Начало") })
    }

    @Test fun `связи нет совсем, сдаёмся за несколько секунд`() = runTest {
        val offline: suspend ((String) -> Unit) -> Round = { throw IOException("offline") }
        try { ask(script(offline, offline, offline, offline)); fail() } catch (e: IOException) { }
        assertTrue("ждали $currentTime", currentTime in 1_000..6_000)
    }

    @Test fun `перегруз сразу отдаёт вопрос запасной модели`() = runTest {
        val m = script({ throw busy }, ok("Да."))
        assertEquals("Да.", ask(m).text)
        assertEquals(listOf(first, second), m.asked)
        assertEquals(0L, currentTime)
    }

    @Test fun `дневной лимит запоминается до завтра`() = runTest {
        val quota = ApiError("quota_exceeded", "", 429)
        ask(script({ throw quota }, ok("Да.")))
        val m = script(ok("Да."))
        ask(m)
        assertEquals(listOf(second), m.asked)
        day = day.plusDays(1)
        val next = script(ok("Да."))
        ask(next)
        assertEquals(listOf(first), next.asked)
    }

    @Test fun `лимит кончился у обеих моделей`() = runTest {
        val quota: suspend ((String) -> Unit) -> Round = { throw ApiError("quota_exceeded", "", 429) }
        val m = script(quota, quota)
        try { ask(m); fail() } catch (e: ApiError) { assertEquals(Trouble.DayLimit, e.trouble) }
        assertEquals(2, m.asked.size)
    }

    @Test fun `неверный ключ не повторяем`() = runTest {
        val m = script({ throw ApiError("authentication", "", 401) })
        try { ask(m); fail() } catch (e: ApiError) { assertEquals(Trouble.Key, e.trouble) }
        assertEquals(1, m.asked.size)
    }

    @Test fun `модель молчит, отвечает запасная`() = runTest {
        val m = script({ awaitCancellation() }, { say -> delay(500); say("Да."); Round("b", emptyList()) })
        assertEquals("Да.", ask(m).text)
        assertEquals(Answerer.HEDGE_MS + 500, currentTime)
    }

    @Test fun `первая ожила раньше запасной, ответы не смешались`() = runTest {
        val m = script(
            { say -> delay(3_200); say("Раз"); delay(1_000); say(" два."); Round("a", emptyList()) },
            { say -> delay(600); say("Чужое"); Round("b", emptyList()) },
        )
        val a = ask(m)
        assertEquals("Раз два.", a.text)
        assertEquals("a", a.id)
        assertFalse(drafts.any { "Чужое" in it.text })
    }

    @Test fun `первая висит, запасная упала, третья попытка отвечает`() = runTest {
        val m = script({ awaitCancellation() }, { throw busy }, ok("Да."))
        assertEquals("Да.", ask(m).text)
        assertTrue("ждали $currentTime", currentTime <= 2 * Answerer.HEDGE_MS)
    }

    @Test fun `зависшие модели не держат человека минуту`() = runTest {
        val hang: suspend ((String) -> Unit) -> Round = { delay(12_000); throw ApiError("timeout", "") }
        try { ask(script(hang, hang, hang, hang, hang, hang)); fail() } catch (e: ApiError) { assertEquals(Trouble.Busy, e.trouble) }
        assertTrue("ждали $currentTime", currentTime < 35_000)
    }

    @Test fun `пустой ответ считается сбоем`() = runTest {
        assertEquals("Да.", ask(script({ Round("a", emptyList()) }, ok("Да."))).text)
    }

    @Test fun `инструмент, потом обрыв, потом ответ`() = runTest {
        val m = script(
            { say -> say("Сейчас поищу"); Round("a", listOf(ToolCall("1", "web_search", JSONObject()))) },
            { throw busy }, ok("Готово.", "c"),
        )
        val a = ask(m)
        assertEquals("Готово.", a.text)
        assertEquals("c", a.id)
        assertEquals(listOf("web_search"), tools.ran)
        assertEquals(listOf(null, "a", "a"), m.previous)
        assertTrue(m.inputs[2].contains("function_result"))
    }

    @Test fun `страница из поиска не заставит искать пятьдесят раз`() = runTest {
        val m = script({ Round("a", List(50) { ToolCall("$it", "web_search", JSONObject()) }) }, ok("Готово."))
        assertEquals("Готово.", ask(m).text)
        assertEquals(4, tools.ran.size)
        // На каждый вызов сервер ждёт ответа, иначе откажет.
        assertEquals(50, Regex("function_result").findAll(m.inputs[1]).count())
    }

    @Test fun `сервер забыл разговор, продолжаем по тексту`() = runTest {
        val m = script({ throw ApiError("not_found", "", 404) }, ok("Да."))
        assertEquals("Да.", ask(m, previous = "старый", history = "ПРОШЛОЕ ").text)
        assertEquals(listOf("старый", null), m.previous)
        assertTrue(m.inputs[1].contains("ПРОШЛОЕ вопрос"))
    }

    @Test fun `фото идёт перед вопросом`() {
        val content = Answerer.userInput("что это", "QUJD").getJSONObject(0).getJSONArray("content")
        assertEquals("image", content.getJSONObject(0).getString("type"))
        assertEquals("QUJD", content.getJSONObject(0).getString("data"))
        assertEquals("image/jpeg", content.getJSONObject(0).getString("mime_type"))
        assertEquals("что это", content.getJSONObject(1).getString("text"))
        assertEquals(1, Answerer.userInput("что это").getJSONObject(0).getJSONArray("content").length())
    }

    @Test fun `сервер забыл разговор о фото, показываем его ещё раз`() = runTest {
        val m = script({ throw ApiError("not_found", "", 404) }, ok("Кружка."))
        Answerer(m, tools, spent, Trace { currentTime }, show = drafts::add).answer("", "а цвет?", "старый", "ПРОШЛОЕ ") { "СТАРОЕФОТО" }
        assertFalse(m.inputs[0].contains("image"))
        assertTrue(m.inputs[1].contains("СТАРОЕФОТО") && m.inputs[1].contains("ПРОШЛОЕ а цвет?"))
    }

    @Test fun `про фото модель узнаёт, только когда оно есть`() {
        fun prompt(seen: Boolean) = systemPrompt("сейчас", "", "", "", hasSearch = true, seen = seen)
        assertTrue(prompt(true).contains("приложено фото"))
        assertFalse(prompt(false).contains("фото,"))
    }
}
