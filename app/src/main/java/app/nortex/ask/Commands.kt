package app.nortex.ask

/*
 * Команды телефону: «открой ютуб», «громче», «таймер на 10 минут». Разбираем сами, без нейросети: мгновенно,
 * без интернета и без расхода лимита. Командой считаем только фразу целиком, всё остальное — обычный вопрос.
 */

sealed interface Command {
    /** [sure]: глагол однозначный. «Включи джаз» может быть и просьбой к нейросети, «открой джаз» — нет. */
    data class Open(val name: String, val sure: Boolean) : Command
    data class Volume(val turn: Turn, val percent: Int? = null) : Command
    /** null: человек не сказал, на сколько. */
    data class Timer(val seconds: Int?) : Command

    enum class Turn { Up, Down, Set, On }
}

fun parseCommand(question: String): Command? {
    val said = words(question)
    // По-английски это целая фраза, предмет называть не нужно.
    if (said == listOf("mute")) return Command.Volume(Command.Turn.Set, 0)
    if (said == listOf("unmute")) return Command.Volume(Command.Turn.On)
    if (said.isEmpty() || said.size > 9) return null
    return timer(said) ?: volume(said) ?: opening(said)
}

private val POLITE = "пожалуйста плиз please can could would you hey слушай эй ну а давай так мне можешь можно ка быстро быстренько будь добр добра ласка".split(' ').toSet()

private fun words(s: String): List<String> {
    // «1:30» — это час тридцать.
    val all = s.lowercase().replace(Regex("(?<!\\d)(\\d{1,2}):(\\d{2})(?!\\d)"), "$1 часов $2 минут").replace('ё', 'е').replace(Regex("['’ʼ`]"), "").replace("%", " процентов ")
        // Точка и запятая внутри числа остаются: «1,5 часа». Остальные знаки только разделяют слова.
        .replace(Regex("(?<=\\d)[.,](?=\\d)"), "·").split(Regex("[^\\p{L}\\p{N}·+]+")).filter { it.isNotEmpty() }.map { it.replace('·', '.') }
    return all.dropWhile { it in POLITE }.dropLastWhile { it in POLITE }.let { w ->
        // «Открой-ка мне пожалуйста ютуб»
        w.take(1) + w.drop(1).dropWhile { it in POLITE }
    }
}

// ---------- Открыть ----------

private val OPEN = "открой откройте запусти запустите відкрий deschide".split(' ').toSet()
/** «Открыть счёт в банке», «open source»: чаще вопрос, чем просьба. Приложение нашлось — открываем, нет — спрашиваем нейросеть. */
private val MAYBE = "открыть запустить відкрити open launch lansează".split(' ').toSet()
private val GO = "зайди зайти перейди перейти".split(' ').toSet()
private val PLAY = "включи включить увімкни".split(' ').toSet()
private val KIND = "приложение программу приложуху чат диалог нейросеть бота додаток app aplicația aplicatia the".split(' ').toSet()
private val PHONE = setOf("телефона", "телефоне", "смартфона", "смартфоне")
private val WITH = setOf("с", "со", "в", "во", "на", "к", "з", "with", "cu")

private fun opening(w: List<String>): Command? {
    val sure = w[0] in OPEN
    if (!sure && w[0] !in MAYBE && w[0] !in PLAY && !(w[0] in GO && w.getOrNull(1) in WITH)) return null
    var name = w.drop(1)
    // «Чат GPT» и «в контакте» — это имена целиком, а «чат с Клодом» — просьба открыть Клода.
    while (name.size > 1 && known(name) == null && (name[0] in KIND || name[0] in WITH)) name = name.drop(1)
    // «Камеру телефона», «настройки на телефоне»
    if (name.size > 1 && name.last() in PHONE) name = name.dropLast(1).let { n -> if (n.size > 1 && n.last() in WITH) n.dropLast(1) else n }
    if (name.isEmpty() || name.size > 4 || name.last() in WITH) return null
    // Включить интернет — это не открыть браузер.
    if (w[0] in PLAY && name == listOf("интернет")) return null
    return Command.Open(name.joinToString(" "), sure)
}

