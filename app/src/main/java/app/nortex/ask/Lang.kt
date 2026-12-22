package app.nortex.ask

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Язык интерфейса. [System]: русский, если он есть среди языков телефона, иначе английский. */
enum class Tongue { System, Russian, English }

/**
 * Весь текст для человека пишем парой прямо на месте: tr("Настройки", "Settings"). Так перевод не теряется и не отстаёт.
 * Экраны читают [en] и перерисовываются сами. Инструкции для нейросети не переводим: она понимает русский, а отвечает на языке вопроса.
 */
object Lang {
    var en by mutableStateOf(false)
    val locale: Locale get() = if (en) Locale.ENGLISH else RU
    private val RU = Locale("ru")

    /** [phone]: языки телефона по порядку. */
    fun pick(tongue: Tongue, phone: List<String>) { en = tongue == Tongue.English || tongue == Tongue.System && "ru" !in phone }
}

fun tr(ru: String, en: String) = if (Lang.en) en else ru

/** «1 разговор», «2 разговора», «5 разговоров» и «1 chat», «2 chats». */
fun count(n: Int, one: String, few: String, many: String, enOne: String, enMany: String) = "$n\u00A0" + when {
    Lang.en -> if (n == 1) enOne else enMany
    n % 100 in 11..14 -> many
    n % 10 == 1 -> one
    n % 10 in 2..4 -> few
    else -> many
}
