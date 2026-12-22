package app.nortex.ask

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Запасная нейросеть со своим ключом. Включается, когда обе модели Gemini не ответили.
 * Прошлых запросов Groq не помнит, поэтому весь разговор держим здесь и каждый раз шлём целиком.
 */
class Groq(http: OkHttpClient, private val key: String) : Model {
    private val http = http.newBuilder().readTimeout(12, TimeUnit.SECONDS).build()
    private val talks = ConcurrentHashMap<String, JSONArray>()

    override suspend fun ask(model: String, system: String, input: JSONArray, previousId: String?, tools: JSONArray?, onText: (String) -> Unit): Round {
        val messages = JSONArray()
        val before = previousId?.let { talks[it] }
        if (before == null) messages.put(JSONObject().put("role", "system").put("content", system))
        else for (i in 0 until before.length()) messages.put(before.get(i))
        toMessages(input).forEach { messages.put(it) }

        val body = JSONObject().put("model", model).put("messages", messages).put("stream", true).put("max_completion_tokens", MAX_TOKENS)
        // Размышления вслух здесь не нужны: они тратят минутный лимит и время.
        if (model.startsWith("openai/")) body.put("reasoning_effort", "low").put("include_reasoning", false)
        else if (model.startsWith("qwen/")) body.put("reasoning_effort", "none")
        if (tools != null && tools.length() > 0) body.put("tools", toTools(tools))

        val call = http.newCall(
            Request.Builder().url("${Endpoints.groq}/openai/v1/chat/completions").header("Authorization", "Bearer $key")
                .post(body.toString().toRequestBody(Gemini.JSON)).build()
        )
        return coroutineScope {
            val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { r ->
                        if (!r.isSuccessful) throw errorFrom(r.code, r.body.string())
                        val parser = ChatParser(onText)
                        val src = r.body.source()
                        while (true) parser.line(src.readUtf8Line() ?: break)
                        if (!parser.finished) throw ApiError("cut", "Ответ оборвался")
                        messages.put(parser.message())
                        val id = "groq-${talks.size}-${System.nanoTime()}"
                        talks[id] = messages
                        Round(id, parser.calls())
                    }
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                val silent = e is SocketTimeoutException && e.message?.contains("connect", ignoreCase = true) != true
                throw if (silent) ApiError("timeout", "Модель не ответила вовремя") else e
            } finally {
                watcher.cancel()
            }
        }
    }

    /** Проверка ключа: список моделей. */
    suspend fun check() = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("${Endpoints.groq}/openai/v1/models").header("Authorization", "Bearer $key").build()
        http.newCall(req).execute().use { if (!it.isSuccessful) throw errorFrom(it.code, it.body.string()) }
    }

    companion object {
        /** Первая видит фото, вторая нет. */
        val SEEING = listOf("qwen/qwen3.8-27b")
        val MODELS = SEEING + "openai/gpt-oss-120b"

        /** Минутный лимит 8000 токенов считается вместе с этим запасом. */
        private const val MAX_TOKENS = 2_000

        /** Когда звать запасную. Нет интернета: она тоже не ответит. Отказ по правилам обходить не будем. */
        fun rescues(e: Exception) = when (e.trouble) {
            Trouble.Network, Trouble.Blocked -> false
            else -> e is ApiError
        }

        /** Из нашего вида (Interactions API) в сообщения чата. */
        fun toMessages(input: JSONArray): List<JSONObject> = input.objects().map { step ->
            if (step.optString("type") == "function_result") {
                val text = step.optJSONArray("result").objects().joinToString("\n") { it.optString("text") }
                JSONObject().put("role", "tool").put("tool_call_id", step.optString("call_id")).put("name", step.optString("name")).put("content", text)
            } else {
                val parts = step.optJSONArray("content").objects()
                val image = parts.find { it.optString("type") == "image" }
                val text = parts.filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }
                val content: Any = if (image == null) text else JSONArray()
                    .put(JSONObject().put("type", "text").put("text", text))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${image.optString("mime_type")};base64,${image.optString("data")}")))
                JSONObject().put("role", "user").put("content", content)
            }
        }

        fun toTools(tools: JSONArray) = JSONArray(tools.objects().map { t ->
            JSONObject().put("type", "function").put("function", JSONObject().put("name", t.optString("name")).put("description", t.optString("description")).put("parameters", t.optJSONObject("parameters")))
        })

        fun errorFrom(http: Int, body: String): ApiError {
            val e = Gemini.errorFrom(http, body)
            val day = http == 429 && Regex("per day|\\((RPD|TPD)\\)", RegexOption.IGNORE_CASE).containsMatchIn(body)
            val code = when {
                day -> "quota_exceeded"
                http == 429 -> "rate_limit_exceeded"
                http == 413 -> "too_large"
                http == 498 -> "unavailable"
                e.code == "unknown" -> "http_$http"
                else -> e.code
            }
            return ApiError(code, e.message.orEmpty(), http)
        }
    }
}

/** Разбирает поток чата в виде OpenAI. Не зависит от сети, поэтому проверяется тестами. */
class ChatParser(private val onText: (String) -> Unit) {
    private class Pending(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())

    var finished = false
        private set
    private val text = StringBuilder()
    private val calls = sortedMapOf<Int, Pending>()

    fun line(raw: String) {
        if (!raw.startsWith("data:")) return
        val data = raw.substring(5).trim()
        if (data == "[DONE]") finished = true
        if (data.isEmpty() || data == "[DONE]") return
        val e = JSONObject(data)
        e.optJSONObject("error")?.let { throw Groq.errorFrom(it.optInt("status_code"), JSONObject().put("error", it).toString()) }
        val choice = e.optJSONArray("choices").objects().firstOrNull() ?: return
        val d = choice.optJSONObject("delta")
        d?.text("content")?.takeIf { it.isNotEmpty() }?.let { text.append(it); onText(it) }
        d?.optJSONArray("tool_calls").objects().forEachIndexed { i, c ->
            val p = calls.getOrPut(c.optInt("index", i)) { Pending() }
            c.text("id").takeIf { it.isNotEmpty() }?.let { p.id = it }
            val f = c.optJSONObject("function") ?: return@forEachIndexed
            f.text("name").takeIf { it.isNotEmpty() }?.let { p.name = it }
            p.args.append(f.text("arguments"))
        }
        if (choice.text("finish_reason").isNotEmpty()) finished = true
    }

    fun calls() = calls.values.map { ToolCall(it.id, it.name, runCatching { JSONObject(it.args.toString()) }.getOrDefault(JSONObject())) }

    /** Ответ в том виде, в каком его ждут в следующем запросе. */
    fun message(): JSONObject = JSONObject().put("role", "assistant").put("content", text.toString()).also { m ->
        if (calls.isNotEmpty()) m.put("tool_calls", JSONArray(calls.values.map {
            JSONObject().put("id", it.id).put("type", "function")
                .put("function", JSONObject().put("name", it.name).put("arguments", it.args.toString().ifEmpty { "{}" }))
        }))
    }
}
