package app.nortex.ask

import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.IOException
import java.util.Currency
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToLong

/** Валюта страны и пересчёт цен. Считает телефон, а не нейросеть: так без ошибок в умножении. */
object Money {
    /** Что предлагать в настройках. Первым там идёт «по городу». */
    val COMMON = listOf("MDL", "RON", "UAH", "EUR", "USD", "RUB", "PLN", "KZT", "BYN", "GEL", "TRY", "GBP")

    private val PRICE = Regex(
        "сколько\\s+(это\\s+)?(сто[ия]т|стоил)|(?<!\\p{L})цен[аыуе](?!\\p{L})|ценник|стоимост|поч[её]м(?!\\p{L}|у)|купить|" +
            "how much|(?<!\\p{L})price|(?<!\\p{L})cost|c[âa]t cost|(?<!\\p{L})pre[țt]|скільки коштує|(?<!\\p{L})цін[аиу](?!\\p{L})",
        RegexOption.IGNORE_CASE
    )

    fun isPrice(question: String) = PRICE.containsMatchIn(question)

    /** Валюта по коду страны. Телефоны на старом Android не знают, что эти страны перешли на евро. */
    fun ofCountry(code: String): String? = when (val c = code.uppercase()) {
        "" -> null
        "HR", "BG" -> "EUR"
        else -> runCatching { Currency.getInstance(Locale.Builder().setRegion(c).build())?.currencyCode }.getOrNull()
    }

    fun name(code: String): String =
        runCatching { Currency.getInstance(code).getDisplayName(Lang.locale) }.getOrDefault(code)

    private const val NUMBER = """(?>\d{1,3}(?:[ \u00A0\u202F,.']\d{3})+(?:[.,]\d{1,2})?(?!\d)|\d+(?:[.,]\d{1,2})?(?!\d))"""
    private const val BIG = """(?!\s*(?:trillion|billion|million|thousand|tn|bn|mln|трлн|млн|млрд|триллион|миллион|миллиард|тыс|[kmbt](?![a-z])))"""
    /** «$799 CAD» — это не американские доллары. */
    private const val OTHER = """(?!\s?(?:CAD|AUD|NZD|SGD|HKD|MXN|TWD|BRL)(?![a-z]))"""
    /** «1,659 €/л» и «$3.459 per gallon»: здесь три знака после запятой, а не тысячи. */
    private val PER_UNIT = Regex("""^\s*(?:/|за|per|a|pe)?\s*(?:1\s*)?(?:л|литр[а-я]*|l|lit(?:er|re|ru)|gal|gallon|квт\S*|kwh)(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex(
        """(?<![\p{L}\d.,])(US\$|\$|€|£|₽|₴)\s?($NUMBER)$BIG$OTHER""" +
            """|(?<![\p{L}\d.,$€£₽₴])($NUMBER)\s?(\$|€|£|₽|₴|USD|EUR|GBP|RUB|UAH|RON|PLN|KZT|TRY|MDL|долл[а-я.]*|евро|руб[а-я.]*|грн|гривен|гривн[аы])(?!\p{L})$OTHER""",
        RegexOption.IGNORE_CASE
    )

    private fun code(mark: String): String {
        val m = mark.lowercase()
        return when {
            m == "$" || m == "us$" || m.startsWith("долл") -> "USD"
            m == "€" || m == "евро" -> "EUR"
            m == "£" -> "GBP"
            m == "₽" || (m.startsWith("руб")) -> "RUB"
            m == "₴" || m.startsWith("гр") -> "UAH"
            else -> mark.uppercase()
        }
    }

    /** «1,299.99», «1.299,99», «69 990» → число. */
    fun number(raw: String): Double? {
        val s = raw.filter { it.isDigit() || it == '.' || it == ',' }
        val cut = s.indexOfLast { !it.isDigit() }
        val hasCents = cut >= 0 && (s.length - cut - 1 in 1..2 || cut == 1 && s[0] == '0')
        val whole = (if (hasCents) s.substring(0, cut) else s).filter { it.isDigit() }
        return (whole + if (hasCents) "." + s.substring(cut + 1) else "").toDoubleOrNull()
    }

    /** Пересчёт приблизительный, поэтому лишние цифры не показываем. */
    fun round(v: Double): String {
        val step = when { v >= 10_000 -> 100; v >= 1_000 -> 10; else -> 1 }
        return if (v < 100) String.format(Lang.locale, "%.1f", v).removeSuffix(",0").removeSuffix(".0")
        else String.format(Locale.ROOT, "%,d", (v / step).roundToLong() * step).replace(',', '\u00A0')
    }

    /** Дописывает к каждой цене в чужой валюте пересчёт: «$799» → «$799 (≈13 700 MDL)». table: сколько стоит 1 [target] в других валютах. */
    fun annotate(text: String, target: String, table: Map<String, Double>): String = AMOUNT.replace(text) { m ->
        val (sign, a, b, mark) = m.destructured
        val from = code(sign.ifEmpty { mark })
        val rate = table[from]
        val raw = a.ifEmpty { b }
        val value = number(raw)
        // В Беларуси «руб.» — свой рубль, в других странах почти всегда российский.
        val ownRouble = target == "BYN" && mark.startsWith("руб", true)
        val perUnit = raw.matches(Regex("""\d{1,2}[.,]\d{3}""")) && PER_UNIT.containsMatchIn(text.substring(m.range.last + 1).take(20))
        if (from == target || ownRouble || perUnit || rate == null || rate <= 0 || value == null || value == 0.0) m.value
        else "${m.value} (≈${round(value / rate)} $target)"
    }
}

/** Курсы на сегодня. Держим в памяти: они обновляются раз в сутки. */
class Rates(http: OkHttpClient, private val clock: () -> Long = System::currentTimeMillis) {
    class Table(val rates: Map<String, Double>, val updated: String, val at: Long)

    private val http = http
    private val cache = ConcurrentHashMap<String, Table>()

    /** Сколько стоит 1 [base] в других валютах. */
    suspend fun of(base: String): Table {
        cache[base]?.takeIf { clock() - it.at < 6 * 3_600_000 }?.let { return it }
        val (code, body) = http.text(get(url("${Endpoints.rates}/v6/latest/$base")))
        if (code != 200) throw IOException("сервис курсов ответил ошибкой $code")
        val j = JSONObject(body)
        val r = j.optJSONObject("rates") ?: throw IOException("курс $base не найден")
        return Table(r.keys().asSequence().associateWith { r.optDouble(it) }, j.optString("time_last_update_utc"), clock())
            .also { cache[base] = it }
    }
}
