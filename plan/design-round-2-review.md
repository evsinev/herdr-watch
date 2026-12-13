начинать нельзя

1. **БЛОКИРУЮЩАЯ — проверка перед закрытием не закрепляет цель операции.**

   В [D4:113](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:113) `inspect` и закрытие — отдельные запросы. Сценарий: проверка видит единственную idle-панель, затем пользователь добавляет другую панель или агент переходит в `working`; `workspace.close` всё равно закрывает workspace.

   Локальная схема herdr 0.8.2 подтверждает: `pane.close`/`workspace.close` принимают только идентификатор, без ожидаемого session id, статуса или версии. Обещание «уже открытого соединения» также не подтверждается: [socket-клиент открывает соединение на каждый запрос](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketSource.java:260).

   Нужен контракт условного закрытия, проверяющий предусловия на стороне herdr. Это изменение API/контракта адаптера, которое следует определить до реализации. **Повторяется область замечания 1 первого раунда:** свежая проверка уменьшила окно гонки, но не закрыла его.

2. **БЛОКИРУЮЩАЯ — `hostTarget` сохраняет недостаточно данных об endpoint.**

   [D13:198](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:198) для удалённого хоста сохраняет SSH target; socket path включён только для local. Однако подключение также определяется [SSH options и socket path](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:80), изменяемыми через [/api/servers](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/http/ServersResource.java:152).

   Сценарий: target остаётся `nuc`, но меняется порт, пользователь или удалённый сокет. Проверка `hostTarget` проходит, свежий `inspect` не находит разговор, и restore копирует транскрипт и запускает агента в другом окружении.

   До шага 2 нужно определить и сохранять полный состав идентичности endpoint, включая эффективный сокет и параметры выбора SSH endpoint. Старые значения потом из записи не восстановить. **Повторяется область идентичности машины из первого раунда.**

3. **БЛОКИРУЮЩАЯ — транспорт действий противоречит спецификации.**

   [Спецификация:102](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/specs/session-archive/spec.md:102) требует CLI для `HERDR_TUI`, а [D4:106](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:106) требует socket API для `SOCKET`.

   Сценарий: хост читает нестандартный сокет. Следование спецификации отправляет действие через CLI в другой экземпляр; следование плану нарушает спецификацию. Безопасное направление D4 следует закрепить в вышестоящей спецификации до кода. **Повторяется транспортная часть замечания 1 первого раунда; исправление плана не дошло до спеки.**

4. **В РЕВЬЮ ШАГА 4.5 — интеграционный тест допускает выбор рабочего разговора.**

   [Шаг 4.5](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:30) предлагает архивировать idle Claude Code на NUC, но не требует создать отдельную тестовую сессию. Исполнитель может выбрать существующий разговор и закрыть рабочий терминал.

   Закрепить создание собственного workspace и разговора, проверку их идентификаторов перед каждым действием и очистку только этих объектов. Проверять продолжение по заранее записанному маркеру через реализованные endpoints. **Это уже требовалось в первом раунде; упоминание тестового workspace для шага 3.2 не исправляет 4.5.**

Заявления о текущем коде подтвердились: [маршрутизация и kiosk](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:13), [кнопки навигации](/Users/esinev/svn/herdr-watch/frontend/src/components/Header.tsx:41), [SPA fallback](/Users/esinev/svn/herdr-watch/backend/src/main/resources/application.yaml:31), [атомарный JSON store](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/HostStore.java:139), [FrameApplied](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:80), [AgentInfo без session id](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/model/Model.java:27). Android использует [SSE](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/StreamWorker.kt:126) и [выбирает известные поля через org.json](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/Model.kt:89); Snapshot имеет [отдельную проекцию](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/snapshot/SnapshotProjection.java:92) и [golden-сравнение JSON](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:117). Требование регистрации native-типов подтверждается [NativeReflectionConfig:20](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:20).

### Вопросы

- Бэкап Claude Code по умолчанию — разумная рекомендация; отмена архива при его неудаче определена правильно.
- Для закрытия рекомендую панель. Рекомендация закрывать workspace пока не обеспечена безопасным контрактом.
- `/monitor` допустим после решения пользователя и изменения спецификации; сейчас она требует [`/agents`](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/specs/ui-routing/spec.md:14). Этот ожидающий решения выбор отдельно в вердикт не включён.

### Не проверено

- Живые агенты Mac/NUC, фактические ответы `process-info`, закрытие и restore: живые системы не опрашивал. Проверены локальные версия 0.8.2 и JSON-схема.
- Кодировка, размеры и настройки cleanup транскриптов; установленный `hc`; актуальный внешний контракт Rex — остаются заявлениями автора, репозиторий их не доказывает.
- Клиент herdr-glance: соседнего репозитория по ожидаемому пути нет; проверена серверная сторона.
- Сборка, тесты и native runtime не запускались: песочница read-only, реализации изменения ещё нет.