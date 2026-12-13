идти можно

1. **БОЕВАЯ — две проверки полноты маскируют отсутствие друг друга в тестах.**

   В [RexControlTest.java:89](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/RexControlTest.java:89) проверяется отказ на `{}`, но его обеспечивают одновременно обязательный `session_id` в mapper и [сравнение ID в RexControl.java:58](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexControl.java:58).

   По исходникам, удаление любой одной защиты оставит эти assertions зелёными. В [RexSnapshotMapperTest.java:224](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/RexSnapshotMapperTest.java:224) все проверяемые сессии имеют ID; ответа с чужим ID в тестах RPC тоже нет.

   Сценарий пропущенной регрессии: удалить проверку обязательного ID — фоновый источник снова сможет признать `{}` полным пустым снимком, скрыть работающий разговор и разрешить дубликат при restore через другой хост. Нужны отдельные проверки mapper на `{}` и RPC на структурно правильный view с чужим ID. Это повтор области полноты и чувствительности тестов из раундов 3, 6 и 12 — пробел критериев проверки.

Блокирующие исправления подтверждены: закрывается [тот же выбранный блок, с отказом при коллизии](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/RexBackend.java:113); источник проходит [сверку конфигурации](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/RexBackend.java:66); пустые ответы [становятся IOException](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexControl.java:155). Формирование настоящего `session.create` проверяется [через Rpc](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/source/RexControlTest.java:103).

Обязательные проверки плана сохранены: общий помощник экранирования в [CLI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223) и [SocketDuplex](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:103); отказ при [агенте без session ref](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:314); отсечение старой конфигурации в [записях](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [свежести](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). Данные восстановления [сохраняются до close](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:160).

### Старое рядом

- [RexSource.java:491](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:491): фоновый `await` принимает JSON `null` без установки `gaps`. Агент может исчезнуть из полного кадра. Поведение присутствует до раунда; новая строгость `RexControl` его не исправляет.
- [Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99): задержанный кадр старого источника по-прежнему публикуется в монитор. Уже отмечалось ранее; раунд поведения не меняет.

### Не проверено

- Фактические мутационные прогоны: отдельных протоколов нет; чувствительность оценена по исходникам.
- Живой цикл и отсутствие воздействия на чужие сессии: [протокол:24](/Users/esinev/svn/herdr-watch/review/live-rex-adapter.txt:24) содержит выдержки и сокращённые результаты, полного следа запросов нет. Живые сессии не использовал.
- Исполнение argv сервером Rex, работа native-образа и перетаскивание в настоящем браузере: проверены исходники и тесты.