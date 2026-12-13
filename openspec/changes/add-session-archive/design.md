# Design: session archive and Sessions screen

## Context

herdr-watch is a Quarkus backend with a React frontend. It reads agents from herdr on several machines (the developer Mac and the NUC) over SSH or the herdr socket, and from Rex, and serves JSON to the web UI, herdr-glance (ESP32) and the Android client.

### Verified against the code and live herdr (2026-12-13, state before this change)

This is the starting point the decisions were made against; progress is tracked in `tasks.md` (task 1 has since added React Router).

- **Routing.** The frontend has no router. `App.tsx` keeps `view: "monitor" | "compact" | "settings"` in `useState`; `Header.tsx` switches it with buttons. The only path read from the URL is `/compact/full` (kiosk mode for the wall display), which must keep working.
- **Serving.** Quinoa serves the built frontend (`backend/pom.xml`), and `quarkus.quinoa.enable-spa-routing: true` is already on with `ignored-path-prefixes: [/api, /q]` (`application.yaml`). Task 1.3 is therefore only a test, not new code.
- **UI kit.** No Cloudscape. The UI is Tailwind + shadcn/ui on Radix (`dialog`, `switch`, `label`, `slot`) with project tokens in `lib/theme.ts`. The table is built with headless TanStack Table and our own Tailwind markup (D8).
- **Storage.** There is no database. Persistent state is JSON files under `~/.config/herdr-watch/`: `hosts.json` (`HostStore`, atomic rewrite) and `claude-usage.json`. A native image build must keep working (`-Dnative`).
- **Polling.** One `Source` per host (`SourceManager`): `LocalSource`/`SshSource` run a long-lived `herdr` loop (data source `COMMAND`), `SocketSource` talks to the herdr socket (`SOCKET`), `RexSource` to Rex (`REX`). Each CONNECTED frame goes to `Registry.applyFrame`, which fires the CDI event `FrameApplied(prev, now)` — the same hook `TelegramNotifier` uses. The session recorder observes `FrameApplied`; sources only need to parse one more field.
- **Agent model.** `Model.AgentInfo(title, kind, status, workspaceId, tabId, paneId, focused, cwd)` — no session id today.
- **herdr (0.8.2 on the Mac and on the NUC).** `herdr agent list` returns per agent `pane_id` (`"w92:p1"`, not `pane`), `workspace_id`, `tab_id`, `terminal_id`, `cwd`, `foreground_cwd`, and **`agent_session: {agent, kind: "id"|"path", source, value}`** — e.g. `{"agent":"claude","kind":"id","source":"herdr:claude","value":"21516b77-…"}`. No resume command is reported in 0.8.2.
- **Launch arguments.** `herdr pane process-info --pane <id>` (`pane.process_info`) returns `foreground_processes[].argv`, e.g. `["claude","--resume","21516b77-…"]` — no `ps` needed. A resumed Claude Code session keeps its id (the pane above runs `--resume 21516b77…` and reports that same id).
- **Closing and opening.** Socket API / CLI: `pane.close <pane_id>`, `workspace.close <workspace_id>`, `workspace.create {cwd, label, focus}` → returns `workspace`, `tab` and `root_pane`; `agent.start {name, kind, pane_id, args, timeout_ms}` starts a supported agent (`claude`, `codex`, `opencode`, … with its canonical executable) in a pane at a shell prompt and returns only when the agent is detected and ready; `pane.read <pane_id> --lines N` gives the preview for the archive dialog.
- **Clients.** The Android client reads `/api/stream` (SSE) with `org.json`, which ignores unknown fields; herdr-glance reads the Snapshot API v1 (`SnapshotProjection`). An extra nullable field on `AgentInfo` is additive for SSE/REST; the Snapshot API projection is left byte-for-byte unchanged and covered by a test.
- **Rex** reports agent state through OSC 7501 `program_status` records (`id, state, app, kind, msg, title`) without a session id. Separately, `com.superlogical.terminal.program_resume_records` lists the command Rex would run to restart a program (OSC 7577): on the live Rex, `command: ["claude","--resume","25398d6e-…"]`, `cwd: /Users/esinev/.config/rex`, `chosen: true`, `trusted: true`. The id in it is a **candidate**, not proof of the current session (`claude --resume A --fork-session` runs a new session B), see D1. Rex calls the agent `claude-code`, herdr calls it `claude`. **herdr-core** (`hc`) is installed on the Mac but herdr-watch has no `hc` source yet, so no `HERDR_CORE` records exist either. Both adapters' open/close return 501 in this change.
- **Claude transcripts** live in `~/.claude/projects/<cwd with every non-alphanumeric character replaced by '-'>/<id>.jsonl`; single files reach tens of MB (45 MB seen, 1.5 GB in total on the Mac). `cleanupPeriodDays` is not set on the Mac, so the 30-day default applies.

