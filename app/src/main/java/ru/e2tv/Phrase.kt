package ru.e2tv

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Requested voice action. */
sealed interface Order {
    /** Tune to a channel. */
    class Tune(val ch: Channel) : Order
    /** Tune by number in the open category. */
    class Num(val n: Int) : Order
    /** Window or action equivalent to a remote key. */
    class Do(val a: Action) : Order
    /** stop, continue, next, prev, live. */
    class Cmd(val name: String) : Order
    /** Seek by this many seconds. */
    class Shift(val sec: Long) : Order
}

/**
 * Parse speech such as «включи НТВ», «канал двадцать пять», «отмотай на десять минут».
 * Use phonetic matching for Cyrillic transcripts of English names («дискавери» → Discovery).
 * For thousands of channels on slow TVs run off the main thread and preprocess names via [warm].
 */
object Phrase {
    /** Preprocess channel names to avoid first-command latency. */
    @Synchronized fun warm(all: List<Channel>) { for (c in all) key(c) }

    @Synchronized fun parse(text: String, view: List<Channel>, all: List<Channel>): Order? {
        val said = Regex("[^\\p{L}\\p{N}+ ]").replace(low(text), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() && it !in NAMES }
        if (said.isEmpty()) return null
        order(said.joinToString(" "))?.let { return it }
        // «канал 5», «номер 5», «включи 5» indicate a number. Try name first for «пятый», «5 канал»
        val w = tokens(said.filter { it !in FILLER }.joinToString(" ")).let { l -> l.filter { it.text !in NOISE }.ifEmpty { l } }
        if (w.isEmpty()) return null
        val n = w.singleOrNull()?.text?.toIntOrNull()
        val numbered = said.any { it == "номер" || it == "кнопка" || it == "кнопку" }
        val nameFirst = w[0].ordinal || Regex("\\d+[ -]?(й|ый|ой|ий)?\\s*(теле)?канал$").containsMatchIn(said.joinToString(" "))
        if (n != null && (numbered || !nameFirst)) return Order.Num(n)
        find(w.map { it.text }, n != null, view, all)?.let { return Order.Tune(it) }
        return if (n != null) Order.Num(n) else null
    }

    // --- commands ---------------------------------------------------------

    private fun order(s: String): Order? {
        fun on(re: String) = Regex("^($re)$").matches(s)
        val go = "(включи |открой |покажи |давай )?"
        return when {
            on("пауза|стоп|останови.*|поставь на паузу") -> Order.Cmd("stop")
            on("продолж.*|воспроизведи|плей|играй|сними с паузы") -> Order.Cmd("continue")
            on("$go(следующ\\S+|дальше)( канал)?") -> Order.Cmd("next")
            on("${go}предыдущ\\S+( канал)?") -> Order.Cmd("prev")
            on("$go(прошл\\S+( канал)?|верни( прошлый| тот)? канал)") -> Order.Do(Action.BACK)
            on("$go(передачу |фильм )?(с( самого)? начала|сначала)") -> Order.Do(Action.FROM_START)
            on("(включи |вернись |верни |давай )?(в |на )?(прям\\S+ )?эфир") -> Order.Cmd("live")
            on("$go(теле)?программ[ау]( передач| канала)?|что будет( дальше| потом)?") -> Order.Do(Action.GUIDE)
            on("$go(список( каналов)?|каналы|все каналы)") -> Order.Do(Action.CHANNELS)
            on("${go}категори[июя]") -> Order.Do(Action.GROUPS)
            on("$go(архив|записи( канала)?)") -> Order.Do(Action.RECORDS)
            on("$go(инфо|информаци[яю])|что (сейчас )?(идет|показывают)( сейчас)?|что это( за \\S+)?") -> Order.Do(Action.INFO)
            else -> shift(s)
        }
    }

    private fun shift(s: String): Order? {
        val back = Regex("отмота|назад").containsMatchIn(s)
        if (!back && !Regex("перемота|промота|вперед").containsMatchIn(s)) return null
        if (!Regex("мота|сек|мин|час").containsMatchIn(s)) return null
        val n = tokens(s).firstNotNullOfOrNull { it.text.toLongOrNull() } ?: 1
        val sec = when {
            "полчаса" in s -> 1800
            "полминут" in s -> 30
            "полтора час" in s -> 5400
            "час" in s -> n * 3600
            "сек" in s -> n
            else -> n * 60
        }
        return Order.Shift(if (back) -sec else sec)
    }

    // --- channels -------------------------------------------------------------

    private class Key(val words: List<String>) {
        val sound = words.joinToString("") { sound(it) }
        val spelled = words.joinToString("") { w -> if (w.length in 2..4 && w.all { it in 'a'..'z' }) w.map { LETTERS[it]!! }.joinToString("") else sound(w) }
        val digits = words.filter { it[0].isDigit() }
    }

