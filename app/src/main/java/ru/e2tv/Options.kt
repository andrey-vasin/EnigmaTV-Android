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
}

/** Settings table based on OTT-Play FOSS pages (see docs/foss.md). */
class Options(private val prefs: SharedPreferences) {
    operator fun get(k: String): Int { val o = ALL[k]!!; return prefs.getInt("o_$k", o.def).coerceIn(0, o.values.size - 1) }
    fun on(k: String) = get(k) == 1
    fun set(k: String, v: Int) {
        val edit = prefs.edit().putInt("o_$k", v)
        if (k == "sort") edit.remove("favManual")
        edit.apply()
    }
    fun text(k: String) = ALL[k]!!.values[get(k)]
    /** Assigned key action from [ACTS]. */
    fun action(k: String) = Action.entries[get(k)]
    /** Number from option label (“130 %” → 130) or null. */
    fun num(k: String) = Regex("-?[0-9]+").find(text(k))?.value?.toInt()

    companion object {
        private val NY = listOf("нет", "да")

        val ACTS = Action.entries.map { it.title }
        private fun act(k: String, t: String, d: String, hint: String = "") = Opt(k, t, ACTS, ACTS.indexOf(d), hint)
        private val STEPS = listOf("5 с", "10 с", "15 с", "30 с", "60 с", "120 с", "180 с", "300 с", "600 с")

        val VIEW = listOf(
            Opt("font", "Размер шрифта", listOf("70 %", "80 %", "90 %", "100 %", "110 %", "120 %", "130 %"), 3, "Весь текст: списки, меню, описания, инфопанель"),
            Opt("timezone", "Часовой пояс", DisplayTime.choices, 0, "Для часов и программы передач"),
            Opt("opacity", "Фон окон", listOf("как в скине", "темнее", "совсем чёрный"), 0, "Если сквозь окно мешает видео"),
            Opt("noSmall", "Не уменьшать видео при показе списка", NY, 0, "Включите, если на вашей приставке картинка при этом портится"),
        )
        val LISTS = listOf(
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
            Opt("listLR", "◄ ► в списках", listOf("категории / программа", "листать страницы"), 0, "Без цветных кнопок удобнее «категории / программа»"),
            Opt("ok", "ОК при просмотре", listOf("инфопанель", "список каналов"), 1),
            act("long", "Долгое ОК при просмотре", "Меню"),
            Opt("back", "«Назад» при просмотре", listOf("джойстик", "меню", "прошлый канал", "выход", "ничего"), 3, "Джойстик: крестовина ▲ перемотка, ◄ меню, ОК пауза, ► звук, ▼ прошлый канал"),
            act("up", "▲ при просмотре", "Следующий канал"), act("down", "▼ при просмотре", "Предыдущий канал"),
            act("left", "◄ при просмотре", "Меню"), act("right", "► при просмотре", "Инфопанель"),
            Opt("okArc", "ОК при просмотре записи", listOf("пауза", "инфопанель", "записи канала"), 2),
            Opt("step", "Шаг перемотки ◄ ►", STEPS, 1), Opt("stepUD", "Шаг перемотки ▲ ▼", STEPS, 4),
        )
        val COLORS = listOf(act("red", "Красная кнопка", "Программа"), act("green", "Зелёная кнопка", "Записи канала"),
            act("yellow", "Жёлтая кнопка", "Меню"), act("blue", "Синяя кнопка", "Категории"))
        val PLAY = listOf(
            Opt("aspect", "Формат изображения", listOf("как в эфире", "растянуть", "увеличить")),
            Opt("buffer", "Запас видео (буфер), секунд", listOf("5", "10", "15", "30", "60"), 2, "Больше — меньше остановок на слабом интернете. Применится при следующем запуске"),
            Opt("resume10", "Возврат на 10 секунд после паузы", NY, 1, "При продолжении архива, как в OTT-Play FOSS"),
            Opt("decoder", "Декодер", listOf("аппаратный", "программный"), 0, "Программный — если канал не показывает. Применится при следующем запуске"),
            Opt("smooth", "Плавное движение", NY, 0, "Кадры выводит сам телевизор, без рывков. Нет картинки или портится звук — выключите"),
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
