Рекомендую отвязать разговор от хоста и рантайма, но заменить предложенный `machineKey` на область «машина + Unix-пользователь + хранилище сессий» и сохранить отдельную привязку живого терминала к endpoint.

**(а) Направление рекомендации — верно; полная замена D13 — частично.**

Один разговор не должен становиться двумя архивными записями только из-за перехода herdr → Rex. Сейчас D1 фактически использует host id как машину и прямо допускает дубли записей через алиасы: [design.md:69](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:69), [design.md:73](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:73). Вариант «оставить запись на хосте, добавить восстановление в другой» сохранит эту неоднозначность: кому принадлежит запись после восстановления и какую из двух обновлять.

Однако D13 решает ещё и другую задачу: защищает действие от перенастройки endpoint. Эту защиту убирать нельзя. Для restore можно выбрать другой endpoint той же области хранения; для archive нужно закрывать конкретный проверенный терминал через тот endpoint, где он наблюдается. Именно это требование закреплено в [design.md:106](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:106), а защита от перенастройки — в [design.md:198](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:198).

Поэтому нужны две сущности:

- идентичность разговора, независимая от транспорта;
- его живые размещения: host, endpoint, backend, pane/block и свежесть наблюдения.

Поле `backend` в записи тогда означает происхождение или последнее размещение, а адаптер для restore выбирается по **целевому** host. Нынешнюю спецификацию, связывающую действие с backend записи, тоже потребуется поправить: [spec.md:97](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/specs/session-archive/spec.md:97).

**(б) Формула `local` / нормализованный SSH target — неверна как идентичность общего назначения.**

Конкретные риски:

- **Разные SSH target одной машины дадут разные ключи.** Нормализация строки не устанавливает физическую идентичность. Нынешняя архитектура действительно подключается по `cfg.host()` с дополнительными SSH-опциями: [SshSource.java:58](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SshSource.java:58).
- **Одинаковый target не гарантирует прежнего пользователя или назначения.** Уже `sshExtraOpts` участвуют в выборе подключения; изменение внешнего SSH-конфига предложенный ключ также не отражает. Последнее — риск модели, конкретные SSH-конфиги я не проверял.
- **Одна физическая машина с разными Unix-пользователями — разные хранилища.** Это прямо отмечено в [CLAUDE.md:153](/Users/esinev/svn/herdr-watch/CLAUDE.md:153). Путь Claude начинается с `~/.claude`, то есть зависит от домашнего каталога пользователя: [design.md:20](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:20).
- **`local=true` описывает транспорт, а не владельца процесса за сокетом.** Код выбирает локальное соединение и допускает произвольный `socketPath`: [RexTransport.java:36](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexTransport.java:36), [RexTransport.java:49](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexTransport.java:49). Для ваших `local` и `m1` объединение обосновано предоставленной проверкой автора; универсальное правило из этого не следует.

До фиксации формата в разделе 2 я бы ввёл стабильный `sessionScopeId`: область совместимого хранилища сессий, привязанную к машине, пользователю и корню хранения. Для минимальной реализации — явная привязка endpoints к такой области; неизвестные SSH endpoints по умолчанию раздельные. Автоматическое объединение — только по проверенной идентичности, а не совпадению адресов. При смене подключения привязку нужно перепроверять.

Единый ключ записи, блокировки D10 и поиска дублей:

```text
(sessionScopeId, canonicalAgentKind, sessionRefKind, agentSessionId)
```

`agentKind` нельзя терять: он уже входит в естественный ключ D1, но отсутствует в D10: [design.md:42](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:42), [design.md:176](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:176). Нужна и канонизация видов: Rex сейчас берёт `effective_app/app`, например `claude-code`, тогда как herdr использует `claude`: [RexSnapshotMapper.java:70](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSnapshotMapper.java:70), [design.md:15](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:15).

При объединении записей также надо определить поведение нескольких живых размещений: закрытие одного не должно переводить разговор в `ARCHIVED`, если другое ещё существует.

**(в) `program_resume_records` — частично достаточен: источник кандидата на id, но сам по себе не доказательство текущей сессии.**

