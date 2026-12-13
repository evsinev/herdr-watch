начинать нельзя

1. **БЛОКИРУЮЩАЯ — D11 пропускает инъекцию через терминальный ввод.**

   [D3](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:100) вводит argv в shell панели, но [D11](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:189) защищает только синтаксис shell. Сценарий: аргумент содержит Ctrl-U, команду и CR; shell без bracketed paste стирает уже введённые кавычки и исполняет команду.

   В собственном изолированном PTY с bash воспроизвёл выполнение безвредного `printf` из такого аргумента. Живые панели не затрагивал. Проверка через `sh -c` из D11 этот дефект пропускает.

   До реализации нужно определить безопасное кодирование данных для терминального ввода либо ограничения допустимых символов и проверить именно этот путь. Это граница доверия. **Повтор области инъекций из раунда 1, п. 5, с новым приёмником — терминальным редактором строки.**

2. **В РЕВЬЮ ШАГА 2.1a — полнота кадра не охватывает отсутствующие списки.**

   [D12](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:198) описывает неполноту через ошибки отдельных вызовов. Между тем [SocketSource:219](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketSource.java:219) допускает CONNECTED без `agents`, а [RexSource:278](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:278) превращает отсутствующий `sessions` в пустой список.

   Сценарий: такой кадр приходит от второго хоста хранилища; inspect целевого хоста успешен, и restore запускает дубликат разговора. Закрепить обязательную проверку структуры всех списков до признания кадра полным. **Повтор области «неизвестно ≠ отсутствует» из первого раунда.**

3. **В РЕВЬЮ ШАГА 4.1 — сохранённый `--fork-session` меняет разговор при restore.**

   [D2](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:83) удаляет resume-флаги, сохраняя `--fork-session`. Сценарий: исходный запуск `claude --resume A --fork-session` создал подтверждённый разговор B; restore строит `claude --fork-session --resume B`, получает новый C и завершается таймаутом ожидания B.

   Семантика подтверждается локальным `claude --help` и уже признана в Context. Resolver должен исключать флаги, меняющие идентичность разговора, включая пользовательский PATCH аргументов. **Повтор области launchArgs из раундов 1 и 3; конкретный флаг также отмечался в [предыдущем разборе](/Users/esinev/svn/herdr-watch/review/ask-machine-binding.md:41).**

4. **В РЕВЬЮ ШАГА 4.4 — подтверждается привязка только целевого хоста.**

   [D6](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:137) требует confirmed binding только у target. Сценарий: второй хост перенастроили на другую машину; он CONNECTED и показывает пустой список, но его binding ещё unconfirmed. Старый endpoint продолжает выполнять разговор, а restore через target разрешён.

   Неподтверждённая привязка любого участвующего хоста должна означать неизвестность для проверки дублей. Исправление использует уже предусмотренное состояние binding. **Повтор области endpoint из раундов 1–2, теперь при проверке нескольких хостов.**

5. **БОЕВАЯ — описание исходного состояния маршрутизации уже устарело.**

   [Context:9](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:9) утверждает отсутствие router. Во время проверки рабочее дерево изменилось: теперь есть [BrowserRouter](/Users/esinev/svn/herdr-watch/frontend/src/main.tsx:21), [Routes](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:55) и [NavLink](/Users/esinev/svn/herdr-watch/frontend/src/components/Header.tsx:39), а задачи 1.1–1.2 остаются неотмеченными. Следующий исполнитель может повторно переделать уже добавленную навигацию. Пометить Context как исходный срез и обновить фактический прогресс.

Остальные ключевые заявления о коде подтверждаются: [SPA fallback](/Users/esinev/svn/herdr-watch/backend/src/main/resources/application.yaml:31), [атомарный HostStore](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/HostStore.java:139), [выбор источников](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SourceManager.java:75), [FrameApplied](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:80), [AgentInfo без session id](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/model/Model.java:27), [UI-зависимости](/Users/esinev/svn/herdr-watch/frontend/package.json:14).

Android действительно использует [SSE](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/StreamWorker.kt:126) и [выбирает известные поля](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/Model.kt:89). Snapshot имеет [отдельную проекцию](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/snapshot/SnapshotProjection.java:92) и [golden-проверки](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:117). Необходимость регистрации новых native-типов подтверждается [NativeReflectionConfig](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:20).

### Вопросы

Новых решений пользовательского уровня не выявил. Решения о хранилищах, бэкапе и маршрутах обоснованны. Принятая остаточная гонка закрытия описана явно; находка 1 касается другой границы доверия.

### Не проверено

- Живые ответы Mac/NUC/Rex, закрытие, готовность запуска и продолжение разговора: рабочие терминалы не использовал. Независимо проверены локальная версия herdr 0.8.2, схема и справка CLI.
- Реальные пути, размеры, полнота транскриптов и настройки cleanup: это остаётся проверкой автора; репозиторий их не доказывает.
- Внешний контракт Rex, наличие `hc`, ограничения SQLite/H2 и клиент herdr-glance: независимую внешнюю проверку не проводил; соседний репозиторий glance не найден.
- Сборки, тесты, native runtime и будущая аддитивность `/api/servers`: реализации архивирования ещё нет, песочница read-only.
- Пустая рецензия раунда 4; сопоставлены раунды 1–3.