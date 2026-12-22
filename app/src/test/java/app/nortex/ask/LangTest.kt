package app.nortex.ask

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LangTest {
    @After fun back() { Lang.en = false }

    @Test fun `язык берём у телефона, если человек не выбрал сам`() {
        fun picked(t: Tongue, vararg phone: String): Boolean { Lang.pick(t, phone.toList()); return Lang.en }
        assertFalse(picked(Tongue.System, "ru"))
        assertFalse("русский вторым в списке", picked(Tongue.System, "ro", "ru"))
        assertTrue(picked(Tongue.System, "ro", "en"))
        assertTrue(picked(Tongue.English, "ru"))
        assertFalse(picked(Tongue.Russian, "en"))
    }

    @Test fun `числа со словами`() {
        assertEquals("1 час 21 минуту 5 секунд", spell(4865).replace('\u00A0', ' '))
        assertEquals("11 разговоров", talks(11).replace('\u00A0', ' '))
        Lang.en = true
        assertEquals("1 hour 21 minutes 5 seconds", spell(4865).replace('\u00A0', ' '))
        assertEquals("1 chat", talks(1).replace('\u00A0', ' '))
        assertEquals("21 chats", talks(21).replace('\u00A0', ' '))
        assertEquals("0.0", Trace.sec(-10))
        assertEquals("1.5", Trace.sec(1500))
    }

    @Test fun `команды по-английски`() {
        fun set(p: Int) = Command.Volume(Command.Turn.Set, p)
        assertEquals(Command.Timer(600), parseCommand("Set a timer for 10 minutes"))
        assertEquals(Command.Timer(300), parseCommand("timer for five minutes"))
        assertEquals(Command.Timer(1800), parseCommand("set a timer for half an hour"))
        assertEquals(set(50), parseCommand("Set the volume to 50"))
        assertEquals(Command.Volume(Command.Turn.Up), parseCommand("turn up the volume"))
        assertEquals(set(0), parseCommand("mute"))
        assertEquals(Command.Open("youtube", false), parseCommand("Can you open YouTube please"))
        listOf("How do I mute a tab in Chrome", "what is the volume of a sphere", "can you explain timers", "half of 50", "you").forEach { assertEquals(it, null, parseCommand(it)) }
    }

    @Test fun `свежее по-английски ищем сразу`() {
        listOf("latest news in Moldova", "who won the match yesterday", "when does GTA 6 come out", "how much is a PS5").forEach { assertTrue(it, ToolBox.needsFresh(it)) }
        listOf("what's the weather today", "why is the sky blue", "who knows Shakespeare", "what time is it now").forEach { assertFalse(it, ToolBox.needsFresh(it)) }
    }

    @Test fun `кнопка под ответом не становится темой разговора ни на каком языке`() {
        val t = Talk().apply { turns += Turn("Капибара", "Грызун", done = true); turns += Turn("Shorter", "Да", done = true) }
        assertEquals("Капибара", t.topic)
        Lang.en = true
        t.turns += Turn("Подробнее", "Да", done = true)
        assertEquals("Капибара", t.topic)
    }

    /** Каждая пара переведена: по-английски не осталось русских букв, а подстановки в обеих частях одинаковы. */
    @Test fun `переводы целы`() {
        val pair = Regex("""\btr\(\s*"((?:[^"\\$]|\\.|\$(?!\{))*)"\s*,\s*"((?:[^"\\$]|\\.|\$(?!\{))*)"""")
        val files = File("src/main/java/app/nortex/ask").listFiles()!!
        val all = files.flatMap { f -> pair.findAll(f.readText()).map { f.name to it.destructured }.toList() }
        assertTrue("нашлось всего ${all.size}", all.size > 350)
        val name = Regex("""\$\w+""")
        all.forEach { (file, p) ->
            val (ru, en) = p
            assertFalse("$file: $en", Regex("[а-яё]", RegexOption.IGNORE_CASE).containsMatchIn(en))
            assertEquals("$file: $ru", name.findAll(ru).map { it.value }.toSet(), name.findAll(en).map { it.value }.toSet())
            assertEquals("$file: пробел в конце «$ru»", ru.endsWith(" "), en.endsWith(" "))
        }
    }
}
