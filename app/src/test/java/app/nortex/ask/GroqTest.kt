package app.nortex.ask

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

/** Запасная нейросеть: перевод запросов в её вид и обратно. */
class GroqTest {
    private val bodies = mutableListOf<JSONObject>()
    private val answers = ArrayDeque<Pair<Int, String>>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        bodies += JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
        val (code, text) = answers.removeFirst()
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("").body(text.toResponseBody()).build()
    }.build()
    private val spent = Spent(Groq.MODELS) { LocalDate.of(2026, 12, 22) }

    private fun stream(vararg deltas: String, finish: String = "stop") =
        deltas.joinToString("") { """data: {"choices":[{"index":0,"delta":$it,"finish_reason":null}]}""" + "\n\n" } +
            """data: {"choices":[{"index":0,"delta":{},"finish_reason":"$finish"}]}""" + "\n\ndata: [DONE]\n\n"

    private object Weather : Tools {
        override fun declarations() = JSONArray().put(JSONObject().put("type", "function").put("name", "weather").put("description", "Погода").put("parameters", JSONObject().put("type", "object")))
        override suspend fun run(call: ToolCall) = "дождь в ${call.args.optString("place")}"
    }

    @Test fun `разговор с инструментом шлётся целиком и в виде Groq`() = runBlocking {
        answers += 200 to stream("""{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"weather","arguments":"{\"place\":"}}]}""",
            """{"tool_calls":[{"index":0,"function":{"arguments":"\"Бельцы\"}"}}]}""", finish = "tool_calls")
        answers += 200 to stream("""{"content":"Дождь"}""", """{"content":"."}""")
        val a = Answerer(Groq(http, "test"), Weather, spent, Trace { System.nanoTime() / 1_000_000 }) {}.answer("ты помощник", "погода?", null, "", "QUJD")
        assertEquals("Дождь.", a.text)
        val (one, two) = bodies
        assertEquals("qwen/qwen3.8-27b", one.getString("model"))
        assertEquals("none", one.getString("reasoning_effort"))
        assertEquals("weather", one.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name"))
        assertEquals("data:image/jpeg;base64,QUJD", one.getJSONArray("messages").getJSONObject(1).getJSONArray("content").getJSONObject(1).getJSONObject("image_url").getString("url"))
        val m = two.getJSONArray("messages").objects()
        assertEquals(listOf("system", "user", "assistant", "tool"), m.map { it.getString("role") })
        assertEquals("""{"place":"Бельцы"}""", m[2].getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"))
        assertEquals("c1", m[3].getString("tool_call_id"))
        assertEquals("дождь в Бельцы", m[3].getString("content"))
    }

    @Test fun `первую модель отключили или у неё лимит, отвечает вторая`() = runBlocking {
        answers += 404 to """{"error":{"message":"The model does not exist","type":"invalid_request_error","code":"model_not_found"}}"""
        answers += 200 to stream("""{"content":"Да."}""")
        assertEquals("Да.", Answerer(Groq(http, "test"), Weather, spent, Trace { System.nanoTime() / 1_000_000 }) {}.answer("", "вопрос", null, "").text)
        assertEquals("openai/gpt-oss-120b", bodies[1].getString("model"))
        assertEquals("low", bodies[1].getString("reasoning_effort"))
        // До завтра к отключённой не ходим, а с фото другой видящей модели нет.
        assertEquals(listOf("openai/gpt-oss-120b"), spent.left())
        assertEquals(Groq.SEEING, spent.only(Groq.SEEING).left())
    }

    @Test fun `ошибки Groq понятны приложению`() {
        fun trouble(http: Int, body: String) = Groq.errorFrom(http, body).trouble
        assertEquals(Trouble.Key, trouble(401, """{"error":{"message":"Invalid API Key","type":"invalid_request_error","code":"invalid_api_key"}}"""))
        assertEquals(Trouble.MinuteLimit, trouble(429, """{"error":{"message":"Rate limit reached for model on tokens per minute (TPM): Limit 8000","type":"tokens","code":"rate_limit_exceeded"}}"""))
        assertEquals(Trouble.DayLimit, trouble(429, """{"error":{"message":"Rate limit reached for model on requests per day (RPD): Limit 100","type":"requests","code":"rate_limit_exceeded"}}"""))
        assertEquals(Trouble.Busy, trouble(503, """{"error":{"message":"Service unavailable","type":"internal_server_error"}}"""))
        assertEquals(Trouble.Busy, trouble(498, """{"error":{"message":"Flex capacity"}}"""))
        assertEquals(Trouble.Gone, trouble(400, """{"error":{"message":"decommissioned","code":"model_decommissioned"}}"""))
        assertEquals("413 too_large", Groq.errorFrom(413, """{"error":{"message":"Request too large"}}""").short())
    }

    @Test fun `обрыв и ошибка посреди потока`() {
        val cut = ChatParser {}.apply { line("""data: {"choices":[{"delta":{"content":"Нач"}}]}""") }
        assertFalse(cut.finished)
        try { ChatParser {}.line("""data: {"error":{"message":"x","code":"tool_use_failed"}}"""); fail() } catch (e: ApiError) { assertEquals(Trouble.Busy, e.trouble) }
    }

    @Test fun `когда звать запасную`() {
        assertTrue(Groq.rescues(ApiError("quota_exceeded", "", 429)))
        assertTrue(Groq.rescues(ApiError("service_unavailable", "", 503)))
        assertTrue(Groq.rescues(ApiError("authentication", "", 401)))
        // Интернета нет ни для кого, а отказ по правилам не обходим.
        assertFalse(Groq.rescues(IOException("offline")))
        assertFalse(Groq.rescues(ApiError("safety", "")))
        assertFalse(Groq.rescues(IllegalStateException("фото не открылось")))
    }

    @Test fun `рядом есть запасная, Gemini долго не мучаем`() = runBlocking {
        val busy = ApiError("service_unavailable", "", 503)
        val asked = mutableListOf<String>()
        val model = Model { m, _, _, _, _, _ -> asked += m; throw busy }
        try {
            Answerer(model, Weather, Spent(listOf("первая", "вторая")) { LocalDate.of(2026, 12, 22) }, Trace { System.nanoTime() / 1_000_000 }, backup = true) {}.answer("", "в", null, "")
            fail()
        } catch (e: ApiError) { assertEquals(busy.code, e.code) }
        assertEquals(listOf("первая", "вторая"), asked)
    }

    @Test fun `текст Gemini остаётся, пока запасная его не догнала`() = runBlocking {
        answers += 200 to stream("""{"content":"Небо"}""", """{"content":" синее из-за света."}""")
        val drafts = mutableListOf<Draft>()
        Answerer(Groq(http, "test"), Weather, spent, Trace { System.nanoTime() / 1_000_000 }, kept = "Небо сине", show = drafts::add).answer("", "в", null, "")
        assertTrue(drafts.map { it.text }.toString(), drafts.none { it.text == "Небо" })
        assertEquals("Небо синее из-за света.", drafts.last().text)
    }
}
