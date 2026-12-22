package app.nortex.ask

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resumeWithException

object Endpoints {
    private val mock = BuildConfig.MOCK_BASE
    private fun base(real: String, path: String) = if (mock.isEmpty()) real else "$mock/$path"

    val gemini = base("https://generativelanguage.googleapis.com", "gemini")
    val exa = base("https://api.exa.ai", "exa")
    val geo = base("https://geocoding-api.open-meteo.com", "geo")
    val weather = base("https://api.open-meteo.com", "weather")
    val rates = base("https://open.er-api.com", "rates")
    val photos = base("https://api.openverse.org", "photos")
    val groq = base("https://api.groq.com", "groq")
    /** У каждого языка свой раздел. [lang] приходит от нейросети, поэтому ничего, кроме букв, в адрес не пускаем. */
    fun wiki(lang: String): String = base("https://${if (LANG.matches(lang)) lang else "ru"}.wikipedia.org", "wiki")
    private val LANG = Regex("[a-z]{2,3}")
    val github = base("https://api.github.com", "github")
    /** Только этим адресам уходят ключи. */
    val withKeys = listOf(gemini, exa, groq)
    /** Отсюда и только отсюда скачиваем обновления. */
    val releases = base("https://github.com/nortex-labs/nortex-ask/releases/download/", "apk/")
}

/** Код и текст ответа. При отмене корутины запрос обрывается сразу, а не дожидается сервера. */
suspend fun OkHttpClient.text(req: Request): Pair<Int, String> = suspendCancellableCoroutine { c ->
    val call = newCall(req)
    c.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = c.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) =
            c.resumeWith(runCatching { response.use { it.code to it.body.string() } })
    })
}

fun url(base: String, vararg query: Pair<String, String>) =
    base.toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

fun get(url: okhttp3.HttpUrl): Request = Request.Builder().url(url).header("User-Agent", App.USER_AGENT).build()

/** Пустое поле сервисы присылают как null, а optString превращает его в слово «null». */
fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

data class Place(val name: String, val country: String, val code: String, val lat: Double, val lon: Double)

/** Город → страна и координаты. null: такого города нет. */
suspend fun OkHttpClient.findPlace(name: String): Place? {
    val (code, body) = text(get(url("${Endpoints.geo}/v1/search", "name" to name, "count" to "1", "language" to tr("ru", "en"))))
    if (code != 200) throw IOException("сервис городов ответил ошибкой $code")
    return try {
        JSONObject(body).optJSONArray("results").objects().firstOrNull()?.let {
            Place(it.optString("name"), it.optString("country"), it.optString("country_code"), it.getDouble("latitude"), it.getDouble("longitude"))
        }
    } catch (e: JSONException) {
        throw IOException("сервис городов ответил непонятно", e)
    }
}
