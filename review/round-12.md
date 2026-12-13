идти нельзя

1. **БЛОКИРУЮЩАЯ — после проверки выбирается другой блок при коллизии коротких ID.**

   [RexBackend.java:97](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/RexBackend.java:97) заново ищет блок только по `paneId`, хотя контракт проверил конкретного агента.

   Воспроизведено через Ops: два разных полных UUID имеют одинаковый хвост; первым стоит working-разговор B, вторым — запрошенный idle-разговор A. Проверка A проходит, затем закрывается **B без force**. Коллизия редкая, но передача полных ID уже выбранного чужого блока не защищает. Нужно сохранить связь результата проверки с исходным `LiveBlock` либо отказать при неоднозначности. Область точного выбора панели уже проверялась в [раунде 6:17](/Users/esinev/svn/herdr-watch/review/round-6.md:17).

2. **БЛОКИРУЮЩАЯ — restore может уйти в другой endpoint после перенастройки хоста.**

   [RexBackend.java:41](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/adapters/RexBackend.java:41) получает источник по `host.id`, не сравнивая его `config()` с переданным `HostDef`.

   Сценарий: проверки отсутствия агента, каталога и транскрипта выполнены для A; до [открытия терминала](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:256) Settings переключает этот ID на B. Команда запускается на B, где проверки не проводились. Изолированно подтверждено: запрос с `/a.sock` вызывает `session.create` через источник `/b.sock`. Нужен отказ при несовпадении конфигурации. Это повтор области привязки endpoint из [раунда 3:21](/Users/esinev/svn/herdr-watch/review/round-3.md:21).

3. **БЛОКИРУЮЩАЯ — неизвестный ответ Rex превращается в «агентов нет».**

   В [RexControl.java:48](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexControl.java:48), аналогично для status/resume, успешный JSON `null` пропускается как исчезнувший объект. Кроме того, новая проверка [RexSnapshotMapper.java:111](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSnapshotMapper.java:111) признаёт полный `{}` пустой сессией, даже без `session_id`.

   На настоящем `RexControl.agents` с подменённым RPC все четыре случая — view `{}`, view/status/resume `null` — вернули **0 агентов**. После внешнего запуска ранее архивированного разговора такие ответы позволяют пропустить дубликат при restore. Пропускать следует только явный `not_found`; пустую сессию принимать после проверки обязательной структуры. Это прямой повтор области полноты Rex из [раунда 3:3](/Users/esinev/svn/herdr-watch/review/round-3.md:3).

4. **БОЕВАЯ — тесты адаптера обходят проверяемую строгость протокола.**

   [RexBackendTest.java:81](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/adapters/RexBackendTest.java:81) подбрасывает готовый `IOException`, а тест открытия проверяет аргументы FakeOps. Они не вызывают `RexControl.agents/openSession`.

   Удаление проверок обязательных списков или замена формирования `options.command` shell-строкой внутри `RexControl` оставят эти тесты зелёными. Нужны проверки через подменённый RPC с реальным разбором и формированием payload. Это повтор замечания о тестировании границы парсера из [раунда 6:5](/Users/esinev/svn/herdr-watch/review/round-6.md:5).

Обязательные проверки плана по исходникам сохранены: [экранирование CLI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223), [socketPath](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:103), [запрет restore при агенте без session ref](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:314), отсечение старой конфигурации [регистратором](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [проверкой свежести](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). Данные восстановления [сохраняются до close](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:160). Изменений контрактов клиентских API, зависимостей или новых требований Jackson reflection в diff не нашёл.

### Старое рядом

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) продолжает публиковать кадры старого источника в монитор до отсечки регистратора. Уже отмечалось в прошлых ревью; раунд этого поведения не меняет.

### Не проверено

- Фактический живой цикл, вспоминание кодового слова и отсутствие воздействия на чужие сессии: [live-rex-adapter.txt](/Users/esinev/svn/herdr-watch/review/live-rex-adapter.txt:1) содержит итоговый пересказ без исходных RPC/HTTP-ответов и транскрипта. Живые сессии не использовал.
- Исполнение argv самим сервером Rex и работа native-образа: проверены формирование запросов и исходники.
- Перетаскивание и подсветка в настоящем браузере: проверены компонент и исходники jsdom-теста.