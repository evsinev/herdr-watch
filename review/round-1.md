идти нельзя

1. **БЛОКИРУЮЩАЯ — изоляция home скрыла зависимость существующего теста от реального файла.**

   Новая [настройка user.home](/Users/esinev/svn/herdr-watch/backend/pom.xml:125) направляет чтение в пустой каталог, но [StatuslineSourceModeTest](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/usage/StatuslineSourceModeTest.java:45) по-прежнему рассчитывает на файл оператора и не создаёт фикстуру.

   Сценарий: убрать запрет публикации в [ClaudeUsageReader.tick](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/usage/ClaudeUsageReader.java:96). Тест останется зелёным: отсутствующий файл даёт NOT_CONFIGURED, а Registry сохраняет NONE. Возврат ошибочной публикации push при `source=pull` больше не обнаруживается. Сам тест старый; именно новая изоляция убрала его предусловие на машине автора. Нужна валидная фикстура в изолированном каталоге и проверка, что без запрета тест падает.

2. **БОЕВАЯ — тесты маршрутов допускают пустые Monitor, Compact и Settings.**

   [Проверка Settings](/Users/esinev/svn/herdr-watch/frontend/src/App.test.tsx:57) утверждает только смену URL и активную вкладку; [проверка выхода из киоска](/Users/esinev/svn/herdr-watch/frontend/src/App.test.tsx:70) — только URL и наличие навигации.

   Сценарий: заменить содержимое обычных маршрутов `/monitor`, `/compact`, `/settings` на `null`, сохранив киоск. Все семь тестов останутся зелёными, пользователь получит пустые экраны. Добавить утверждения о содержимом каждого представления. Чувствительность здесь оценена по коду, без мутационного прогона.

Оба пункта повторяют область «зелёная проверка без проверяемого поведения», уже поднятую в [рецензии плана, раунд 5](/Users/esinev/svn/herdr-watch/plan/design-round-5-review.md:13): это пробел критериев проверки. Само замечание о SPA учтено появившимся во время ревью [SpaRoutingIT](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SpaRoutingIT.java:20).

В реализации маршрутов регрессий не нашёл: [киоск получает forceFull](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:69), [Esc ведёт в Compact](/Users/esinev/svn/herdr-watch/frontend/src/App.tsx:45), параметры существующих экранов сохранены. Typecheck прошёл.

### Старое рядом

[SocketDuplex](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:90) вставляет удалённый `socketPath` в shell-команду без экранирования: значение с `;` может исполнить дополнительную команду через SSH. Поведение существовало до раунда, вердикт не меняет.

### Не проверено

- Браузерный прогон автора, back/forward и реальный Fullscreen API: независимого воспроизведения и записи прогона нет.
- Успешный запуск нового SpaRoutingIT после последней правки порта: доступный отчёт относится к предыдущей конфигурации.
- Гонки закрытия, archive/restore, сохранность транскриптов и новые native DTO: реализации разделов 2–5 ещё нет. Живую схему herdr и ответы машин независимо не сверял.