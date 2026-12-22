package app.nortex.ask

import android.Manifest
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * То, что нужно и при первом запуске, и в настройках: проверка ключа, город, микрофон, кнопка в шторке, помощник.
 * Здесь только работа, без внешнего вида.
 */

val Context.nortex get() = applicationContext as App

/** Ввод ключа: сначала проверяем у сервиса и только потом сохраняем. */
@Stable
class KeyForm(
    /** Где получить ключ. */
    val link: String,
    /** Что сделать на том сайте. */
    val how: String,
    private val scope: CoroutineScope,
    private val read: () -> String,
    private val write: (String) -> Unit,
    private val check: suspend (String) -> Unit,
    private val hideKeyboard: () -> Unit,
) {
    var value by mutableStateOf(read())
        private set
    var busy by mutableStateOf(false)
        private set
    /** Что не так с ключом, уже словами для человека. */
    var problem by mutableStateOf<String?>(null)
        private set

    val saved get() = read().isNotEmpty()
    /** В поле лежит новый ключ, его можно проверить. */
    val canSubmit get() = !busy && value.isNotEmpty() && value != read()

    fun type(text: String) {
        if (busy) return
        value = text.filter { it in '!'..'~' }
        problem = null
    }

    fun submit(onSaved: () -> Unit = {}) {
        if (!canSubmit) return
        busy = true
        hideKeyboard() // Клавиатура закрывала бы итог проверки.
        scope.launch {
            val key = value
            problem = try {
                try { check(key) } catch (e: ApiError) {
                    // Лимит кончился только у верного ключа, его сохраняем.
                    if (e.http != 402 && e.http != 429) throw e
                }
                write(key)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                tr("Нет связи с сервером. Проверь интернет.", "Can't reach the server. Check your internet.")
            } catch (e: IllegalArgumentException) {
                // В тексте этой ошибки бывает сам ключ, на экран его не выводим.
                tr("В ключе лишние символы. Скопируй его ещё раз.", "The key has extra characters. Copy it again.")
            } catch (e: Exception) {
                e.keyProblem()
            } finally {
                busy = false
            }
            if (problem == null) onSaved()
        }
    }

    fun delete() {
        write("")
        value = ""
        problem = null
    }
}

/** Сам сервис отвечает по-английски и кодами, человеку говорим, что делать. */
private fun Exception.keyProblem(): String {
    val http = (this as? ApiError)?.http ?: 0
    return when {
        (this as? ApiError)?.code == VERIFY -> VERIFY_HELP
        trouble == Trouble.Key || http == 401 || http == 403 -> tr("Ключ не подошёл. Проверь, что он скопирован целиком. Новый ключ начинает работать примерно через минуту.", "The key didn't work. Make sure you copied all of it. A new key starts working in about a minute.")
        http >= 500 -> tr("Сервис сейчас не отвечает. Попробуй через пару минут.", "The service isn't responding. Try in a couple of minutes.")
        else -> tr("Не получилось проверить ключ. Попробуй ещё раз.", "Couldn't check the key. Try again.")
    }
}

@Composable
fun rememberGeminiForm(): KeyForm {
    val app = LocalContext.current.nortex
    return rememberKeyForm(
        "https://aistudio.google.com/apikey", tr("Войди через Google, создай ключ (Create API key), скопируй длинную строку и вставь её сюда.", "Sign in with Google, tap Create API key, copy the long string and paste it here."), { app.prefs.geminiKey }, { app.prefs.geminiKey = it; app.spent.clear() }
    ) { Gemini(app.http, it).check() }
}

@Composable
fun rememberExaForm(): KeyForm {
    val app = LocalContext.current.nortex
    return rememberKeyForm("https://dashboard.exa.ai/api-keys", tr("Войди на сайт Exa, хоть через Google, создай ключ, скопируй его и вставь сюда.", "Sign in to Exa (Google works), create a key, copy it and paste it here."), { app.prefs.exaKey }, { app.prefs.exaKey = it }) {
        // Отдельной проверки у Exa нет, поэтому делаем один настоящий поиск. Он тоже идёт в счёт.
        check(ToolBox(app.http, it, SourceBook(), app.rates).webSearch(tr("погода", "weather")).isNotEmpty())
        app.prefs.countSearch()
    }
}

