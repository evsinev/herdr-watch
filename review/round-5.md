идти можно

Новых находок в раунде 5 нет. Пункт 1 раунда 4 исправлен: выбранный `best` определяет и агента, и панель захвата — [SessionRecorder.java:110](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:110).

[Новый тест:197](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/sessions/SessionRecorderTest.java:197) проверяет все заявленные значения, включая запрос захвата с `wb:p1`. При прежнем выборе первого агента проверки cwd, label, branch и worktree провалятся. Сохранившийся [отчёт теста:94](/Users/esinev/svn/herdr-watch/backend/target/surefire-reports/TEST-com.payneteasy.herdrwatch.sessions.SessionRecorderTest.xml:94) зелёный.

**Старое рядом**

Вердикт эти случаи не меняют:

- Смешивание данных **между хостами** осталось: после подтверждённого herdr-размещения с `/repo-a` приходит Rex-кандидат того же разговора с `/repo-b`. Метаданные обновляются, но `lastPlacement` остаётся от herdr — [SessionRecorder.java:140](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:140), [правило выбора:206](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:206). До раунда поведение такое же. Это повтор области согласованности нескольких размещений из раундов 3–4; критерий плана стоит расширить на разные хосты.
- Старый источник способен освежить Registry после перенастройки — [Registry.java:94](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:94). Перенос проверки в [tasks.md:30](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:30) подтверждён.
- Удалённый `socketPath` с `;` исполняется shell — [SocketDuplex.java:90](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:90). Уже отмечалось; исправление закреплено в [шаге 3.2:21](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:21).

**Не проверено**

- Фактический мутационный прогон нового теста: отдельного протокола нет; чувствительность подтверждена разбором проверок.
- Именно **212 тестов одного прогона**: актуальные XML дают 199 unit + 12 IT. Ещё один unit — отчёт `RexLiveScratchTest` от 12 декабря, исходника которого сейчас нет.
- Живые ответы herdr/Rex и сериализация работающего native-образа: проверены исходники и регистрации, рабочие источники не опрашивал.
- Фактическое закрытие, сохранение бэкапа и restore: реализации относятся к следующим разделам; обязательные сценарии 3.2/4.4/4.5 пока проверить нельзя.