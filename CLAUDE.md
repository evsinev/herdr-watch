# CLAUDE.md

Guidance for AI agents working in this repo. Keep it accurate — update it when the
architecture or commands change. See `README.md` for user-facing docs and
`handoff/CLAUDE_CODE_INSTRUCTIONS.md` for the original spec (verified herdr schemas, colors).

## What this is

**herdr-watch** — a read-only dashboard that aggregates the live state of several
`herdr` servers (a terminal multiplexer for AI coding agents) into one monitor:
the local machine plus remote hosts over SSH. Ships as **one Quarkus app** — the
backend serves both the REST/SSE API and the built React frontend (via Quinoa) on
**:8080**.

## Architecture

```
LocalSource (bash -lc, no ssh) ─┐
SshSource   (1 ssh conn/host) ──┤
SocketSource (herdr unix sock) ─┤
RexSource   (Rex WebSocket API)─┼─► Registry (in-memory, Mutiny broadcast) ─► SSE /api/stream ─► React UI
                                 └►                                            REST /api/servers (CRUD, hot-reconnect)
                                     Registry fires CDI FrameApplied ─► TelegramNotifier (blocked/done → Telegram)

herdr-watch-statusline (Rust; IS the Claude Code statusLine command)
   stdin payload ─► rendered line ─► terminal
              └──► ~/.config/herdr-watch/claude-usage.json ─► ClaudeUsageReader (mtime poll)
                                                                              └─► Registry (claude_usage)
Claude Code credential (read-only) ─► ClaudeUsagePullReader ─► api.anthropic.com/api/oauth/usage
                                       (optional, off by default) └─► Registry (claude_usage)
```