@Composable
fun rememberGroqForm(): KeyForm {
    val app = LocalContext.current.nortex
    return rememberKeyForm("https://console.groq.com/keys", tr("Войди на сайт Groq, хоть через Google, создай ключ (Create API Key), скопируй его и вставь сюда.", "Sign in to Groq (Google works), tap Create API Key, copy the key and paste it here."), { app.prefs.groqKey }, { app.prefs.groqKey = it; app.groqSpent.clear() }) { Groq(app.http, it).check() }
}

@Composable
private fun rememberKeyForm(link: String, how: String, read: () -> String, write: (String) -> Unit, check: suspend (String) -> Unit): KeyForm {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    return remember { KeyForm(link, how, scope, read, write, check) { focus.clearFocus() } }
}

/** Город → страна → валюта. Страну ищем, когда человек перестал печатать. */
@Stable
class CityForm(private val app: App) {
    var city by mutableStateOf(app.prefs.city)
    /** Найденная страна или что пошло не так. */
    var note by mutableStateOf(app.prefs.countryHere.ifEmpty { null })
        internal set
    var problem by mutableStateOf(false)
        internal set

    internal suspend fun find() {
        val prefs = app.prefs
        val name = city.trim()
        if (name == prefs.city && (name.isEmpty() || prefs.countryCode.isNotEmpty())) {
            problem = false
            note = prefs.countryHere.ifEmpty { null }
            return
        }
        if (name != prefs.city) { prefs.city = name; prefs.country = ""; prefs.countryCode = "" }
        note = null
        problem = false
        if (name.isEmpty()) return
        delay(800)
        try {
            val place = app.http.findPlace(name)
            prefs.country = place?.country.orEmpty()
            prefs.countryCode = place?.code.orEmpty()
            problem = place == null
            note = place?.let { prefs.countryHere } ?: tr("Такого города не нашёл. Проверь, как написано.", "Couldn't find this city. Check the spelling.")
        } catch (e: IOException) {
            note = tr("Нет связи. Страну определю позже.", "No connection. I'll find the country later.")
        }
    }
}

@Composable
fun rememberCityForm(): CityForm {
    val app = LocalContext.current.nortex
    val form = remember { CityForm(app) }
    LaunchedEffect(form.city) { form.find() }
    return form
}

/** Доступ, который даёт система: [done] обновляется сам, когда человек возвращается из настроек телефона. */
@Stable
class Access(done: Boolean, private val ask: (Access) -> Unit) {
    var done by mutableStateOf(done)
        internal set
    /** Что сделать руками, если система не помогла. */
    var note by mutableStateOf<String?>(null)
        internal set

    fun request() = ask(this)
}

