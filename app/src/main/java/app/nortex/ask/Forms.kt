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
                "Нет связи с сервером. Проверь интернет."
            } catch (e: IllegalArgumentException) {
                // В тексте этой ошибки бывает сам ключ, на экран его не выводим.
                "В ключе лишние символы. Скопируй его ещё раз."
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
        trouble == Trouble.Key || http == 401 || http == 403 -> "Ключ не подошёл. Проверь, что он скопирован целиком. Новый ключ начинает работать примерно через минуту."
        http >= 500 -> "Сервис сейчас не отвечает. Попробуй через пару минут."
        else -> "Не получилось проверить ключ. Попробуй ещё раз."
    }
}

@Composable
fun rememberGeminiForm(): KeyForm {
    val app = LocalContext.current.nortex
    return rememberKeyForm(
        "https://aistudio.google.com/apikey", "Войди через Google, создай ключ (Create API key), скопируй длинную строку и вставь её сюда.", { app.prefs.geminiKey }, { app.prefs.geminiKey = it; app.spent.clear() }
    ) { Gemini(app.http, it).check() }
}

@Composable
fun rememberExaForm(): KeyForm {
    val app = LocalContext.current.nortex
    return rememberKeyForm("https://dashboard.exa.ai/api-keys", "Войди на сайт Exa, хоть через Google, создай ключ, скопируй его и вставь сюда.", { app.prefs.exaKey }, { app.prefs.exaKey = it }) {
        // Отдельной проверки у Exa нет, поэтому делаем один настоящий поиск. Он тоже идёт в счёт.
        check(ToolBox(app.http, it, SourceBook(), app.rates).webSearch("погода").isNotEmpty())
        app.prefs.countSearch()
    }
}

@Composable
fun rememberGroqForm(): KeyForm {
    val app = LocalContext.current.nortex
    return rememberKeyForm("https://console.groq.com/keys", "Войди на сайт Groq, хоть через Google, создай ключ (Create API Key), скопируй его и вставь сюда.", { app.prefs.groqKey }, { app.prefs.groqKey = it; app.groqSpent.clear() }) { Groq(app.http, it).check() }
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
    var note by mutableStateOf(app.prefs.country.ifEmpty { null })
        internal set
    var problem by mutableStateOf(false)
        internal set

    internal suspend fun find() {
        val prefs = app.prefs
        val name = city.trim()
        if (name == prefs.city && (name.isEmpty() || prefs.countryCode.isNotEmpty())) {
            problem = false
            note = prefs.country.ifEmpty { null }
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
            note = place?.country ?: "Такого города не нашёл. Проверь, как написано."
        } catch (e: IOException) {
            note = "Нет связи. Страну определю позже."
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
        access.note = if (forever) "Система больше не спрашивает. Включи микрофон в настройках телефона." else null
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

private const val MANUAL_TILE = "Опусти шторку, нажми карандаш и перетащи «Спросить» к остальным кнопкам."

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
            Build.VERSION.SDK_INT < 35 -> "Найди в списке Nortex Ask и разреши показывать поверх других приложений."
            else -> "Найди в списке Nortex Ask и разреши показывать поверх других приложений. " +
                "Если переключатель не нажимается, открой сведения о приложении, меню с тремя точками, «Разрешить ограниченные настройки»."
        }
        onPauseOrDispose {}
    }
    // «Выключить» нажимают на этом же экране.
    if (!app.prefs.edge) access.done = false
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

private fun Context.isAssistant(): Boolean =
    if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    else Settings.Secure.getString(contentResolver, "assistant")?.startsWith("$packageName/") == true

/** Помощник по умолчанию: выбирает человек в настройках телефона, пункт «Цифровой помощник». */
@Composable
fun rememberAssistant(): Access {
    val context = LocalContext.current
    val access = remember {
        Access(context.isAssistant()) {
            runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                .onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
        }
    }
    LifecycleResumeEffect(Unit) {
        access.done = context.isAssistant()
        onPauseOrDispose {}
    }
    return access
}
