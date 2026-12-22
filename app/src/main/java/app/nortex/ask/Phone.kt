package app.nortex.ask

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Выполняет команды [Command] на этом телефоне. */
class Phone(private val context: Context) {
    sealed interface Result {
        /** Открыть другое приложение. [said]: карточка остаётся и говорит, что сделано; null: сразу уходим туда. */
        class Go(val intent: Intent, val title: String, val said: String? = null) : Result
        class Done(val said: String) : Result
        class Choose(val apps: List<Installed>) : Result
        /** [store]: страница в магазине, если известно, что это за приложение. */
        class Missing(val title: String, val store: Uri?) : Result
    }

    /** null: это всё-таки не команда, пусть отвечает нейросеть. */
    suspend fun run(c: Command): Result? = when (c) {
        is Command.Open -> open(c)
        is Command.Volume -> volume(c)
        is Command.Timer -> timer(c.seconds)
    }

    private suspend fun open(c: Command.Open): Result? {
        val found = findApps(c.name, installed())
        val words = c.name.split(' ')
        // «Настройки вайфая»: своего приложения у них нет, открываем настройки.
        val known = known(words) ?: known(words.take(1))?.takeIf { it.open == Settings.ACTION_SETTINGS }
        val system = known?.open?.takeIf { found.isEmpty() }?.let(::systemApp)
        return when {
            found.size == 1 -> launch(found[0])
            system != null -> Result.Go(system, known.title)
            known?.store != null -> Result.Missing(known.title, Uri.parse("https://play.google.com/store/apps/details?id=${known.store}"))
            // «Включи джаз», «открой рот покажи зубы»: приложения нет, значит, это вопрос.
            !c.sure || found.isEmpty() && words.size > 2 -> null
            found.isNotEmpty() -> Result.Choose(found.take(4))
            else -> Result.Missing(c.name, null)
        }
    }

    fun launch(app: Installed): Result =
        context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { Result.Go(it, app.label) } ?: Result.Missing(app.label, null)

    private fun systemApp(open: String): Intent {
        val i = if (".category." in open) Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, open) else Intent(open)
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private var apps: List<Installed> = emptyList()

    /** Подписи всех приложений читаются долго, поэтому начинаем ещё до конца фразы. */
    suspend fun installed(): List<Installed> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val now = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo }.filter { it.packageName != context.packageName }
        val known = apps.associateBy { it.pkg }
        now.distinctBy { it.packageName }.map { known[it.packageName] ?: Installed(it.loadLabel(pm).toString(), it.packageName) }.also { apps = it }
    }

    private fun volume(c: Command.Volume): Result {
        val audio = context.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val was = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        // Шаг заметен на слух и на телефоне с 15 делениями, и там, где их 150.
        val step = ((c.percent ?: 13) / 100f * max).roundToInt().coerceAtLeast(1)
        val to = when (c.turn) {
            Command.Turn.Up -> was + step
            Command.Turn.Down -> was - step
            Command.Turn.Set -> if (c.percent == 0) 0 else ((c.percent ?: 50) / 100f * max).roundToInt().coerceAtLeast(1)
            Command.Turn.On -> if (was > 0) was else (max * 0.4f).roundToInt()
        }.coerceIn(0, max)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0) }
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return Result.Done(
            when {
                now == 0 -> tr("Звук выключен", "Sound is off")
                now != to -> tr("Телефон не дал поменять громкость", "The phone didn't let me change the volume")
                now == max -> tr("Громкость на максимуме", "Volume is at maximum")
                else -> tr("Громкость ${(now * 100f / max).roundToInt()}%", "Volume ${(now * 100f / max).roundToInt()}%")
            }
        )
    }

    /** Таймер ставят сами часы телефона. Без времени открываем их: они спросят. */
    private fun timer(seconds: Int?): Result {
        val i = Intent(AlarmClock.ACTION_SET_TIMER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (seconds == null) return Result.Go(i, tr("Часы", "Clock"))
        return Result.Go(i.putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true), tr("Часы", "Clock"), tr("Таймер на ${spell(seconds)}", "Timer set for ${spell(seconds)}"))
    }
}
