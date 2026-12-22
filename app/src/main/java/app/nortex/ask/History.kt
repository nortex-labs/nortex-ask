package app.nortex.ask

import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONObject
import java.io.File

/** Сколько хранить разговоры. [Never]: только пять минут, чтобы можно было продолжить. */
enum class Keep(val ms: Long) { Never(Talk.KEEP_MS), Week(7 * DAY_MS), Month(30 * DAY_MS), Year(365 * DAY_MS) }

const val DAY_MS = 24 * 3_600_000L

/** Разговоры на диске, по файлу на каждый. От Android не зависит, поэтому проверяется тестами. */
class History(private val dir: File) {
    /** То, что нужно списку и поиску. */
    class Entry(val id: String, val askedAt: Long, val closedAt: Long, val title: String, val answer: String, val photos: List<String>, val starred: Boolean, private val all: String) {
        /** Все слова запроса есть в вопросах или ответах, порядок не важен. */
        fun has(words: List<String>) = words.all { it in all }
    }

    /** Растёт с каждой переменой: экран истории по нему обновляется. */
    val version = mutableIntStateOf(0)

    /** Растёт с каждым стиранием: запись, задуманная раньше, разговоры не воскресит. */
    @Volatile
    var era = 0
        private set
    private val index = HashMap<String, Entry>()
    private var complete = false
    /** Удалённые по одному: ответ мог ещё дописываться в фоне. */
    private val gone = HashSet<String>()

    private fun file(id: String) = File(dir, "$id.json")
    private fun files() = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()

    private fun entry(j: JSONObject): Entry? {
        val turns = j.optJSONArray("turns").objects().ifEmpty { return null }
        val said = turns.map { it.optString("question") to it.optString("text") }
        val closed = j.optLong("closedAt")
        return Entry(
            j.optString("id"), j.optLong("askedAt").takeIf { it > 0 } ?: closed, closed, Talk.topic(said.first().first, turns.first().optString("quote")),
            plainAnswer(said.first().second).replace('\n', ' ').take(160), turns.mapNotNull { it.optString("photo").ifEmpty { null } }, j.optBoolean("starred"),
            fold(said.joinToString("\n") { (q, a) -> "$q\n${plainAnswer(a)}" } + turns.joinToString("") { "\n" + it.optString("quote") })
        )
    }

    /** Пишем рядом и переименовываем: приложение закроют посреди записи, а разговор останется целым. */
    fun save(json: JSONObject, era: Int = this.era) {
        val e = entry(json) ?: return
        val text = json.toString()
        synchronized(this) {
            if (era != this.era || e.id in gone || !ID.matches(e.id)) return
            runCatching {
                dir.mkdirs()
                val draft = File(dir, "${e.id}.new")
                draft.writeText(text)
                if (!draft.renameTo(file(e.id))) { file(e.id).delete(); draft.renameTo(file(e.id)) }
                index[e.id] = e
            }
        }
        version.intValue++
    }

    /** null: такого разговора нет. [id] приходит и снаружи приложения, поэтому сначала проверяем, что это не путь к чужому файлу. */
    fun load(id: String): Talk? = if (!ID.matches(id)) null else read(file(id))?.let(Talk::fromJson)?.takeIf { it.turns.isNotEmpty() }

    /** Последний разговор, если карточку закрыли недавно. Зовётся при открытии карточки, поэтому весь список не читает. */
    fun recent(now: Long): Talk? {
        // Не один, а три: только что возвращённый после удаления файл новее, но сам разговор старый.
        // Время читаем один раз: файл могут менять прямо во время сортировки.
        return files().map { it to it.lastModified() }.sortedByDescending { it.second }.take(3)
            .mapNotNull { (f, _) -> read(f)?.takeIf { now - it.optLong("closedAt") in 0..Talk.KEEP_MS } }
            .maxByOrNull { it.optLong("closedAt") }?.let(Talk::fromJson)?.takeIf { it.turns.isNotEmpty() }
    }

    private fun read(f: File) = runCatching { JSONObject(f.readText()) }.getOrNull()

    /** Все разговоры, новые сверху. Первый раз читает диск, поэтому не для главного потока. */
    fun entries(): List<Entry> {
        val was = era
        if (!synchronized(this) { complete }) {
            // Читаем без замка: карточка в это время должна открываться сразу.
            val found = files().mapNotNull { f -> read(f)?.let(::entry)?.takeIf { file(it.id) == f } }
            synchronized(this) {
                if (was == era && !complete) {
                    found.forEach { if (it.id !in gone) index.putIfAbsent(it.id, it) }
                    complete = true
                }
            }
        }
        return synchronized(this) { index.values.sortedByDescending { it.askedAt } }
    }

    /** Сколько разговоров, не читая их. */
    fun count() = files().size

    fun find(query: String): List<Entry> {
        val words = fold(query).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        return entries().filter { it.has(words) }
    }

    /** В избранное и обратно. Разговор на диске, остальное в нём не меняется. */
    fun star(id: String, on: Boolean) {
        synchronized(this) {
            if (!ID.matches(id)) return
            save((read(file(id)) ?: return).put("starred", on))
        }
    }

    /** Удаляет один разговор и отдаёт его: пару секунд человек ещё может передумать. */
    fun delete(id: String): JSONObject? {
        val json = synchronized(this) {
            gone += id
            index -= id
            read(file(id)).also { file(id).delete() }
        }
        version.intValue++
        return json
    }

    fun restore(json: JSONObject) {
        synchronized(this) { gone -= json.optString("id") }
        save(json)
    }

    /** Старые удаляются сами, кроме [hold]: этот разговор сейчас на экране. Возвращает фото, которые ещё нужны. */
    fun prune(now: Long, keep: Keep, hold: Set<String> = emptySet()): Set<String> {
        // Запись оборвалась на полпути: внутри текст разговора, оставлять его нельзя.
        dir.listFiles { f -> f.name.endsWith(".new") && now - f.lastModified() > 60_000 }?.forEach { it.delete() }
        val left = entries()
        val old = tooOld(left, now, keep).filter { it.id !in hold }
        if (old.isNotEmpty()) {
            synchronized(this) { old.forEach { index -= it.id; file(it.id).delete() } }
            version.intValue++
        }
        return (left - old.toSet()).flatMap { it.photos }.toSet()
    }

    /** Сколько разговоров исчезнет, если хранить их [keep]. */
    fun wouldGo(now: Long, keep: Keep) = tooOld(entries(), now, keep).size

    private fun tooOld(all: List<Entry>, now: Long, keep: Keep) =
        all.filterIndexed { i, e -> !e.starred && (i >= MAX || now - (if (keep == Keep.Never) e.closedAt else e.askedAt) > keep.ms) }

    fun forget() {
        synchronized(this) {
            era++
            index.clear()
            dir.deleteRecursively()
        }
        version.intValue++
    }

    companion object {
        const val MAX = 1000
        private val ID = Regex("[0-9a-f-]{36}")

        /** Для поиска: регистр и «ё» не важны. */
        fun fold(s: String) = s.lowercase().replace('ё', 'е')
    }
}
