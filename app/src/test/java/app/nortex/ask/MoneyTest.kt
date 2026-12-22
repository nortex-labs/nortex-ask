package app.nortex.ask

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {
    /** 1 лей в других валютах. */
    private val table = mapOf("USD" to 0.05, "EUR" to 0.04, "RUB" to 5.0, "MDL" to 1.0, "UAH" to 2.0)
    private fun mdl(s: String) = Money.annotate(s, "MDL", table).replace('\u00A0', ' ')

    @Test fun `валюта по стране`() {
        assertEquals("MDL", Money.ofCountry("MD"))
        assertEquals("UAH", Money.ofCountry("ua"))
        assertEquals("EUR", Money.ofCountry("DE"))
        assertEquals("EUR", Money.ofCountry("HR"))
        assertNull(Money.ofCountry(""))
    }

    @Test fun `вопрос про цену`() {
        listOf("Сколько стоит PlayStation 5 Pro", "цена айфона", "почём биткоин", "где купить чайник", "how much is a Switch 2").forEach { assertTrue(it, Money.isPrice(it)) }
        listOf("почему небо синее", "оцени фильм", "сценарий Дюны", "17 процентов от 2400").forEach { assertFalse(it, Money.isPrice(it)) }
    }

    @Test fun `числа в разной записи`() {
        assertEquals(1299.99, Money.number("1,299.99")!!, 0.001)
        assertEquals(1299.99, Money.number("1.299,99")!!, 0.001)
        assertEquals(69990.0, Money.number("69 990")!!, 0.001)
        assertEquals(1299.0, Money.number("1.299")!!, 0.001)
        assertEquals(7.5, Money.number("7,5")!!, 0.001)
    }

    @Test fun `пересчёт дописывается рядом`() {
        assertEquals("от $699.99 (≈14 000 MDL) в США", mdl("от $699.99 в США"))
        assertEquals("89 990 ₽ (≈18 000 MDL)", mdl("89 990 ₽"))
        assertEquals("749 евро (≈18 700 MDL).", mdl("749 евро."))
        assertEquals("US$2 (≈40 MDL)", mdl("US$2"))
        assertEquals("1.299,00 € (≈32 500 MDL)", mdl("1.299,00 €"))
    }

    @Test fun `чего не трогаем`() {
        listOf("15 999 MDL", "C$899", "$1.5 billion", "5 млн руб", "2026 год", "PlayStation 5 Pro", "$0", "100 ¥", "модель 15-899").forEach { assertEquals(it, mdl(it)) }
    }

    @Test fun `топливо, мелочь и чужие доллары`() {
        listOf("1,659 €/л", "1.729 € за литр", "$3.459 per gallon", "$4.5 trillion", "$4.5T", "$799 CAD", "$1,299 AUD").forEach { assertEquals(it, mdl(it)) }
        assertEquals("$0.075 (≈1,5 MDL)", mdl("$0.075"))
        assertEquals("1,659 € (≈41 500 MDL) за ноутбук", mdl("1,659 € за ноутбук"))
        assertEquals("1 299 руб.", Money.annotate("1 299 руб.", "BYN", mapOf("RUB" to 25.0)))
    }

    @Test fun `остановленный ответ досылается текстом`() {
        val talk = Talk().apply { turns += Turn("первый", "ответ", done = true); turns += Turn("второй", "обрывок", done = true); known = 1 }
        assertTrue("обрывок" in talk.history(talk.known) && "первый" !in talk.history(talk.known))
        assertEquals("", talk.apply { known = 2 }.history(2))
    }

    @Test fun `разговор переживает закрытие приложения`() {
        val talk = Talk()
        val s = talk.book.add("Сайт", "https://a.md/x")
        talk.lastId = "v1"
        talk.turns += Turn("Как выглядит капибара", "Крупный грызун [1].", pictures = listOf(Picture("t", "p", "n")), sources = mapOf(1 to s), done = true)
        talk.turns += Turn("Оборванный", "", error = "нет связи", done = true)
        val back = Talk.fromJson(JSONObject(talk.toJson(1_000).toString()))
        assertEquals(1, back.turns.size)
        assertEquals("v1", back.lastId)
        assertEquals("https://a.md/x", back.turns[0].sources[1]?.url)
        assertEquals("p", back.turns[0].pictures[0].page)
        assertTrue(back.history().contains("Крупный грызун"))
    }

    @Test fun `фото остаётся с разговором`() {
        val talk = Talk()
        talk.turns += Turn("Что это?", photo = "/кэш/1.jpg", text = "Кружка.", done = true)
        talk.turns += Turn("А цвет?", text = "Белый.", done = true)
        talk.turns += Turn("Переведи", photo = "/кэш/2.jpg", error = "нет связи", done = true)
        talk.known = 2
        // Сервер не видел только последнее фото, его и досылаем со следующим вопросом.
        assertEquals("/кэш/2.jpg", talk.photo(talk.known))
        val back = Talk.fromJson(JSONObject(talk.toJson(1_000).toString()))
        assertEquals("/кэш/1.jpg", back.photo())
        assertNull(back.photo(back.known))
        assertNull(back.turns[1].photo)
        assertTrue(back.history().contains("Вопрос по фото: Что это?"))
    }
}