// ---------- Громкость ----------

private val LOUDNESS = "звук звука звуку громкость громкости volume sound гучність гучності volumul sunetul".split(' ').toSet()
private val LOUDER = "громче погромче louder гучніше голосніше".split(' ').toSet()
private val QUIETER = "тише потише quieter тихіше".split(' ').toSet()
/** Эти слова говорят о громкости, только если она названа: «сделай звук больше». */
private val MORE = "больше побольше выше повыше прибавь прибавить добавь добавить увеличь увеличить повысь повысить подними up increase збільш більше".split(' ').toSet()
private val LESS = "меньше поменьше ниже пониже убавь убавить уменьши уменьшить понизь понизить сбавь снизь снизить опусти down decrease зменш менше".split(' ').toSet()
private val MAX = "максимум максимума макс максимальной максимальную максимальная максимально полную всю max".split(' ').toSet()
private val MIN = "минимум минимума минимальной минимальную минимальная минимально min".split(' ').toSet()
private val MUTE = "выключи выключить отключи отключить убери вимкни mute".split(' ').toSet()
private val UNMUTE = "включи включить верни вернуть увімкни unmute".split(' ').toSet()
private val AROUND = (
    "сделай сделать поставь поставить установи зроби постав make it turn set the to на до еще чуть чуточку немного немножко чуток сильно " +
        "музыку музыка музыки телефон телефона телефоне медиа процентов процента процент percent"
    ).split(' ').toSet()

private fun volume(w: List<String>): Command? {
    val named = w.any { it in LOUDNESS }
    val rest = w.filter { it !in LOUDNESS && it !in AROUND && it !in POLITE }
    val number = rest.firstNotNullOfOrNull { it.toIntOrNull() }
    var marks = rest.filter { it.toIntOrNull() == null }
    if (rest.size - marks.size > 1 || number != null && number !in 0..100) return null
    // «Включи погромче», «включи звук на 50»: «включи» здесь ничего не значит.
    if (marks.size > 1 || number != null) marks = marks.filter { it !in UNMUTE }
    // «Прибавь звук на максимум»: важно, до какого места, а не в какую сторону.
    marks.filter { it in MAX || it in MIN }.let { ends -> if (ends.size == 1 && (marks - ends.toSet()).all { it in MORE || it in LESS }) marks = ends }
    if (marks.size > 1) return null
    val m = marks.firstOrNull()
    // «До 80» и «громкость 80» — это уровень, «громче на 20» — прибавка.
    val level = number != null && (m == null || "до" in w || "to" in w)
    return when {
        m == null -> if (named && number != null) Command.Volume(Command.Turn.Set, number) else null
        m in LOUDER || named && m in MORE -> Command.Volume(if (level) Command.Turn.Set else Command.Turn.Up, number)
        m in QUIETER || named && m in LESS -> Command.Volume(if (level) Command.Turn.Set else Command.Turn.Down, number)
        !named || number != null -> null
        m in MAX -> Command.Volume(Command.Turn.Set, 100)
        m in MIN -> Command.Volume(Command.Turn.Set, 1)
        m in MUTE -> Command.Volume(Command.Turn.Set, 0)
        m in UNMUTE -> Command.Volume(Command.Turn.On)
        else -> null
    }
}

// ---------- Таймер ----------

