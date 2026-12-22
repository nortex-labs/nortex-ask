package app.nortex.ask

import app.nortex.ask.Command.Open
import app.nortex.ask.Command.Timer
import app.nortex.ask.Command.Turn
import app.nortex.ask.Command.Volume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandsTest {
    private fun opens(phrase: String, name: String, sure: Boolean = true) = assertEquals(phrase, Open(name, sure), parseCommand(phrase))

    @Test
    fun `просьба открыть приложение`() {
        opens("Открой YouTube", "youtube")
        opens("открой-ка мне, пожалуйста, ютуб!", "ютуб")
        opens("Запусти приложение Яндекс.Музыка", "яндекс музыка")
        opens("Открой чат с Клодом", "клодом")
        opens("открой чат GPT", "чат gpt")
        opens("открой чат", "чат")
        opens("Зайди в телеграм", "телеграм", sure = false)
        opens("открой в контакте", "в контакте")
        opens("открой камеру телефона", "камеру")
        opens("открой настройки на телефоне", "настройки")
        opens("открой телефон", "телефон")
        opens("открой таймер", "таймер")
        opens("открыть счёт в банке", "счет в банке", sure = false)
        opens("включи ютуб", "ютуб", sure = false)
        opens("відкрий камеру", "камеру")
        opens("open telegram please", "telegram", sure = false)
    }

    @Test
    fun `обычный вопрос не команда`() {
        listOf(
            "как открыть банку без открывалки", "почему звук тише в одном наушнике", "что такое таймер помидора", "сколько минут в сутках",
            "открой мне секрет как быстро выучить английский", "кто такой Клод Моне", "громкость звука в децибелах", "как поставить таймер на айфоне",
            "сделай больше", "меньше", "включи", "открой", "что громче гром или самолёт", "зайди позже", "таймер на завтра", "больше 50 процентов это сколько",
            "перейди к", "включи интернет", "сделай звук как в кино", "10 минут", "час пик", "", "...", "50", "громкость",
        ).forEach { assertNull(it, parseCommand(it)) }
    }

    @Test
    fun `громкость`() {
        fun v(phrase: String, turn: Turn, percent: Int? = null) = assertEquals(phrase, Volume(turn, percent), parseCommand(phrase))
        listOf("Громче", "сделай погромче", "звук громче", "прибавь звук", "сделай звук больше", "увеличь громкость", "сделай музыку чуть громче", "volume up", "ещё громче", "включи погромче", "включи телефон погромче", "а можно погромче", "включи звук погромче").forEach { v(it, Turn.Up) }
        listOf("Тише.", "потише пожалуйста", "убавь громкость", "звук меньше", "сделай звук поменьше", "уменьши звук", "сделай звук пожалуйста потише").forEach { v(it, Turn.Down) }
        v("громкость 50", Turn.Set, 50)
        v("поставь громкость на 30%", Turn.Set, 30)
        v("увеличь громкость до 80 процентов", Turn.Set, 80)
        v("громче на 20", Turn.Up, 20)
        v("звук на максимум", Turn.Set, 100)
        v("прибавь звук на максимум", Turn.Set, 100)
        v("включи громкость на максимум", Turn.Set, 100)
        v("увеличь громкость до максимума", Turn.Set, 100)
        v("убавь звук на минимум", Turn.Set, 1)
        v("включи звук на 50", Turn.Set, 50)
        v("сделай потише на 10 процентов", Turn.Down, 10)
        v("громкость на полную", Turn.Set, 100)
        v("выключи звук", Turn.Set, 0)
        v("включи звук", Turn.On)
        assertNull(parseCommand("громкость 500"))
    }

    @Test
    fun `таймер`() {
        fun t(phrase: String, seconds: Int?) = assertEquals(phrase, Timer(seconds), parseCommand(phrase))
        t("Поставь таймер на 10 минут", 600)
        t("таймер 30 секунд", 30)
        t("таймер на час двадцать минут", 4800)
        t("таймер на час двадцать", 4800)
        t("таймер на 1 час и 5 минут", 3900)
        t("таймер на полчаса", 1800)
        t("таймер на пол часа", 1800)
        t("таймер на полторы минуты", 90)
        t("таймер на 1,5 часа", 5400)
        t("таймер на два часа с половиной", 9000)
        t("засеки двадцать пять минут", 1500)
        t("таймер на 5", 300)
        t("таймер на 1:30", 5400)
        t("таймер на два с половиной часа", 9000)
        t("поставь таймер пожалуйста на 10 минут", 600)
        t("таймер на сто двадцать минут", 7200)
        // Неясно, на сколько: лучше не ставить никакой, чем не тот.
        assertNull(parseCommand("таймер на 5-10 минут"))
        assertNull(parseCommand("таймер на 1 30"))
        t("set a timer for 3 minutes", 180)
        t("постав таймер на 10 хвилин", 600)
        t("Поставь таймер", null)
        assertNull(parseCommand("таймер на 100 часов"))
        assertNull(parseCommand("засеки"))
        assertEquals("1\u00A0час 20\u00A0минут", spell(4800))
        assertEquals("21\u00A0минуту 2\u00A0секунды", spell(1262))
        assertEquals("11\u00A0часов", spell(39600))
    }

    private val phone = listOf(
        Installed("YouTube", "com.google.android.youtube"), Installed("Telegram", "org.telegram.messenger"), Installed("Яндекс Музыка", "ru.yandex.music"),
        Installed("Яндекс Карты", "ru.yandex.yandexmaps"), Installed("Камера", "com.android.camera"), Installed("Заметки", "com.miui.notes"),
        Installed("Claude", "com.anthropic.claude"), Installed("ChatGPT", "com.openai.chatgpt"), Installed("Discord", "com.discord"),
        Installed("Spotify", "com.spotify.music"), Installed("Google Карты", "com.google.android.apps.maps"), Installed("Калькулятор", "com.miui.calculator"),
        Installed("СберБанк Онлайн", "ru.sberbankmobile"), Installed("TikTok", "com.zhiliaoapp.musically"), Installed("Netflix", "com.netflix.mediaclient"),
        Installed("Viber", "com.viber.voip"), Installed("maib", "md.maib"),
    )

    @Test
    fun `приложение находится по имени, прозвищу и на слух`() {
        fun finds(name: String, vararg labels: String) = assertEquals(name, labels.toList(), findApps(name, phone).map { it.label })
        finds("ютуб", "YouTube"); finds("телегу", "Telegram"); finds("телеграмм", "Telegram"); finds("яндекс музыку", "Яндекс Музыка")
        finds("клодом", "Claude"); finds("чат gpt", "ChatGPT"); finds("чат гпт", "ChatGPT"); finds("заметки", "Заметки"); finds("блокнот", "Заметки")
        finds("дискорд", "Discord"); finds("спотифай", "Spotify"); finds("калькулятор", "Калькулятор"); finds("сбербанк", "СберБанк Онлайн")
        finds("тик ток", "TikTok"); finds("нетфликс", "Netflix"); finds("вайбер", "Viber"); finds("maib", "maib")
        // Подходят двое: выберет человек. Не подходит никто: не угадываем.
        finds("карты", "Яндекс Карты", "Google Карты"); finds("яндекс", "Яндекс Музыка", "Яндекс Карты")
        assertEquals(listOf("Карты"), findApps("гугл карты", listOf(Installed("Карты", "maps"), Installed("Google", "google"))).map { it.label })
        assertEquals(emptyList<String>(), findApps("в контакте", listOf(Installed("Контакты", "contacts"))).map { it.label })
        finds("дипсик"); finds("банан"); finds("вк"); finds("фотоаппарат", "Камера")
        assertEquals("com.google.android.keep", known(listOf("блокнот"))?.store)
        assertEquals("android.settings.SETTINGS", known(listOf("настройки"))?.open)
        assertEquals("DeepSeek", known(listOf("дипсик"))?.title)
        assertNull(known(listOf("банан")))
    }
}
