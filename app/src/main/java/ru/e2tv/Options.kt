package ru.e2tv

import android.content.SharedPreferences

/** List setting stored as an option index. */
class Opt(val key: String, val title: String, val values: List<String>, val def: Int = 0, val hint: String = "")

/** Playback key actions. Append only because settings store indices. */
enum class Action(val title: String) {
    NONE("Ничего"), CHANNELS("Список каналов"), GROUPS("Категории"), NEXT("Следующий канал"), PREV("Предыдущий канал"),
    BACK("Вернуться на прошлый канал"), INFO("Инфопанель"), GUIDE("Программа"), RECORDS("Записи канала"), SEEK("Перемотка"),
    FROM_START("С начала передачи"), PAUSE("Пауза"), AUDIO("Звуковая дорожка"), SUBS("Субтитры"), ASPECT("Формат изображения"),
    JOYSTICK("Джойстик"), MENU("Меню"),
    QUIETER("Тише"), LOUDER("Громче"), REWIND("Назад на минуту"), FORWARD("Вперёд на минуту"),
    EARLIER("Предыдущая передача"), LATER("Следующая передача"), HISTORY("История"),
}

/** Settings table based on OTT-Play FOSS pages (see docs/foss.md). */
class Options(private val prefs: SharedPreferences) {
    operator fun get(k: String): Int {
        val o = ALL[k]!!
        // Preserve the legacy Sber setting even if an old import supplied conflicting flags.
        if (k == "afr" && on("smooth")) return 0
        val saved = prefs.getInt("o_$k", -1)
        if (saved >= 0) return saved.coerceAtMost(o.values.lastIndex)
        // Selecting another skin must never write over an explicit display preference.
        if ((k == "logos" || k == "colors" || k == "upcoming") &&
            prefs.getString("skin", null) == CLASSIC_SKIN) return 1
        // Use the layout's own defaults until the viewer makes an explicit choice.
        val design = Studio.find(prefs.getString("skin", null))
        if (design != null) when (k) {
            "upcoming" -> return if (design == Studio.CRYSTAL) 1 else 2
            "colors" -> return if (design.tiled) 0 else 1
        }
        return o.def
    }
    enum class Back { JOYSTICK, MENU, PREVIOUS, EXIT, NOTHING, HIDE_INFO }
    fun playbackBack(infoVisible: Boolean) = if (infoVisible) Back.HIDE_INFO else Back.values()[get("back")]
    fun on(k: String) = get(k) == 1
    fun set(k: String, v: Int) {
        val edit = prefs.edit().putInt("o_$k", v)
        if (k == "sort") edit.remove("favManual")
        if (k == "afr" && v == 1) edit.putInt("o_smooth", 0)
        if (k == "smooth" && v == 1) edit.putInt("o_afr", 0)
        edit.apply()
    }
    fun text(k: String) = ALL[k]!!.values[get(k)]
    /** Assigned key action from [ACTS]. */
    fun action(k: String) = Action.entries[get(k)]
    // Keep the original menu key in saved settings, even when the remote has no digits.
    fun menuLabel(item: String, paused: Boolean = false) = when {
        item == RETURN_LIVE && !on("digits") -> "Прямой эфир"
        item == "Пауза" && paused -> "Продолжить"
        else -> item
    }

    fun archiveHint(): String {
        val label = menuLabel(RETURN_LIVE)
        if (label == RETURN_LIVE) return "STOP / 8 — вернуться в эфир"
        if (RETURN_LIVE in prefs.getStringSet("hideMenu", emptySet()).orEmpty()) return ""
        return tr("Меню") + " → " + tr(label)
    }

    /** Number from option label (“130 %” → 130) or null. */
    fun num(k: String) = Regex("-?[0-9]+").find(text(k))?.value?.toInt()

