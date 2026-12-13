идти можно

Блокирующих дефектов раунда 6 не нашёл. Две боевые находки касаются проверок.

1. **БОЕВАЯ — тест неизвестного состояния обходит проверяемый парсер.**

   [HerdrTuiBackendTest.java:101](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/adapters/HerdrTuiBackendTest.java:101) подбрасывает готовый IOException через FakeOps. Если удалить проверку массива в [HerdrControl.java:47](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:47), тест останется зелёным. Реальный ответ `{"result":{}}` тогда приведёт к NPE вместо UNAVAILABLE.

   Нужна проверка настоящего разбора ответов с отсутствующим, null и неверного типа `agents`. Сейчас производственный код правильный. Это повтор области «неизвестно ≠ отсутствует» и тестов, проходящих без защиты, из прошлых ревью; критерии плана снова не покрывают границу парсера.

2. **БОЕВАЯ — live-тест не проверяет исчезновение workspace.**

   После закрытия тест проверяет только ошибку чтения панели — [HerdrTuiBackendLiveTest.java:60](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/adapters/HerdrTuiBackendLiveTest.java:60). Если herdr оставит пустой workspace, тест всё равно пройдёт, хотя проверка последней панели заявлена в [tasks.md:21](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:21).

   Следует дополнительно проверить отсутствие именно `opened.workspaceId()`. Это повтор области неполных критериев готовности из ревью маршрутизации.

Основные заявления подтверждаются кодом: [контракт закрытия](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/HerdrTuiBackend.java:84), [валидация до вызовов и откат только созданной панели](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/HerdrTuiBackend.java:116), [заглушки 501](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/NotImplementedBackend.java:28). Обязательная проверка 3.2 выполнена: [CLI использует Shell.join и sshExtraOpts](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:205), [SocketDuplex — Shell.remotePath](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:94), [Rex делегирует ему же](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexTransport.java:129). Методы и поля сверены со схемой установленного herdr 0.8.2.

Относительно 511555b клиентские API, Snapshot, `/compact/full`, OpenAPI и зависимости не изменены. Новые records/enum используются внутри адаптеров, путей Jackson-сериализации для них сейчас нет. Актуальные сохранённые отчёты согласуются с 227 тестами, включая один пропущенный live; отдельно лежит старый отчёт RexLiveScratchTest.

**Старое рядом**

[Registry.java:94](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:94) по-прежнему применяет кадр старой конфигурации до отсечки регистратора. Повтор из раундов 4–5; обязательная проверка отложена в 4.4. Раунд 6 этого поведения не меняет.

**Не проверено**

- Фактический live-прогон обоих транспортов, отсутствие исполнения внедрённой команды и оставшихся тестовых workspace: сохранённый [live-отчёт](/Users/esinev/svn/herdr-watch/backend/target/surefire-reports/TEST-com.payneteasy.herdrwatch.adapters.HerdrTuiBackendLiveTest.xml:80) содержит пропуск; протокола успешного прогона не нашёл.
- Исполнение native-образа: проверены исходники и отсутствие новых сериализуемых типов.
- Сохранение бэкапа/launchArgs до закрытия, запрет restore при UNREACHABLE или устаревшем кадре и восстановление разговора: это ещё не реализованный раздел 4.