private fun Context.micGranted() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@Composable
fun rememberMic(): Access {
    val context = LocalContext.current
    val activity = LocalActivity.current
    lateinit var access: Access
    val askedAt = remember { longArrayOf(0) }
    val silent = remember { intArrayOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        access.done = ok
        // После двух отказов система сразу отвечает «нет», окна уже не видно: остаются только настройки телефона.
        // Окно показали, но его закрыли кнопкой «Назад»: это не отказ, можно спросить ещё раз. Но не бесконечно:
        // на медленном телефоне и мгновенный ответ идёт долго, а кнопка не должна молчать.
        val refused = !ok && activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false
        silent[0] = if (refused) silent[0] + 1 else 0
        val forever = refused && (SystemClock.elapsedRealtime() - askedAt[0] < 1000 || silent[0] > 1)
        access.note = if (forever) tr("Система больше не спрашивает. Включи микрофон в настройках телефона.", "Android won't ask again. Turn on the microphone in the phone settings.") else null
    }
    access = remember {
        Access(context.micGranted()) {
            if (it.note == null) {
                askedAt[0] = SystemClock.elapsedRealtime()
                request.launch(Manifest.permission.RECORD_AUDIO)
            }
            else context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
    LifecycleResumeEffect(Unit) {
        access.done = context.micGranted()
        if (access.done) access.note = null
        onPauseOrDispose {}
    }
    return access
}

/** Кнопка в шторке. С Android 13 система добавляет её сама после вопроса, раньше только руками. */
@Composable
fun rememberTile(): Access {
    val context = LocalContext.current
    val prefs = context.nortex.prefs
    val access = remember {
        Access(prefs.tileAdded) { access ->
            if (Build.VERSION.SDK_INT < 33) access.note = MANUAL_TILE
            else context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(context, AskTileService::class.java), context.getString(R.string.tile_label),
                Icon.createWithResource(context, R.drawable.ic_tile), context.mainExecutor
            ) { result ->
                val added = result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                if (added) prefs.tileAdded = true
                access.note = if (added) null else MANUAL_TILE
            }
        }
    }
    LifecycleResumeEffect(Unit) {
        // Если кнопка уже стоит, шторка в ответ позовёт AskTileService, и он это запомнит.
        runCatching { TileService.requestListeningState(context, ComponentName(context, AskTileService::class.java)) }
        onPauseOrDispose {}
    }
    access.done = prefs.tileAdded
    return access
}

private val MANUAL_TILE get() = tr("Опусти шторку, нажми карандаш и перетащи «Спросить» к остальным кнопкам.", "Pull down the quick settings, tap the pencil and drag “Ask” to the other tiles.")

/** Жест «Волна». Включается вместе с разрешением рисовать поверх других приложений. */
@Composable
fun rememberWave(): Access {
    val app = LocalContext.current.nortex
    val activity = LocalActivity.current
    val asked = remember { booleanArrayOf(false) }
    fun on() = app.prefs.edge && Settings.canDrawOverlays(app)
    val access = remember {
        Access(on()) {
            app.prefs.edge = true
            app.edge.wake()
            app.edge.sync()
            it.done = on()
            if (it.done) return@Access
            asked[0] = true
            // На части телефонов такого экрана нет, тогда разрешение ищут в сведениях о приложении.
            val me = Uri.fromParts("package", app.packageName, null)
            runCatching { activity?.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, me)) }
                .onFailure { runCatching { activity?.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me)) } }
        }
    }
    LifecycleResumeEffect(Unit) {
        app.edge.sync()
        access.done = on()
        access.note = when {
            access.done || !asked[0] -> null
            Build.VERSION.SDK_INT < 35 -> tr("Найди в списке Nortex Ask и разреши показывать поверх других приложений.", "Find Nortex Ask in the list and allow it to display over other apps.")
            else -> tr("Найди в списке Nortex Ask и разреши показывать поверх других приложений. ", "Find Nortex Ask in the list and allow it to display over other apps. ") +
                tr("Если переключатель не нажимается, открой сведения о приложении, меню с тремя точками, «Разрешить ограниченные настройки».", "If the switch is greyed out, open the app info, tap the three dots and choose “Allow restricted settings”.")
        }
        onPauseOrDispose {}
    }
    // «Выключить» нажимают на этом же экране.
    if (!app.prefs.edge) access.done = false
    return access
}

/** Виджет на рабочем столе. */
@Composable
fun rememberWidget(): Access {
    val context = LocalContext.current
    val access = remember {
        Access(AskWidget.placed(context)) {
            AskWidget.offer(context)
            // Xiaomi без разрешения на ярлыки отказывает молча, поэтому ручной способ показываем сразу.
            it.note = tr(
                "Не появился: удержи палец на пустом месте рабочего стола, нажми «Виджеты» и найди Nortex Ask.",
                "Didn't appear? Hold an empty spot on the home screen, tap “Widgets” and find Nortex Ask."
            )
        }
    }
    LifecycleResumeEffect(Unit) {
        access.done = AskWidget.placed(context)
        onPauseOrDispose {}
    }
    return access
}

/** Разрешение, которое есть только у Xiaomi. null: на этом телефоне его нет. */
@Composable
fun rememberMiui(check: (Context) -> Boolean?, screen: (Context) -> Intent): Access? {
    val context = LocalContext.current
    val now = remember { check(context) } ?: return null
    val access = remember {
        Access(now) {
            runCatching { context.startActivity(screen(context)) }
                .onFailure { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
        }
    }
    LifecycleResumeEffect(Unit) {
        access.done = check(context) == true
        onPauseOrDispose {}
    }
    return access
}

fun Context.isAssistant(): Boolean =
    if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    else Settings.Secure.getString(contentResolver, "assistant")?.startsWith("$packageName/") == true

/** Выбор помощника в настройках телефона. Там же переключатель, который отдаёт ему экран: на Android 17 он сначала выключен. */
fun Context.openAssistants() {
    runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
        .onFailure { runCatching { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }
}

/** Помощник по умолчанию: выбирает человек в настройках телефона, пункт «Цифровой помощник». */
@Composable
fun rememberAssistant(): Access {
    val context = LocalContext.current
    val access = remember {
        Access(context.isAssistant()) { context.openAssistants() }
    }
    LifecycleResumeEffect(Unit) {
        access.done = context.isAssistant()
        onPauseOrDispose {}
    }
    return access
}
