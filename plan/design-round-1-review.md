начинать нельзя

1. **БЛОКИРУЮЩАЯ — closeSession не закрепляет идентичность закрываемой сессии.**

   В [D4](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:100) передаётся ссылка на панель, но не определена обязательная сверка native session id непосредственно перед закрытием. Сценарий: после проверки снимается большой бэкап; пользователь добавляет панель или перезапускает herdr; сохранённые `pane_id`, `workspace_id` и `pane_count` уже относятся к другой ситуации. [Закрытие workspace](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:106) уничтожит посторонний терминал.

   Нужно заранее определить контракт проверки цели, актуального статуса и состава workspace. Учесть также `socketPath`: источник использует [настроенный сокет](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:36), а команды D4 его явно не выбирают. Иначе читать можно один herdr, закрывать — другой. Проверки этого контракта и шаг 4.5 должны работать только с специально созданной тестовой сессией.

2. **БЛОКИРУЮЩАЯ — контракт наблюдения не различает отсутствие агента и отсутствие достоверных данных.**

   [D6](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:125) разрешает restore, если совпадений среди live agents нет; `listAgents` возвращает просто список. После запуска приложения недоступный хост ещё имеет пустой список, хотя агент там работает: restore может открыть вторую копию разговора.

   Проблема подтверждается кодом: [Registry сохраняет старые статусы при потере связи](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:86), а [SocketSource допускает CONNECTED при отсутствующем agents](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketSource.java:219), подставляя пустой список. Поэтому возможны и архив по устаревшему `idle`, и ложное «не запущен».

   До реализации адаптера нужны явные правила полноты, свежести и ошибки наблюдения. Неизвестность должна запрещать действие; `force` не должен обходить эти проверки.

3. **БЛОКИРУЮЩАЯ — допускается закрытие до успешного сохранения launchArgs.**

   [D2](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:76) разрешает повторять неудачный захват аргументов на следующих кадрах, но [D5](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:115) не требует дождаться успеха. Сценарий: `process-info` временно не дал argv, агент уже виден как `idle`, пользователь архивирует его. Терминал закрывается, единственный источник исходных флагов исчезает.

   В сохраняемой модели нужно различать «аргументов действительно нет» и «аргументы ещё неизвестны» и запрещать закрытие во втором случае. Перед close должна успешно завершиться запись полного восстановления, включая ссылку на готовый бэкап. Сейчас запись стоит **перед** копированием, а отдельного сохранения результата копирования не указано. Это касается смысла данных, создаваемых уже на шаге 2.

4. **БЛОКИРУЮЩАЯ — адаптер исполняет не всю разрешённую resume-команду.**

   [D3](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:93) отбрасывает `argv[0]` и запускает канонический executable через `agent.start`. Например, шаблон `/opt/company/claude-wrapper {args} --resume {id}` при восстановлении превратится в обычный `claude`; скопированная команда при этом будет другой.

   Это прямо расходится с [требованием выполнять разрешённую команду](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/specs/session-archive/spec.md:83). Нужно определить поддерживаемую модель запуска до реализации интерфейса: исполнение полного argv либо согласованное ограничение спецификации.

5. **БЛОКИРУЮЩАЯ — не определена граница между данными сессии и shell-кодом.**

   [D4](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:105) строит shell-команды из cwd, label и аргументов, но обязательного экранирования каждого значения нет. В [формуле копируемой команды](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:93) shell quoting обещан только для argv, cwd просто окружён кавычками.

   Сценарий: допустимое имя каталога `/tmp/a'; touch /tmp/archive-pwn; #` при такой подстановке превращает часть пути в команду. До кода нужен единый контракт передачи аргументов через локальный и удалённый shell, включая экранирование внутренних апострофов. Готовый [POSIX helper](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SshSource.java:75) в проекте есть.

Установить повторяемость замечаний нельзя: единственная прежняя рецензия `plan/design-round-1-review.md` пустая; раздел отклонённых замечаний тоже пуст.

Заявления автора о текущем коде подтвердились: [маршрутизация и kiosk](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:13), [SPA fallback](/Users/esinev/svn/herdr-watch/backend/src/main/resources/application.yaml:28), [атомарный JSON store](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/HostStore.java:139), [FrameApplied](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:80), [AgentInfo без session id](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/model/Model.java:27). Android действительно читает [SSE](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/StreamWorker.kt:126) и выбирает [известные поля через org.json](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/Model.kt:89). Snapshot имеет [отдельную проекцию](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/snapshot/SnapshotProjection.java:92) и [golden-проверки](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:100).

### Вопросы

- **Бэкап по умолчанию:** рекомендация разумная; неудача обязательного бэкапа должна отменять архив.
- **Workspace или панель:** рекомендую всегда панель, пока безопасность закрытия workspace при конкурентных изменениях не обеспечена.
- **Маршруты:** `/monitor` допустим после согласования изменения спецификации. Сейчас она требует [редирект на `/agents`](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/specs/ui-routing/spec.md:14); один alias расхождение не устраняет.
- **Пропущено решение об идентичности машины:** host id можно [перенастроить на другой адрес](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/http/ServersResource.java:112). Должны ли архивы оставаться привязанными к прежней машине? Рекомендую устойчивую идентичность endpoint и явное объединение его aliases.

### Не проверено

- Живые агенты, `process-info`, закрытие и восстановление: локальный `agent list` получил `PermissionDenied`; NUC не опрашивался. Локальные версия **0.8.2** и JSON-схема проверены, включая поля session reference и argv.
- Фактическая кодировка путей транскриптов, их размеры, настройка и поведение cleanup — это остаётся заявлением автора.
- Исходники herdr-glance: местоположение не задано; проверена серверная проекция.
- Сборки, тесты и native-сериализация будущих типов не запускались: песочница read-only, реализации изменения ещё нет.