    companion object {
        const val RETURN_LIVE = "Вернуться в эфир (STOP / 8)"
        private val NY = listOf("нет", "да")

        val ACTS = Action.entries.map { it.title }
        private fun act(k: String, t: String, d: String, hint: String = "") = Opt(k, t, ACTS, ACTS.indexOf(d), hint)
        private val STEPS = listOf("5 с", "10 с", "15 с", "30 с", "60 с", "120 с", "180 с", "300 с", "600 с")

        private val skips = listOf(5,10,15,20,30,60,120,180,240,300,600,900,1200,1800,3600).map { "$it с" }
        val VIEW = listOf(
            Opt("font", "Размер шрифта", listOf("70 %", "80 %", "90 %", "100 %", "110 %", "120 %", "130 %"), 3, "Весь текст: списки, меню, описания, инфопанель"),
            Opt("timezone", "Часовой пояс", DisplayTime.choices, 0, "Для часов и программы передач"),
            Opt("opacity", "Фон окон", listOf("как в скине", "темнее", "совсем чёрный") + (0..100 step 10).map { "$it %" }, 0, "Если сквозь окно мешает видео"),
            Opt("noSmall", "Не уменьшать видео при показе списка", NY, 0, "Включите, если на вашей приставке картинка при этом портится"),
        )
        val LISTS = listOf(
            Opt("side", "Положение списка", listOf("как в скине", "слева", "справа")),
            Opt("gap", "Расстояние между строками", listOf("0", "2", "4", "6", "8", "10")),
            Opt("upcoming", "Следующие передачи", (0..10).map { it.toString() }, 5),
            Opt("description", "Описание передачи", NY, 1),
            Opt("rows", "Число строк в списках", listOf("как в скине", "7", "8", "9", "10", "11", "12", "13", "14", "16", "18", "20", "22"), 0, "Меньше строк — крупнее шрифт"),
            Opt("logos", "Логотипы каналов в списке", listOf("нет", "обычные", "широкие"), 2),
            Opt("num", "Номер канала", NY, 1), Opt("prog", "Название передачи", NY, 1), Opt("bar", "Полоска передачи", NY, 1),
            Opt("arc", "Отмечать каналы с архивом", NY, 1, "Красная точка перед названием"),
            Opt("preview", "Предпросмотр в списке", listOf("нет", "сразу", "по ОК"), 0, "«По ОК»: первое нажатие показывает канал в окошке, второе открывает"),
            Opt("sort", "Порядок каналов", listOf("как у провайдера", "по алфавиту")),
            Opt("gAll", "Категория «Все каналы»", NY, 1), Opt("gFav", "Категория «Избранное»", NY, 1),
            Opt("scroll", "Полоса прокрутки", NY, 1),
        )
        val INFO = listOf(
            Opt("infoSec", "Время показа, секунд", listOf("3", "4", "5", "6", "7", "8", "10", "15"), 3),
            Opt("infoZap", "Показывать при переключении каналов", NY, 1),
            Opt("infoNext", "Показывать при смене передачи", NY, 1),
            Opt("infoSeek", "Показывать при перемотке", NY, 1),
        )
        val REMOTE = listOf(
            Opt("colors", "Цветные кнопки на пульте", NY, 0, "Нет — подсказки с цветными кнопками убираются с экрана"),
            Opt("digits", "Цифры на пульте", NY, 1, "В архиве 1/3, 4/6, 7/9 перематывают; 2/5 — передачи, 8 — эфир, 0 — пауза"),
            Opt("listLR", "◄ ► в списках", listOf("dune-php", "листать страницы", "громкость", "neutrino"), 0),
            Opt("listRW", "RW / FF в списках", listOf("листать страницы", "dune-php", "neutrino")),
            Opt("listPN", "PREV / NEXT в списках", listOf("листать страницы", "dune-php", "neutrino", "начало / конец")),
            act("rw", "RW при просмотре", "Назад на минуту"), act("ff", "FF при просмотре", "Вперёд на минуту"),
            act("prevKey", "PREV при просмотре", "Предыдущая передача"), act("nextKey", "NEXT при просмотре", "Следующая передача"),
            Opt("skip13", "Шаг 1 / 3", skips, 2), Opt("skip46", "Шаг 4 / 6", skips, 7), Opt("skip79", "Шаг 7 / 9", skips, 10),
            Opt("ok", "ОК при просмотре", listOf("инфопанель", "список каналов"), 1),
            act("long", "Долгое ОК при просмотре", "Меню"),
            Opt("back", "«Назад» при просмотре", listOf("джойстик", "меню", "прошлый канал", "выход", "ничего"), 3, "Джойстик: крестовина ▲ перемотка, ◄ меню, ОК пауза, ► звук, ▼ прошлый канал"),
            act("up", "▲ при просмотре", "Следующий канал"), act("down", "▼ при просмотре", "Предыдущий канал"),
            act("left", "◄ при просмотре", "Меню"), act("right", "► при просмотре", "Инфопанель"),
            Opt("okArc", "ОК при просмотре записи", listOf("пауза", "инфопанель", "программа", "список каналов"), 2),
            Opt("step", "Шаг перемотки ◄ ►", STEPS, 1), Opt("stepUD", "Шаг перемотки ▲ ▼", STEPS, 4),
        )
        val COLORS = listOf(act("red", "Красная кнопка", "Программа"), act("green", "Зелёная кнопка", "Записи канала"),
            act("yellow", "Жёлтая кнопка", "Меню"), act("blue", "Синяя кнопка", "Категории"))
        val PLAY = listOf(
            Opt("history", "Каналов в истории", listOf("1","5","10","15","20"), 2),
            Opt("resumeArchive", "Продолжать просмотр архива при запуске", NY),
            Opt("reminder", "Напоминать до начала, минут", listOf("0","1","2","3","5","10","15","30"), 4),
            Opt("retry", "Повторы до резервного адреса", listOf("Автоматически","1","2","3","4","5"), 0),
            Opt("timeout", "Ожидание потока, секунд", listOf("10","15","20","30"), 1),
            Opt("bitrate", "Максимальный битрейт, Мбит/с", listOf("Автоматически","1","2","4","8","16")),
            Opt("height", "Максимальное разрешение", listOf("Автоматически","360p","480p","720p","1080p","2160p")),
            Opt("subFamily", "Шрифт субтитров", listOf("Автоматически","Arial","Georgia","Courier New")),
            Opt("subSize", "Размер субтитров", listOf("Автоматически","75 %","100 %","125 %","150 %","200 %")),
            Opt("subColor", "Цвет субтитров", listOf("Автоматически","#FFFFFF","#FFFF00","#000000","#00FFFF","#00FF00")),
            Opt("subStroke", "Обводка субтитров", listOf("Автоматически","нет","1 px","2 px","3 px")),
            Opt("subBackground", "Непрозрачность фона субтитров", listOf("Автоматически","0 %","25 %","50 %","75 %","100 %")),
            Opt("aspect", "Формат изображения", listOf("как в эфире", "растянуть", "увеличить")),
            Opt("buffer", "Запас видео (буфер), секунд", listOf("5", "10", "15", "30", "60"), 2, "Больше — меньше остановок на слабом интернете. Применится при следующем запуске"),
            Opt("resume10", "Возврат на 10 секунд после паузы", NY, 1, "При продолжении архива, как в OTT-Play FOSS"),
            Opt("decoder", "Декодер", listOf("аппаратный", "программный"), 0, "Программный — если канал не показывает. Применится при следующем запуске"),
            Opt("afr", "Auto Frame Rate (AFR)", NY, 0, "Частота экрана подстраивается под видео. При смене частоты экран может ненадолго погаснуть."),
            Opt("afrRate", "Резервная частота AFR", listOf("нет", "50 Гц", "60 Гц"), 1, "Если частота видео неизвестна или нет подходящего режима экрана."),
            Opt("smooth", "Плавное движение (СберТВ)", NY, 0, "Кадры выводит сам телевизор, без рывков. Нет картинки или портится звук — выключите"),
            Opt("black", "Чёрный экран при переключении", NY, 0),
            Opt("alang", "Язык звука", listOf("любой", "русский", "английский", "украинский", "немецкий"), 0),
            Opt("slang", "Субтитры", listOf("выключены", "русские", "английские", "любые"), 0),
            Opt("sleep", "Таймер сна", listOf("выключен", "30 минут", "60 минут", "120 минут", "180 минут"), 0, "Программа закроется, если столько времени не трогать пульт"),
        )
        val GUIDE = listOf(Opt("shift", "Сдвиг программы, часов", (-12..12).map { if (it > 0) "+$it" else "$it" }, 12, "Если передачи в программе идут не по вашему времени"))
        val ADULT = listOf(Opt("adult", "Каналы для взрослых", listOf("показывать", "по PIN-коду", "скрыть"), 0, "Группы «взрослые», XXX, 18+"))

        val ALL = (VIEW + LISTS + INFO + REMOTE + COLORS + PLAY + GUIDE + ADULT).associateBy { it.key }
    }
}
