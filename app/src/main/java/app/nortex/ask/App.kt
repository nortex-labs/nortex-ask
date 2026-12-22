package app.nortex.ask

import android.app.Application
import android.app.LocaleManager
import android.app.UiModeManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class App : Application(), SingletonImageLoader.Factory {
    lateinit var prefs: Prefs
        private set

    /** Один клиент на всё приложение: соединения переиспользуются, ответ приходит быстрее. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // Сервис перенаправил на чужой адрес: ключ туда не отдаём.
            .addNetworkInterceptor { c ->
                val r = c.request()
                val own = Endpoints.withKeys.any { r.url.toString().startsWith(it) }
                c.proceed(if (own) r else r.newBuilder().removeHeader("x-goog-api-key").removeHeader("x-api-key").removeHeader("Authorization").build())
            }
            .build()
    }

    val rates by lazy { Rates(http) }
    val spent = Spent()
    val groqSpent = Spent(Groq.MODELS) { LocalDate.now(ZoneOffset.UTC) }

    /** Разговоры на диске. Не в копии на серверах Google: там им не место. */
    val history by lazy { History(File(noBackupFilesDir, "talks")) }
    val updates by lazy { Updates(this) }
    val report by lazy { Report(this) }

    /** Полоска у края экрана. Выключена, пока человек сам не включит. */
    val edge by lazy { WaveEdge(this) }

    /** Разговор живёт дольше карточки: свернул — ответ допишется, вернулся — можно продолжить. */
    private val lazyAsk = lazy { AskViewModel(this) }
    val ask by lazyAsk

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.migrate()
        speak()
        report.watch()
        thread { AskViewModel.tidy(this) }
        edge.sync()
    }

    /** Чтобы и заставка при запуске была в выбранной теме. До Android 12 она идёт за телефоном. */
    fun applyLook(look: Look) {
        prefs.look = look
        if (Build.VERSION.SDK_INT >= 31) getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (look) {
                Look.System -> UiModeManager.MODE_NIGHT_AUTO
                Look.Light -> UiModeManager.MODE_NIGHT_NO
                Look.Dark -> UiModeManager.MODE_NIGHT_YES
            }
        )
    }

    /** Язык интерфейса по настройке и языкам телефона. */
    fun speak(tongue: Tongue = prefs.tongue) {
        if (prefs.tongue != tongue) prefs.tongue = tongue
        val own = if (Build.VERSION.SDK_INT >= 33) getSystemService(LocaleManager::class.java) else null
        val phone = own?.systemLocales ?: Resources.getSystem().configuration.locales
        Lang.pick(tongue, (0 until phone.size()).map { phone[it].language })
        // Надписи, которые показывает сам телефон: кнопка в шторке, меню выделенного текста. До Android 13 они на языке телефона.
        val wanted = if (tongue == Tongue.System) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(if (Lang.en) "en" else "ru")
        if (own != null && own.applicationLocales != wanted) own.applicationLocales = wanted
        AskWidget.refresh(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Язык телефона сменили, пока приложение работало.
        if (prefs.tongue == Tongue.System) speak()
    }

    /** Картинки из ответов, которые телефон запомнил, чтобы не качать заново. */
    fun forgetPictures() {
        val images = SingletonImageLoader.get(this)
        images.memoryCache?.clear()
        thread { images.diskCache?.clear() }
    }

    /** «Очистить всё»: ключи, разговоры и настройки, как сразу после установки. */
    fun forgetAll() {
        if (lazyAsk.isInitialized()) ask.forget()
        AskViewModel.wipe(this)
        forgetPictures()
        prefs.clear()
        edge.sync()
        applyLook(Look.System)
        speak(Tongue.System)
        spent.clear()
        groqSpent.clear()
        updates.forget()
    }

    /** Сайты с картинками часто отказывают безымянным программам, поэтому представляемся. */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val client = http.newBuilder().addInterceptor {
            it.proceed(it.request().newBuilder().header("User-Agent", USER_AGENT).build())
        }.build()
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .crossfade(true)
            .build()
    }

    companion object {
        val USER_AGENT = "NortexAsk/${BuildConfig.VERSION_NAME} (Android; personal use)"
    }
}