Принимаю предоставленную автором проверку существования метода и примера ответа. Сам получить `/llms.txt` через локальный сокет из песочницы не смог, поэтому семантику `chosen`, `trusted` и жизненный цикл records независимо не подтвердил.

Есть конкретный контрпример от установленного Claude: `claude --help` описывает `--fork-session` как создание **нового** session id при resume. Следовательно, извлечённый из команды `--resume A` идентификатор может обозначать исходный разговор, а текущим будет B. Это подтверждает различие между командой запуска и текущей идентичностью. В D2 перечислено удаление resume-флагов, но этот случай не разобран: [design.md:77](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:77).

Другие случаи, которые нужно проверить по контракту Rex, а не предполагать:

- удаляются ли records после завершения программы и обновляются ли при смене разговора внутри процесса;
- как сопоставлять несколько resume records со статусами программы и дочерними агентами;
- означает ли `trusted` достоверность **текущего id** или только доверие команде;
- гарантирует ли `chosen` единственный актуальный вариант;
- содержит ли команда все launch flags. Наблюдавшееся `["claude","--resume",id]` само по себе этого не доказывает.

Последний пункт влияет на D3: безусловный приоритет такой команды может отбросить сохранённые `launchArgs`: [design.md:83](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:83).

Практически я бы уже в разделе 2 добавил чтение records, строгий разбор argv и происхождение/степень подтверждения session ref. Но неподтверждённый id нельзя использовать как единственное основание для разрушительного archive или подтверждения успешного restore. Для проверки дублей неоднозначность должна означать «состояние неизвестно», а не «сессии нет».

Здесь есть проверенный пробел текущего чтения: запросы дополнительных данных идут только для блоков с `program_status`, а `await` превращает любую `RexCallException` в `null`: [RexSource.java:294](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:294), [RexSource.java:355](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/RexSource.java:355). При добавлении resume records нельзя считать такой частичный снимок доказательством отсутствия дубля.

Проверять нужно все отслеживаемые endpoints области, включая Rex, с явной проверкой полноты и свежести. Сейчас D6 требует свежий inspect только целевого herdr, а остальные проверяет по «currently showing»: [design.md:130](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:130). Это слабее заявленного D12 «unknown is not no».

Чтение Rex и его участие в проверке дублей нужны независимо от open/close. Заглушку 501 для действий следует сохранить согласно согласованному ограничению: [tasks.md:22](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/tasks.md:22).

**(г) Отсутствие дешёвой атомарной защиты в herdr 0.8.2 — верно; утверждение «чужое задеть нельзя» — неверно.**

Сам выполнил `herdr --version` и `herdr api schema --json`: установлен 0.8.2; `pane.close` принимает `PaneTarget` только с `pane_id`. Условия по session id, PID или поколению процесса нет. `pane.input.set` настраивает правый клик, а `pane.release_agent` не является условным закрытием.

Поэтому повторный inspect или сверка процесса сокращают некоторые риски, но оставляют последнее окно. В той же панели уже может работать другая программа. Бэкап архивируемого разговора эту программу не защищает. Категорическая гарантия в [design.md:113](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/design.md:113) и [journal.md:48](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/journal.md:48) должна быть исправлена.

Я бы принял это как явно согласованный остаточный риск первой версии: свежая проверка непосредственно перед close, закрытие только проверенной панели, точное описание возможного ущерба. Если требуется гарантия «никогда не закрыть заменивший агент процесс», нужен условный метод на стороне herdr. Ещё один клиентский запрос её не даст. Причём «одно окно запроса» не задаёт верхнюю границу времени гонки.

Подтверждённые дефекты плана: смешение host и машины в D1, несогласованные ключи D1/D10, недостаточная проверка остальных endpoints в D6 и ложная гарантия D4/журнала. Утверждение «Rex не отдаёт id» устарело относительно предоставленной проверки автора, но надёжность извлечённого id ещё требует проверки. Незавершённая работа — модель области хранения, чтение resume records и учёт полноты наблюдений. Заглушка Rex 501 — сознательное решение; принятие остаточной гонки пока остаётся несогласованным, что отражено в [journal.md:69](/Users/esinev/svn/herdr-watch/openspec/changes/add-session-archive/journal.md:69).

Файлы не менял.