    private val keys = HashMap<String, Key>()
    private fun key(c: Channel) = keys.getOrPut(c.name) { Key(name(c.name)) }

    /** Closest channel match, preferring the open category. */
    private fun find(w: List<String>, number: Boolean, view: List<Channel>, all: List<Channel>): Channel? {
        val q = w.joinToString("") { sound(it) }
        if (q.isEmpty()) return null
        val digits = w.filter { it[0].isDigit() }
        var best: Channel? = null
        var top = 0f
        for (l in listOf(view, all)) for (c in l) {
            val k = key(c)
            if (k.sound.isEmpty()) continue
            val s = score(q, w, digits, k, number)
            if (s > top + 0.001f) { top = s; best = c }
        }
        return best.takeIf { top >= 0.72f }
    }

    private fun score(q: String, w: List<String>, digits: List<String>, k: Key, number: Boolean): Float {
        if (q == k.sound || q == k.spelled) return 1f
        if (number) return 0f
        // Prefix match («матч» → «Матч ТВ»). Penalize extra words slightly
        if (w.size < k.words.size && w.indices.all { same(w[it], k.words[it]) }) return 0.93f - 0.02f * (k.words.size - w.size)
        // All words match inside name («спорт один» → «Матч Спорт 1»)
        if (q.length > 3 && w.all { x -> k.words.any { same(x, it) } }) return 0.85f - 0.02f * (k.words.size - w.size)
        // Require identical digits to distinguish «Россия 1» and «Россия 24»
        if (digits != k.digits || min(q.length, k.sound.length) <= 4) return 0f
        return (if (k.sound == k.spelled) like(q, k.sound) else max(like(q, k.sound), like(q, k.spelled))) * 0.92f
    }

    private fun same(a: String, b: String): Boolean {
        val x = sound(a); val y = sound(b)
        return x == y || x.length > 4 && y.length > 4 && like(x, y) > 0.85f
    }

    /** Similarity from 0 to 1. Halve the cost for more commonly confused vowels. */
    private fun like(a: String, b: String): Float {
        if (min(a.length, b.length) * 2 < max(a.length, b.length)) return 0f          // Lengths differ too much
        var p = FloatArray(b.length + 1)
        for (j in b.indices) p[j + 1] = p[j] + cost(b[j])
        for (i in a.indices) {
            val c = FloatArray(b.length + 1); c[0] = p[0] + cost(a[i])
            for (j in b.indices) {
                val sub = if (a[i] == b[j]) 0f else if (a[i] in VOWELS && b[j] in VOWELS) 0.5f else 1f
                c[j + 1] = min(p[j] + sub, min(p[j + 1] + cost(a[i]), c[j] + cost(b[j])))
            }
            p = c
        }
        return 1 - p[b.length] / max(a.length, b.length)
    }

    private fun cost(c: Char) = if (c in VOWELS) 0.6f else 1f

    /** Strip unspoken parts of channel names like «HD» and «канал». */
    private fun name(s: String): List<String> {
        val w = tokens(s).map { it.text }
        return w.filter { it !in NOISE }.ifEmpty { w }
    }

    // --- words ------------------------------------------------------------

    private class Word(val text: String, val ordinal: Boolean)

    private fun low(s: String) = s.lowercase(Locale.ROOT).replace('ё', 'е')

    /** Split letters from digits («тв3» → «тв 3») and convert spoken numbers («двадцать пятый» → 25). */
    private fun tokens(s: String): List<Word> {
        val raw = split(low(s))
        val out = ArrayList<Word>()
        var sum = 0; var last = 0                          // Combine parts of «сто двадцать пять»
        fun flush(ord: Boolean) { if (last != 0) out.add(Word(sum.toString(), ord)); sum = 0; last = 0 }
        for ((i, w) in raw.withIndex()) {
            val c = CARDINAL[w]; val o = if (c == null) ordinal(w) else null
            val n = c ?: o
            if (n == null) {
                flush(false)
                // Ordinal ending after a digit in «5-й канал»
                if (out.lastOrNull()?.text?.toIntOrNull() != null && w in ENDINGS && raw.getOrNull(i - 1)?.toIntOrNull() != null) { out[out.size - 1] = Word(out.last().text, true); continue }
                out.add(Word(w, false)); continue
            }
            val rank = if (n >= 100) 3 else if (n >= 20) 2 else 1
            if (last != 0 && (rank >= last || last == 2 && n >= 10)) flush(false)
            sum += n; last = rank
            if (o != null) flush(true)
        }
        flush(false)
        return out
    }

