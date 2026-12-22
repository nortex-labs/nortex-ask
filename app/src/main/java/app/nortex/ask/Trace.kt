package app.nortex.ask

import java.util.Locale

/** Замер по шагам: что делали, когда начали и закончили. Без текста вопросов и ключей. */
class Trace(private val clock: () -> Long) {
    inner class Step(val name: String) {
        val from = clock()
        var first: Long? = null
            private set
        var to: Long? = null
            private set
        var note = ""
            private set

        fun words() { if (first == null) first = clock() }
        fun end(result: String = "") { if (to == null) { to = clock(); note = result } }
    }

    /** Момент, от которого считаем: человек отправил вопрос. Всё, что раньше, сделано заранее. */
    var zero = clock()
        private set
    private val steps = mutableListOf<Step>()

    @Synchronized
    fun begin(name: String) = Step(name).also { steps += it }

    fun sent() { zero = clock() }

    fun since() = clock() - zero

    /** Когда появились первые слова ответа. Поиск и повторы не в счёт. */
    @Synchronized
    fun lines(): List<String> = listOfNotNull(tr("Минус: сделано заранее, во время паузы", "Minus: done in advance, during the pause").takeIf { steps.any { it.from < zero } }) + steps.map { s ->
        buildString {
            append(sec(s.from - zero)).append(" … ").append(s.to?.let { sec(it - zero) } ?: "…").append("  ").append(s.name)
            s.first?.let { append(tr(", первые слова ", ", first words ")).append(sec(it - zero)) }
            if (s.note.isNotEmpty()) append(": ").append(s.note)
        }
    }

    companion object {
        fun sec(ms: Long): String = String.format(Lang.locale, "%.1f", ms / 1000f).let { if (it == "-0,0" || it == "-0.0") it.drop(1) else it }.replace('-', '−')
    }
}
