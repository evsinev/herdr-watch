идти нельзя

1. **БЛОКИРУЮЩАЯ — Rex признаёт неполные данные полным кадром.**

   В [RexSource.java:299](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:299) `windows == null` превращается в пустой список; аналогично пропускается отсутствующий `program_status.records` на [строке 310](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:310). `gaps` остаётся false. Неразборчивая resume-команда также даёт агента без session ref, сохраняя `complete=true`.

   Сценарий: второй хост хранилища возвращает такой ответ — размещение исчезает, а `HostFreshness` считает состояние известным. Проверка отсутствия разговора перед будущим restore получит ложное «не запущен». Нужно учитывать отсутствующие вложенные списки и неоднозначные Rex-блоки. Обязательный пункт 2.1a не закрыт. Это повтор области из [рецензии плана, раунд 4:11](/Users/esinev/svn/herdr-watch/plan/design-round-4-review.md:11).

2. **БЛОКИРУЮЩАЯ — ошибка сохранения оставляет память в состоянии успешной записи.**

   [SessionRecordStore.java:74](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecordStore.java:74): карты изменяются **до** `persist()`, а равная запись повторно не сохраняется.

   Сценарий: захват launchArgs обновляет единственную idle-запись, но диск заполнен. После освобождения места память уже содержит аргументы, захват больше не запрашивается, одинаковые кадры не повторяют запись. После рестарта аргументы потеряны. Аналогично повтор PATCH после первоначального 500 способен вернуть 200 без сохранения изменения. Нужен откат памяти либо явное состояние несохранённых изменений с повтором записи. Повтор области сохранности launchArgs из [раунда 1:17](/Users/esinev/svn/herdr-watch/plan/design-round-1-review.md:17).

3. **БЛОКИРУЮЩАЯ — теряется второе размещение разговора на одном хосте.**

   [SessionRecorder.java:68](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:68): `current` хранит один `Placement` на `SessionKey`; второй подтверждённый экземпляр отбрасывается.

   Сценарий: разговор открыт в p1 со статусом idle и p2 со статусом working. Если p1 первый, `/api/sessions` показывает одно idle-размещение; активность p2 не учитывается. Контракт нескольких размещений из [D1:79](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:79) невыполним уже на уровне регистратора. Нужна коллекция размещений по панелям внутри ключа разговора.

4. **БЛОКИРУЮЩАЯ — старый кадр записывается с новой привязкой хоста.**

   [SessionRecorder.java:54](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:54) подбирает текущий `HostDef` к событию, которое не содержит поколения источника. При этом [ServersResource.java:124](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/http/ServersResource.java:124) публикует новую конфигурацию раньше остановки старого источника.

   Сценарий: PUT меняет endpoint и явно подтверждает новое хранилище; задержавшийся кадр старого endpoint обрабатывается после изменения. Разговор старой машины сохраняется в новом store, а захват получает старый pane_id вместе с новым endpoint. `forgetHost` этого не предотвращает. Нужна проверяемая принадлежность кадра поколению источника. Повтор области endpoint из [раунда 2:11](/Users/esinev/svn/herdr-watch/plan/design-round-2-review.md:11).

5. **БОЕВАЯ — фоновый захват может закрепить флаги другого разговора.**

   [LaunchArgsCapture.java:67](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/LaunchArgsCapture.java:67) читает сохранённый pane_id, проверяя только имя программы; [строка 80](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/LaunchArgsCapture.java:80) сохраняет результат без проверки актуального размещения.

   Сценарий: после кадра с разговором A в той же панели запускается Claude B с другими флагами. Отложенный запрос сохраняет флаги B в A навсегда — повторного захвата уже нет. Нужна проверка актуальности наблюдения перед сохранением. Обязательный пересъём перед архивированием ограничит последствия, поэтому замечание боевое. Область уже разбиралась в [раунде 3:23](/Users/esinev/svn/herdr-watch/plan/design-round-3-review.md:23).

Повторы показывают пробел в критериях проверки плана: нужны сценарии потери структуры ответа, ошибки диска и задержанного события после перенастройки.

Snapshot-проекция не изменена; golden действительно получает [агента с session](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:65). Существующие поля SSE и `/api/servers` сохранены, `complete` скрыт. Новые сериализуемые типы и enum включены в [NativeReflectionConfig.java:31](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:31).

### Старое рядом

[SocketDuplex.java:90](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:90) по-прежнему вставляет удалённый socketPath в shell без кавычек. Путь уже использовался до раунда; исправление явно отложено до 3.2. Вердикт не меняет.

### Не проверено

- Живой прогон с 50 herdr-записями и четырьмя Rex-кандидатами: независимого протокола прогона не нашёл, рабочие источники не опрашивал. Отсутствие настоящего `~/.config/herdr-watch/sessions.json` подтвердил.
- Сериализация в работающем native-образе: проверена регистрация по исходникам.
- Сохранность транскриптов, фактическое закрытие и восстановление: соответствующие реализации относятся к последующим разделам.