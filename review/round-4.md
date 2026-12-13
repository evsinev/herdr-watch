идти нельзя

1. **БЛОКИРУЮЩАЯ — запись смешивает данные разных панелей.**

   В [SessionRecorder.java:110](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:110) `AgentInfo` остаётся от первого подтверждённого размещения, а `bestOf` отдельно выбирает размещение по статусу.

   Сценарий: один разговор открыт в p1 (`idle`, cwd `/repo-a`) и p2 (`working`, cwd `/repo-b`). Сохраняются `lastPlacement=p2` и launchArgs из p2, но cwd, label и branch — из p1 ([сохранение и захват:128](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:128)). Полученная запись не описывает выбранную панель; восстановление по предусмотренному [D6:141](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:141) использует чужой cwd.

   Нужно выбирать `AgentInfo` и `Placement` согласованно. Новый [тест:184](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/sessions/SessionRecorderTest.java:184) скрывает дефект одинаковыми `/x` и workspace у обеих панелей. Добавить разные cwd/workspace и проверить сохранённые метаданные.

   Это повтор области нескольких размещений из [раунда 3:15](/Users/esinev/svn/herdr-watch/review/round-3.md:15): критерии плана проверяют количество и статусы, но пропускают согласованность данных размещения.

Остальные исправления подтверждаются исходниками:

- Пропуски структуры Rex учитываются в [маппере:108](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSnapshotMapper.java:108), его [вызове:299](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:299), проверках [status records:311](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:311) и [resume records:334](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:334).
- Откат памяти есть в [save:80](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecordStore.java:80) и [delete:121](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecordStore.java:121); исключение перехватывается в [onFrame:64](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:64).
- Все производственные входы передают конфигурацию источника: [COMMAND:218](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/AbstractHerdrSource.java:218), [SOCKET:240](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketSource.java:240), [REX:351](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:351). Отсечка есть в [accept:76](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76), проверка размещения перед сохранением аргументов — в [captureNow:88](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/LaunchArgsCapture.java:88).

SSE и `/api/servers` изменены аддитивно; Snapshot golden сравнивает полный JSON с [агентом, имеющим session:65](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:65). Регистрация сериализуемых типов есть в [NativeReflectionConfig:31](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:31). Изоляция тестовых процессов задана в [pom.xml:125](/Users/esinev/svn/herdr-watch/backend/pom.xml:125).

### Старое рядом

- [SocketDuplex.java:90](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:90): удалённый socketPath всё ещё вставляется в shell без кавычек; исправление явно оставлено на 3.2.
- [Registry.java:94](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:94) по-прежнему применяет старый кадр до отсечки регистратора. После перенастройки такой кадр может обновить свежесть нового хоста. Поведение существовало до раунда; обязательный пункт 4.4 должен учитывать и этот путь.

### Не проверено

- Фактические три мутационных прогона: отдельного протокола падений не нашёл. Проверки в тестах соответствуют заявленным мутациям.
- Живые ответы herdr/Rex и сериализация работающего native-образа: проверены сохранённые примеры и регистрации, без опроса рабочих источников и запуска native.
- Реальное закрытие, бэкап и restore, включая обязательные проверки 3.2/4.4/4.5: реализации относятся к следующим разделам. Перенос случая «агент без ссылки → неизвестно» в [4.4:30](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:30) подтверждён; выполнение пока проверить невозможно.