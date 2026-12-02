# Navidrome и голос Алисы на Станции 1

Мост для Яндекс Станции 1 (tulip, Android 6.0.1, root через AliceBridge): Алиса включает
музыку с вашего сервера [Navidrome](https://www.navidrome.org/) голосом. Остальные функции
Станции и мосты [Spotify](https://hackalice.me/recipes/station1-spotify/) и
[SoundCloud](https://hackalice.me/recipes/station1-soundcloud/) продолжают работать.

Устроен по образцу
[station1-spotify](https://github.com/Marker284/yandex-station-extended/tree/main/contrib/station1-spotify)
и [station1-soundcloud](https://github.com/Marker284/yandex-station-extended/tree/main/contrib/station1-soundcloud). Устанавливается один фоновый процесс `app_process` от root, он:

- слушает готовое распознавание из локального IPC Алисы (порт `aliced` из `quasar.cfg`), микрофон не трогает;
- для своих фраз отменяет штатный ответ Алисы (`CANCEL_DIALOG_AND_CLEAR_QUEUE`), остальные фразы не трогает;
- ищет в Navidrome через Subsonic API (token-аутентификация) и играет штатным Android `MediaPlayer`;
- отдаёт поток в `MediaPlayer` через прокси на `127.0.0.1` со случайным путём, поэтому пароль и токен не попадают
  в mediaserver/logcat, а HTTPS работает и с Let's Encrypt (Android 6 не знает ISRG Root X1; используется
  CA-бандл Quasar и необязательный `/data/station1-navidrome/ca.pem`);
- приглушает музыку, пока Алиса слушает (`DUCK`), отправляет скробблы в Navidrome.

## Установка

Готовые `install.sh` и `install.ps1` лежат в [Releases](https://github.com/shapilokk/station1-navidrome/releases/latest)
(их собирает GitHub Actions, см. «Сборка»).

С Windows (OpenSSH, root-доступ AliceBridge):

```powershell
Invoke-WebRequest https://github.com/shapilokk/station1-navidrome/releases/latest/download/install.ps1 -OutFile install.ps1
powershell -ExecutionPolicy Bypass -File .\install.ps1 -Ip <STATION_IP> -Url http://192.168.1.10:4533 -User alice
```

Пароль Navidrome запрашивается скрыто и передаётся через stdin SSH. Другие команды: `-Command status|configure|restart|log|disable|enable|uninstall`.

Или прямо в root-терминале Станции (AliceBridge): скачать последний релиз и запустить.
Установщик сам спросит адрес Navidrome, пользователя и пароль (пароль не отображается):

```sh
/system/bin/curl -fL --cacert /system/vendor/quasar/ca-certificates.crt \
  https://github.com/shapilokk/station1-navidrome/releases/latest/download/install.sh \
  -o /data/local/tmp/install-navidrome.sh &&
sh /data/local/tmp/install-navidrome.sh
```

Сменить сервер или пользователя позже:

```sh
sh /data/station1-navidrome/control.sh configure http://192.168.1.10:4533 alice   # пароль спросит
```

`install.sh` проверяет SHA-256 встроенного архива перед установкой. Обновление — та же команда скачивания
и запуска: настройки и пароль сохраняются, прежние файлы копируются в `/data/station1-navidrome/backups/`.

Рекомендуется отдельный пользователь Navidrome без прав администратора: пароль хранится на Станции
в `/data/station1-navidrome/navidrome.conf` (права 600, только root), этого требует Subsonic token-аутентификация.

## Голос

| Фраза | Что происходит |
|---|---|
| «Алиса, включи в Навидроме Кино» | исполнитель, альбом или песня — что лучше совпадёт |
| «включи Daft Punk в Навидроме», «… дафт панк …» | латинские названия ищутся и по транслиту/звучанию |
| «включи в Навидроме Кино Группа крови» | песня исполнителя, дальше другие его песни |
| «включи в Навидроме группу / альбом / песню …» | явный тип |
| «включи в Навидроме плейлист Для бега» | плейлист вперемешку; «… по порядку» — в исходном порядке |
| «найди в Навидроме Кино», «поищи на сервере рок», «найди в облаке песни Eminem» | всё совпадающее по названию песни, исполнителю, альбому и жанру — одним плейлистом вперемешку |
| «включи в Навидроме жанр джаз», «… музыку в жанре рок», «… в стиле хип-хоп», «включи на сервере рок» | песни жанра вперемешку; русские названия совпадают с Rock, Jazz, Hip-Hop, Electronic |
| «включи в Навидроме топ песен Eminem», «… лучшие песни (артиста) Eminem», «… популярные песни у Кино», «… хиты Eminem» | от популярных к менее популярным |
| «включи в Навидроме топ песен», «… хиты» | самые прослушиваемые песни библиотеки |
| «… вперемешку» / «… по порядку» | перемешать / не перемешивать |
| «включи в Навидроме избранное» | отмеченные звёздочкой |
| «включи Навидром», «включи в Навидроме что-нибудь» | бесконечный случайный поток |
| «включи на сервере Кино», «включи Кино с сервера», «… на моём / домашнем сервере …» | то же, что «в Навидроме» |
| «включи в облаке Кино», «… из облака», «… в облачке», «… из моего облака», «… в облачном хранилище» | то же, что «в Навидроме» |

Порядок «топа» для исполнителя берётся из Navidrome (`getTopSongs`: его агент Last.fm, сопоставленный
с вашими файлами), если агент включён и знает исполнителя. Затем идут остальные песни по числу ваших
прослушиваний, оценке и звёздочке. Общий топ без исполнителя — песни самых прослушиваемых альбомов
по числу прослушиваний. Пока прослушиваний нет, порядок близок к порядку альбомов.

Пока играет Navidrome, «найди песни / музыку / треки …» работает и без названия сервиса
(«найди песни Eminem», «подбери музыку в жанре рок»). Просто «найди аптеку» остаётся Алисе.

«Сервер» и «облако» распознаются только с предлогом: «включи сервер» или «включи облако» остаются Алисе.
Если эти слова мешают (например, вы говорите так про другой сервис), отключите их: `control.sh set SERVER_WORDS 0`.

Пока играет Navidrome: «стоп», «продолжи», «дальше / следующий трек», «предыдущий», «сначала»,
«вперёд» / «назад», «трек вперёд» / «песню назад», «переключи вперёд / назад», «листай назад», «ещё вперёд»
(переключение трека; «перемотай вперёд / назад» — перемотка на 30 секунд),
«перемотай на 30 секунд / на две минуты назад», «отмотай на минуту», «перемешай», «повторяй трек»,
«выключи повтор», «поставь лайк» (звезда в Navidrome), «не нравится» (снять звезду и пропустить),
«выключи Навидром». Громкость — штатно Алисой.

Любой другой запрос музыки («включи в Спотифай …», «включи в Саундклауде …», «Алиса, включи Кино»)
ставит Navidrome на паузу и выключает его режим, поэтому «стоп» снова управляет другим сервисом.
Команды умного дома и громкости («включи свет», «погромче») Navidrome не останавливают.
При запуске и «продолжи» Navidrome проверяет активные медиасессии Android и ставит на паузу только те,
что сейчас играют. Имена пакетов не зашиты: если Spotify TV или NewPipe установлены и играют, они встанут
на паузу; если их нет или они молчат, ничего не происходит. Ошибка или зависание этой проверки
(ограничено 8 секундами) воспроизведение не блокирует. Сам мост от других мостов не зависит
и ставится на Станцию без них.
Если ничего не найдено, звучит короткий сигнал.

Распознавание может писать название по-разному. Варианты «навидром», «нави дром», «на видроме», «навидрон»
и Navidrome уже учтены. Свои слова можно добавить: `control.sh set ALIASES "домашней медиатеке,моём сервере"`
(тогда «включи в домашней медиатеке …»). Проверить фразу без воспроизведения можно так:
`control.sh parse "включи в навидроме кино"`, а результат поиска — `control.sh resolve "кино группа крови"`.
`control.sh debug on` показывает в `status` последние 20 распознанных фраз и решения (только в памяти).

## Управление

```sh
sh /data/station1-navidrome/control.sh status          # состояние, трек, подключение к Алисе, ошибки
sh /data/station1-navidrome/control.sh play кино       # то же, что голосом
sh /data/station1-navidrome/control.sh say "включи в навидроме избранное"
sh /data/station1-navidrome/control.sh find рок         # подборка, как «найди …»
sh /data/station1-navidrome/control.sh top eminem       # топ исполнителя; без имени — общий топ
sh /data/station1-navidrome/control.sh pause|resume|next|previous|seek -30|shuffle|stop
sh /data/station1-navidrome/control.sh set KEY VALUE   # настройки ниже
sh /data/station1-navidrome/control.sh restart|log
sh /data/station1-navidrome/install.sh disable|enable|uninstall
```

| Настройка | По умолчанию | Смысл |
|---|---|---|
| `TRANSCODE` | `opus,ape,wv,wma,dsf,dff,mpc,aif,aiff,tta,alac` | расширения, которые Navidrome перекодирует (Android 6 их не играет); `all` — всё |
| `TRANSCODE_FORMAT` / `TRANSCODE_BITRATE` | `mp3` / `320` | формат перекодирования |
| `DUCK` | `0.3` | громкость музыки, пока Алиса слушает; `1` — не приглушать |
| `ARTIST_SHUFFLE` | `1` | песни исполнителя вперемешку |
| `ALIASES` | — | дополнительные названия сервиса через запятую |
| `SERVER_WORDS` | `1` | фразы «на сервере» / «в облаке»; `0` — выключить |

`uninstall` убирает строку автозапуска из `/data/dropbear/start.sh` и останавливает мост; настройки и резервные
копии (`backups/`, включая прежний `start.sh`) остаются. Файлы и автозапуск Spotify/SoundCloud не затрагиваются.

## Сборка

Локально нужен Python 3. `build.py` берёт `JAVA_HOME` (JDK 17), `STATION_ANDROID_JAR`, `STATION_R8_JAR`, если они заданы;
иначе скачивает в `tools/` Android platform 23 и R8 8.3.37 (на Windows x64 ещё и Temurin JDK 17) и сверяет SHA-256.

```sh
python build.py
```

Сборка компилирует исходники под Java 7 / API 23, запускает `Check.java` (разбор фраз, нечёткий поиск, декодер IPC)
и создаёт `dist/navidrome.jar`, `dist/install.sh` (payload с SHA-256) и `dist/install.ps1` (со встроенным `install.sh`).
При тех же версиях инструментов сборка воспроизводима байт в байт.

GitHub Actions (`.github/workflows/build.yml`) собирает на каждый push и PR и выкладывает артефакт
`station1-navidrome`. Для тега `v*` создаётся релиз с `install.sh` и `install.ps1`.

## Ограничения и что проверить на устройстве

Протокол IPC Алисы, отмена штатного ответа и запуск через `app_process` взяты из проверенных мостов Spotify/SoundCloud.
Всё, что относится к Navidrome (`MediaPlayer` в `app_process`, локальный прокси, приглушение, пауза чужих
медиасессий), на Станции ещё не проверялось. Проверьте при первом запуске:

1. `control.sh status` — `voice.connected: true`, в `library` есть исполнители.
2. `control.sh play <исполнитель>` — музыка играет, `state: playing`.
3. Голосовая фраза, затем «стоп», «продолжи», «дальше».
4. Переход «включи в Спотифай …» ↔ «включи в Навидроме …» и обратно.
5. Перезагрузка: мост стартует сам (`status`).

## Источники

- Мосты, на основе которых сделан этот (протокол IPC Алисы, отмена штатного ответа, `app_process`, установщики):
  [station1-spotify](https://github.com/Marker284/yandex-station-extended/tree/main/contrib/station1-spotify),
  [station1-soundcloud](https://github.com/Marker284/yandex-station-extended/tree/main/contrib/station1-soundcloud)
  в [yandex-station-extended](https://github.com/Marker284/yandex-station-extended).
- Рецепты установки на hackalice.me: [Spotify на Станции 1](https://hackalice.me/recipes/station1-spotify/),
  [SoundCloud на Станции 1](https://hackalice.me/recipes/station1-soundcloud/),
  [root и SSH на Станции 1 через AliceBridge](https://hackalice.me/start/root-android/#station-1).
- [Navidrome](https://www.navidrome.org/): [Subsonic API в Navidrome](https://www.navidrome.org/docs/developers/subsonic-api/),
  [параметры конфигурации](https://www.navidrome.org/docs/usage/configuration-options/) (в т. ч. перекодирование).
- [Subsonic API](http://www.subsonic.org/pages/api.jsp) (token-аутентификация, `search3`, `stream`, `scrobble`)
  и [OpenSubsonic](https://opensubsonic.netlify.app/).
- Сборка: [Android platform 23 и R8/D8](https://developer.android.com/tools/d8) из репозиториев Google,
  [Eclipse Temurin JDK 17](https://adoptium.net/temurin/).
- Форматы, которые проигрывает Android 6: [Supported media formats](https://developer.android.com/media/platform/supported-formats).
