package app.nortex.ask

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.edit
import java.security.KeyStore
import java.time.YearMonth
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** С чего начинается карточка: сразу слушать или ждать текст. */
enum class Start { Voice, Keyboard }
enum class EdgeSide { Right, Left }
enum class EdgePlace(val at: Float) { High(0.27f), Middle(0.45f), Low(0.63f) }
enum class EdgeLook(val alpha: Float) { Bright(0.95f), Faint(0.35f), Hidden(0f) }
enum class Length { Short, Normal, Long }
enum class Search { Auto, Always, Never }
enum class Look { System, Light, Dark }
enum class TextSize(val scale: Float) { Small(0.9f), Normal(1f), Large(1.15f) }

/**
 * Настройки. Ключи API шифруются ключом из Android Keystore и не покидают телефон.
 * Экраны читают их напрямую: после любой записи всё, что их показывает, перерисуется само.
 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("nortex_ask", Context.MODE_PRIVATE)
    private val version = mutableIntStateOf(0)

    private fun <T> read(f: SharedPreferences.() -> T): T {
        version.intValue // Подписка экрана на изменения.
        return sp.f()
    }

    private fun write(f: SharedPreferences.Editor.() -> Unit) {
        sp.edit { f() }
        version.intValue++
    }

    var geminiKey: String
        get() = readSecret("gemini")
        set(v) = writeSecret("gemini", v)

    var exaKey: String
        get() = readSecret("exa")
        set(v) = writeSecret("exa", v)

    /** Запасная нейросеть, по желанию. */
    var groqKey: String
        get() = readSecret("groq")
        set(v) = writeSecret("groq", v)

    var city by text("city")

    /** Страна города, её находит геокодер. От неё зависят валюта и поиск. */
    var country by text("country")
    var countryCode by text("country_code")
    /** Для показа: страна на языке приложения, геокодер мог назвать её на другом. */
    val countryHere get() = if (countryCode.isEmpty()) country else Locale("", countryCode).getDisplayCountry(Lang.locale).ifEmpty { country }

    /** Выбранная вручную валюта. Пусто: по стране города. */
    var currencyChoice by text("currency")
    var currencyAsked by flag("currency_asked", false)
    val currency get() = currencyChoice.ifEmpty { Money.ofCountry(countryCode).orEmpty() }

    /** Пока человек не выбрал сам, слушаем на языке приложения. */
    private var chosenLang by text("lang")
    var speechLang: String
        get() = chosenLang.ifEmpty { tr("ru-RU", "en-US") }
        set(v) { chosenLang = v }
    var pause by choice("pause", Pause.Smart)
    var ears by choice("ears", Ears.Auto)
    var feedback by choice("feedback", Feedback.SoundAndVibration)
    var start by choice("start", Start.Voice)

    /** Жест «Волна» у края экрана. */
    var edge by flag("edge", false)
    var edgeSide by choice("edge_side", EdgeSide.Right)
    var edgePlace by choice("edge_place", EdgePlace.High)
    var edgeLook by choice("edge_look", EdgeLook.Bright)
    /** Волну не трогают: тускнеет, потом уходит за край. */
    var edgeRests by flag("edge_rests", true)

    /** Человек уже обводил место на экране: подсказка больше не нужна. */
    var circled by flag("circled", false)

    var length by choice("length", Length.Normal)
    var photos by flag("photos", true)
    var search by choice("search", Search.Auto)
    var showTiming by flag("timing", true)

    /** Сколько хранить разговоры. */
    var keep by choice("keep", Keep.Month)

    /** Раз в день спрашивать у GitHub, нет ли новой версии. */
    var updateCheck by flag("update_check", true)
    /** Найденный выпуск. Пусто: установлен последний. */
    var update by text("update")
    /** О каком выпуске человек попросил больше не напоминать. */
    var updateSkip by text("update_skip")
    var updateAt: Long
        get() = read { getLong("update_at", 0) }
        set(v) = write { putLong("update_at", v) }

    /** Коды последних ошибок и место сбоя, для «Сообщить о проблеме». */
    var failures by text("failures")
    val crash by text("crash")

    /** Приложение вот-вот закроется, поэтому ждём, пока запишется. */
    fun crashed(text: String) = sp.edit(commit = true) { putString("crash", text) }

    var tongue by choice("tongue", Tongue.System)
    var look by choice("look", Look.System)
    var textSize by choice("text_size", TextSize.Normal)

    /** Кнопка стоит в шторке. Узнаём от самой шторки, когда она к нам обращается. */
    var tileAdded by flag("tile_added", false)
    /** Человек попросил не напоминать про необязательное: ключ Exa и кнопку в шторке. */
    var quiet by flag("quiet", false)

    /** Шаг первого запуска: 0 не начинали, 1..6 идёт, [SETUP_DONE] пройден. */
    var setupStep: Int
        get() = read { getInt("setup_step", 0) }
        set(v) = write { putInt("setup_step", v) }

    /** Кто обновился с 0.2, ключ уже ввёл: ему первый запуск не показываем. */
    val needsSetup get() = setupStep in 1 until SETUP_DONE || setupStep == 0 && geminiKey.isEmpty()

    /** Сколько поисков Exa ушло в этом месяце. Считает само приложение. */
    val searches: Int get() = read { if (getString("searches_month", null) == YearMonth.now().toString()) getInt("searches", 0) else 0 }

    @Synchronized
    fun countSearch() {
        val n = searches + 1
        write { putString("searches_month", YearMonth.now().toString()).putInt("searches", n) }
    }

    /**
     * Первый запуск 1.1. Шагов первого запуска стало больше, поэтому «пройден» теперь другое число.
     * Кто пользовался приложением раньше, видел его русским: таким оно и останется, на каком бы языке ни был телефон.
     */
    fun migrate() {
        if (sp.contains("tongue")) return
        if (setupStep == 6) setupStep = SETUP_DONE
        tongue = if (needsSetup) Tongue.System else Tongue.Russian
    }

    /** Стирает ключи и все настройки. Кнопка из шторки никуда не делась, это помним. */
    fun clear() {
        val tile = tileAdded
        secrets.clear()
        write { clear().putBoolean("tile_added", tile).putString("tongue", Tongue.System.name) }
    }

    private fun text(key: String, default: String = "") = object : ReadWriteProperty<Any, String> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = read { getString(key, default).orEmpty() }
        override fun setValue(thisRef: Any, property: KProperty<*>, value: String) = write { putString(key, value.trim()) }
    }

    private fun flag(key: String, default: Boolean) = object : ReadWriteProperty<Any, Boolean> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = read { getBoolean(key, default) }
        override fun setValue(thisRef: Any, property: KProperty<*>, value: Boolean) = write { putBoolean(key, value) }
    }

    private inline fun <reified T : Enum<T>> choice(key: String, default: T) = object : ReadWriteProperty<Any, T> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = read { getString(key, null) }.let { name -> enumValues<T>().find { it.name == name } } ?: default
        override fun setValue(thisRef: Any, property: KProperty<*>, value: T) = write { putString(key, value.name) }
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    /** Расшифровка небыстрая, а экраны спрашивают ключ часто. */
    private val secrets = ConcurrentHashMap<String, String>()

    private fun writeSecret(name: String, value: String) {
        secrets.remove(name)
        if (value.isBlank()) return write { remove(name) }
        val c = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        val blob = c.iv + c.doFinal(value.trim().toByteArray())
        write { putString(name, Base64.encodeToString(blob, Base64.NO_WRAP)) }
    }

    private fun readSecret(name: String): String {
        val stored = read { getString(name, null) } ?: return ""
        secrets[name]?.let { return it }
        return runCatching {
            val blob = Base64.decode(stored, Base64.NO_WRAP)
            val c = Cipher.getInstance(AES)
            c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, blob, 0, IV))
            String(c.doFinal(blob, IV, blob.size - IV)).also { secrets[name] = it }
        }.getOrDefault("")
    }

    companion object {
        const val SETUP_DONE = 100
        private const val ALIAS = "nortex_ask_keys"
        private const val AES = "AES/GCM/NoPadding"
        private const val IV = 12
    }
}