- **Sources** (`backend/.../source/`): `Source` interface + `AbstractHerdrSource`
  (the shared frame loop / parsing / health / clean stop, one long-lived process per
  host on a virtual thread). Two impls differ only in how the process is launched:
  `SshSource` (`ssh …`) and `LocalSource` (`bash -lc …`, current user, no ssh).
  `SourceManager` starts/stops/restarts one per host (hot (re)connect).
  `dataSource` picks the impl: `COMMAND` → Local/Ssh, `SOCKET` → `SocketSource` (herdr socket
  API), `REX` → `RexSource` — the **Rex** terminal, not herdr: one persistent WebSocket
  (`/api/control`, `rex.control.v1`, API rev 31) on Rex's unix socket (`RexTransport`: local
  UDS or `ssh … socat`), hand-rolled `WebSocketClient` (JDK's only does TCP). Subscribes with
  `session.attach_all(event_scope=all)`; relevant events only trigger a throttled re-snapshot
  (`session.list` → `session.view` → terminal `program_status`, then `title`/`process` for
  agents). `RexSnapshotMapper`: session→workspace, window→tab, block→pane, block with an
  OSC 7501 record→agent; ids shortened to `s-/w-/t-<uuid tail>`. `rexGrouping=AGENT` instead
  makes one workspace per agent (label = its terminal title, row title = status `msg`).
  `rexStatusEmoji` (off by default) — the app's **only write anywhere**: `RexWindowLabels`
  prefixes Rex window labels with the agent status emoji (`session.set_window_label`) and
  restores them when the source stops.
- **Session records** (`sessions/`; specs `openspec/specs/{session-archive,sessions-screen,ui-routing}`): sources attach a
  `SessionRef` to `AgentInfo` (herdr `agent_session` → `confirmed`; Rex
  `program_resume_records`: reported by the program itself (no `source`, Claude Code does this) →
  `confirmed`, built by Rex (`source: detected`) → `candidate`; `--fork-session` ignored). `SessionRecorder` observes
  `FrameApplied` and keeps **one record per conversation per session store**
  (`HostDef.effectiveSessionStore()`: `local` for local hosts, `host:<id>` for remote ones unless
  named) in `~/.config/herdr-watch/sessions.json` (`SessionRecordStore`, atomic, written only on
  change), plus live placements in memory. A host re-pointed in Settings has an unconfirmed store
  binding (`sessionStoreEndpoint`) and records nothing until confirmed. `LaunchArgsCapture` reads
  `pane.process_info` through `HerdrControl` (same transport as the host's source) and strips the
  conversation-choosing flags. `HostState.complete` (internal) — a frame with a missing list or a
  failed per-agent call is "unknown", never "empty". REST: `SessionsResource` (`/api/sessions`). Actions on a machine go through `adapters/` (`AgentBackend`, shared `CloseContract`):
  `HerdrTuiBackend` closes only the verified pane and opens a workspace + typed resume line;
  `RexBackend` uses the host's existing Rex connection (`SourceManager.rexSource` → `RexSource.rpc`,
  never the `rex` CLI), closes only the agent's block and restores into a new Rex session whose
  terminal runs the argv directly (`options.command`, no shell line); launch flags come from the
  restart command Claude reports. A Rex session without windows has neither `windows` nor
  `active_window_id` — that is empty, not incomplete; live
  check `HerdrTuiBackendLiveTest` runs only with `-Dherdr.live=true` and touches only its own
  `hw-test-…` workspaces. `SessionActions` runs archive (checks → current process flags → transcript
  backup → persist `ARCHIVING` → close under contract → `ARCHIVED`) and restore (every store host
  confirmed + fresh + complete, no live agent of that kind without a session ref, fresh `listAgents`
  of the target → resume argv from `herdr-watch.sessions.resume` templates → cwd and transcript on
  the machine (`MachineFiles`, `TranscriptBackups`) → `RESTORING` → open → wait for a confirmed
  placement → `ACTIVE`/`FAILED`), one action per conversation (lock by `SessionKey`); unknown host
  state is always 503, `force` skips only the agent-status check.
- **Registry** — single source of truth (in-memory `ConcurrentHashMap` + Mutiny
  `BroadcastProcessor`); emits `snapshot` / `host_update` / `host_remove`. For the
  quota it keeps the latest reading **per source** and publishes the most recently
  *observed* one — not «pull wins»: pull polls on an interval, so a statusline
  reading can legitimately be newer. Also fires
  a CDI `FrameApplied` event per CONNECTED frame → `TelegramNotifier` diffs agent
  statuses and notifies on transition to `blocked`/`done`.
- **Claude quota** (`usage/`): two sources, one snapshot. **push** —
  `ClaudeUsageReader` (`@Scheduled` mtime poll of the state file; parses only when
  mtime changed). **pull** (`usage/pull/`, optional, `source: push|pull|auto`,
  default `push`) — `ClaudeUsagePullReader` polls `GET /api/oauth/usage` with the
  credential Claude Code already holds (`CredentialSource` chain: keychain → file),
  `PollPolicy` decides when the next attempt is allowed, `UsageResponseMapper`
  normalises the body. Both feed `Registry.updateClaudeUsage` →
  `claude_usage` SSE event. `ClaudeUsage` is the internal model (nullable windows,
  `NOT_CONFIGURED`/`OK`/`STALE`); `UsageSeverity` holds the 70/90 % bands shared with
  the UI and with `severityCode` in the Snapshot API. The file is written by
  **`statusline-rust/`** — `herdr-watch-statusline`, the binary the operator configures
  *as* their `statusLine` command: it renders the line and records the quota from the
  same payload. It must never fail visibly (any failure still leaves a line on stdout,
  exit is always 0, stderr is always empty) and it reads nothing but stdin — no network,
  no credential, no subprocess.
- **HTTP** (`http/`): `StreamResource` (SSE; `onOverflow().drop()` so slow clients
  don't crash the broadcast), `ServersResource` (GET enriched config+health, POST/PUT/
  DELETE with field-level validation), `ClaudeUsageResource` (`GET /api/claude-usage`),
  `SnapshotResource` (Snapshot API v1, incl. `GET /api/v1/snapshot/usage`).
- **Config/persistence**: `HostsConfig` (`@ConfigMapping`, bootstrap hosts from
  `application.yaml`) merged with a writable state file `~/.config/herdr-watch/hosts.json`
  by `HostStore` (state wins; tombstones for removed bootstrap hosts). `TelegramConfig`
  (env-driven). `NativeReflectionConfig` registers records for Jackson in native.
- **Frontend** (`frontend/src/`): Vite + React + TS + Tailwind + shadcn/ui (Radix).
  One `EventSource("/api/stream")` (`hooks/useSse.ts`) drives Monitor & Compact;
  Settings uses REST. Every screen is a URL route (React Router, `App.tsx`):
  `/` and `/agents` → `/monitor`, `/compact`, `/compact/full` (kiosk: no header — keep it),
  `/settings`, `/sessions`; Quinoa's SPA routing serves `index.html` for them.
  Views: `components/{monitor,compact,settings,sessions}/`, shared `Header` (`NavLink`s). Derivations/tokens in `lib/{types,theme,sort,api,prefs}.ts`.

## Commands (run from `backend/` unless noted)

- Dev (Quarkus + Vite HMR, all on :8080): `./mvnw quarkus:dev`
- Fast-jar: `./mvnw package` → `target/quarkus-app/quarkus-run.jar`
- Fat-jar: `./mvnw package -Puber` → `target/herdr-watch-*-runner.jar`
- Native (macOS, GraalVM **for JDK 21**): `JAVA_HOME=$GRAALVM GRAALVM_HOME=$GRAALVM ./mvnw package -Dnative`
- Frontend only: `cd frontend && npm run build` (tsc + vite) / `npm run typecheck`
- Status line (from repo root): `cargo test --manifest-path statusline-rust/Cargo.toml`,
  `cargo fmt --check --manifest-path statusline-rust/Cargo.toml`,
  `cargo clippy --manifest-path statusline-rust/Cargo.toml --all-targets -- -D warnings`.
  Install: `cargo install --path statusline-rust`. All three checks run in CI as a
  separate job, so a Rust failure cannot block `./mvnw verify`.

**Always use `./mvnw`** — system Maven is 3.8.5, `quarkus:dev` needs ≥ 3.8.6 (wrapper is 3.9.9).
**Run only ONE server on :8080** at a time (dev / fast-jar / fat-jar / native).

## Conventions & invariants

- Keep the **Source abstraction** and **one connection per host** model. New source
  types slot in behind `Source`/`AbstractHerdrSource`.
- Frontend is driven **only by SSE + REST** — never hardcode fleet data.
- Status colors, priorities, and the `hex(color, alpha)` / `badgeStyle` helpers live
  in `frontend/src/lib/theme.ts` — single source; reuse them, don't duplicate hexes.
- `herdr` here (0.7.4) **emits JSON without `--json`** — the remote frame command must
  NOT pass `--json`.
- herdr-core (`HERDR_CORE`): never shell out to `hc` — JSON-RPC 2.0 lines on its socket (schema:
  `rpc.discover`); after `events.subscribe` that connection carries only notifications, so requests go
  on their own connections. `file.read` needs absolute paths (local core: our `user.home`; remote:
  `machine.exec printenv HOME`). Claude's session id is matched by the foreground pid **and** cwd.
- Rex: never shell out to `rex` — the protocol contract is the server's own `GET /llms.txt`
  and `rex api describe <method> --json`. Rex keeps the connection open (unlike herdr) and
  runs requests concurrently — match responses by `id`. Agent cwd comes from the terminal's
  `process` (foreground cwd), not `pwd`: only shells report OSC 7. A remote Rex host has no
  default socket path (depends on its server mode) — `socketPath` is required.
- Rex sidebar shows a window's **own** label, but for a **default** label (`Window 89abcdef`)
  it shows the terminal title instead (verified, Rex 1.0.1). So status emoji on a default-label
  window must be `<emoji> <agent title>` and restore to `""` — prefixing `Window 89abcdef`
  would replace the title in the sidebar. Restore runs in `stop()` **before** `running=false`:
  the worker thread reads the responses.
- Claude quota **only advances while a Claude Code session is running**. With no session
  open the newest reading just ages — model that as `STALE` with a visible `capturedAt`,
  never as 0 %.
- Статус-строка перезаписывает state-файл **только когда цифры изменились**, так что
  `capturedAt` означает «когда показания сдвинулись», не «когда команду вызвали». Не
  «чинить» это: с `statusLine.refreshInterval` команду зовут по таймеру без API-вызова, и
  штамповка времени на каждый запуск выдавала бы старые цифры за свежие — индикатор
  устаревания умирает. Не двигается и **mtime**: по нему читатель решает, перечитывать ли.
- Округление процентов асимметрично намеренно: **в запись — half-up** (Java-читатель
  переокругляет через `Percents.toWhole`), **в строку — half-even** (байтовое совпадение
  с питоновским рендерером, который бинарник заменил). См. `statusline-rust/src/round.rs`.
- State-файл делят сессии Claude Code **разных версий**, и отставшая портит запись.
  Показание принимается, только если в нём есть пригодное `five_hour` И оно не
  откатывается назад: окно с `resets_at` раньше записанного (уже сброшенное) и падение процента внутри
  ОДНОГО окна отвергаются. Опора — свойства данных, а не версии клиента: утилизация внутри
  окна не убывает, время сброса движется только вперёд. An absent window is `null`/omitted, never zero. The Snapshot API forbids
  `null` (§3.4), so `SnapshotProjection.projectUsage` omits absent windows from the array.
- Session data from a machine (session id, cwd, flags) is untrusted for **every** receiver:
  shell (only via `Shell.quote`/`join`), file paths (ids must match `SessionRefs.ID`; local file
  names come from record UUIDs), and the terminal line editor (no C0/C1/DEL — `LaunchArgs.hasControlChars`).
- Secrets (Telegram token/chat id) come from **env only** (`TELEGRAM_*`), never the
  state file or UI.
- The pull source reads the Claude Code credential and **never** writes, refreshes or
  deletes it. Two traps worth never repeating:
  **(1)** the keychain service `Claude Code-credentials` holds **several** items —
  select by evidence (unexpired `expiresAt`, `user:profile` in `scopes`), never by
  store ordering; looking up by service alone returns the expired one and produced a
  wrong conclusion that stood for a whole change cycle. `expiresAt` is in
  **milliseconds**.
  **(2)** the backoff cap **must exceed the endpoint's penalty window** (~1300 s
  observed) — a comfortable-looking 5 m cap means the source retries inside the
  penalty forever and never recovers.