## Goals / Non-Goals

**Goals**

- Archive an idle agent session and close its terminal, freeing CPU and memory on the machine.
- Restore it later into the same conversation, in the same cwd, with the same launch flags.
- One table showing active and archived sessions together, with filter, sort and configurable columns.
- Reload-safe URLs for every screen and for the table state.

**Non-Goals**

- Restoring shell panes, dev servers or other non-agent processes.
- Restoring the visible screen contents (only the agent conversation comes back).
- Moving a session between machines (resume only works where the transcript lives).
- Server-side storage of column preferences (per-browser storage is enough for now).

## Decisions

### D1. A record is one conversation in one session store

A conversation lives where its transcript lives: one Unix user's agent storage (`~/.claude` and the like) on one machine. That is a **session store**. herdr and Rex on the same Mac, as the same user, share one store, so a conversation archived from herdr can be restored into Rex there, and vice versa.

The natural key is `(sessionStore, agentKind, sessionRefKind, agentSessionId)` — the same key for the record, for the duplicate check and for the lock (D10). `agentKind` is canonical: `claude-code` → `claude`, other names as the agent reports them, mapped in one table.

```
SessionRecord                    // persisted, one per conversation
  id               uuid
  sessionStore     string        // D13: "local", or a store name set on remote hosts
  agentKind        string        // canonical: "claude", "codex", "opencode", ...
  sessionRefKind   enum          // ID | PATH (herdr agent_session.kind); restore only for ID
  agentSessionId   string
  cwd              string        // exact path, never normalised
  workspaceLabel   string?
  branch           string?
  worktree         boolean
  launchArgs       string[]?     // null = not captured yet (unknown); [] = captured, no flags
  resumeCommand    string[]?     // agent-reported command, if a backend reports one with confirmation
  lastPlacement    Placement?    // where it was last seen live: hostId, backend, pane/block, endpoint
  state            enum          // ACTIVE | ARCHIVING | ARCHIVED | RESTORING | FAILED
  lastStatus       string?       // idle | working | blocked | done | error | unknown
  firstSeenAt      instant
  lastActivityAt   instant       // last observed transition into working
  archivedAt       instant?
  restoredAt       instant?
  transcriptBackup string?       // file name inside herdr-watch storage (D9)
  lastError        string?
  note             string?

Placement                        // live, rebuilt from every frame; not a key
  hostId, backend (HERDR_TUI | HERDR_CORE | REX), paneOrBlockId, workspaceId,
  status, observedAt, ref: CONFIRMED | CANDIDATE
```

