# Voice control

«Салют» сам отдаёт программе только «пауза», «плей», «следующий», «предыдущий» и перемотку. Если программа заведена в Sber Studio,
все фразы, которые система не распознала сама, передаются приложению единым сценарием — перечислять названия каналов или команды умного дома
не нужно. Слово «канал» необязательно: работают естественные «включи НТВ», «включи Первый канал» и «переключи на Звезду». Публиковать проект
не нужно — черновик работает на устройствах, где вход выполнен под тем же Сбер ID (или под Сбер ID участников пространства).

Обработка нераспознанной фразы выполняется в два прохода:

1. Сценарий [voice/src/main.sc](../voice/src/main.sc) по событию `noMatch` отправляет исходный текст приложению через `smart_app_data {say}`.
2. `Phrase.parse` ищет совпадение среди всех доступных каналов и действий плеера и выполняет найденную команду.
3. Если команда не найдена, `MainActivity` на 15 секунд добавляет исходный текст в `AppState.delegate`, а `Voice.fallback` вызывает
   официальный `Messaging.sendText`. Системный журнал подтверждает, что эта отметка передаётся Салютом вместе с запросом.
4. На повторном `noMatch` сценарий сравнивает `payload.meta.current_app.state.delegate` с текстом запроса. При совпадении возвращается
   `NOTHING_FOUND`, и фраза уходит общему ассистенту, а не снова в приложение. Отметка сама исчезает из AppState через 15 секунд.

Так «включи Зеркало» после безуспешного поиска канала передаётся сценарию умного дома. Погода при повторном проходе тоже уходит общему
ассистенту, если система не обработала её штатно до первого `noMatch`. Дополнительная проверка в `MainActivity.obey` останавливает круг,
если отметка `delegate` всё же не дошла до сценария. Промежуточный вариант с `SERVER_ACTION ENIGMA_DELEGATE` убран: на телевизоре запрос
успешно принимался системой, но сценарий не возвращал приложению подтверждение.

«Салют» отдаёт фразы проекту, только пока помнит, что он запущен. Открытую голосом программу он помнит, открытую с пульта — нет, и названия
каналов уходят в штатное ТВ. Открытую голосом он тоже забывает, если минут десять молчать. Поэтому программа сама сообщает о запуске при открытии
и дальше каждые 2,5–3 минуты (`Voice.hello`, сообщение RUN_APP).

## One-time setup

On 2026-12-08 the owner created the Enigma TV Native App project and the enigma-voice scenario (Code for SmartApp) in the owner's personal workspace.

1. Sign in at [Sber Studio](https://developers.sber.ru/studio) using the TV's Sber ID.
2. Create an empty “Code для SmartApp” project. Paste `voice/src/main.sc` into main.sc, save and only then create a build under “Сборки”. A build captures the scenario at creation time and committing it is irreversible. The response “Вы сказали: …” comes from Sber's template and indicates an outdated build.
3. Under Project settings → Advanced, turn off “Автопрослушивание после ответа” to prevent the “Говорите” prompt lingering after commands.
4. Create a Native App project. Select Code → enigma-voice → **version**. A blank version leaves the app without a scenario and directs phrases to the stock TV app. Select Native App Hosting → APK. Use “Энигма ТВ” and “Enigma тв” as activation names to match TV recognition. Select Salute TV and SberBox as surfaces.
5. Restart the TV. Say “Включи Энигма ТВ”, then “Включи НТВ”.

`EnigmaTV-voice.zip` contains the contents of `voice` (chatbot.yaml, src and test) at the archive root.

## Testing without a TV

The debug build processes these phrases sequentially. See `PhraseTest` for parsing tests.

`adb shell "am start -n ru.e2tv/.MainActivity --es audit 'say=включи НТВ|канал пять'"`
