# Enigma TV для Android TV

IPTV-плеер для телевизоров и приставок на **Android 7.0 и новее**. Интерфейс повторяет привычное управление ресиверами Enigma2. Выбор канала, программа передач и архив доступны с пульта.

**[Скачать Enigma TV 1.1.2 для Android (.apk)](https://github.com/andrey-vasin/EnigmaTV-Android/releases/download/v1.1.2/EnigmaTV-1.1.2.apk)** · [Что нового по версиям](CHANGELOG.md) · [Страница выпуска](https://github.com/andrey-vasin/EnigmaTV-Android/releases/tag/v1.1.2) · [Версия для LG webOS](https://github.com/andrey-vasin/EnigmaTV-WebOS)

![Примеры оформления Enigma TV](docs/skins.jpg)

## Что нового в 1.1.2

На пульте без цифр удерживайте ОК на канале и нажмите ↑ или ↓. Меню действий закроется. Дальше можно нажимать или удерживать стрелку, чтобы двигать тот же канал. Подсказки появятся там, где обычно показаны команды с цифрами.

ОК и «Назад» завершают перемещение. Список остаётся открытым, эфир не переключается. Порядок сохраняется после каждого шага. [Все изменения по версиям](CHANGELOG.md)

### Частота экрана

В «Настройки → Просмотр» можно выбрать Auto Frame Rate (AFR) или «Плавное движение (СберТВ)». Оба режима по умолчанию выключены. При включении одного второй отключается. Параметр СберТВ сохраняется при обновлении.

AFR запрашивает у Android подходящую частоту при текущем разрешении. Если канал не сообщает число кадров в секунду, плеер определяет его по кадрам, которые уже воспроизводит. Другие каналы для замера не открываются. При повторном выборе канала плеер может сразу использовать запомненную частоту видео, затем уточняет её. Записи архива и резервные адреса не меняют данные основного эфира.

При подходящей частоте экран остаётся в том же режиме. Если для 59,94 кадра/с доступны только 50 и 60 Гц, плеер выбирает 60 Гц. Резервный режим можно отключить или выставить 50 либо 60 Гц. Переключение зависит от телевизора или приставки, экран может ненадолго погаснуть.

## Что нового в 1.1.0

В меню **Сменить скин** появились Crystal, Premiere, Mosaic, Deck и OttPlay Classic. Теперь можно редактировать группы провайдера, вести несколько списков избранного и продолжать просмотр архива. В плитках удерживайте **◄** для категорий или **►** для программы и архива.

[Все изменения в 1.1.0](CHANGELOG.md)

## Что нового в Android 1.0.1

Если в плейлисте M3U нет логотипов каналов, плеер загружает их из телепрограммы XMLTV. Для iLook достаточно оставить уже добавленную ссылку и дождаться загрузки телепрограммы. Пока логотипа нет, на его месте отображается первая буква названия канала.

## Плейлисты и настройки

- В **Настройки → Сменить провайдера** доступны M3U/M3U8, Stalker, Xtream Codes и 34 профиля операторов. Большинство профилей работают как шаблоны для адреса M3U или данных Xtream. Совместимость с конкретной подпиской требует проверки.
- В **Настройки → Настройки провайдера** для M3U есть 15 мест. ОК на пустом или текущем месте открывает редактор, на другом заполненном месте переключает плейлист. Кнопки 1–6 выбирают первые шесть мест. После ввода адреса или выбора файла нажмите **Загрузить плейлист**. При ошибке загрузки сохраняется прежний список. Ограничения для M3U — 32 МиБ, до 50 000 каналов и 65 536 символов в строке.
- **Удалить плейлист** в редакторе освобождает место после подтверждения. Стираются его настройки, кеш телепрограммы, свои категории, напоминания, замки и ссылки на его каналы в избранном и других категориях. Исходный файл сохраняется.
- **Настройки → Родительский контроль**. На новой установке начальный PIN — **1234**. При обновлении сохраняются прежний код и режим защиты. Чтобы задать собственный код, выключите контроль и сохраните настройки, затем включите его, сохраните и дважды введите новый код из четырёх цифр.
- В списке каналов **4** или **►** в меню действий ставит или снимает замок при включённой защите каналов. Можно отдельно защитить настройки и смену провайдера. На пульте без цифр удерживайте ОК на канале, затем нажмите ►. Вводите PIN цифрами или стрелками и ОК. Доступ действует до часа и сбрасывается при сворачивании приложения, смене источника или изменении защиты.
- У каждого источника свой порядок категорий и своя телепрограмма. Избранное общее. Выбор канала из другой подписки переключает источник.
- В списке категорий нажмите **0**, жёлтую кнопку или удерживайте ОК. Кнопки **1 / 7** перемещают категорию, **3** создаёт, **6** переименовывает, **9** копирует, **8** удаляет после подтверждения. Категорию провайдера можно вернуть через настройки.
- В **Настройки → Управление настройками** можно сохранить настройки, категории и избранное в JSON и перенести их на другое устройство. Импорт заменяет общее избранное и переносит настройки из файла. Данные входа, ссылки на плейлисты и PIN нужно ввести отдельно.
- Язык меню выбирается автоматически или вручную из 15 вариантов. Отдельные надписи скинов и сообщения от оборудования могут остаться на исходном языке. Часы в эфире и архиве включаются в **Настройки → Часы**.

## С чего начать

1. Скачайте APK и откройте его на телевизоре или приставке. Если Android запросит разрешение на установку, дайте его файловому менеджеру, которым открыли APK.
2. Запустите Enigma TV. Выберите плейлист M3U, Xtream Codes, Stalker или своего провайдера.
3. Укажите ссылку, локальный файл или данные своего провайдера. После загрузки списка нажмите **ОК** и выберите канал.

Подписка в приложение не входит. Программа передач, глубина архива и доступность записей зависят от источника. Личные плейлисты и ключи провайдера не публикуйте в Issues.

## Управление

| Действие | Кнопка пульта |
| --- | --- |
| Открыть список каналов во время просмотра | ОК |
| Открыть главное меню | ◄ в эфире, удерживать ОК или нажать жёлтую кнопку |
| Показать или скрыть инфопанель в эфире | ► |
| Сменить канал в эфире | ▲ или ▼ |
| Перейти к категориям из списка | ◄ |
| Посмотреть программу выбранного канала | ► |
| Вернуться в прямой эфир из архива | STOP или 8 |

### Скины, списки и управление архивом

В **Меню → Сменить скин** первыми идут **MX Titanium C**, **Crystal**, **Premiere**, **Mosaic**, **Deck** и **OttPlay Classic**. На новой установке выбран MX Titanium C. При обновлении сохраняется выбранный скин.

В Crystal и Premiere каналы идут списком. В Mosaic и Deck плитки заполняются слева направо, затем сверху вниз. При стандартном размере шрифта и автоматическом числе строк в Mosaic видно 12 каналов, в Deck — 15. При увеличении текста сетка перестраивается. Параметры списка и шрифта можно изменить в настройках.

В этих четырёх скинах в программе и архиве выделение перемещается по строкам. Страница меняется только при переходе за её край.

В сетке короткие нажатия стрелок перемещают выделение. Нажмите **▲** на верхней плитке, чтобы перейти к нижней плитке той же колонки на предыдущей странице. Кнопка **▼** делает обратный переход. Если на последней странице этой колонки нет, курсор попадает в ближайшую заполненную. Удерживайте **←** для категорий, **→** для программы и архива, **ОК** для действий с каналом. Когда архив недоступен, правая стрелка открывает программу. Если включён предпросмотр по ОК, первое нажатие показывает выбранный канал в окне. Повторное нажатие открывает его на весь экран.

**OttPlay Classic**. Слева видны видео и описание, справа — список каналов или программа передач. При масштабе 100 % и стандартных настройках списка помещается 25 строк. Чтобы увеличить текст, откройте **Настройки → Шрифт и вид → Размер шрифта**. До выбора Classic сохранится прежний скин.

В списке каналов красная кнопка открывает программу, синяя открывает категории, жёлтая показывает действия. В программе жёлтая возвращает к списку с тем же выделением. В обычном списке по умолчанию действует **dune-php**. Кнопка **◄** открывает категории, **►** — программу канала. Если раньше выбрали другой режим в **Настройки → Пульт → ◄ ► в списках**, он сохранится.

С цифрами нажмите **0**. Подсказки появятся сбоку. **1 / 7** перемещают выбранный канал вверх и вниз, **3** добавляет его в категорию, **8** убирает из текущей группы, **2** перемешивает, **5** возвращает прежний порядок. **9** включает и выключает сортировку по алфавиту, сохраняя ручной порядок. Повторное нажатие **0** закрывает подсказки. В режиме без цифр нажмите жёлтую кнопку или удерживайте ОК, затем нажмите ▲ или ▼. После одного переноса окно закроется.

Изменения групп провайдера сохраняются на устройстве. Канал остаётся в общем списке. Именованные списки избранного, история, записи категории и резервные адреса доступны через меню. При включённом продолжении архива плеер хранит позицию до семи дней.

Если эфир оборвался, плеер продолжает подключаться до восстановления связи или выхода с канала. Настройка «Повторы до резервного адреса» задаёт число повторов перед переходом к следующему адресу. В автоматическом режиме плеер один раз повторяет текущий адрес перед переходом на резервный.

В Crystal, Premiere, Mosaic и Deck главное меню и настройки показывают видео справа. Под ним видны название канала, передача и пояснение к выбранному пункту. Длинный текст прокручивается автоматически. При выборе скина вместо эфира показывается его превью. Если отключить уменьшение видео, в меню останется пояснение без окна просмотра.

В меню и настройках **«Назад»** и **◄** возвращают на один уровень выше. Выделение остаётся на прежней строке. В списке параметров нажмите **►**, чтобы сменить значение, или **ОК**, чтобы выбрать его из списка.

При просмотре записи первое нажатие стрелки сразу задаёт сдвиг. **◄** и **►** перематывают на 10 секунд назад и вперёд, **▼** и **▲** — на минуту назад и вперёд. Шаги можно изменить в настройках пульта. Отдельные кнопки **⏪ ⏩** тоже работают. Нажмите **ОК** для перехода или **«Назад»** для отмены. Через три секунды после последнего изменения плеер применит сдвиг автоматически. В прямом эфире действуют обычные назначения стрелок.

При просмотре без открытых окон «Назад» сначала закрывает инфопанель. Если панель скрыта, по умолчанию появится подтверждение выхода.

Назначения кнопок можно изменить в настройках. В списке доступны избранное, собственные категории, сортировка и поиск. Для воспроизведения используется AndroidX Media3 ExoPlayer.

## Сборка и разработка

Для сборки нужны JDK 17 и Android SDK 35. Откройте корень проекта в Android Studio или запустите в Windows из корня репозитория

```powershell
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

Отладочный APK появится в `app/build/outputs/apk/debug/`. Для assembleRelease требуется настроить подпись своим ключом в app/build.gradle. Без ключа упаковка релиза остановится. Приватный ключ подписи в репозиторий не входит. Сборка с другой подписью не установится поверх опубликованного APK с тем же идентификатором `ru.e2tv`.

- [Управление через «Салют» на совместимых устройствах](docs/voice.md)
- [Сравнение с OTT-Play FOSS](docs/foss.md)

<details>
<summary>Developer notes and architecture (English)</summary>

An IPTV player with an Enigma2 interface for Android TV and set-top boxes running Android 7 or later. It renders windows from real `skin.xml` files. The bundled skins include BlackHole (OpenBH), OpenPLi, Dreambox and OpenViX. The app, skins, channel list, program guide and logos all reside on the device.

- Each skin has a `skins/<name>/` directory containing `skin.xml`. Fonts live in `skins/fonts/`. Install custom skins in `Android/data/ru.e2tv/files/skins/`.
- Put local playlists in `Android/data/ru.e2tv/files/*.m3u` and custom logos in `…/files/picon/<channel name>.png`.
- Import a new skin with `python -I tools/skins.py <skin-directory> app/src/main/assets/skins --from <shared-files>`. The tool combines definitions into one file, copies only the images in use and scales 720p to 1080p. See [skin sources](docs/skins.md).
- Build a development APK with `gradlew.bat assembleDebug`. Use your own signing credentials for distribution.
- Run `python tools/audit.py <output-directory>` against a debug build on the emulator. It renders every window in every skin at every font size and checks for overlap, clipping and undersized elements. Generate skin picker images with `python tools/previews.py`.
- Run `python tools/previews.py --studio` on the E2TV emulator (port 5570) with the debug APK installed to regenerate Crystal, Premiere, Mosaic, Deck and OttPlay Classic from offline demo data. Each preview combines the full channel screen and its playback bar at 100% scale.
- Rebuild and install the debug APK after regenerating previews. Run the debug activity with `--es audit studio-ru` on the E2TV emulator. Check `studio.txt` in the app's external `files/audit` directory for errors and inspect the five `*-gallery.png` screenshots. The check reads the packaged previews through the skin picker and verifies the divider and playback bar on the rendered screen.
- Run `gradlew testDebugUnitTest` on the host for the logic tests in `app/src/test`. Then test on the `E2TV` emulator (Android 10, **x86**). The x86_64 image has rendering issues. For limited memory use `adb root`, `setprop dalvik.vm.heapgrowthlimit 192m`, `setprop dalvik.vm.heapsize 512m`, `stop; start`. Generate test data with `tools/testdata/make.py`.

## Architecture

The data layer works independently of the display. Rendering is independent of the data source.

| File | Responsibility |
|---|---|
| `MainActivity.kt` | Component wiring, screen and video, remote buttons, voice and skin data |
| `Core.kt` | Shared components through which windows open each other |
| `Watch.kt` | Live and recorded playback, switching, archive and pause |
| `Nav.kt` | Window stack, info panel, messages, prompts and text entry |
| `ChannelWindows.kt` | Channel list, categories, Actions and number entry |
| `GuideWindows.kt` | Channel schedule, program details and search |
| `Controls.kt` | Button actions, main menu, directional pad and seeking |
| `SetupWindows.kt` | Settings and skin picker |
| `Library.kt` | Channels and categories, custom items, order, names, favorites and locks |
| `Updater.kt` | Background channel and guide updates |
| `Reminders.kt` | Program reminders |
| `Options.kt` | Single settings table and button actions (`Action`) |
| `Source.kt` | Providers |
| `Data.kt` | M3U, catchup and XMLTV import into SQLite |
| `Player.kt` | ExoPlayer and recovery from channel playback failures |
| `Skin.kt` | Parsing skin.xml, colors, fonts with Cyrillic width adjustments, images |
| `Osd.kt` | Layout and rendering of Enigma2 widgets, lists, sources and converters |
| `Phrase.kt` | Voice input, phonetic channel matching, numbers and commands ([voice guide](docs/voice.md)) |
| `Voice.kt`, `Net.kt`, `Picons.kt`, `Splash.kt` | Salute voice recognition, connectivity checks, logos and splash screen |

Add a new window as a class in the appropriate `*Windows.kt` file. Add each new setting as a row in `Options.kt`. Put channel and category rules in `Library.kt` and include a test.

See the [OTT-Play FOSS comparison](docs/foss.md).

### Android visual checks

Use the **E2TV** Android 10 x86 emulator at 1920 × 1080 on port 5570. The runner checks the AVD name, port and APK application ID, then installs and resets only `ru.e2tv.visual`. The app uses synthetic channels and a local schedule. The runner generates a silent 640 × 360 H.264 test signal with a moving yellow bar. All channels and recordings use this same local MP4. Square and wide PNGs go through the app’s local picon loader. No provider account is required.

From PowerShell with Python 3.10+, Pillow, FFmpeg (libx264, gradients) on PATH and the Android SDK installed, start the AVD if needed, then run

```powershell
Start-Process "$env:LOCALAPPDATA/Android/Sdk/emulator/emulator.exe" -ArgumentList "-avd E2TV -port 5570 -no-window -no-audio -no-snapshot -read-only -gpu swiftshader_indirect" -WindowStyle Hidden
.\gradlew.bat -PvisualAudit :app:assembleDebug :app:testDebugUnitTest
py -X utf8 -m unittest discover -s tools -p test_visual.py
py -X utf8 tools/visual.py
py -X utf8 tools/visual.py --full
```

- Quick checks cover MX_Titanium_C, OttPlay Classic and Mosaic at 70%, 100% and 130% (219 screens). Run them after a UI change.
- Before a release, run all 46 skins at 70% through 130% in steps of 10 (6,854 screens). Each scale has 19 screens, including the live playback bar after confirming a preview. Check the same list with logos off, normal and wide, the option to keep full-size video, two preview frames after the first OK, the end of the list description, full details and guide at the beginning and end, archive playback, hardware pause, seek bar, archive menu, main menu, settings and actions. The second OK must confirm the selected channel. Tile navigation uses a long arrow press to open the guide or categories.
- At 100% each skin also has four scenarios (list, guide, categories and channel movement) in four combinations of number and colour buttons. The suite expects a Pause menu entry for a minimal remote and the 2 shortcut for descriptions on numeric remotes. A missing feature is a failure even if intentional in an older skin.
- For each skin and scale the test waits for playback and samples three frames of the Android SurfaceView with PixelCopy. It composites the software-rendered OSD over the frames at the measured surface bounds. The other screens use the same decoded still placed in the skin’s expected video rectangle. This is a layout check. The preview pair and live playback bar sample actual playback. It does not check TV hardware, provider seek responses, audio or the system compositor.
- Visibility is estimated on a 160 × 90 grid over the video region. Alpha below 32 is open, 32–243 is translucent. Less than 2% of the grid visible is classified as covered. The movement check requires at least four changed samples in the video rectangle (red difference over 12). This is a heuristic. The default keep-full-size option must not leave the video fully covered.
- For automatic descriptions the renderer’s elapsed time jumps to the end of the animation. In full details the runner sends Down until the last page, then checks the final word in drawn text. These checks do not time the animation on the device.
- Open `build/visual/quick/index.html` or `build/visual/full/index.html` locally. Keep the report folder together. Red boxes mark possible text overlaps, clipping or pixel changes. A completely offscreen label is marked at the nearest edge. Review warnings manually. The runner exits with 0 for no errors, 1 for failed checks and 2 for incomplete data. Add `--report-only` to recheck captured frames without the emulator.
- Baselines are opt-in. The three moving video frames are excluded because they vary with playback time. After reviewing an individual frame, use the skin name, percentage and ID shown on its card, e.g. `py -X utf8 tools/visual.py --full --approve "OttPlay Classic" 100 list`. This replaces just that local reference under `.visual-approved/`. Never bulk-approve a new run. Use the same emulator, locale and time zone for comparisons. More than 100 pixels changing by over 20 levels in any RGB channel fails a comparison. Frames without references still undergo structural and behavioural checks.

### Releases

Merge the tested changes into `main` first. Tag the release commit on `main` as `vX.Y.Z`, build the signed APK from that commit and attach it to the matching GitHub release. Keep published tags immutable.

</details>
