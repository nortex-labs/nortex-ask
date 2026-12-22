package app.nortex.ask

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Выпуск на GitHub. [sha256] считает сам GitHub, пусто: проверить файл нечем. */
data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String) {
    fun toJson(): JSONObject = JSONObject().put("version", version).put("notes", notes).put("url", url).put("size", size).put("sha256", sha256)

    companion object {
        fun fromJson(j: JSONObject) = Release(j.getString("version"), j.optString("notes"), j.getString("url"), j.optLong("size"), j.optString("sha256"))

        /** Ответ GitHub о последнем выпуске. null: в нём нет приложения. */
        fun parse(j: JSONObject): Release? {
            val apk = j.optJSONArray("assets").objects().firstOrNull { it.optString("name").endsWith(".apk", true) } ?: return null
            val version = j.optString("tag_name").trimStart('v', 'V')
            if (numbers(version).isEmpty()) return null
            val sum = apk.text("digest").lowercase().removePrefix("sha256:").takeIf { it.matches(Regex("[0-9a-f]{64}")) }.orEmpty()
            return Release(version, j.text("body").trim(), apk.optString("browser_download_url"), apk.optLong("size"), sum)
        }

        private fun numbers(v: String) = Regex("\\d+").findAll(v.substringBefore('-')).map { it.value.toLongOrNull() ?: 0 }.toList()

        /** «0.10» новее «0.9», а «1.0» и «1.0.0» одинаковы. */
        fun newer(a: String, b: String): Boolean {
            val (x, y) = numbers(a) to numbers(b)
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
                if (d != 0) return d > 0
            }
            return false
        }
    }
}

