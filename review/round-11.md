идти можно

1. **БОЕВАЯ — карточка показывает терминал другого разговора после запоздавшего ответа.**

   [SessionDetails.tsx:63](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionDetails.tsx:63) применяет результат запроса без проверки актуальности; cleanup отменяет только таймер.

   Воспроизведено: открыть A, закрыть карточку, открыть B; ответ B приходит первым, затем ответ A. Заголовок остаётся B, вывод заменяется терминалом A. Нужна отмена запроса либо проверка поколения эффекта. Закрытие терминала этим не обходится: Archive запрашивает собственный предпросмотр.

2. **БОЕВАЯ — новые тесты прямой ссылки не проверяют маршрут приложения.**

   [SessionsView.test.tsx:43](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionsView.test.tsx:43) самостоятельно объявляет `/sessions/:id`. Если удалить настоящий маршрут из [App.tsx:85](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:85), эти тесты останутся зелёными, а пользователь получит Not found. Нужна проверка карточки через `App`.

   Это повтор области ложнозелёных проверок маршрутов из [раунда 1:9](/Users/esinev/svn/herdr-watch/review/round-1.md:9): пробел критериев проверки.

Повышение self-reported Rex до `confirmed` поддерживаю. Прежняя осторожность относилась к команде, восстановленной из запуска; OSC 7577 передаёт отчёт о возобновлении разговора. Такое различие согласуется с документацией Rex: [Session Restore](https://www.superlogical.com/rex/docs/features/session-restore), [Resume Rules](https://www.superlogical.com/rex/docs/customize/resume-rules). Разделение источников и запрет fork проверяются в [RexSnapshotMapperTest.java:195](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/RexSnapshotMapperTest.java:195) и [SessionRefsTest.java:60](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/sessions/SessionRefsTest.java:60).

Последствия подтверждаются кодом: Rex остаётся [неактивным адаптером](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/NotImplementedBackend.java:29), проверка дублей [не зависит от confidence](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:318), захват флагов ограничен [HERDR_TUI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:160).

Обязательные проверки плана сохранены: экранирование [CLI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223) и [socketPath](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:103), отказ при [агенте без ссылки](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:321), отсечение старой конфигурации [регистратором](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [проверкой свежести](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). В diff нет изменений форматов клиентских API, новых Java-типов или зависимостей.

Независимо проверены typecheck, переход карточка → Archive, отсутствие preview-запросов для Rex, кандидата, нескольких подтверждённых размещений и закрытой записи; для одной панели herdr устанавливается интервал 5000 мс.

### Старое рядом

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) продолжает публиковать кадр старого источника в монитор. Уже отмечалось в прошлых раундах; действия защищены проверкой свежести, вердикт не меняет.

### Вопросы

Новое правило пересматривает прежнее решение [D1:77](/Users/esinev/svn/herdr-watch/openspec/changes/archive/2026-12-13-add-session-archive/design.md:77) и [tasks.md:13](/Users/esinev/svn/herdr-watch/openspec/changes/archive/2026-12-13-add-session-archive/tasks.md:13), где Rex безусловно кандидат. Стоит зафиксировать этот пересмотр в журнале; технических оснований сохранять прежнее ограничение не вижу.

### Не проверено

- Живая сверка пяти Rex-записей с транскриптами и ответы собранного jar: подключиться к локальному сокету не удалось; исходного протокола этой сверки в репозитории не нашёл.
- Фактические размеры диалогов и горизонтальная прокрутка в браузере: проверены классы, компонентные сценарии выполнялись в jsdom.
- Исполнение native-образа: оценены исходники и отсутствие новых требований к reflection.