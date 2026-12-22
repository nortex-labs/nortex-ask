package app.nortex.ask

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test

class ParsingTest {
    private fun run(vararg lines: String): Pair<String, Round> {
        val text = StringBuilder()
        val p = InteractionParser { text.append(it) }
        lines.forEach(p::line)
        return text.toString() to p.result()
    }

    /** Формат взят из документации Gemini (thinking, streaming). */
    @Test fun `текст из потока`() {
        val (text, round) = run(
            "event: interaction.created",
            """data: {"interaction":{"id":"v1_xxx","status":"in_progress","object":"interaction","model":"gemini-helium"},"event_type":"interaction.created"}""",
            """data: {"index":0,"step":{"signature":"","summary":[{"text":"мысли","type":"text"}],"type":"thought"},"event_type":"step.start"}""",
            """data: {"index":0,"delta":{"signature":"Epo","type":"thought_signature"},"event_type":"step.delta"}""",
            """data: {"index":1,"step":{"content":[{"text":"Based on","type":"text"}],"type":"model_output"},"event_type":"step.start"}""",
            """data: {"index":1,"delta":{"text":" is the answer","type":"text"},"event_type":"step.delta"}""",
            """data: {"interaction":{"id":"v1_xxx","status":"completed"},"event_type":"interaction.completed"}""",
            "data: [DONE]",
        )
        assertEquals("Based on is the answer", text)
        assertEquals("v1_xxx", round.id)
        assertTrue(round.calls.isEmpty())
    }

    @Test fun `вызов инструмента частями и целиком`() {
        val (_, round) = run(
            """data: {"index":1,"step":{"id":"a1","signature":"s","type":"function_call","name":"weather","arguments":{}},"event_type":"step.start"}""",
            """data: {"index":1,"delta":{"arguments":"{\"place\":\"Киши","type":"arguments_delta"},"event_type":"step.delta"}""",
            """data: {"index":1,"delta":{"arguments":"нёв\"}","type":"arguments_delta"},"event_type":"step.delta"}""",
            """data: {"index":2,"step":{"id":"b2","type":"function_call","name":"currency","arguments":{"from":"USD","to":"MDL"}},"event_type":"step.start"}""",
        )
        assertEquals(listOf("weather", "currency"), round.calls.map { it.name })
        assertEquals("Кишинёв", round.calls[0].args.getString("place"))
        assertEquals("MDL", round.calls[1].args.getString("to"))
        assertEquals("b2", round.calls[1].id)
    }

    @Test fun `ошибка внутри потока`() {
        val e = assertThrows(ApiError::class.java) {
            run("""data: {"event_type":"error","error":{"code":"quota_exceeded","message":"limit"}}""")
        }
        assertEquals("quota_exceeded", e.code)
    }

    @Test fun `обрыв потока отличается от конца`() {
        val piece = """data: {"index":0,"step":{"content":[{"text":"Нача","type":"text"}],"type":"model_output"},"event_type":"step.start"}"""
        assertFalse(InteractionParser {}.apply { line(piece) }.finished)
        assertTrue(InteractionParser {}.apply { line(piece); line("""data: {"interaction":{"id":"a","status":"completed"},"event_type":"interaction.completed"}""") }.finished)
        assertTrue(InteractionParser {}.apply { line("""data: {"interaction":{"id":"a","status":"requires_action"},"event_type":"interaction.completed"}""") }.finished)
    }

    @Test fun `перегруз и лимит за минуту различаются`() {
        fun kind(http: Int, body: String) = Gemini.errorFrom(http, body).trouble
        assertEquals(Trouble.Busy, kind(503, """{"error":{"code":503,"message":"The model is overloaded.","status":"UNAVAILABLE"}}"""))
        assertEquals(Trouble.Busy, kind(503, """{"error":{"code":"service_unavailable","message":"x"}}"""))
        assertEquals(Trouble.Busy, kind(502, "<html>"))
        assertEquals(Trouble.MinuteLimit, kind(429, """{"error":{"code":"rate_limit_exceeded","message":"x"}}"""))
        assertEquals(Trouble.MinuteLimit, kind(429, """{"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED"}}"""))
        assertEquals("503 service_unavailable", Gemini.errorFrom(503, """{"error":{"code":"service_unavailable","message":"x"}}""").short())
    }

