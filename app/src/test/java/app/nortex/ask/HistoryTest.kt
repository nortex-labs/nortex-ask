package app.nortex.ask

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.concurrent.thread

class HistoryTest {
    private val dir: File = Files.createTempDirectory("talks").toFile()
    private val h = History(dir)
    private val now = 1_800_000_000_000L

    @After fun clean() { dir.deleteRecursively() }

    private fun talk(q: String, a: String = "ответ", at: Long = now, photo: String? = null, quote: String? = null) =
        Talk().apply { turns += Turn(q, a, photo = photo, quote = quote, done = true); askedAt = at; closedAt = at }

    private fun History.put(t: Talk) = t.also { save(it.toJson(it.closedAt)) }

    @Test fun `сохранил, закрыл приложение, нашёл и продолжил`() {
        val t = h.put(talk("Как выглядит капибара?", "Крупный **грызун** [1].", photo = "/ф/1.jpg", quote = "Текст из письма"))
        val again = History(dir)
        val e = again.entries().single()
        assertEquals("Как выглядит капибара? «Текст из письма»", e.title)
        assertEquals("Крупный грызун.", e.answer)
        assertEquals(listOf("/ф/1.jpg"), e.photos)
        val back = again.load(t.id)!!
        assertEquals(t.id, back.id)
        assertEquals("Текст из письма", back.turns[0].quote)
        assertTrue("Выделенный текст: Текст из письма" in back.history())
        // Тот же разговор сохраняется в тот же файл.
        back.turns += Turn("А цвет?", "Рыжий.", done = true)
        again.put(back)
        assertEquals(1, History(dir).count())
    }

    @Test fun `поиск по вопросам и ответам, регистр, ё и порядок слов не важны`() {
        h.put(talk("Сколько живёт капибара", "Около десяти лет"))
        h.put(talk("Погода в Кишинёве", "Дождь"))
        assertEquals("Сколько живёт капибара", h.find("ЛЕТ  капибара").single().title)
        assertEquals("Погода в Кишинёве", h.find("кишиневе").single().title)
        assertEquals(2, h.find("  ").size)
        assertEquals(0, h.find("жираф").size)
    }

    @Test fun `новые сверху, просмотр старого порядок не меняет`() {
        val old = h.put(talk("старый", at = now - DAY_MS))
        h.put(talk("новый"))
        old.closedAt = now + 1_000
        h.put(old)
        assertEquals(listOf("новый", "старый"), h.entries().map { it.title })
    }

    @Test fun `старые стираются сами, открытый сейчас остаётся`() {
        val old = h.put(talk("старый", at = now - 31 * DAY_MS, photo = "/ф/старое.jpg"))
        val held = h.put(talk("открыт", at = now - 40 * DAY_MS, photo = "/ф/открыт.jpg"))
        h.put(talk("новый", photo = "/ф/новое.jpg"))
        assertEquals(2, h.wouldGo(now, Keep.Month))
        assertEquals(0, h.wouldGo(now, Keep.Year))
        assertEquals(setOf("/ф/открыт.jpg", "/ф/новое.jpg"), h.prune(now, Keep.Month, setOf(held.id)))
        assertNull(h.load(old.id))
        assertEquals(2, h.count())
    }

    @Test fun `без истории разговор живёт пять минут`() {
        h.put(talk("вопрос"))
        assertEquals("вопрос", h.recent(now + Talk.KEEP_MS)?.turns?.single()?.question)
        assertNull(h.recent(now + Talk.KEEP_MS + 1))
        h.prune(now + Talk.KEEP_MS, Keep.Never)
        assertEquals(1, h.count())
        h.prune(now + Talk.KEEP_MS + 1, Keep.Never)
        assertEquals(0, h.count())
    }

    @Test fun `стёртое не возвращается из фоновой записи`() {
        val t = h.put(talk("первый"))
        val json = t.toJson(now)
        val era = h.era // Запись задумана, но до диска ещё не дошла.
        h.forget()
        h.save(json, era)
        assertEquals(0, h.count())
        assertEquals(0, h.entries().size)
        h.put(talk("второй"))
        assertEquals("второй", h.entries().single().title)
        // Удалённый по одному: ответ в фоне дописался позже.
        val one = h.put(talk("третий"))
        assertNotNull(h.delete(one.id))
        h.put(one)
        assertEquals(listOf("второй"), History(dir).entries().map { it.title })
    }

    @Test fun `передумал удалять`() {
        h.put(talk("давний", at = now - DAY_MS)).let { h.restore(h.delete(it.id)!!) }
        h.put(talk("только что"))
        h.put(talk("ещё давний", at = now - 2 * DAY_MS)).let { h.restore(h.delete(it.id)!!) }
        assertEquals(3, h.count())
        // Файл возвращённого новее, но продолжать предлагаем тот, что закрыли последним.
        assertEquals("только что", h.recent(now + 1)?.turns?.single()?.question)
    }

    @Test fun `чужой путь вместо номера разговора ничего не открывает`() {
        File(dir.parentFile, "secret.json").apply { writeText(talk("тайна").toJson(now).toString()) }.also {
            assertNull(h.load("../secret"))
            assertNull(h.load(""))
            it.delete()
        }
    }

