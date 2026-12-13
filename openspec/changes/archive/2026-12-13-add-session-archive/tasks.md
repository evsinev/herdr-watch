# Tasks

## 1. Routing

- [x] 1.1 Add React Router; routes `/` → `/monitor`, `/monitor`, `/agents` → `/monitor`, `/compact`, `/compact/full` (kiosk, unchanged), `/settings`, `/sessions`, not-found
- [x] 1.2 Navigation between screens uses links, active item highlighted
- [x] 1.3 SPA fallback in Quarkus for non-`/api` GET paths — already configured (`enable-spa-routing: true`, `/api` and `/q` ignored); pinned by `SpaRoutingTest`
- [x] 1.4 Test: reload on `/sessions` keeps the screen; unknown `/api/*` stays 404 — `App.test.tsx` (routes, kiosk, not-found), `SpaRoutingTest` (config), `SpaRoutingIT` on the built jar in `verify` (client routes → index.html 200, unknown `/api/*`, `/q/*` → 404)

## 2. Session records

- [x] 2.1 Session store: `sessionStore` host setting (local → `local`, remote → own store), endpoint fingerprint and "unconfirmed" state on change; `SessionRecord` in `~/.config/herdr-watch/sessions.json` (D9), key `(sessionStore, agentKind, sessionRefKind, agentSessionId)`, canonical agent kinds
- [x] 2.1a Sources expose the session ref: herdr `agent_session` → `CONFIRMED`; Rex `program_resume_records` (chosen record, strict argv parse, no `--fork-session`) → `CANDIDATE`; a source marks a frame incomplete when a per-agent call failed (D12); `AgentInfo` gets an additive nullable field, Snapshot API unchanged (test)
- [x] 2.2 Recorder (on `FrameApplied`) creates/updates one record per conversation across the hosts of a store, keeps live placements, sets `lastActivityAt` on transitions into `working`
- [x] 2.3 Capture launch arguments from the pane's foreground process command line
- [x] 2.4 `GET /api/sessions` with `state`, `q`, `machine`, `agent`, `sort`; `GET /api/sessions/{id}`; `PATCH` for `launchArgs` and `note`; `DELETE` for archived records

## 3. Backend adapters

- [x] 3.1 `AgentBackend` interface: `listAgents`, `closeSession`, `openSession`
- [x] 3.2 herdr TUI adapter (confirm exact commands with `herdr api schema --json`); on a dedicated test workspace only, check what `pane close` of the last pane leaves behind and that `pane run` / `pane.send_text` runs the typed line; проверить в ревью: ssh-команды адаптера и `SocketDuplex.Remote` (сейчас `socketPath` без кавычек) идут через один помощник D11
- [ ] 3.3 herdr-core adapter (`hc ls`, `hc rm`, `hc run --bg --cwd --name`) — пока заглушка 501 (`NotImplementedBackend`), по указанию пользователя
- [x] 3.4 Rex adapter — **in this change only a stub answering 501**. A later implementation goes through the existing control WebSocket (`RexSource`, `rex.control.v1`), never the `rex` CLI (CLAUDE.md)

## 4. Archive and restore

- [x] 4.1 Resume command resolution: backend-reported command, then config templates for claude, codex, opencode
- [x] 4.2 `POST /api/sessions/{id}/archive` with status check, `force`, state transitions and rollback on failure
- [x] 4.3 Transcript backup on archive and copy-back on restore (Claude Code path first)
- [x] 4.4 `POST /api/sessions/{id}/restore` with a target host of the record's store: completeness of all store hosts, fresh inspect, duplicate check under the conversation lock, cwd check, open, wait for a `CONFIRMED` placement, timeout → `FAILED`; проверить в ревью: живой агент того же вида без session ref на хосте хранилища → «неизвестно» (D6), кадр от источника со старой конфигурацией не учитывается — ни в записях, ни в свежести хоста (Registry применяет кадр до отсечки регистратора, review/round-4 «Старое рядом»)
- [x] 4.5 Integration test against a real herdr on the NUC, **only on its own test session**: create a dedicated workspace, start Claude Code in it, record its pane id and session id and plant a marker in the conversation; archive and restore that session through the herdr-watch endpoints, verifying the ids before each action; check the restored conversation recalls the marker; clean up only that workspace. No other session is touched.

## 5. Sessions screen

- [x] 5.1 Table with all columns from the spec, state badge, live status on active rows
- [x] 5.2 State filter (all/active/archived), text filter, machine and agent filters, all synced to the URL
- [x] 5.3 Sorting on sortable columns, synced to the URL, default `lastActivity:desc`
- [x] 5.4 Column preferences dialog: visibility, order, reset; stored in `localStorage` (`herdr-watch.sessions.prefs.v1`) with merge for new columns
- [x] 5.5 Row actions: archive (with pane preview), restore with a target-host picker, copy resume command, delete; disabled states with tooltips; "session store" field in the Settings host form
- [x] 5.6 Polling or SSE refresh so `Restoring` rows update without reload — опрос: 5 с, 1 с пока есть RESTORING/ARCHIVING

## 6. Docs

- [x] 6.1 README: archive/restore, transcript backup, `cleanupPeriodDays` note, per-backend support matrix
