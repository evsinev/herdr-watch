идти нельзя

1. **БЛОКИРУЮЩАЯ — Claude без cwd получает кандидата из argv и обходит защиту restore.**

   Новое условие в [HerdrCoreSnapshot.java:81](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshot.java:81) переводит Claude с неизвестным cwd в `else if`, где разбирается командная строка.

   Сценарий: процесс запущен с `--resume A`, затем внутри Claude переключён на ранее архивированный B. При отсутствии `foreground.cwd` снимок публикует `candidate A`, `complete=true`. Проверки [SessionActions.java:309](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:309) и [строка 331](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:331) видят непустую ссылку другого разговора и разрешают второй запуск B.

   Воспроизведено на настоящих snapshot/backend и обеих проверках SessionActions с подменённым RPC. Для Claude без cwd нужно оставлять `session=null`, исключив fallback на argv. **Повтор области «неизвестно ≠ отсутствует» из раундов 3/12/13/14; критерии плана снова не удержали этот инвариант.**

2. **БОЕВАЯ — проверки маскируют друг друга в тестах идентификации.**

   В [HerdrCoreSnapshotTest.java:82](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshotTest.java:82) файл с неправильным pid одновременно лишён cwd. После исправления он отвергается по cwd даже без сверки pid. А [проверка процесса без cwd:90](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshotTest.java:90) проверяет только результат, не отсутствие `file.read`.

   Независимые мутации в памяти — удаление сверки pid и удаление условия запрета чтения без cwd — **каждая оставила 5/5 тестов зелёными**. Регрессия pid позволит принять чужой файл с совпадающим каталогом; регрессия чтения нарушит заявленный запрет незаметно для теста.

   Нужны правильный cwd в отрицательном тесте pid и учёт вызовов `file.read`. Заявление [журнала:295](/Users/esinev/svn/herdr-watch/openspec/changes/archive/2026-12-13-add-session-archive/journal.md:295) о чувствительности каждой проверки завышено. **Повтор области тестов из раундов 6/12/13/14.**

Остальные исправления подтверждены: [строгий state](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshot.java:49), [приоритет сокета ядра](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:40), [UNAVAILABLE без kill/rm](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/adapters/HerdrCoreBackendTest.java:78). Выбор сокета дополнительно проверен в процессе с установленной `HERDR_SOCKET_PATH`.

Обязательные проверки плана: экранирование есть в [CLI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223) и [SSH-транспорте](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:109); старый источник отсекается [регистратором](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [проверкой свежести](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). Данные восстановления [сохраняются до close](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:160).

**Старое рядом**

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) продолжает публиковать задержанный кадр старого источника в монитор. Уже отмечалось; вердикт не меняет.

**Не проверено**

- Живые local/remote RPC и сохранность посторонних терминалов: проверял подменённые ответы; доступный live-протокол сокращён.
- Фактический отказ m1-core и лог пересобранного jar: соответствующего лога не нашёл.
- Исполнение native-образа, интерфейс в браузере и клиент herdr-glance: проверены исходники сервера, регистрации и неизменность контрактов; работающие окружения не проверялись.
- Остальные мутационные прогоны автора: отдельного протокола результатов нет.