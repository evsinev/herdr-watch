идти можно

1. **БОЕВАЯ — `verify` ломается в checkout с пробелом в пути.**

   В [pom.xml:149](/Users/esinev/svn/herdr-watch/backend/pom.xml:149) абсолютный `user.home` передаётся через `quarkus.test.arg-line`. Проверил реализацию Quarkus 3.15.1: строка разбивается по `\\s+`, кавычки проблему не решают.

   Сценарий: репозиторий лежит в `/tmp/herdr watch`. JVM получает отдельный аргумент `watch/backend/target/it-home` и завершается с `Could not find or load main class` до запуска IT. Разбиение и ошибку JVM воспроизвёл отдельно. Подойдёт относительный `-Duser.home=target/it-home`.

   Это повтор области изоляции тестов из [раунда 1:3](/Users/esinev/svn/herdr-watch/review/round-1.md:3): в критериях проверки окружения отсутствует путь с пробелами. Текущий CI этим не затронут.

Исправления первого раунда подтверждены по коду:

- [StatuslineSourceModeTest:43](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/usage/StatuslineSourceModeTest.java:43) создаёт собственную фикстуру и задаёт её путь; [предусловия:76](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/usage/StatuslineSourceModeTest.java:76) исключают прежний ложноположительный результат. Запрет публикации восстановлен, diff `ClaudeUsageReader` пуст.
- [App.test.tsx:32](/Users/esinev/svn/herdr-watch/frontend/src/App.test.tsx:32) теперь проверяет содержимое Monitor, Settings и Compact. Замена обычных маршрутов на `null` нарушает утверждения.
- [SpaRoutingIT:20](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SpaRoutingIT.java:20) проверяет ответы собранного приложения. Доступные отчёты дают **149 unit + 12 IT**, без ошибок; [лог:1](/Users/esinev/svn/herdr-watch/backend/target/quarkus.log:1) подтверждает изолированный home, отключённый local и порт 55416.

Конфликтов с конфигурацией CI/native не нашёл: [CI запускает verify:49](/Users/esinev/svn/herdr-watch/.github/workflows/ci.yml:49), Failsafe привязан к нужным фазам. [Native-релиз:90](/Users/esinev/svn/herdr-watch/.github/workflows/release.yml:90) использует `package -Dnative -DskipTests` и до Failsafe не доходит; native launcher поддерживает заданные аргументы и случайный порт. Новых backend DTO, runtime-зависимостей и изменений SSE/Snapshot API/servers в diff нет.

### Старое рядом

[SocketDuplex:90](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:90) по-прежнему вставляет `socketPath` в удалённую shell-команду: `;` позволяет добавить команду. Поведение предшествует раунду; обязательная проверка действительно записана в [шаге 3.2:21](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:21). Вердикт не меняет.

### Не проверено

- Исторические мутационные прогоны, Vitest 30/30 и typecheck автора: сохранённых протоколов не нашёл; чувствительность исправленных тестов оценена по коду.
- Браузерные back/forward и настоящий Fullscreen API: записи прогона нет.
- Живые herdr/Rex, archive/restore, сохранность транскриптов и будущие native DTO: реализации соответствующих разделов ещё нет.