private val START = "поставь поставить запусти запустить включи включить заведи засеки засечь сделай установи установить постав set start pune setează".split(' ').toSet()
private val TIMER = setOf("таймер", "timer", "cronometru")
private val SMALL = setOf("на", "for", "de", "pe", "a", "an", "of", "un", "и", "and", "și", "мне", "время")
private val UNITS = listOf(Regex("сек.*|sec.*") to 1, Regex("мин.*|min.*|хвилин.*") to 60, Regex("час.*|годин.*|hours?|or[aăe]") to 3600)
private val NUMBERS = buildMap {
    "ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать"
        .split(' ').forEachIndexed { i, s -> put(s, i.toDouble()) }
    "двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто".split(' ').forEachIndexed { i, s -> put(s, 20.0 + 10 * i) }
    "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ').forEachIndexed { i, s -> put(s, i.toDouble()) }
    "twenty thirty forty fifty sixty seventy eighty ninety".split(' ').forEachIndexed { i, s -> put(s, 20.0 + 10 * i) }
    put("half", 0.5)
    put("одну", 1.0); put("одна", 1.0); put("две", 2.0); put("пару", 2.0); put("полтора", 1.5); put("полторы", 1.5); put("пол", 0.5); put("четверть", 0.25); put("сто", 100.0)
}

private fun timer(w: List<String>): Command? {
    val body = (if (w[0] in START) w.drop(1) else w).filter { it !in POLITE }
    val at = body.indexOfFirst { it in TIMER }
    return when {
        at >= 0 -> {
            // «Таймер на 10 минут» и «10-минутный таймер»: всё, кроме самого слова, должно быть временем.
            val rest = (body.take(at) + body.drop(at + 1)).filter { it !in SMALL }
            if (rest.isEmpty()) Command.Timer(null) else seconds(rest)?.let { Command.Timer(it) }
        }
        w[0] == "засеки" -> seconds(body.filter { it !in SMALL })?.let { Command.Timer(it) }
        else -> null
    }
}

/** «Час двадцать минут», «полторы минуты», «полчаса», «2 часа с половиной». Любое лишнее слово: null. */
private fun seconds(w: List<String>): Int? {
    var sum = 0.0
    var number: Double? = null
    var unit = 0
    var i = 0
    while (i < w.size) {
        val s = w[i++]
        val n = s.toDoubleOrNull() ?: NUMBERS[s]
        val u = UNITS.firstOrNull { it.first.matches(s) }?.second
        when {
            // «Двадцать пять» и «сто двадцать» — одно число, а «5–10» и «1 30» — нет.
            n != null -> number = number.let { b -> if (b == null) n else if (b >= 20 && b % 10 == 0.0 && n in 1.0..9.0 || b == 100.0 && n < 100) b + n else return null }
            s == "с" && w.getOrNull(i) == "половиной" && number != null -> { number += 0.5; i++ }
            s == "полчаса" -> { sum += 1800; unit = 3600 }
            s == "полминуты" -> { sum += 30; unit = 60 }
            u != null -> { sum += (number ?: 1.0) * u; number = null; unit = u }
            s == "с" && w.getOrNull(i) == "половиной" && unit > 0 -> { sum += unit / 2; i++ }
            else -> return null
        }
    }
    // «Таймер на 10»: обычно это минуты. «Час двадцать» — тоже.
    number?.let { sum += it * if (unit == 60) 1 else 60 }
    return sum.toInt().takeIf { it in 1..86_400 }
}

/** «1 час 20 минут» */
fun spell(seconds: Int): String = listOfNotNull(
    (seconds / 3600).takeIf { it > 0 }?.let { count(it, "час", "часа", "часов", "hour", "hours") },
    (seconds / 60 % 60).takeIf { it > 0 }?.let { count(it, "минуту", "минуты", "минут", "minute", "minutes") },
    (seconds % 60).takeIf { it > 0 }?.let { count(it, "секунду", "секунды", "секунд", "second", "seconds") },
).joinToString(" ")

// ---------- Какое приложение ----------

class Installed(val label: String, val pkg: String)

/**
 * Приложение, которое называют не так, как оно подписано. Если его нет, предлагаем установить [store].
 * [open]: системное, его телефон найдёт сам по действию или категории, как бы оно ни называлось.
 */
