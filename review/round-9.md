идти нельзя

1. **БЛОКИРУЮЩАЯ — архив можно подтвердить без предпросмотра.**

   В [SessionDialogs.tsx:128](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionDialogs.tsx:128) подтверждение блокирует только `busy`. Воспроизведено с незавершённым GET preview: кнопка доступна, POST archive уходит. При ошибке preview происходит то же самое. Пользователь может закрыть панель, содержимого которой не видел; исчезает предусмотренная [защита от ложного idle](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:224).

   Нужно дождаться успешного предпросмотра. [Тест:100](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionsView.test.tsx:100) проверяет только успешный ответ. Это повтор области недостаточных критериев проверки из раундов 6/8.

2. **БОЕВАЯ — выбор Restore не согласован с обновлением хостов.**

   [SessionDialogs.tsx:145](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionDialogs.tsx:145): выбор пересчитывается только при смене сессии. Воспроизведено: если список серверов приходит после открытия диалога, доступный последний хост остаётся невыбранным. Обратный случай: выбранный хост становится UNREACHABLE, радио выключается, но [подтверждение:224](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionDialogs.tsx:224) остаётся доступным. POST получает отказ сервера. Нужны пересчёт выбора и проверка доступности выбранной цели перед отправкой.

3. **БОЕВАЯ — неизвестный статус разрешает Archive в интерфейсе.**

   [sessions.ts:243](/Users/esinev/svn/herdr-watch/frontend/src/lib/sessions.ts:243) исключает только `working` и `blocked`. Для подтверждённого свежего размещения со статусом `unknown` функция возвращает разрешение — воспроизведено. Кнопка активна без объяснения, затем [сервер отвечает 409](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:145). Разрешать нужно только `idle`/`done`. Повтор области «неизвестно ≠ разрешено» из предыдущих рецензий плана — пробел критериев UI.

4. **БОЕВАЯ — второе размещение исчезает из Machine и списка фильтра.**

   [SessionsView.tsx:123](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionsView.tsx:123) собирает варианты через [machineOf:166](/Users/esinev/svn/herdr-watch/frontend/src/lib/sessions.ts:166), который берёт только первое размещение. Сценарий: разговор открыт через хосты `a` и `b`, других записей у `b` нет. Таблица показывает только `a`; выбрать `b` в фильтре невозможно, хотя фильтрация по URL его поддерживает. Нужно учитывать все размещения. Повтор области нескольких размещений из раундов 3/4: критерии не доведены до отображения.

5. **БОЕВАЯ — пустая строка сортируется первой.**

   [sessions.ts:213](/Users/esinev/svn/herdr-watch/frontend/src/lib/sessions.ts:213) отправляет в конец только `null`. Воспроизведено: при `branch:asc` значения `""`, `"main"`, `null` остаются именно в таком порядке. Заявленное правило пустых значений нарушено; [тест:77](/Users/esinev/svn/herdr-watch/frontend/src/lib/sessions.test.ts:77) проверяет только отсутствующие даты.

Обязательные проверки 3.2/4.4 подтверждены: [экранирование SSH](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:103), [отказ при агенте без ссылки](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:321), [отсечение старой конфигурации](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). В изолированной проверке хука получены интервалы 5000 → 1000 → 5000 мс.

### Старое рядом

[Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99) продолжает публиковать кадры старого источника в монитор; действия защищены проверкой свежести. Уже отмечалось в раунде 8, вердикт не меняет.

### Не проверено

- Реальный браузерный цикл и системный clipboard: проверял компоненты в jsdom; [live-протокол:3](/Users/esinev/svn/herdr-watch/review/live-5-local.txt:3) содержит только API-прогон.
- Фактические мутации replace/savePrefs: есть [заявление журнала:207](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/journal.md:207), отдельных результатов нет. Чувствительность соответствующих assertions подтверждается исходниками тестов.
- Независимая сверка живой схемы herdr и отсутствие воздействия на чужие сессии: живые команды не выполнял. Протокол показывает исходные id, но не сверку перед каждым восстановлением и уборкой.