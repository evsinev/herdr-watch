идти можно

Находок, внесённых исправлениями раунда 15 или ставших из-за них достижимыми, не обнаружил.

Исправления подтверждены:

- Claude получает ссылку только через файл при известных pid/home/cwd; разбор argv находится в отдельной ветке для других агентов — [HerdrCoreSnapshot.java:81](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshot.java:81). Оба сценария `--resume` без достоверного файла проверяются — [тест:102](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshotTest.java:102).
- Чужой pid проверяется при правильном cwd; отсутствие чтения без cwd — отдельным счётчиком, ожидающим ровно одно чтение — [тест:84](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/HerdrCoreSnapshotTest.java:84).
- Неопознанный Claude остаётся агентом с `session=null`; restore запрещён и по кадру, и по свежему списку — [SessionActions.java:314](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:314), [335](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:335). Неполный снимок адаптер отвергает — [HerdrCoreBackend.java:45](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/HerdrCoreBackend.java:45).
- Закрывается проверенный терминал; session/pane/status проверяет [CloseContract.java:20](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/CloseContract.java:20). Флаги и ссылка на бэкап сохраняются до закрытия — [SessionActions.java:160](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:160).
- Обязательные проверки плана соблюдены: SSH использует общий помощник экранирования — [SocketDuplex.java:109](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:109), [HerdrControl.java:223](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223); старая конфигурация отсекается [регистратором:76](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [проверкой свежести:24](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24).

В diff нет изменений контрактов SSE, Snapshot API v1 и маршрута киоска. Новые внутренние record’ы ядра через Jackson не сериализуются; расширенный `DataSource` уже зарегистрирован — [NativeReflectionConfig.java:35](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:35). Зависимости не добавлены. Сумма сохранённых XML-отчётов соответствует заявленным 291 тесту, двум пропускам и отсутствию ошибок.

### Старое рядом

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) по-прежнему публикует задержанный кадр старого источника: после перенастройки монитор может показать прежний endpoint. Уже отмечено в раундах 14–15; эти исправления поведение не меняют.

### Не проверено

- Фактические восемь мутационных падений: [протокол:3](/Users/esinev/svn/herdr-watch/review/mutations-herdr-core.txt:3) содержит итоговые `exit=1`, без патчей и сообщений assertion. Соответствие проверок тестам сверено по исходникам.
- Живой local/remote цикл, сохранность посторонних терминалов и воспоминание маркера: доступен только сокращённый [протокол:9](/Users/esinev/svn/herdr-watch/review/live-herdr-core.txt:9).
- Реальный отказ m1-core и исправление пересобранным jar: полного лога нет.
- Исполнение native-образа, браузер, Android/org.json и herdr-glance: проверены серверные исходники и diff; работающие клиентские окружения не проверялись.