- `impersonate-claude-cli` **fails closed**: with `source: pull|auto` and the flag
  `false` the pull source does not start and issues no request. Never «just send our
  own User-Agent» — that lands in a much stricter rate-limit bucket.
- `source` decides what is **published**, not only who polls: under `source: pull`
  the statusline reader stays silent (spec: a recorded statusline reading is not
  published when only the account API is selected).
- Native: any type serialized via a hand-rolled `ObjectMapper` or reachable only via
  `Object` (e.g. `StreamEvent.data`) must be added to `NativeReflectionConfig`
  (`@RegisterForReflection`). Use GraalVM for JDK 21 (matches Quarkus 3.15).

## Gotchas

- Backend tests run with `user.home=target/test-home` (surefire in `pom.xml`): without it
  `@QuarkusTest` reads the operator's real `~/.config/herdr-watch/hosts.json` and connects to
  live herdr/Rex. Never test against live sessions — only a session created for the test.

- `ssh <host>` may log in as a **different unix user** than the interactive one, so an
  ssh host shows that account's herdr — that's why a `local` (no-ssh) source exists to
  read the current user's session.
- When stdout is redirected to a file it's **block-buffered**; post-startup logs may
  not appear until flush. For reliable log capture use
  `-Dquarkus.log.file.enable=true -Dquarkus.log.file.path=…`.
