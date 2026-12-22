package app.nortex.ask

/** Ответ без разметки и номеров источников: для буфера обмена, «Поделиться» и истории. */
fun plainAnswer(text: String): String = AskViewModel.CITE.replace(text, "").lines().joinToString("\n") { line ->
    line.replace(HASHES, "").replace(DASH, "$1• ").replace("**", "").replace("`", "").trimEnd()
}.replace(Regex("[ \\u00A0]+([.,;:!?])"), "$1").trim()

private val HASHES = Regex("^#{1,6}\\s+")
private val DASH = Regex("^(\\s*)[-*]\\s+")

/** То, что уходит в «Поделиться»: вопрос, ответ и адреса, на которые он ссылается. */
fun shareText(t: Turn): String = buildString {
    append(t.question).append("\n\n").append(plainAnswer(t.text))
    if (t.sources.isNotEmpty()) append(tr("\n\nИсточники:\n", "\n\nSources:\n")).append(t.sources.values.sortedBy { it.n }.joinToString("\n") { it.url })
}
