package app.nortex.ask

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpeechTest {
    @Test fun `незаконченная фраза ждёт дольше`() {
        listOf(
            "сколько стоит билет в", "расскажи как", "чем отличается айфон от", "я хочу узнать эээ", "ну", "что такое",
            "какая столица у страны которая", "какой телефон лучше самсунг или", "Сколько людей живёт в…",
            "cât costă un bilet la", "скільки коштує квиток до", "how many people live in the", "скажи пожалуйста когда",
        ).forEach { assertEquals(it, 4000L, pauseMs(Pause.Smart, it)) }
        listOf(
            "сколько стоит билет в Одессу", "почему", "а почему", "что это", "что это значит", "когда выйдет GTA 6", "и что",
            "какая завтра погода", "сколько будет 17 процентов от 2400", "кто такой Кодзима", "", "Куда поехать в?", "who is he",
        ).forEach { assertEquals(it, 2000L, pauseMs(Pause.Smart, it)) }
    }

    @Test fun `остальные режимы от текста не зависят`() {
        assertEquals(1200L, pauseMs(Pause.Fast, "билет в"))
        assertEquals(4500L, pauseMs(Pause.Long, "готово"))
        assertNull(pauseMs(Pause.Manual, "готово"))
    }

    @Test fun `пауза считается от голоса, но шуму не верим`() {
        assertEquals(11_800L, deadline(textAt = 10_200, voiceAt = 9_800, pause = 2000))   // обычный случай
        assertEquals(12_000L, deadline(textAt = 10_000, voiceAt = 0, pause = 2000))       // уровня нет
        assertEquals(13_500L, deadline(textAt = 10_000, voiceAt = 20_000, pause = 2000))  // шумит без слов
        assertEquals(10_900L, deadline(textAt = 10_200, voiceAt = 9_000, pause = 1200))   // текст опоздал
    }

    @Test fun `куски склеиваются`() {
        val p = Phrase()
        p.hear("how many")
        p.hear("")
        assertEquals("how many", p.text())
        p.commit(listOf("how many people live", "how many people left"))
        p.hear(" in the")
        assertEquals("how many people live in the", p.text())
        p.commit(listOf(" in the capital of Peru"))
        assertEquals(listOf("how many people live in the capital of Peru", "how many people left in the capital of Peru"), p.variants())
        assertEquals(2, p.count)
    }

    @Test fun `прежний текст не повторяется, пустой итог не стирает услышанное`() {
        val p = Phrase()
        p.hear("сколько людей живёт")
        p.commit()
        p.hear("Сколько людей живёт в столице")
        assertEquals("сколько людей живёт в столице", p.text())
        p.commit(listOf(" "))
        assertEquals("сколько людей живёт в столице", p.text())
        p.hear("сколько людей живётся")
        assertEquals("сколько людей живёт в столице сколько людей живётся", p.text())
    }

    private fun tone(loud: Float, ms: Int) = ByteArray(ms * Mic.BYTES_PER_MS).also { b ->
        for (i in 0 until b.size / 2) {
            val s = (sin(2 * PI * 300 * i / Mic.RATE) * loud * 32767).toInt()
            b[i * 2] = s.toByte(); b[i * 2 + 1] = (s shr 8).toByte()
        }
    }

    /** Возвращает отметки времени (мс), когда слышен голос. */
    private fun listen(vararg parts: Pair<Float, Int>): List<Int> {
        val m = VoiceMeter()
        var at = 0
        return parts.flatMap { (loud, ms) ->
            (0 until ms / Mic.CHUNK_MS).mapNotNull { at += Mic.CHUNK_MS; val b = tone(loud, Mic.CHUNK_MS); if (m.voiced(VoiceMeter.db(b, b.size))) at else null }
        }
    }

    @Test fun `конец речи по уровню`() {
        val quiet = listen(0.0005f to 1000, 0.1f to 1200, 0.0005f to 3000)
        assertTrue(quiet.first() in 1000..1200)
        assertEquals(2200, quiet.last())
        // Тот же голос рядом с гудящим вентилятором.
        val noisy = listen(0.012f to 1520, 0.15f to 1000, 0.012f to 3000)
        assertTrue(noisy.first() in 1520..1700)
        assertEquals(2520, noisy.last())
    }

    @Test fun `тишина и щелчок не голос`() {
        assertTrue(listen(0f to 2000).isEmpty())
        assertTrue(listen(0.0005f to 1000, 0.3f to 80, 0.0005f to 1000).isEmpty())
        assertTrue(listen(0.004f to 5000).isEmpty())
    }

    @Test fun `голос с первого мгновения слышен`() = assertTrue(listen(0.1f to 600).size > 10)

    @Test fun `заголовок wav`() {
        val h = Mic.wavHeader(32_000)
        assertEquals(44, h.size)
        assertArrayEquals("RIFF".toByteArray(), h.copyOf(4))
        assertEquals(36 + 32_000, java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(4))
    }

    @Test fun `расшифровка из ответа Gemini`() {
        val json = """{"id":"x","status":"completed","steps":[{"type":"thought"},{"type":"model_output","content":[{"type":"text","text":" Какая завтра\nпогода? "}]}]}"""
        assertEquals("Какая завтра погода?", Speech.transcript(json))
        assertEquals("", Speech.transcript("""{"status":"completed"}"""))
    }

    @Test fun `звук из файла читается без заголовка и подписей`() {
        val note = "LIST".toByteArray() + byteArrayOf(3, 0, 0, 0, 1, 2, 3, 0) // Нечётная длина дополняется нулём.
        val wav = Mic.wavHeader(4).let { it.copyOf(36) + note + it.copyOfRange(36, 44) } + byteArrayOf(1, 0, 0, -128)
        assertArrayEquals(shortArrayOf(1, Short.MIN_VALUE), Cues.samples(wav))
    }
}
