начинать нельзя

1. **БЛОКИРУЮЩАЯ — внешний session id становится локальным путём.**

   [D9:170](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:170) задаёт имя бэкапа через `<machine>/<agentSessionId>.jsonl`. Локальная схема herdr 0.8.2 определяет session id как строку без ограничения на компоненты пути.

   Сценарий, допустимый этим контрактом: удалённый источник сообщает id `../../outside`; архив записывает файл за пределами `transcripts`, а удаление записи затем удаляет его. Экранирование D11 защищает shell, но не файловую систему.

   До первых бэкапов нужно закрепить границу: локальные имена из внутренних UUID, проверка принадлежности путей каталогу хранения; отдельно — допустимый путь исходного транскрипта. Это **повтор области доверия из раунда 1, п. 5**, с новым доводом о файловых путях.

2. **БЛОКИРУЮЩАЯ — шаг 3.4 прямо противоречит правилам проекта.**

   [tasks.md:22](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:22) предлагает `rex ls --json` и контракт `/api/help`. [CLAUDE.md:107](/Users/esinev/svn/herdr-watch/CLAUDE.md:107) запрещает обращаться к Rex через shell и указывает другой источник контракта.

   Сценарий: исполнитель следует шагу 3.4 и строит адаптер вокруг CLI вместо существующего control WebSocket. Получается запрещённый проектом путь интеграции. Для текущего изменения нужно явно записать заглушку 501; будущую реализацию привязать к разрешённому протоколу. Основание блокировки — прямое противоречие вышестоящему документу.

3. **В РЕВЬЮ ШАГА 3.2 — откат открытия всё ещё закрывает workspace целиком.**

   В [D4:109](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:109) при ошибке ввода команды закрывается новый workspace. Сценарий: после создания пользователь добавил туда другую панель; отправка resume-команды завершилась ошибкой; очистка уничтожает обе панели.

   Откат должен затрагивать только созданную адаптером панель. **Повтор области закрытия чужих терминалов из раундов 1–2:** архив исправлен, откат открытия — нет.

4. **В РЕВЬЮ ШАГА 4.2 — известные launchArgs могут относиться к предыдущему процессу.**

   [D2:77](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:77) повторяет захват после restore, а [D5:120](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:120) перед архивом снимает аргументы только при `null`.

   Сценарий: пользователь вручную перезапускает тот же conversation id с другими флагами. Проверка session id проходит, терминал закрывается, сохраняются старые флаги. В шаге 4.2 нужно обязательно переснимать аргументы текущего процесса перед сохранением и close. Схему менять не требуется. **Повтор области сохранности launchArgs из раунда 1, п. 3.**

5. **В РЕВЬЮ ШАГА 4.4 — блокировка одной записи не защищает от restore через алиасы.**

   [D1:73](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:73) допускает две записи одного разговора через разные host id, но [D10:176](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:176) блокирует операции только по записи.

   Сценарий: два одновременных restore через алиасы проходят свежий inspect до появления агента и оба запускают разговор. Проверку и резервирование запуска нужно сериализовать между такими записями. **Область запрета повторного restore уже затрагивалась в раунде 1; новый довод — конкурентные запросы.**

Утверждения о текущем коде подтверждаются: [маршрутизация и kiosk](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:13), [кнопки навигации](/Users/esinev/svn/herdr-watch/frontend/src/components/Header.tsx:41), [SPA fallback](/Users/esinev/svn/herdr-watch/backend/src/main/resources/application.yaml:31), [UI-зависимости](/Users/esinev/svn/herdr-watch/frontend/package.json:14), [атомарный JSON store](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/HostStore.java:139), [выбор источников](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SourceManager.java:75), [FrameApplied](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:80), [AgentInfo без session id](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/model/Model.java:27), [shell quoting](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SshSource.java:75).

Android действительно использует [SSE](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/StreamWorker.kt:126) и [выбирает известные поля](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/Model.kt:89). Snapshot имеет [отдельную проекцию](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/snapshot/SnapshotProjection.java:92) и [golden-проверки](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:117). Необходимость регистрации native-типов подтверждается [NativeReflectionConfig:20](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:20). Шаг 4.5 теперь явно ограничен собственной тестовой сессией и проверяет продолжение по маркеру.

### Вопросы

- Бэкап Claude Code по умолчанию — разумная рекомендация.
- `/monitor` допустим после решения пользователя и изменения спецификации; пока действует `/agents`.
- Пропущено явное решение пользователя об остаточной гонке close: после inspect в проверенной панели может уже работать другой процесс. Сохранённый разговор прежнего агента этот процесс не восстановит. Авторское «accepted» в D4 следует согласовать именно с этим сценарием.

Эти вопросы в вердикт не включены.

### Не проверено

- Живые ответы и действия Mac/NUC, фактическое продолжение разговора, поведение последней панели и ввода в shell. Проверены только локальная версия CLI **0.8.2**, схема и справка команд.
- Кодировка и размеры транскриптов, настройки cleanup, потеря флагов при resume, готовность после `agent.start`: репозиторий не доказывает заявления автора; живые системы не опрашивались.
- Внешний актуальный контракт Rex, установленный `hc` и клиент herdr-glance; соседний репозиторий herdr-glance не найден.
- Сборки, тесты и native-сериализация будущих типов: реализации ещё нет, песочница read-only.
- Рецензия раунда 3 пустая; сопоставлены раунды 1–2.