    @Test fun `оборванная запись не оставляет текста на диске`() {
        h.put(talk("целый"))
        val torn = File(dir, "${Talk().id}.new").apply { writeText("половина разговора"); setLastModified(now - 120_000) }
        val fresh = File(dir, "${Talk().id}.new").apply { writeText("пишется прямо сейчас"); setLastModified(now - 1_000) }
        h.prune(now, Keep.Month)
        assertFalse(torn.exists())
        assertTrue(fresh.exists())
        assertEquals(1, h.count())
    }

    @Test fun `о чём разговор, видно и без вопроса`() {
        assertEquals("Объясни: «Договор может быть расторгнут»", Talk.topic("Объясни", "Договор  может\nбыть расторгнут"))
        assertEquals("почему небо синее", Talk.topic("почему небо синее", null))
        assertTrue(Talk.topic("Переведи", "а".repeat(500)).length < 110)
    }

    @Test fun `испорченный файл не мешает остальным`() {
        h.put(talk("целый"))
        File(dir, "11111111-1111-1111-1111-111111111111.json").writeText("{обрыв")
        val again = History(dir)
        assertEquals(1, again.entries().size)
        assertEquals("целый", again.recent(now)?.turns?.single()?.question)
    }

    @Test fun `запись и чтение одновременно`() {
        repeat(60) { h.put(talk("вопрос $it", at = now - it)) }
        val again = History(dir)
        val writers = (0 until 4).map { n -> thread { repeat(10) { again.put(talk("новый $n $it", at = now + it)) } } }
        repeat(20) { again.entries() }
        writers.forEach { it.join() }
        assertEquals(100, again.entries().size)
        assertEquals(100, again.count())
    }

    @Test fun `пустой разговор в историю не попадает`() {
        h.save(Talk().apply { turns += Turn("в", error = "нет связи", done = true) }.toJson(now))
        assertEquals(0, h.count())
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".new") })
    }

    @Test fun `ответ без разметки`() {
        assertEquals("Крупный грызун.", plainAnswer("Крупный **грызун** [1]."))
        assertEquals("Как выглядит\n• Длина 135 см\n  • рост\n1. Раз", plainAnswer("## Как выглядит\n- Длина 135 см [1, 2]\n  - рост\n1. Раз"))
        val t = Turn("Кто?", "Он [2].", sources = mapOf(2 to Source(2, "Сайт", "https://a.md/x")), done = true)
        assertEquals("Кто?\n\nОн.\n\nИсточники:\nhttps://a.md/x", shareText(t))
        assertEquals("Кто?\n\nОн.", shareText(t.copy(sources = emptyMap())))
    }

    @Test fun `счёт разговоров по-русски`() {
        assertEquals("1 разговор, 3 разговора, 11 разговоров, 21 разговор, 112 разговоров", listOf(1, 3, 11, 21, 112).joinToString { talks(it).replace('\u00A0', ' ') })
    }

    @Test fun `последний выпуск на GitHub`() {
        val sum = "a".repeat(64)
        val j = JSONObject("""{"tag_name":"v0.10","body":"## Новое","assets":[{"name":"sums.txt"},{"name":"NortexAsk-0.10.apk","size":5,"digest":"sha256:$sum","browser_download_url":"https://github.com/x"}]}""")
        val r = Release.parse(j)!!
        assertEquals("0.10", r.version)
        assertEquals(sum, r.sha256)
        assertEquals(r, Release.fromJson(r.toJson()))
        assertNull(Release.parse(JSONObject("""{"tag_name":"v1","assets":[]}""")))
        assertEquals("", Release.parse(JSONObject("""{"tag_name":"v1","assets":[{"name":"a.apk","digest":null,"browser_download_url":"u"}]}"""))!!.sha256)
        assertTrue(Release.newer("0.10", "0.9"))
        assertTrue(Release.newer("1.0.1", "1.0"))
        assertFalse(Release.newer("1.0", "1.0.0"))
        assertFalse(Release.newer("0.9", "0.10"))
    }

    @Test fun `избранное переживает срок хранения и перезапуск`() {
        val old = h.put(talk("рецепт", at = now - 400 * DAY_MS))
        h.put(talk("погода", at = now - 400 * DAY_MS))
        h.star(old.id, true)
        assertEquals(1, h.wouldGo(now, Keep.Never))
        val again = History(dir)
        again.prune(now, Keep.Month)
        assertEquals(listOf("рецепт"), again.entries().map { it.title })
        assertTrue(again.entries().single().starred)
        assertTrue("отметка едет вместе с разговором", again.load(old.id)!!.starred)
        // Сняли звезду: дальше обычный срок.
        again.star(old.id, false)
        again.prune(now, Keep.Year)
        assertEquals(0, again.count())
    }

    @Test fun `звезда не трогает сам разговор и чужие файлы`() {
        val t = h.put(talk("Как выглядит капибара?", "Грызун", quote = "цитата"))
        h.star(t.id, true)
        h.star("../../чужой", true)
        val back = h.load(t.id)!!
        assertEquals("Грызун", back.turns.single().text)
        assertEquals("цитата", back.turns.single().quote)
        assertEquals(1, h.count())
    }
}