    /** Scan characters directly. Regex is tens of times slower on TVs. */
    private fun split(s: String): List<String> {
        val out = ArrayList<String>()
        var from = -1
        for (i in 0..s.length) {
            val c = if (i < s.length) s[i] else ' '
            val word = c.isLetterOrDigit()
            if (from >= 0 && (!word || c.isDigit() != s[from].isDigit())) { out.add(s.substring(from, i)); from = -1 }
            if (word && from < 0) from = i
            if (c == '+') out.add("плюс")
        }
        // Accept Cyrillic and Latin x in «2x2»
        var i = 0
        while (i < out.size) {
            val a = out[i]; val b = out.getOrNull(i + 1); val c = out.getOrNull(i + 2)
            if (a == "дважды" && (b == "два" || b == "2")) { out[i] = TWICE; out.removeAt(i + 1) }
            else if ((a == "2" && c == "2" || a == "два" && c == "два") && (b == "x" || b == "х" || b == "на")) { out[i] = TWICE; out.removeAt(i + 2); out.removeAt(i + 1) }
            i++
        }
        return out
    }

    private fun ordinal(w: String): Int? = ORDINAL[w]

    /** Phonetic Latin spelling without inaudible distinctions. */
    private fun sound(w: String): String = cache.getOrPut(w) {
        val r = if (w.any { it in 'a'..'z' }) ENGLISH.fold(w) { s, (a, b) -> s.replace(a, b) } else buildString { for (c in w) append(RUSSIAN[c] ?: c.toString()) }
        // Collapse doubled letters, preserve digits
        buildString { for (c in r) if (c !in 'a'..'z' || isEmpty() || last() != c) append(c) }
    }

    private const val TWICE = "дваждыдва"
    private val cache = HashMap<String, String>()
    private const val VOWELS = "aeiou"
    private val RUSSIAN = mapOf('а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l",
        'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh",
        'ъ' to "", 'ы' to "i", 'ь' to "", 'э' to "e", 'ю' to "u", 'я' to "ia", 'і' to "i", 'ї' to "i", 'є' to "e", 'ґ' to "g")
    private val ENGLISH = listOf("tion" to "shn", "ck" to "k", "ph" to "f", "th" to "t", "ch" to "#", "ce" to "se", "ci" to "si", "cy" to "si", "c" to "k", "#" to "ch", "ee" to "i", "ea" to "i",
        "oo" to "u", "ou" to "u", "w" to "v", "x" to "ks", "q" to "k", "y" to "i", "j" to "dzh", "ow" to "ou")
    /** Spoken English letter names («ти эл си» → TLC). */
    private val LETTERS = "a:ei b:bi c:si d:di e:i f:ef g:dzhi h:eich i:ai j:dzhei k:kei l:el m:em n:en o:ou p:pi q:ku r:ar s:es t:ti u:u v:vi w:dablu x:eks y:uai z:zet"
        .split(' ').associate { it[0] to it.substring(2) }
    /** Addressee. */
    private val NAMES = setOf("салют", "сбер", "афина", "джой", "ассистент", "пожалуйста")
    private val FILLER = setOf("включи", "включить", "включай", "переключи", "переключись", "переключить", "переключай", "поставь", "покажи", "показать", "открой", "перейди", "запусти", "давай",
        "найди", "хочу", "смотреть", "посмотреть", "на", "мне", "теперь", "номер", "кнопка", "кнопку")
    private val NOISE = setOf("канал", "каналы", "телеканал", "channel", "hd", "fhd", "uhd", "sd", "hevc", "orig", "original", "эйчди", "ашди")
    private val ENDINGS = setOf("й", "ый", "ой", "ий", "я", "ую")
    private val CARDINAL = HashMap<String, Int>().apply {
        "ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать"
            .split(' ').forEachIndexed { i, w -> if (i > 0) put(w, i) }
        "двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто".split(' ').forEachIndexed { i, w -> put(w, (i + 2) * 10) }
        "сто двести триста четыреста пятьсот шестьсот семьсот восемьсот девятьсот".split(' ').forEachIndexed { i, w -> put(w, (i + 1) * 100) }
        put("одна", 1); put("одну", 1); put("две", 2)
    }
    private val ORDINAL = listOf("перв" to 1, "втор" to 2, "трет" to 3, "четверт" to 4, "пят" to 5, "шест" to 6, "седьм" to 7, "восьм" to 8, "девят" to 9, "десят" to 10,
        "одиннадцат" to 11, "двенадцат" to 12, "тринадцат" to 13, "четырнадцат" to 14, "пятнадцат" to 15, "шестнадцат" to 16, "семнадцат" to 17, "восемнадцат" to 18, "девятнадцат" to 19,
        "двадцат" to 20, "тридцат" to 30, "сороков" to 40, "пятидесят" to 50, "шестидесят" to 60, "семидесят" to 70, "восьмидесят" to 80, "девяност" to 90, "сот" to 100)
        .flatMap { (stem, n) -> "ый ой ий ого ему ому ым им ом ем ая ую ья ью ьего ье ое".split(' ').map { stem + it to n } }.toMap()
}
