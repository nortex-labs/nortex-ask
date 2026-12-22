package app.nortex.ask

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** Что случилось, если смотреть глазами человека. От этого зависит и повтор, и сообщение. */
enum class Trouble {
    Key, DayLimit, MinuteLimit, Busy, Blocked, Network,
    /** Этой модели больше нет. */
    Gone, Other
}

class ApiError(val code: String, message: String, val http: Int = 0) : Exception(message) {
    /** Сервер не нашёл прошлый разговор: он хранится один день. */
    val lostTalk get() = code == "not_found"
}

/** Ключ верный, но Google хочет убедиться, что его завёл человек. */
const val VERIFY = "verification_required"
val VERIFY_HELP get() = tr("Google просит подтвердить твой проект телефоном. Открой aistudio.google.com/projects, нажми Verify project и повтори.", "Google wants you to verify your project by phone. Open aistudio.google.com/projects, tap Verify project and try again.")

val Exception.trouble: Trouble
    get() = when (this) {
        is IOException -> Trouble.Network
        is ApiError -> when (code) {
            "authentication", "permission_denied", VERIFY -> Trouble.Key
            "quota_exceeded" -> Trouble.DayLimit
            "rate_limit_exceeded", "too_many_requests", "resource_exhausted", "http_429" -> Trouble.MinuteLimit
            "service_unavailable", "unavailable", "api_error", "internal", "internal_server_error", "deadline_exceeded",
            "gateway_timeout", "bad_gateway", "aborted", "cancelled", "http_500", "http_502", "http_503", "http_504",
            // Модель сбилась сама: повтор обычно помогает.
            "cut", "empty", "timeout", "malformed_function_call", "malformed_tool_call", "unexpected_tool_call",
            "too_many_tool_calls", "missing_thought_signature", "tool_use_failed" -> Trouble.Busy
            "model_not_found", "model_decommissioned" -> Trouble.Gone
            "safety", "prohibited_content", "content_blocked", "blocklist", "spii", "recitation", "language" -> Trouble.Blocked
            else -> Trouble.Other
        }
        else -> Trouble.Other
    }

/** Причина одной строкой: видна мелко под сообщением и в замере. */
fun Exception.short(): String = when (this) {
    is ApiError -> if (code == "cut") tr("ответ оборвался", "answer broke off") else if (code == "timeout") tr("молчит", "no reply") else if (code == "empty") tr("пустой ответ", "empty answer") else listOfNotNull(http.takeIf { it > 0 && !code.startsWith("http_") }?.toString(), code).joinToString(" ")
    else -> listOfNotNull(javaClass.simpleName, message?.take(80)).joinToString(": ")
}

data class ToolCall(val id: String, val name: String, val args: JSONObject)

/** Итог одного запроса к модели: id для продолжения разговора и вызовы инструментов, если были. */
data class Round(val id: String?, val calls: List<ToolCall>)

/** Разбирает поток событий Interactions API. Не зависит от сети, поэтому проверяется тестами. */
class InteractionParser(private val onText: (String) -> Unit) {
    private class Pending(val id: String, val name: String, val args: StringBuilder)

    /** Сервер сам сказал, что ответ закончен. Без этого поток оборвался на полуслове. */
    var finished = false
        private set
    private var id: String? = null
    private val calls = sortedMapOf<Int, Pending>()

    fun line(raw: String) {
        if (!raw.startsWith("data:")) return
        val data = raw.substring(5).trim()
        if (data == "[DONE]") finished = true
        if (data.isEmpty() || data == "[DONE]") return
        val e = JSONObject(data)
        when (e.optString("event_type")) {
            "interaction.created", "interaction.completed" -> {
                val i = e.optJSONObject("interaction") ?: return
                i.optString("id").takeIf { it.isNotEmpty() }?.let { id = it }
                i.optJSONObject("error")?.let { throw it.toApiError() }
                if (i.optString("status") == "failed") throw ApiError("api_error", "Сервис не объяснил причину")
                if (e.optString("event_type") == "interaction.completed") finished = true
            }

            "step.start" -> {
                val step = e.optJSONObject("step") ?: return
                when (step.optString("type")) {
                    "function_call" -> {
                        val args = StringBuilder()
                        when (val a = step.opt("arguments")) {
                            is JSONObject -> if (a.length() > 0) args.append(a)
                            is String -> args.append(a)
                        }
                        calls[e.optInt("index")] =
                            Pending(step.optString("id"), step.optString("name"), args)
                    }

                    "model_output" -> step.optJSONArray("content")?.texts()?.forEach(onText)
                }
            }

            "step.delta" -> {
                val d = e.optJSONObject("delta") ?: return
                when (d.optString("type")) {
                    "text" -> d.optString("text").takeIf { it.isNotEmpty() }?.let(onText)
                    "arguments_delta", "arguments" -> {
                        val part = d.optString("arguments").ifEmpty { d.optString("partial_arguments") }
                        calls[e.optInt("index")]?.args?.append(part)
                    }
                }
            }

            "error" -> throw (e.optJSONObject("error") ?: JSONObject()).toApiError()
        }
    }