- **Where ids come from.** herdr: `agent_session.value` with `kind` → `CONFIRMED` (herdr's agent integration reports the running session). Rex: the `chosen` record of `program_resume_records`, parsed strictly (claude `--resume <id>`, codex `resume <id>`, opencode `--session <id>`; a command with `--fork-session` or anything unparseable gives no id) → `CANDIDATE`.
- **What each kind is good for.** `CANDIDATE` placements take part in the duplicate check (an ambiguous or unreadable Rex block on the store makes the state "unknown", D12) and are shown in the table, but are never the sole ground for closing a terminal or for confirming a restore. A conversation seen only through `CANDIDATE` placements gets a record with `ref` marked, so it is listed, but its archive action stays disabled until a backend confirms the id.
- **Several placements.** A conversation can be live in more than one place (opened twice by hand). Archiving closes one verified placement; the record becomes `ARCHIVED` only when no live placement is left, otherwise it stays `ACTIVE` and the table shows "open in 2 places".

Why not key by pane id: pane ids change on every restore and after a herdr server restart. Why not key by host id: one store is reachable through several hosts (herdr and Rex, or two ssh aliases), and a record per host would split one conversation in two.

### D2. Launch arguments are captured, not guessed

herdr drops the original launch flags on resume. When herdr-watch first sees a session it calls `pane.process_info` for that pane and takes `argv` of the foreground process whose `argv0`/`name` matches the agent. It stores `argv[1..]` without the resume part and without flags that change which conversation runs (claude: `--resume/-r <id>`, `--resume=<id>`, `--continue/-c`, `--session-id <id>`, `--fork-session`; codex: `resume <id|--last>`; opencode: `--session/-s <id>`, `--continue/-c`). The resolver (D3) drops the same flags again from saved or user-edited arguments, so a restore always resumes exactly the recorded conversation. The capture is retried on later frames until it succeeds, and re-taken after a restore. `launchArgs == null` means "unknown" and is never treated as "no flags": archive captures the arguments itself right before closing and refuses (409) if it cannot (D5). The user can edit `launchArgs` on the record before restoring.

### D3. Resume command resolution

Order of preference:

1. `resumeCommand` reported by the backend — not available in herdr 0.8.2 (the field stays empty until a backend reports one).
2. Template per agent kind from configuration:

```properties
herdr-watch.resume.claude=claude {args} --resume {id}
herdr-watch.resume.codex=codex {args} resume {id}
herdr-watch.resume.opencode=opencode {args} --session {id}
```

3. Otherwise restore is refused with a clear error ("no resume template for agent kind X").

The resolved command is an argv (`["claude", "--model", "opus", "--resume", "<id>"]`), and the **whole** argv is what runs — including `argv[0]`, so a template with a wrapper (`/opt/x/claude-wrapper {args} --resume {id}`) runs the wrapper. The herdr TUI adapter types it into the new pane's shell as one line, every element quoted per D11 (CLI `herdr pane run`, socket `pane.send_text` + Enter); confirmation comes from D6 step 4 (an agent with the same session id appears), not from `agent.start`. "Copy resume command" produces exactly the same line, prefixed with `cd <quoted cwd> && `.

### D4. Backend adapter interface

```java
interface AgentBackend {
    List<LiveAgent> listAgents(Machine m);
    void closeSession(Machine m, LiveAgentRef ref);          // pane / terminal / block
    LiveAgentRef openSession(Machine m, OpenRequest req);     // cwd, label, argv
}
```

- **herdr TUI (phase 1):** reading stays in the existing sources (`agent list` / `session.snapshot` now also yield `agent_session`). Actions go to **the same herdr the host is read from**, over the same transport as its source: a `SOCKET` host sends socket-API requests over `SocketDuplex` to its configured socket (local UDS or `ssh … socat` with its `socketPath`); a `COMMAND` host runs the herdr CLI (`<herdrPath> …` locally as an argv, or `ssh` built by the same code as the source's connection — `SshSource.sshBaseOpts()` **plus the host's `sshExtraOpts`** (port, user, identity) — then `<host> '<quoted command>'`; one shared builder, so actions can never reach a different endpoint than reading). The CLI has no socket override, so the CLI path is only used where the source also uses the CLI's default socket. Both answer with the same JSON envelope (`{"id","result"}` / `{"error"}`). Operations:
  - `inspect(ref)`: a fresh `agent list` (CLI) / `session.snapshot` (socket) on that herdr, parsed strictly — a missing `agents` array or an error envelope is an error, never "no agents";
  - `close(ref)`: see the close contract below; always `pane close <pane_id>` — never `workspace close`, because herdr's close takes only an id and a pane added to the workspace between the check and the call would be closed with it;
  - `open(cwd, label, argv)`: `workspace create --cwd <cwd> --label <label> --no-focus` → `root_pane.pane_id`, then the argv is typed into that pane (D3); if typing fails, only that created pane is closed again (`pane close`), never the workspace;
  - `preview(ref)`: `pane read <pane_id> --lines 15`;
  - `processArgv(ref)`: `pane process-info --pane <pane_id>` → `foreground_processes[].argv`.

  Verified on a dedicated test workspace (task 3.2, `HerdrTuiBackendLiveTest`, both transports): closing the last pane of a workspace closes the workspace too, so closing the pane never leaves an empty workspace behind; `pane run` types the line and Enter (socket: `pane.send_input {text, keys:["enter"]}`) and works right after `workspace create`; the CLI prints **no JSON** for `pane run` and plain screen text for `pane read` (`--source visible`; `recent` came back empty) — success is exit code 0, an error is a JSON `{"error"}` with exit 1, so a screen line that looks like JSON is never taken for an error.

  **Close contract.** `close` is given the record and the placement to close (host, pane), not just a pane id. Immediately before closing, the adapter runs `inspect` and requires: exactly one live agent on that herdr reports `agentSessionId`; its status is `idle` or `done` (unless `force`); and its `pane_id` is the pane to close. Any mismatch → 409 "session moved or changed", nothing is closed. herdr 0.8.2 has no conditional close (`pane.close` takes only the id), so a window of one request remains between the check and the close. Only the verified pane is closed, so other panes and workspaces are never hit. Within that pane the window is not bounded in time: the agent can exit and another program start in the same pane before the close arrives, and the close then ends that program — the backup protects the archived conversation, not the new program. A guarantee against this needs a conditional close in herdr; another client-side request cannot give it. Accepted by the user as a risk of the first version (see Risks).
- **herdr-core (phase 2):** `hc ls` to read; `hc rm <name>` to close; `hc run --bg --on <machine> --cwd <cwd> --name <label> <argv…>` to open.
- **Rex (phase 3):** reading goes through `RexSource` (control WebSocket); from task 2 it also reads `program_resume_records` for `CANDIDATE` placements (D1). Open (`session.create` with a shell block + `com.superlogical.terminal.write`) and close (`block.close`) come later over the same WebSocket, never the `rex` CLI; in this change the adapter answers 501.

### D5. Archive flow

1. Preconditions (D12, D13): the archive acts on one `CONFIRMED` placement; its host is CONNECTED with a fresh, complete frame and its store binding is confirmed, the agent is live there, and its status is `idle` or `done` → otherwise 409/503. `force=true` skips only the status check — never liveness, freshness or the close contract.
2. Re-capture the launch arguments of the **current** process now (`processArgv`), even if the record already has some — the session may have been restarted with other flags; failure → 409 "launch arguments unknown", nothing changes.
3. If transcript backup is on, copy the transcript into herdr-watch storage and verify size; failure → 409/502, nothing is closed. A requested backup that failed always cancels the archive.
4. Persist the record as `ARCHIVING` **with** `launchArgs` and `transcriptBackup` — everything restore needs is on disk before anything is closed.
5. `close` under the close contract (D4).
6. Persist `ARCHIVED`, `archivedAt = now` — unless another live placement of the conversation remains, then stay `ACTIVE` (D1).

If step 5 fails, the state goes back to `ACTIVE` with `lastError` set (the backup copy stays and is reused next time); nothing is closed half-way.

### D6. Restore flow

1. **Target.** The user picks the target host among enabled hosts of the record's `sessionStore` whose adapter can open (now: herdr hosts; Rex and herdr-core are listed but disabled with "not supported yet"). Default: the record's `lastPlacement` host if it qualifies.
2. **Preconditions** (D12, D13): every enabled host of that store is CONNECTED with a fresh, **complete** frame and has a **confirmed** store binding — an unconfirmed binding on any of them means "unknown", not "absent", so the restore answers 503/409 naming that host. Then a fresh `inspect` of the target (not the cached frame) must succeed. If any placement on the store — `CONFIRMED` or `CANDIDATE` — shows the same conversation → 409 "already running on <host>". A live agent of the **same canonical kind without a session ref** on any host of the store (a Rex block whose resume command could not be parsed, a herdr agent without `agent_session`) could be this very conversation → "unknown", 409 naming the host and pane. A host whose state is unknown → 503 naming it (the user can wait or disable that host); never "not running".
3. Check that `cwd` exists on the machine (`test -d <quoted cwd>`), otherwise 422 naming the directory. If the transcript is missing and a backup exists, copy the backup back first.
4. Set state `RESTORING`, call `open` on the target with the saved cwd, label and resolved argv.
5. Wait until a `CONFIRMED` placement with the same session id appears on the target (timeout 60 s, configurable) → `ACTIVE`, `restoredAt = now`. On timeout → `FAILED` with `lastError`; the record stays restorable.

### D7. Routing

React Router (declarative mode, `BrowserRouter`). The existing screens are called Monitor, Compact and Settings in the UI, so the routes follow those names (decided by the user); `/agents` is kept as an alias:

```
/                 → redirect to /monitor
/monitor          → existing first screen (Monitor)
/agents           → redirect to /monitor
/compact          → Compact
/compact/full     → Compact, fullscreen without header (existing kiosk URL, unchanged)
/settings         → Settings
/sessions         → Sessions table
*                 → not-found with a link to /monitor
```

Table state lives in query parameters: `/sessions?state=archived&sort=archivedAt:desc&q=paynet`. Column preferences are not in the URL (they are per-user taste, not per-link state).

Quarkus must return `index.html` for every non-`/api` path, otherwise a reload on `/sessions` gives 404. This is already configured (`enable-spa-routing: true`, `/api` and `/q` ignored). It is tested on the built jar by `SpaRoutingIT` (`@QuarkusIntegrationTest`, failsafe in `verify`): client routes → index.html 200, unknown `/api/*` and `/q/*` → 404.

### D8. Table and column preferences

The UI does not use Cloudscape. The table uses headless **TanStack Table** (`@tanstack/react-table`: sorting, filtering, `columnVisibility`, `columnOrder`) rendered with our own Tailwind markup and `theme.ts` status colours. The column preferences dialog reuses the existing Radix dialog: one row per column with a visibility switch and up/down buttons for order (no drag-and-drop dependency), plus "Reset to defaults". The list is small (hundreds of rows), so filtering and sorting run on the client over the full list from `GET /api/sessions`; the server-side `state/q/sort` parameters exist for API clients.

Preferences are stored in `localStorage` under `herdr-watch.sessions.prefs.v1`:

```json
{ "columns": [ {"id": "state", "visible": true}, {"id": "agent", "visible": true}, ... ],
  "pageSize": 50, "wrapLines": false }
```

Unknown column ids are dropped and new columns are appended hidden, so adding a column in a later version does not break saved preferences.

### D9. Storage: one JSON file, not a database

Records live in `~/.config/herdr-watch/sessions.json` (next to `hosts.json`), held in memory and rewritten atomically (temp file + rename) only when a record changes — status transitions, not every frame. Transcript backups are separate files `~/.config/herdr-watch/transcripts/<record uuid>.jsonl` — the local name comes only from herdr-watch's own UUID, never from data a machine reported, and every path is checked to resolve inside the storage directory before it is written or deleted. The source path on the machine is built only from a session id that matches `[A-Za-z0-9][A-Za-z0-9._-]{0,127}` (Claude ids are UUIDs) and the encoded cwd; anything else means "no backup possible" and, when backup is on, cancels the archive.

Why not SQLite or H2: the data is a few hundred to a few thousand small records with no relations or concurrent writers; a JSON file matches the existing `HostStore`, needs no new dependency, and keeps the native build working (SQLite needs a Quarkiverse JDBC driver with native-image setup; embedded H2 is not supported in native mode). If records ever grow past what fits comfortably in memory, the store sits behind one interface and can move to SQLite.

### D10. Archive and restore run one at a time per conversation

Archive and restore are serialized per conversation — one in-memory lock keyed by the D1 key `(sessionStore, agentKind, sessionRefKind, agentSessionId)`, so a double click, two browser tabs or two hosts of the same store cannot close or open it twice; the duplicate check and the start of the open happen under that lock. A state left as `ARCHIVING`/`RESTORING` by a crash is turned back into `ACTIVE`/`ARCHIVED` (with `lastError`) on startup, after the first complete frames show whether the conversation is live.

### D11. Session data never becomes shell code

`cwd`, `label`, `launchArgs`, the session id and transcript paths are data from the agent or the user. They reach a process in exactly one of two ways:

- **as argv** to `ProcessBuilder` (local CLI, `ssh` itself) — no shell involved;
- **inside a shell line** (the remote command string given to `ssh`, the resume line typed into a pane, the copied command) — then every element is quoted with one helper, POSIX single quotes with `'` → `'\''` (the existing `SshSource.singleQuote`), and elements are joined with spaces. Nothing is ever interpolated unquoted, including `cwd` in `cd …`.

**Terminal input is a third receiver.** The resume line typed into a pane goes through the shell's line editor before any parsing: a control character inside a quoted value (Ctrl-U, CR, ESC sequences) edits or submits the line, so quoting alone does not protect it. Every value that ends up in a typed line — cwd, label, launch arguments, session id, template parts — must contain no C0 or C1 control characters and no DEL (`U+0000–U+001F`, `U+007F–U+009F`); otherwise the restore is refused with 422 naming the field. The same check applies when the user edits `launchArgs` (PATCH) and when arguments are captured.

Tests feed a cwd such as `/tmp/a'; touch /tmp/pwn; #` and a launch argument with spaces, `$()` and quotes through every path and assert the produced line round-trips through `sh -c 'printf %s\\n …'` unchanged; values with control characters (`\u0015`, `\r`, `\u001b[200~`) are refused before anything is typed.

### D12. Unknown is not "no"

The cached state in `Registry` keeps the last agent list while a host is down, and an empty list is what a host shows before its first frame. Therefore an action uses the cached state only to decide whether to *try*, and requires:

- the host's health is `CONNECTED` and its last frame is not older than `max(3 × pollInterval, 15 s)`;
- the frame is **complete**: every list the source reads came back as a list (herdr `agents` and `workspaces`; Rex `sessions`, each session view's windows → layers → blocks, `program_status.records`, `program_resume_records.records`) — a missing or null list makes the frame incomplete, never "empty"; and a source marks a frame incomplete when any per-agent call failed (today `RexSource.await` turns a failed call into `null`; it must report the gap instead), and an incomplete frame counts as unknown for archive and restore while the monitor still shows what it got;
- for archive, the placement being closed is in that frame and `CONFIRMED`; for restore, the fresh `inspect` of D6 succeeded.

Otherwise the action is refused with 503 "machine state unknown"; the UI disables the button with that reason. `force` never bypasses this.

### D13. Session store and endpoint binding

Each host gets an optional setting `sessionStore` (Settings → host form, field "session store"):

- **Local hosts** (`local: true`, any data source, default socket) default to `local` — herdr-watch runs as the user whose herdr and Rex these are. So `local` (herdr) and `m1` (Rex) share the store `local` with no setup.
- **Remote hosts** default to a store of their own (`host:<id>`) — an ssh login may land as a different Unix user with its own `~/.claude` (CLAUDE.md, Gotchas), and two ssh targets may or may not be the same machine. They share a store only when the user gives them the same name. Nothing is merged by comparing addresses.

The binding remembers the host's **endpoint** when it was set: `dataSource`, `local`, `host`, `sshExtraOpts` and the effective socket path (`herdrPath`, poll and reconnect settings are not part of it). If a host is re-pointed in Settings and its endpoint changes, its binding becomes unconfirmed: archive and restore through that host answer 409 "host <id> now reaches a different endpoint (changed: host, socketPath) — confirm its session store in Settings", until the user confirms the store again for the new endpoint. Monitoring is not affected.

## Risks / Trade-offs

- **Transcript cleanup.** Claude Code removes transcripts older than `cleanupPeriodDays` (30 by default). Mitigation: transcript backup option, and a warning badge on archived rows whose transcript is missing on the machine.
- **Exact cwd.** A renamed or deleted directory breaks resume. Mitigation: restore checks the directory exists and fails with a clear message.
- **Race between the close check and the close.** herdr has no conditional close. Only the verified pane can be closed, and everything needed for restore is saved first (D4, D5). In that pane, an unbounded window remains in which the agent can exit and another program start; the close would end it. **Accepted by the user for the first version (2026-12-13).**
- **Restoring into a folder Claude has never trusted.** Claude Code shows a folder-trust dialog (default "No, exit") on first launch in a directory, which blocks the start; the restore then times out into `FAILED`. Archived sessions come from folders Claude already ran in, so this only bites for moved or recreated directories. Seen in the 4.5 test (`review/live-4.5-nuc.txt`), where the test folder was new; announcement dialogs do not block — the session id is reported before them.
- **Archiving a busy agent.** The status check can be wrong for screen-detected agents in herdr TUI (`blocked` vs `idle`). Mitigation: confirmation dialog shows the last lines of the pane before closing.
- **lastActivityAt precision.** herdr-watch only sees what it polls; activity between polls is rounded to the poll interval. Acceptable for sorting.

## Open Questions

None open. Resolved:

- Storage — JSON file, D9. Table — TanStack, D8. SPA fallback — already on, D7.
- Workspace or pane — always the pane (D4); what herdr leaves after the last pane closes is checked on a test workspace in task 3.2.
- Session store — conversations bound to a session store, local hosts share `local`, remote hosts explicit (D1, D13); decided by the user 2026-12-13.
- Transcript backup — **on by default** for Claude Code, taken on archive; a failed backup cancels the archive (D5); decided by the user.
- Route names — **`/monitor`**, `/agents` kept as an alias; `ui-routing` spec updated (D7); decided by the user.
- Residual close race — accepted (Risks); action transport per data source — spec updated; both confirmed by the user.
