package app.nortex.ask

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** «Сообщить о проблеме»: версия, телефон, коды последних ошибок и место сбоя. Вопросов, ответов, ключей и города здесь нет. */
class Report(private val app: App) {
    private val prefs get() = app.prefs

    /** Ошибка, которую увидел человек. [what] — причина для разработчика, а не текст вопроса. */
    fun failed(what: String) {
        prefs.failures = (listOf("${now()}  ${scrub(what)}") + prefs.failures.lines()).filter(String::isNotBlank).take(5).joinToString("\n")
    }

    /** Приложение упало: запоминаем, в каком месте кода. Дальше всё идёт как обычно. */
    fun watch() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { prefs.crashed("${now()}\n${trail(e)}") }
            before?.uncaughtException(thread, e)
        }
    }

    fun text(): String = listOfNotNull(
        "Nortex Ask ${BuildConfig.VERSION_NAME}",
        "Телефон: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        "Ключи: " + listOfNotNull("Gemini".takeIf { prefs.geminiKey.isNotEmpty() }, "Exa".takeIf { prefs.exaKey.isNotEmpty() }, "Groq".takeIf { prefs.groqKey.isNotEmpty() })
            .joinToString().ifEmpty { "нет" },
        "Голос: ${if (prefs.ears == Ears.Auto) "Google" else "Gemini"}, ${prefs.speechLang}",
        "Волна: ${if (prefs.edge) "включена" else "выключена"}",
        "Ошибки: " + if (prefs.failures.isEmpty()) "не было" else "\n${prefs.failures}",
        prefs.crash.ifEmpty { null }?.let { "Сбой: $it" },
    ).joinToString("\n")

    /** В мессенджер или на почту: куда отправить, выбирает человек. */
    fun send(context: Context) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, STORY + text())
        runCatching { context.startActivity(Intent.createChooser(send, null)) }
    }

    /** Готовое обращение на GitHub. Отправит его сам человек, уже в браузере. */
    fun link(): Uri = "https://github.com/${Updates.REPO}/issues/new".toUri().buildUpon().appendQueryParameter("body", STORY + "```\n${text()}\n```").build()

    private fun now() = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))

    companion object {
        private const val STORY = "Что случилось:\n\n\n"

        /** Адреса в сети и всё, что похоже на ключ: в текстах ошибок они бывают, а сообщение могут увидеть все. */
        private val PRIVATE = Regex("""\b\d{1,3}(\.\d{1,3}){3}\b|(?<![\w:])(?:[0-9a-fA-F]{0,4}:){2,}[0-9a-fA-F:.%]*|(?=[\w-]*\d)[A-Za-z0-9_-]{24,}""")

        fun scrub(text: String) = text.replace(PRIVATE, "***").replace('\n', ' ')

        /** Вид сбоя и место в коде. Текст сбоя не берём: в нём может оказаться что угодно. */
        fun trail(e: Throwable): String {
            val chain = generateSequence(e) { it.cause }.take(5).toList()
            return listOf(chain.first(), chain.last()).distinct().joinToString("\n") { t ->
                t.javaClass.name + t.stackTrace.take(8).joinToString("") { "\n  $it" }
            }
        }
    }
}