    fun result() = Round(id, calls.values.map {
        ToolCall(it.id, it.name, runCatching { JSONObject(it.args.toString()) }.getOrDefault(JSONObject()))
    })

    private fun JSONArray.texts() = (0 until length()).mapNotNull { i ->
        optJSONObject(i)?.takeIf { it.optString("type") == "text" }?.optString("text")?.takeIf { it.isNotEmpty() }
    }
}

/** Сервис отвечает в двух видах: code словом (новый) или code числом и status словом (старый). */
fun JSONObject.toApiError(http: Int = 0) = ApiError(
    optString("code").takeIf { it.isNotEmpty() && it.toIntOrNull() == null }
        ?: optString("status").lowercase().ifEmpty { "unknown" },
    optString("message").ifEmpty { "Сервис не объяснил причину" },
    http
)

fun interface Model {
    suspend fun ask(
        model: String, system: String, input: JSONArray, previousId: String?, tools: JSONArray?, onText: (String) -> Unit,
    ): Round
}

class Gemini(http: OkHttpClient, private val key: String) : Model {
    /** Ответ идёт потоком, долгая тишина в нём означает, что связь зависла. */
    private val http = http.newBuilder().readTimeout(12, TimeUnit.SECONDS).build()

    override suspend fun ask(
        model: String,
        system: String,
        input: JSONArray,
        previousId: String?,
        tools: JSONArray?,
        onText: (String) -> Unit,
    ): Round {
        val body = JSONObject()
            .put("model", model)
            .put("system_instruction", system)
            .put("input", input)
            .put("stream", true)
            .put("generation_config", JSONObject().put("thinking_level", "minimal"))
        if (previousId != null) body.put("previous_interaction_id", previousId)
        if (tools != null) body.put("tools", tools)

        val call = http.newCall(
            Request.Builder()
                .url("${Endpoints.gemini}/v1beta/interactions?alt=sse")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(JSON))
                .build()
        )
        return coroutineScope {
            // Чтение потока блокирующее, поэтому при отмене рвём соединение отсюда.
            val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { r ->
                        if (!r.isSuccessful) throw errorFrom(r.code, r.body.string())
                        val parser = InteractionParser(onText)
                        val src = r.body.source()
                        while (true) parser.line(src.readUtf8Line() ?: break)
                        if (!parser.finished) throw ApiError("cut", "Ответ оборвался")
                        parser.result()
                    }
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Соединились, но ответа нет: виновата модель, а не интернет.
                val silent = e is SocketTimeoutException && e.message?.contains("connect", ignoreCase = true) != true
                throw if (silent) ApiError("timeout", "Модель не ответила вовремя") else e
            } finally {
                watcher.cancel()
            }
        }
    }

    /** Проверка ключа: список моделей не тратит дневной лимит. */
    suspend fun check() = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("${Endpoints.gemini}/v1beta/models?pageSize=1")
            .header("x-goog-api-key", key).build()
        http.newCall(req).execute().use { if (!it.isSuccessful) throw errorFrom(it.code, it.body.string()) }
    }

    companion object {
        /** У каждой модели свой дневной лимит: кончился у первой, отвечает вторая. */
        val MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
        val JSON = "application/json; charset=utf-8".toMediaType()

        fun errorFrom(http: Int, body: String): ApiError {
            val err = runCatching {
                val t = body.trim()
                (if (t.startsWith("[")) JSONArray(t).getJSONObject(0) else JSONObject(t)).getJSONObject("error")
            }.getOrNull() ?: return ApiError("http_$http", "HTTP $http", http)
            val e = err.toApiError()
            // Неверный ключ сервис отдаёт и как 400, и как 401.
            val badKey = http == 401 || http == 403 || e.message.orEmpty().contains("API key", ignoreCase = true)
            val code = when {
                "FREE_TIER_VERIFICATION_REQUIRED" in body || http == 403 && "must be verified" in e.message.orEmpty() -> VERIFY
                badKey -> "authentication"
                http == 429 && body.contains("PerDay") -> "quota_exceeded"
                else -> e.code
            }
            return ApiError(code, e.message.orEmpty(), http)
        }
    }
}