- A stale `java -jar …` and `./mvnw quarkus:dev` can **both** bind :8080 (wildcard vs
  localhost) and requests race between them — kill stragglers before testing.

## Цикл работы (codex)

Спецификация главнее плана, план главнее удобства. Изменение — каталог в `openspec/changes/`
(спеки, `design.md`, `tasks.md`, журнал `journal.md`); скрипты берут его из `CHANGE=<имя>` или
единственное активное. Пример полного цикла с журналом — `openspec/changes/archive/2026-12-13-add-session-archive/`.

1. Реализовать раздел `tasks.md`, прогнать тесты — зелёные.
2. Ревью: `scripts/review-step.sh <N> "<что делалось, где, что проверено>"` → `review/round-N.md`.
   Первая строка — «идти можно» / «идти нельзя».
3. Находки: принять и исправить либо отклонить с причиной в «Отклонённые замечания» журнала;
   записать раунд в «Журнал раундов».
4. Отметить `[x]` в `tasks.md`, коммит, остановиться и сказать, что проверить руками.

Рецензия плана — `scripts/review-doc.sh <N> openspec/changes/<имя>/design.md` →
`plan/design-round-N-review.md`; совет — `scripts/ask.sh <имя> "<вопрос>"` → `review/ask-<имя>.md`.
Не больше 10 раундов на документ или шаг. Рецензент — codex; `REVIEWER=grok` — только при лимите codex.