class Known(private val ru: String, val packages: List<String>, names: String, val open: String? = null, val store: String? = packages.firstOrNull(), private val en: String = ru) {
    val title get() = tr(ru, en)
    val names = names.split(", ").map(::stem).toSet()
}

/** По первому обращению: имена приводит к основе [stem], а его окончания объявлены ниже. */
private val KNOWN by lazy { listOf(
    Known("YouTube Music", listOf("com.google.android.apps.youtube.music", "app.revanced.android.apps.youtube.music"), "ютуб мьюзик, ютуб музыка, ютюб мьюзик, ютьюб мьюзик, youtube music"),
    Known("YouTube", listOf("com.google.android.youtube", "app.revanced.android.youtube"), "ютуб, ютюб, ютьюб, ютубчик, youtube, you tube"),
    Known("Telegram", listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"), "телеграм, телеграмм, телега, тг, telegram"),
    Known("Яндекс Музыка", listOf("ru.yandex.music"), en = "Yandex Music", names = "яндекс музыка, яндекс мьюзик, яндекс музон, yandex music, yandex музыка"),
    Known("Gemini", listOf("com.google.android.apps.bard"), "gemini, джемини, гемини, джеминай, джимини, гугл джемини, google gemini"),
    Known("ChatGPT", listOf("com.openai.chatgpt"), "chatgpt, chat gpt, чат gpt, чат гпт, чатгпт, gpt, гпт, чат джипити, джипити, чат жпт, чатжпт, жпт"),
    Known("Claude", listOf("com.anthropic.claude"), "claude, клод, клауд, клоуд, клодик"),
    Known("DeepSeek", listOf("com.deepseek.chat"), "deepseek, deep seek, дипсик, дип сик, дипсек, дип сек"),
    Known("WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b"), "whatsapp, вотсап, ватсап, вацап, воцап, вотсапп, ватсапп"),
    Known("Instagram", listOf("com.instagram.android"), "инстаграм, инстаграмм, инста, instagram"),
    Known("ВКонтакте", listOf("com.vkontakte.android"), "вк, вконтакте, в контакте, vk"),
    Known("Facebook", listOf("com.facebook.katana", "com.facebook.lite"), "фейсбук, facebook"),
    Known("Chrome", listOf("com.android.chrome"), "хром, гугл хром, chrome, google chrome"),
    Known("Google Play", listOf("com.android.vending"), "плей маркет, плеймаркет, play market, гугл плей, google play, маркет"),
    Known("Steam", listOf("com.valvesoftware.android.steam.community"), "стим, steam"),
    Known(
        "Заметки", listOf(
            // Сначала то, что ставит производитель телефона, Google Keep последним.
            "com.miui.notes", "com.samsung.android.app.notes", "com.coloros.note", "com.oneplus.note", "com.huawei.notepad", "com.hihonor.notepad",
            "com.transsion.notebook", "com.android.notes", KEEP
        ), "заметки, заметка, блокнот, записки, записная книжка, notes, notepad", store = KEEP, en = "Notes"
    ),
    Known("Google", listOf("com.google.android.googlequicksearchbox"), "гугл, google"),
    Known("Gmail", listOf("com.google.android.gm"), "почта, gmail, гмейл, гмаил, джимейл"),
    Known("Камера", emptyList(), "камера, фотоаппарат, camera", open = "android.media.action.STILL_IMAGE_CAMERA", en = "Camera"),
    Known("Настройки", emptyList(), "настройки, settings", open = "android.settings.SETTINGS", en = "Settings"),
    Known("Часы", emptyList(), "часы, будильник, будильники, таймер, таймеры, секундомер, clock", open = "android.intent.action.SHOW_ALARMS", en = "Clock"),
    Known("Галерея", emptyList(), "галерея, gallery", open = "android.intent.category.APP_GALLERY", en = "Gallery"),
    Known("Калькулятор", emptyList(), "калькулятор, calculator", open = "android.intent.category.APP_CALCULATOR", en = "Calculator"),
    Known("Браузер", emptyList(), "браузер, интернет, browser", open = "android.intent.category.APP_BROWSER", en = "Browser"),
) }

