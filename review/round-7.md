идти нельзя

1. **БЛОКИРУЮЩАЯ — архив закрывает Claude при неизвестном cwd, пропуская обязательный бэкап.**

   В [SessionActions.java:155](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:155) отказ `supports()` означает пропуск копирования. Но [TranscriptBackups.java:43](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/TranscriptBackups.java:43) возвращает false и для Claude с `cwd=null`. Источник [допускает такой cwd](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/AbstractHerdrSource.java:304).

   Сценарий: полный свежий кадр содержит подтверждённый id, idle и неизвестный cwd; process-info успешно отдаёт argv. Архив с настройками по умолчанию закрывает панель без копии и каталога восстановления. Последующий restore доходит до [MachineFiles.local(null)](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/MachineFiles.java:103) и падает. Нужен отказ до закрытия.

   Повтор области «неизвестно ≠ достаточно данных» и сохранности восстановления из прошлых ревью плана; критерии снова не охватывают обязательное поле.

2. **БЛОКИРУЮЩАЯ — uploadIfAbsent может перезаписать появившийся транскрипт.**

   [MachineFiles.java:92](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/MachineFiles.java:92): проверка отсутствия выполняется перед копированием, затем обычный `mv` заменяет целевой файл. Локальная ветка аналогично разделяет проверку и [ATOMIC_MOVE](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/MachineFiles.java:86), который не обеспечивает запрет замены.

   Сценарий: во время загрузки большой копии другой процесс возвращает оригинальный транскрипт или создаёт более свежий. Завершающий rename затирает его старой копией. Нужна атомарная публикация без замены существующего файла. [Тест:58](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/sessions/TranscriptBackupsTest.java:58) проверяет только последовательный случай.

   Повтор области неатомарных «проверь и сделай» из прошлых рецензий плана — теперь на файловой системе.

3. **БЛОКИРУЮЩАЯ — копируемая команда пропускает управляющие символы cwd.**

   [ResumeCommands.java:62](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/ResumeCommands.java:62) только экранирует cwd; [SessionsResource.java:262](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/http/SessionsResource.java:262) публикует результат без проверки.

   Сценарий: cwd содержит `Ctrl-U`, команду и `CR`. В терминале без защиты bracketed paste вставка `resumeCommandLine` стирает префикс с кавычками и отправляет внедрённую команду. Проверка argv в `resolve()` cwd не охватывает. Нужен запрет управляющих символов перед формированием копируемой строки.

   Это прямой повтор [находки плана, раунд 4:3](/Users/esinev/svn/herdr-watch/plan/design-round-4-review.md:3): защита добавлена в адаптер, но пропущен второй путь терминального ввода.

Обязательные проверки 4.4 реализованы: [агент без ссылки блокирует restore](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:319), [старая конфигурация исключает свежесть](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24), [регистратор отсекает такой источник](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76).

**Старое рядом**

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) продолжает публиковать кадры старого источника в монитор. Это прежняя проблема раундов 4–6; новая проверка свежести защищает действия, вердикт этот остаток не меняет.

**Не проверено**

- Фактический live-прогон NUC, сверка id перед каждым действием и отсутствие воздействия на чужие сессии: [протокол](/Users/esinev/svn/herdr-watch/review/live-4.5-nuc.txt:4) содержит пересказ без исходных ответов и команд проверок.
- Фактические три мутационных прогона и Vitest 32/32: отдельных протоколов результатов не нашёл. Сохранённые Maven-отчёты согласуются с 260 тестами, включая один пропуск.
- Исполнение native-образа и соответствие путей реальным каталогам Claude: проверены исходники и регистрации reflection, живые окружения не проверял.