идти нельзя

1. **БЛОКИРУЮЩАЯ — сессия подтверждается без совпадения cwd.**

   В [HerdrCoreSnapshot.java:125](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshot.java:125) проверка пропускается, если `cwd` отсутствует в файле либо неизвестен у процесса. Дополнительно [строка 74](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshot.java:74) подставляет стартовый каталог терминала вместо неизвестного `foreground.cwd`.

   Сценарий: PID переиспользован процессом B; сохранился файл разговора A с тем же PID, но без cwd. A получает `confirmed`; архивирование A с `backup=false` проходит CloseContract и убивает терминал B. Нужно требовать два известных непустых cwd и точное совпадение. Заявление журнала о подтверждении **по pid и cwd** выполнено не полностью. Это повтор области идентификации закрываемого процесса из раундов 6/12.

2. **БЛОКИРУЮЩАЯ — повреждённый элемент terminal.list превращается в отсутствие агента.**

   [HerdrCoreSnapshot.java:49](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshot.java:49) пропускает любой терминал без `state`, оставляя `complete=true`.

   Сценарий: у живого Claude в ответе отсутствует `state`; агент исчезает из полного кадра. Свежий `listAgents` пропускает его точно так же, поэтому restore ранее архивированного разговора разрешает второй экземпляр вместо 503. Неизвестную структуру нужно отвергать; пропускать — известные завершённые состояния. Прямой повтор области «неизвестно ≠ пусто» из раундов 3/12/13 — пробел критериев строгости парсера.

3. **БОЕВАЯ — переменная herdr TUI переопределяет сокет ядра.**

   В [SocketDuplex.java:40](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:40) `HERDR_SOCKET_PATH` проверяется раньше `HERDR_CORE`.

   Сценарий: herdr-watch запускают с `HERDR_SOCKET_PATH=/tmp/herdr.sock`, затем добавляют локальное ядро с пустым socket path. JSON-RPC ядра отправляется в сокет TUI, хотя форма обещает core default. Для `HERDR_CORE` нужен отдельный выбор пути. Область выбора endpoint уже затрагивалась прошлыми ревью SocketDuplex.

4. **БОЕВАЯ — тесты не удерживают перевод неполного кадра в 503.**

   [HerdrCoreSnapshotTest.java:89](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshotTest.java:89) проверяет только результат snapshot; [FakeCore адаптера](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/adapters/HerdrCoreBackendTest.java:36) всегда успешно читает файлы.

   Удаление [проверки `complete`](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/HerdrCoreBackend.java:45) оставит эти тесты зелёными. Пропущенная регрессия: файл другого Claude недоступен, но архив проверенного A всё равно закрывает терминал при неполном состоянии хоста. Нужен тест через настоящий backend с отказом `file.read`, ожидающий UNAVAILABLE и отсутствие kill/rm. Повтор области чувствительности тестов из раундов 6/12/13.

Обязательные проверки плана по исходникам сохранены: [экранирование SSH](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:109), [отказ restore при агенте без ссылки](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:314), отсечение старой конфигурации [регистратором](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [проверкой свежести](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). Данные восстановления [сохраняются до close](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:160).

### Старое рядом

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) публикует задержанный кадр старого источника в монитор. Уже отмечалось; вердикт не меняет.

### Не проверено

- Живая RPC-схема ядра, подписка и исполнение argv: подключение к Unix-сокету запрещено песочницей.
- Реальный удалённый цикл: [протокол](/Users/esinev/svn/herdr-watch/review/live-herdr-core.txt:2) описывает только local. Получение HOME и раскрытие удалённого socket path проверены по исходникам.
- Вспоминание кодового слова и сохранность чужих терминалов: [протокол:9](/Users/esinev/svn/herdr-watch/review/live-herdr-core.txt:9) содержит пересказ и сокращённые ответы, полного следа действий нет.
- Фактические мутационные прогоны, работа native-образа и интерфейс в настоящем браузере: оценены исходники и тесты.