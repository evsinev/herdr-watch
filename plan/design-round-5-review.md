начинать можно

Блокирующих находок не обнаружил. Два замечания исправляются внутри отдельных шагов, без изменения контрактов или схемы хранения.

1. **В РЕВЬЮ ШАГА 3.2 — пример SSH-команды пропускает `sshExtraOpts`.**

   В [D4](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:114) приведено `ssh <SshSource.sshBaseOpts()> <host> …`, тогда как источник добавляет ещё [настроенные SSH-опции](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SshSource.java:62).

   Сценарий: источник подключается с `-p 2222` или `-l agent`, а адаптер по приведённому примеру использует стандартный порт или другого пользователя. Restore проверит и откроет терминал в другом окружении.

   Нужно использовать общий построитель SSH-подключения и проверить сохранение дополнительных опций. Контракт «действовать через тот же endpoint» уже задан правильно; неполон пример реализации. **Повтор области идентичности endpoint из раундов 1–2 и 4:** это оставшийся разрыв между контрактом и способом его исполнения.

2. **В РЕВЬЮ ШАГА 1.4 — существующий SPA-тест проходит без работающего fallback.**

   [D7](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:161) обещает проверку уже настроенного fallback. Однако тест с названием `quinoaServesIndexHtmlForClientRoutes` только [читает значение конфигурации](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SpaRoutingTest.java:21).

   Сценарий: frontend не попал в артефакт либо обработчик `/sessions` возвращает 404; тест остаётся зелёным. Комментарий переносит настоящую проверку на собранный jar, но сама проверка в репозитории не найдена.

   Критерий завершения шага должен включать HTTP-запрос к собранному приложению: `/sessions` возвращает frontend HTML с 200, неизвестный `/api/*` — 404. Проверки настройки недостаточно.

Утверждения о текущей архитектуре подтверждаются: [Quinoa и SPA-настройка](/Users/esinev/svn/herdr-watch/backend/src/main/resources/application.yaml:28), [атомарный HostStore](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/HostStore.java:139), [выбор источников](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SourceManager.java:75), [публикация FrameApplied](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/Registry.java:80), [AgentInfo без session id](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/model/Model.java:27). Router уже [добавлен](/Users/esinev/svn/herdr-watch/frontend/src/main.tsx:21), что согласуется с оговоркой об исходном срезе Context.

Android действительно читает [SSE](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/StreamWorker.kt:126) и [выбирает известные поля](/Users/esinev/svn/herdr-watch-android/app/src/main/kotlin/com/payneteasy/herdrwatch/android/Model.kt:89). Snapshot использует [отдельную проекцию](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/snapshot/SnapshotProjection.java:92) и [golden-проверки](/Users/esinev/svn/herdr-watch/backend/src/test/java/com/payneteasy/herdrwatch/SnapshotResourceTest.java:117). Требование native-регистрации подтверждается [NativeReflectionConfig](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/NativeReflectionConfig.java:20).

### Вопросы

Новых решений пользовательского уровня не выявил. Решения о session store, бэкапе, маршрутах и транспорте обоснованны. Принятая пользователем гонка закрытия описана честно; повторно её не поднимаю.

### Не проверено

- Живые ответы и действия Mac/NUC/Rex, продолжение разговора, поведение последней панели и терминального ввода: рабочие сессии не затрагивал. Независимо проверены локальная версия herdr **0.8.2**, схема и справка CLI.
- Реальные пути, размеры и полнота транскриптов, настройки cleanup, потеря флагов при resume: остаются проверкой автора.
- Клиент herdr-glance: соседний репозиторий не найден. Внешний контракт Rex, установленный `hc` и утверждения об ограничениях SQLite/H2 независимо не проверены.
- Сборки, тесты, native runtime и совместимость будущих DTO/API: не запускались; реализация архивирования ещё отсутствует.
- Раунд 5 пустой; сопоставлены рецензии раундов 1–4.