## Key files

Backend: `usage/{ClaudeUsage,ClaudeUsageConfig,ClaudeUsageReader,UsageSeverity,UsageSource}.java`,
`usage/pull/{ClaudeUsagePullReader,ClaudeUsageApiClient,PollPolicy,UsageResponseMapper,
ClaudeCredential,KeychainCredentialSource,FileCredentialSource,ChainedCredentialSource,
ClaudeCliVersion,PullOutcome}.java`,
`source/{Source,AbstractHerdrSource,SshSource,LocalSource,SourceManager}.java`,
`source/{SocketSource,SocketDuplex,HerdrProtocol,HerdrSnapshotMapper}.java` (herdr socket),
`source/{RexSource,RexTransport,RexProtocol,RexSnapshotMapper,RexWindowLabels,WebSocketClient}.java` (Rex),
`source/{HerdrControl,Shell}.java` (one-off herdr requests, the only shell-quoting helper),
`adapters/{AgentBackend,BackendException,CloseContract,HerdrTuiBackend,RexBackend,NotImplementedBackend,AgentBackends}.java`
(archive/restore runtimes: herdr TUI, Rex, herdr-core), `source/{HerdrCoreClient,HerdrCoreSnapshot,HerdrCoreSource}.java` (herdr-core: JSON-RPC 2.0 on its
socket, subscription + snapshots, Claude session from `~/.claude/sessions/<pid>.json` via `file.read`),
`adapters/HerdrCoreBackend.java`, `source/RexControl.java` (strict Rex listing,
close/open/screen over the host's `RexSource.rpc`),
`sessions/{SessionRecord,SessionKey,Placement,SessionRecordStore,SessionRecorder,SessionRefs,
LaunchArgs,LaunchArgsCapture,HostFreshness,SessionActions,ResumeCommands,TranscriptBackups,
SessionsConfig}.java`, `source/MachineFiles.java`,
`Registry.java`, `FrameApplied.java`, `HostStore.java`, `HostsConfig.java`,
`http/{StreamResource,ServersResource,SessionsResource,ClaudeUsageResource,SnapshotResource}.java`,
`model/{Model,HostDef}.java`,
`TelegramConfig.java`, `notify/TelegramNotifier.java`, `NativeReflectionConfig.java`,
`src/main/resources/application.yaml`, `pom.xml` (profiles `uber`, `native`;
`quarkus-scheduler` drives the quota poll).

Status line (`statusline-rust/`): `src/{main,args,json,round,capture,store,fmt,render,transcript}.rs`,
`tests/{capture,render,concurrency}.rs` + `tests/data/*.{json,expected}` (golden-корпус,
замороженный сверкой с питоновским оригиналом). Контракт — `openspec/specs/claude-usage/spec.md`,
решения D1…D10 — `openspec/changes/render-statusline-directly/design.md`.

Frontend: `App.tsx`, `components/Header.tsx`, `components/UsageGauge.tsx`,
`components/sessions/{SessionsView,SessionDialogs,ColumnsDialog}.tsx`, `lib/sessions.ts` (columns,
prefs `herdr-watch.sessions.prefs.v1`, URL filters/sort, action availability), `hooks/useSessions.ts`,
`components/{monitor,compact,settings}/*`, `hooks/{useSse,useLocalHosts}.ts`,
`lib/{types,theme,sort,api,prefs}.ts`, `tailwind.config.js`,
`vite.config.ts` (proxy `/api` → :8080 for standalone Vite).
