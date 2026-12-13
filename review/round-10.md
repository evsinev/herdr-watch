идти можно

1. **БОЕВАЯ — журнал завышает результат мутации Restore.**

   В [journal.md:217](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/journal.md:217) заявлено, что удаление эффекта роняет оба теста. Независимая мутация в памяти дала **1 failed, 1 passed**.

   При переходе хоста в UNREACHABLE [второй тест:28](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/RestoreDialog.test.tsx:28) проходит даже с оставшимся выбранным недоступным radio: кнопку блокирует `chosen`, само radio — `disabledReason`. Сброс выбора тест не подтверждает. Добавить проверку `not.toBeChecked()` и уточнить журнал. Текущая реализация исправна; это повтор области недостаточных критериев из раундов 6/8/9.

Остальные заявленные исправления подтверждены: **55/55**, typecheck; мутации previewReady, unknown и пустой строки роняют соответствующие тесты. Мутация только `chosen` проходит, как автор и указал.

README сверен с кодом и спеками: архив/восстановление, бэкап, настройки, матрица адаптеров, эндпоинты и маршруты — существенных расхождений не нашёл. Обязательные проверки подтверждены: [экранирование CLI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223), [socketPath](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:103), [агент без session ref](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:321), [отсечение старого источника](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [свежесть](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24).

### Старое рядом

- [SessionsView.tsx:109](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/SessionsView.tsx:109): серверы перечитываются при открытии/закрытии Restore, без обновления во время открытого диалога. Если хост отключится после загрузки списка, кнопка останется доступной до серверного отказа. Пересчёт выбора исправлен, доставка обновлений осталась прежней. Область раунда 9.
- [Registry.java:99](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:99): старый источник по-прежнему может обновить монитор; действия защищены проверкой свежести. Уже отмечалось в раундах 8/9.

### Не проверено

- Реальный браузерный цикл и системный clipboard: выполнены компонентные тесты в jsdom.
- Независимая сверка живой схемы herdr и фактическая безопасность авторских живых прогонов: команды на машинах не выполнял. [Протокол:7](/Users/esinev/svn/herdr-watch/review/live-5-local.txt:7) содержит идентификаторы тестовой сессии, но не проверки перед каждым действием и уборкой.