/** Своё приложение производителя в магазине не лежит, поэтому вместо него предлагаем заметки Google. */
private const val KEEP = "com.google.android.keep"

fun known(name: List<String>): Known? = stem(name.joinToString(" ")).let { s -> KNOWN.find { s in it.names } }

/**
 * Ищет приложение по сказанному имени: сначала точная подпись, потом известные прозвища, потом похожее.
 * Подошло несколько: возвращаем все, пусть выберет человек.
 */
fun findApps(name: String, apps: List<Installed>): List<Installed> {
    val asked = stem(name)
    apps.find { stem(it.label) == asked }?.let { return listOf(it) }
    known(name.split(' '))?.let { k ->
        val app = k.packages.firstNotNullOfOrNull { p -> apps.find { it.pkg == p } } ?: apps.find { stem(it.label) in k.names }
        return listOfNotNull(app)
    }
    val key = sound(asked)
    apps.find { sound(stem(it.label)) == key }?.let { return listOf(it) }
    if (key.length < 4) return emptyList()
    // «Открой карты» → «Google Карты», «открой сбербанк» → «Сбербанк Онлайн».
    apps.filter { a -> (" " + stem(a.label) + " ").contains(" $asked ") }.let { if (it.isNotEmpty()) return it }
    // «Гугл карты», а значок подписан просто «Карты».
    val words = name.split(' ')
    if (words.size > 1 && words[0] in GOOGLE) findApps(words.drop(1).joinToString(" "), apps).let { if (it.isNotEmpty()) return it }
    val allowed = if (key.length >= 9) 2 else if (key.length >= 5) 1 else return emptyList()
    val near = apps.map { it to distance(sound(stem(it.label)), key, allowed) }.filter { it.second <= allowed }
    return near.filter { n -> n.second == near.minOf { it.second } }.map { it.first }
}

private val GOOGLE = setOf("гугл", "google")
private val ENDINGS = "ами ями ого ую ая ое ые ие ий ый ой ей ом ем ам ям ах ях у ю а я ы и е о ь".split(' ')
private val CYRILLIC = Regex("[а-яіїєґ]+")

/** Без падежных окончаний: «камеру» и «камера», «клодом» и «клод» — одно и то же. */
private fun stem(s: String): String = s.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}\\p{N}+]+")).filter { it.isNotEmpty() }.joinToString(" ") { w ->
    if (w.length < 4 || !CYRILLIC.matches(w)) w else ENDINGS.find { w.endsWith(it) && w.length - it.length >= 3 }?.let { w.dropLast(it.length) } ?: w
}

private val LATIN = mapOf(
    'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "j", 'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m",
    'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh",
    'ъ' to "", 'ы' to "i", 'ь' to "", 'э' to "e", 'ю' to "iu", 'я' to "ia", 'і' to "i", 'ї' to "i", 'є' to "e", 'ґ' to "g",
)

/** Как звучит, одними латинскими буквами: «дискорд» и Discord совпадают. */
private fun sound(s: String): String {
    val t = s.map { LATIN[it] ?: it.toString() }.joinToString("").replace("ch", "4").replace("ck", "k").replace('c', 'k').replace('y', 'i')
        .replace("x", "ks").replace("ph", "f").replace('w', 'v').replace("oo", "u").replace("ee", "i").filter { it.isLetterOrDigit() }
    return t.filterIndexed { i, ch -> i == 0 || t[i - 1] != ch }
}

/** Сколько букв нужно поправить. Больше [limit] точно не считаем. */
private fun distance(a: String, b: String, limit: Int): Int {
    if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
    var row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val next = IntArray(b.length + 1)
        next[0] = i
        for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        row = next
    }
    return row[b.length]
}
