идти можно

1. **БОЕВАЯ — тесты публикации могут пропустить возврат старой гонки.**

   [MachineFilesTest.java:79](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/MachineFilesTest.java:79): локальная цель существует **до** второго вызова, поэтому отказ происходит на предварительной проверке. Возврат `ATOMIC_MOVE` вместо `createLink` оставит тест зелёным, хотя файл, появившийся во время копирования, снова будет затёрт.

   Удалённый тест [на строке 51](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/MachineFilesTest.java:51) использует только паузу: если `sh` начнёт работу позже, тест пройдёт даже с `mv`, отказав на начальной проверке. Нужна синхронизация с начавшимся копированием. Повтор области ложнозелёных проверок из раундов 1/6 и гонки из раунда 7 — пробел критериев проверки.

2. **БОЕВАЯ — управляющий cwd иногда получает 409 вместо заявленного 422.**

   [SessionActions.java:409](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:409): `cwd="\t"` или `"\r\n"` попадает в `isBlank()` раньше проверки управляющих символов. Оба действия отвечают «directory is unknown», хотя обещан 422. Закрытия и запуска нет; требуется поправить порядок проверок.

Основные исправления подтверждены: cwd проверяется до действий в [archive:139](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:139) и [restore:224](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:224); публикация использует [createLink:87](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/MachineFiles.java:87) и [ln:108](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/MachineFiles.java:108); небезопасная копируемая строка [отвергается:65](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/ResumeCommands.java:65), API [возвращает null:262](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/http/SessionsResource.java:262).

Обязательные проверки 4.4 также на месте: [агент без ссылки блокирует восстановление:321](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:321), [старый источник исключает свежесть:24](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24) и [отсекается регистратором:76](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76).

**Старое рядом**

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) по-прежнему публикует кадры старого источника в монитор. Действия защищены проверкой свежести; этот прежний дефект вердикт не меняет.

**Не проверено**

- Фактические мутационные прогоны: отдельных протоколов результатов не нашёл; оценил чувствительность тестов по исходникам.
- Сверка id перед каждым live-действием и отсутствие воздействия на чужие сессии: [дополнение протокола:28](/Users/esinev/svn/herdr-watch/review/live-4.5-nuc.txt:28) показывает сверку перед первым архивом, но не перед восстановлением и уборкой.
- Исполнение native-образа и реальный SSH copy-back на NUC: регистрации проверены, а [live-прогон:11](/Users/esinev/svn/herdr-watch/review/live-4.5-nuc.txt:11) оставлял исходный транскрипт на месте.