/** Новая версия с GitHub: найти, скачать, проверить сумму и подпись, отдать установщику телефона. */
class Updates(private val app: App) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        /** Установлена последняя. */
        data object Latest : State
        data class Found(val release: Release) : State
        data class Loading(val release: Release, val part: Float) : State
        data class Ready(val release: Release, val file: File) : State
    }

    /** Понятная человеку причина, почему файл ставить нельзя. */
    private class Bad(message: String) : Exception(message)

    var state by mutableStateOf<State>(stored()?.let { State.Found(it) } ?: State.Idle)
        private set
    /** Что пошло не так, словами для человека. */
    var problem by mutableStateOf<String?>(null)
        private set
    /** Файл готов, но телефон ещё не разрешил приложению ставить обновления. */
    var needsAccess by mutableStateOf(false)
        private set

    private val scope = MainScope()
    private var job: Job? = null
    private val dir = File(app.cacheDir, "update")

    val found: Release? get() = when (val s = state) {
        is State.Found -> s.release
        is State.Loading -> s.release
        is State.Ready -> s.release
        else -> null
    }

    private fun stored(): Release? = runCatching { Release.fromJson(JSONObject(app.prefs.update)) }.getOrNull()?.takeIf { Release.newer(it.version, BuildConfig.VERSION_NAME) }

    /** Раз в день, когда человек открыл приложение. Ошибку молча пропускаем: он ничего не просил. */
    fun checkDaily() {
        if (!app.prefs.updateCheck || System.currentTimeMillis() - app.prefs.updateAt in 0..DAY_MS) return
        if (state == State.Idle || state == State.Latest || state is State.Found) check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        if (job?.isActive == true) {
            // Уже проверяем молча, а человек нажал сам: пусть видит, что происходит и чем кончилось.
            if (!quiet && silently) { silently = false; state = State.Checking }
            return
        }
        val before = state
        problem = null
        silently = quiet
        if (!quiet) state = State.Checking
        job = scope.launch {
            try {
                val fresh = remember(latest())
                state = if (fresh == null) State.Latest else ready(fresh) ?: State.Found(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = if (before == State.Checking) State.Idle else before
                if (!silently) problem = if (e is IOException) tr("Нет связи с GitHub. Проверь интернет", "Can't reach GitHub. Check your internet") else tr("GitHub сейчас не отвечает. Попробуй позже", "GitHub isn't responding. Try later")
            }
        }
    }

    /** null: ничего новее установленной версии нет. */
    private fun remember(r: Release?): Release? {
        app.prefs.updateAt = System.currentTimeMillis()
        return r?.takeIf { Release.newer(it.version, BuildConfig.VERSION_NAME) }.also { app.prefs.update = it?.toJson()?.toString().orEmpty() }
    }

    private suspend fun latest(): Release? {
        val req = get(url("${Endpoints.github}/repos/$REPO/releases/latest")).newBuilder().header("Accept", "application/vnd.github+json").build()
        val (code, body) = app.http.text(req)
        // Выпусков ещё нет.
        if (code == 404) return null
        if (code != 200) throw ApiError("http_$code", "", code)
        return try { Release.parse(JSONObject(body)) } catch (e: JSONException) { throw ApiError("bad_json", "") }
    }

    private fun file(r: Release) = File(dir, "NortexAsk-${r.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")

    /** Уже скачано в прошлый раз: телефон мог закрыть приложение, пока человек давал разрешение. */
    private suspend fun ready(r: Release): State.Ready? = withContext(Dispatchers.IO) {
        val f = file(r)
        if (f.length() == 0L) null else runCatching { verify(f, r) }.fold({ State.Ready(r, f) }, { f.delete(); null })
    }

    fun download() {
        val known = (state as? State.Found)?.release ?: return
        if (job?.isActive == true) return
        problem = null
        job = scope.launch {
            var r = known
            try {
                state = State.Loading(r, 0f)
                // Узнали о версии ещё вчера, а файл могли с тех пор заменить.
                r = remember(latest()) ?: return@launch run { state = State.Latest }
                state = State.Loading(r, 0f)
                val f = withContext(Dispatchers.IO) { fetch(r) { part -> scope.launch { if (state is State.Loading) state = State.Loading(r, part) } } }
                state = State.Ready(r, f)
                install()
            } catch (e: CancellationException) {
                state = State.Found(r)
                throw e
            } catch (e: Exception) {
                state = State.Found(r)
                currentCoroutineContext().ensureActive() // Отменили, и чтение оборвалось: это не сбой.
                problem = when (e) {
                    is Bad -> e.message
                    is IOException -> tr("Не скачалось: пропала связь. Попробуй ещё раз", "Download failed: connection lost. Try again")
                    else -> tr("Не скачалось. Попробуй позже", "Download failed. Try later")
                }
            }
        }
    }

    fun cancel() { job?.cancel(); call?.cancel() }

    private var silently = false
    /** Загрузка читает блокирующе: чтобы «Отмена» сработала сразу, рвём соединение. */
    @Volatile private var call: Call? = null

    private suspend fun fetch(r: Release, onPart: (Float) -> Unit): File {
        val from = url(r.url)
        // Сравниваем уже разобранный адрес: «/../» в нём ничего не подменит.
        if (!from.toString().startsWith(Endpoints.releases)) throw Bad(tr("Файл лежит не на странице Nortex Ask, скачивать его не стал", "The file isn't on the Nortex Ask page, so I didn't download it"))
        if (r.sha256.isEmpty()) throw Bad(tr("Проверить этот файл не получится, поэтому скачивать не стал. Попробуй позже", "This file can't be verified, so I didn't download it. Try later"))
        dir.deleteRecursively()
        dir.mkdirs()
        val f = file(r)
        val call = app.http.newCall(get(from)).also { this.call = it }
        try {
            call.execute().use { a ->
                if (!a.isSuccessful) throw ApiError("http_${a.code}", "", a.code)
                val total = a.body.contentLength().takeIf { it > 0 } ?: r.size
                if (total > MAX_SIZE) throw Bad(tr("Файл подозрительно большой, скачивать его не стал", "The file is suspiciously large, so I didn't download it"))
                a.body.byteStream().use { source ->
                    f.outputStream().use { to ->
                        val buf = ByteArray(64 * 1024)
                        var got = 0L
                        var told = 0f
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = source.read(buf)
                            if (n < 0) break
                            to.write(buf, 0, n)
                            got += n
                            if (got > MAX_SIZE) throw Bad(tr("Файл подозрительно большой, скачивать его не стал", "The file is suspiciously large, so I didn't download it"))
                            val part = if (total > 0) (got.toFloat() / total).coerceAtMost(1f) else 0f
                            if (part - told >= 0.02f) { told = part; onPart(part) }
                        }
                    }
                }
            }
            verify(f, r)
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f
    }

    /** Сумма, имя приложения, номер версии и подпись. Подпись потом ещё раз проверит сам Android. */
    private fun verify(f: File, r: Release) {
        if (sha256(f) != r.sha256) throw Bad(tr("Файл скачался с ошибкой, удалил его. Попробуй ещё раз", "The file was damaged in transit and removed. Try again"))
        val pm = app.packageManager
        val theirs = signed(pm) { pm.getPackageArchiveInfo(f.path, it) } ?: throw Bad(tr("Файл испорчен, удалил его", "The file is damaged and was removed"))
        val ours = signed(pm) { pm.getPackageInfo(app.packageName, it) } ?: throw Bad(tr("Не смог проверить подпись. Скачай новую версию со страницы на GitHub", "Couldn't check the signature. Download the new version from GitHub"))
        if (theirs.first.packageName != app.packageName) throw Bad(tr("Это не Nortex Ask, удалил файл", "This isn't Nortex Ask, the file was removed"))
        if (theirs.second != ours.second) throw Bad(tr("Файл подписан не автором Nortex Ask. Ставить его нельзя, удалил", "The file isn't signed by the author of Nortex Ask. It's unsafe and was removed"))
        if (theirs.first.code <= ours.first.code) throw Bad(tr("Файл не новее установленной версии, удалил его", "The file isn't newer than the installed version and was removed"))
    }

    private val PackageInfo.code: Long
        @Suppress("DEPRECATION") get() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

    /** Приложение и отпечатки его подписей. */
    @Suppress("DEPRECATION")
    private fun signed(pm: PackageManager, info: (Int) -> PackageInfo?): Pair<PackageInfo, Set<String>>? {
        fun prints(all: Array<android.content.pm.Signature>?) = all.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
        if (Build.VERSION.SDK_INT >= 28) {
            val i = info(PackageManager.GET_SIGNING_CERTIFICATES)
            val p = prints(i?.signingInfo?.apkContentsSigners)
            if (i != null && p.isNotEmpty()) return i to p
        }
        // Android 8, а на части телефонов с Android 9 новый способ для файла ничего не отдаёт.
        val i = info(PackageManager.GET_SIGNATURES) ?: return null
        return prints(i.signatures).takeIf { it.isNotEmpty() }?.let { i to it }
    }

    /** Отдаёт файл установщику телефона. Разрешение на это просим только сейчас, в первый раз. */
    fun install() {
        val s = state as? State.Ready ?: return
        if (!app.packageManager.canRequestPackageInstalls()) {
            needsAccess = true
            return
        }
        needsAccess = false
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.photos", s.file)
        open(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun askAccess() = open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", app.packageName, null)))

    /** Человек вернулся на экран: разрешение мог уже дать. */
    fun resumed() {
        if (needsAccess && app.packageManager.canRequestPackageInstalls()) install()
        else if (state is State.Found && job?.isActive != true) job = scope.launch { ready((state as State.Found).release)?.let { state = it } }
    }

    private fun open(i: Intent) {
        runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { problem = tr("Телефон не открыл установку. Скачай новую версию со страницы на GitHub", "The phone didn't open the installer. Download the new version from GitHub") }
    }

    /** «Очистить всё». */
    fun forget() {
        job?.cancel()
        dir.deleteRecursively()
        state = State.Idle
        problem = null
        needsAccess = false
    }

    companion object {
        const val REPO = "nortex-labs/nortex-ask"
        const val PAGE = "https://github.com/$REPO/releases"
        const val PRIVACY = "https://github.com/$REPO/blob/main/PRIVACY.md"
        private const val MAX_SIZE = 100L * 1024 * 1024

        fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = i.read(buf); if (n < 0) break; d.update(buf, 0, n) }
            }
            return hex(d.digest())
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

        /** Скачанное вчера уже не нужно: обновление поставили или передумали. */
        fun tidy(context: Context) {
            File(context.cacheDir, "update").listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > DAY_MS) it.delete() }
        }
    }
}