    @Test fun `неверный ключ узнаётся в любом виде`() {
        val old = """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""
        assertEquals("authentication", Gemini.errorFrom(400, old).code)
        assertEquals("authentication", Gemini.errorFrom(401, """{"error":{"code":"authentication","message":"x"}}""").code)
        assertEquals("rate_limit_exceeded", Gemini.errorFrom(429, """{"error":{"code":"rate_limit_exceeded","message":"x"}}""").code)
        val minute = """{"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED"}}"""
        val day = """{"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED","details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}]}}"""
        assertEquals("resource_exhausted", Gemini.errorFrom(429, minute).code)
        assertEquals("quota_exceeded", Gemini.errorFrom(429, day).code)
        assertEquals("http_502", Gemini.errorFrom(502, "<html>").code)
    }

    @Test fun `краткий ответ отделяется от разбора`() {
        assertEquals("Да." to "## Почему\n- раз", splitAnswer("Да.\n\n## Почему\n- раз\n"))
        assertEquals("Просто да." to "", splitAnswer("Просто да."))
    }

    @Test fun `разметка`() {
        val b = parseBlocks("Абзац\nтот же\n\n## Имя\n- один\n* два\n1. три\n```\nx  y\n```")
        assertEquals(
            listOf(
                Block.Paragraph("Абзац тот же"), Block.Heading("Имя"), Block.Item("•", "один"),
                Block.Item("•", "два"), Block.Item("1.", "три"), Block.Code("x  y")
            ), b
        )
    }

    private fun list(text: String) = parseBlocks(text).map { it as Block.Item }.map { "${it.level}${it.marker}${it.text}" }

    @Test fun `вложенные списки`() {
        assertEquals(listOf("0•а", "1•б", "2•в", "1•г", "0•д"), list("- а\n  - б\n    - в\n  - г\n- д"))
        // Отступы бывают любые: 3 под номером, 4, табуляция, один лишний пробел, пустые строки между пунктами.
        assertEquals(listOf("01.а", "1•б", "02.в", "1•г"), list("1. а\n   - б\n2. в\n\t* г"))
        assertEquals(listOf("0•а", "0•б", "1•в", "0•г"), list("- а\n\n - б\n\n     - в\n\n- г"))
        assertEquals(listOf("0•а", "1•б", "1•в"), list("- а\n    - б\n  - в"))
        assertEquals(listOf("09.а", "010.б"), list("9. а\n10. б"))
    }

    @Test fun `продолжение пункта остаётся в нём, а список начинается заново`() {
        assertEquals(listOf("0•а ещё\nабзац длинный", "0•б"), list("- а\n  ещё\n\n  абзац\n  длинный\n- б"))
        assertEquals(
            listOf(Block.Item("•", "а"), Block.Item("•", "б", 1), Block.Paragraph("Текст"), Block.Item("•", "в"), Block.Heading("Имя"), Block.Item("•", "г")),
            parseBlocks("- а\n  - б\n\nТекст\n  - в\n---\n## Имя\n  - г")
        )
    }

    @Test fun `недопечатанный пункт не мелькает обычным текстом`() {
        assertEquals(listOf("0•а", "0•"), list("- а\n-"))
        assertEquals(listOf("01.а", "02."), list("1. а\n2."))
        assertEquals("  - а\n  - б", splitAnswer("Да.\n\n  - а\n  - б").second)
    }

    @Test fun `жирный, сноски и мусор`() {
        val src = mapOf(1 to Source(1, "t", "https://a.md/x"))
        val s = inline("**Вес** до 66 кг [1, 9]. Формула 2*3*4, `код` и **незакр", src, Color.Blue)
        assertEquals("Вес до 66 кг\u202F1. Формула 2*3*4, код и незакр", s.text)
        assertEquals(1, s.getLinkAnnotations(0, s.length).size)
    }

    @Test fun `когда искать сразу`() {
        listOf("последние новости Молдовы", "сколько стоит айфон 18", "когда выйдет GTA 6", "кто выиграл вчера").forEach { assertTrue(it, ToolBox.needsFresh(it)) }
        listOf("какая погода сегодня", "курс доллара сейчас", "как выглядит капибара", "переведи слово стол", "столица Перу").forEach { assertFalse(it, ToolBox.needsFresh(it)) }
    }

    @Test
    fun `пустое название не превращается в слово null`() {
        val j = JSONObject("""{"a":null,"b":"есть"}""")
        assertEquals("", j.text("a"))
        assertEquals("есть", j.text("b"))
        assertEquals("", j.text("нет такого"))
    }
}
