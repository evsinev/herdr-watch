# herdr-watch

A read-only web dashboard that aggregates the live state of several
[`herdr`](https://github.com/ogulcancelik/herdr) servers — a terminal multiplexer for AI coding
agents — into one monitor: one local machine plus remote servers over SSH.

**Monitor** — host cards → workspace groups → agent rows → nested worktrees, with
per-host health badges, priority sorting (blocked on top), and a live summary bar.

![herdr-watch — Monitor view](docs/screenshots/monitor.png)

**Compact** — one equal-size card per agent for small glance displays; status is
shown by color alone (host on top, agent label below).

![herdr-watch — Compact view](docs/screenshots/compact.png)

**Settings** — a table of hosts with live health dots and an add/edit/remove form;
changes **(re)connect the host on the fly — no restart**.

![herdr-watch — Settings view](docs/screenshots/settings.png)

> Screenshots are rendered from the design prototype in `handoff/` (mock fleet data).

There is no federation between `herdr` servers (each is a separate process with
its own Unix socket), so herdr-watch fans out over SSH, keeps one long-lived
connection per host, polls each one, and merges everything into a single
consistent view streamed to the browser over SSE. The machine running the backend
can also be read **directly, without SSH** (a host with `local: true`), so the
current user's own `herdr` session shows up alongside the remote ones.

```mermaid
flowchart LR
    L["local herdr"]
    D1["host dqa1"]
    D2["host dqa2"]
    S["SshSource<br/>1 ssh conn · remote poll loop"]
    R["Registry<br/>in-memory"]
    SSE["SSE /api/stream"]
    REST["REST /api/servers (CRUD)"]
    UI["React dashboard"]

    L --> S
    D1 --> S
    D2 --> S
    S --> R
    R --> SSE
    R --> REST
    SSE --> UI
    REST --> UI
```

Three views, switched by the top nav (**Monitor · Compact · Settings**):

- **Monitor** — host cards → workspace groups → agent rows → nested worktree
  rows, with per-host health badges, priority sorting (blocked on top,
  unreachable dimmed at the bottom), and a live summary bar.
- **Compact** — a grid of equal-size cards, one per agent, for small glance
  displays (~7"): status shown **only by color**, host on top, agent label below.
  The label (project / task / both) is configurable on the Settings screen.
- **Settings** — a table of hosts with a live health dot and an add/edit/remove
  form. Adding, editing, or removing a host **(re)connects it on the fly — no
  restart**. Also holds the Compact display preference.

When the backend is unreachable, an amber **“backend disconnected — reconnecting…”**
bar appears across the top on every screen, and the last-known data stays visible.

---

## Install (download from Releases)

The easy way — no building, no developer tools. Grab a ready-made file from the
[**Releases page**](https://github.com/evsinev/herdr-watch/releases/latest). (The numbers
in a file name, like `v0.0.4`, are just the version.)

### 1. The dashboard (the web app)

Download the one file that matches your computer:

| Your computer | File to download |
|---|---|
| **Mac** (Apple Silicon / M1–M4) | `herdr-watch-<version>-macos-arm64` |
| **Windows** | `herdr-watch-<version>-windows-amd64.exe` |
| **Linux** | `herdr-watch-<version>-linux-amd64` |

Then start it:

- **Mac** — open the **Terminal** app, drag the downloaded file into the window, press
  **Enter**. The first time, macOS may say it *“cannot verify the developer”*: open
  **System Settings → Privacy & Security**, scroll down, and click **Open Anyway**, then
  try again. (The app just isn't code-signed.)
- **Windows** — double-click the `.exe`. If a blue **“Windows protected your PC”** box
  appears, click **More info → Run anyway** (again, it's just unsigned).
- **Linux** — in a terminal: `chmod +x herdr-watch-*-linux-amd64` then
  `./herdr-watch-*-linux-amd64`.

Leave that window open and go to **http://localhost:8080** in your browser.

#### Windows notes

herdr-watch reads a **local** herdr on Windows through herdr's **socket API** (no `bash`
or `jq` needed) — the shipped default host `local` is already set to `data-source: SOCKET`.
A few Windows-specific things:

- **Runtime:** the socket transport uses Java's `AF_UNIX` sockets. This is fully supported
  by a **JRE 21 on Windows 10/11**, so the most reliable option is the **fat-jar**:
  `java -jar herdr-watch-<version>.jar`. If the native `.exe` exits right after start, use
  the jar instead. (`AF_UNIX` in the GraalVM *native* image on Windows is not yet verified.)
- **Socket path:** the local host expects herdr's socket at
  `C:\Users\<you>\.config\herdr\herdr.sock`. If your herdr uses a different location, set it
  per-host in **Settings** (`socketPath`) or via the `HERDR_SOCKET_PATH` environment
  variable. If the socket isn't found, the host shows **degraded** (grey) — the app keeps
  running; it won't exit.
- **SSH hosts:** connection multiplexing (`ControlMaster`) is skipped automatically on
  Windows, since Windows OpenSSH doesn't implement it.

> If herdr on Windows exposes its API over a **named pipe** or **TCP** instead of a unix
> socket file, the socket source can't reach it yet — please open an issue with the
> transport/path so it can be supported.

### 2. The menu-bar app (Mac only, optional)

A small icon in the top menu bar that shows your fleet at a glance and pops up a
notification when an agent needs input or finishes.

1. Download `herdr-watch-tray-<version>-macos-arm64.zip` and double-click it to unzip.
2. **Right-click** `HerdrWatchTray.app` → **Open** (needed the first time — it's unsigned).
3. Click **Allow** when it asks about notifications.

---

## After installing — what to do

1. Open **http://localhost:8080** — you'll see the dashboard (empty at first).
2. Go to **Settings** and add the servers you want to watch: an **id** (any name you
   like) and the **ssh host** (a name from your `~/.ssh/config`, or `user@host`). Each
   server needs `herdr` + `jq` installed and passwordless SSH — see
   [Remote host requirements](#remote-host-requirements).
3. Use the top menu to switch between **Monitor** (full view), **Compact** (big
   glance screen), **Sessions** (active and archived agent sessions — see
   [Session archive](#session-archive)) and **Settings**. Every screen has its own address
   (`/monitor`, `/compact`, `/sessions`, `/settings`; `/compact/full` is the kiosk view), so a
   reload or a shared link opens the same screen.
4. **Menu-bar app:** click its icon → **Settings…**, set the server address (default
   `http://localhost:8080`), and optionally turn on **Launch at Login**.

> Want to build from source or run in Docker instead? See **Prerequisites** and **Run it** below.

---

## Kiosk display

The **Compact** view is meant for a wall-mounted panel. On a Raspberry Pi, skip the
desktop browser: `cog` (WPE WebKit straight on DRM/KMS) drops the same dashboard
from load average 1.64 to 0.11 and from 555 MiB to ~300 MiB on a Pi 3.
See [docs/raspberry-pi-kiosk.md](docs/raspberry-pi-kiosk.md).


## Prerequisites

| | Version | Notes |
|---|---|---|
| **JDK** | 21 | virtual threads, records |
| **Maven** | 3.8.6+ | Quarkus dev requires it. This repo ships a **Maven Wrapper** (`backend/mvnw`) pinned to 3.9.9 — use it if your system `mvn` is older. |
| **Node** | 18+ (tested on 24) | for the Vite frontend |
| **ssh, jq** | any recent | `ssh` on the machine running the backend; `jq` on each **remote** host |

### Remote host requirements

Each monitored host must have:

- **`herdr` in `PATH`** (or set a per-host `herdr-path`),
- **`jq`** installed,
- **passwordless SSH** from the backend machine (key/agent auth; the backend
  connects with `BatchMode=yes`, so no interactive prompts).

> **herdr output:** the remote frame command runs `herdr workspace list`,
> `herdr agent list`, and `herdr worktree list --workspace <id>` — `herdr`
> already emits JSON, so no `--json` flag is passed. A host whose `herdr` returns
> nothing (e.g. no active session for the ssh user) connects over SSH but reports
> **degraded**. Note the polled session belongs to the **ssh user** on that host.

---

## Run it

Frontend and backend ship as **one Quarkus app** (via the
[Quinoa](https://docs.quarkiverse.io/quarkus-quinoa/dev/) extension). Everything
runs on **:8080** — UI at `/`, API under `/api`.

### Dev — one command

```bash
cd backend
./mvnw quarkus:dev          # Quarkus + Vite (HMR); open http://localhost:8080
```

Quinoa starts the Vite dev server and proxies to it, so a single command gives you
live-reload UI and the live backend. Open **http://localhost:8080**.

### Production — one artifact

```bash
cd backend
./mvnw package                                   # builds ../frontend into the jar
java -jar target/quarkus-app/quarkus-run.jar     # UI + API on http://localhost:8080
```

Prefer a **single self-contained fat jar** (one file, easy to copy/run) — build with
the `uber` profile:

```bash
cd backend
./mvnw package -Puber                                    # → target/herdr-watch-<version>-runner.jar
java -jar target/herdr-watch-1.0.0-SNAPSHOT-runner.jar   # UI + API on :8080 (deps + frontend inside)
```

> Building requires Node/npm on the machine (Quinoa runs `npm install && npm run
> build` in `../frontend`). Uses system Node — no separate install step.
> Run only **one** server on :8080 at a time (dev, fast-jar, or fat-jar).

### Native binary (GraalVM, macOS)

A standalone native executable (fast startup, no JVM). Use GraalVM **for JDK 21**
(matches Quarkus 3.15):

```bash
sdk install java 21.0.12-graal             # one-time — GraalVM for JDK 21
cd backend
JAVA_HOME=~/.sdkman/candidates/java/21.0.12-graal \
GRAALVM_HOME=~/.sdkman/candidates/java/21.0.12-graal \
./mvnw package -Dnative                     # → target/herdr-watch-<version>-runner  (takes a few min)
./target/herdr-watch-1.0.0-SNAPSHOT-runner  # UI + API on :8080
```

Needs Xcode Command Line Tools and Node/npm (Quinoa builds the frontend into the
image). Produces an arch-native macOS binary (arm64 on Apple Silicon). A container
build (`-Dquarkus.native.container-build=true`) would produce a **Linux** binary.

Quick smoke test (either mode):

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8080/   # 200 (index.html)
curl http://localhost:8080/api/servers                            # host list + health
curl -N http://localhost:8080/api/stream                          # snapshot, then deltas
```

<details>
<summary>Standalone frontend dev (optional)</summary>

You can still run Vite on its own — it proxies `/api` → :8080:

```bash
cd frontend && npm install && npm run dev   # http://localhost:5173
```
</details>

---

## Configuring hosts

There are two layers:

1. **Bootstrap (read-only)** — `backend/src/main/resources/application.yaml`,
   under `herdr-watch.hosts`. Good for seeding the initial fleet.
2. **State file (writable)** — everything you add/edit/remove in the **Settings**
   UI is persisted to `~/.config/herdr-watch/hosts.json` and layered **on top**
   of the bootstrap list (the state file wins). The bootstrap file is never
   written to. Removing a bootstrap host records a tombstone so it does not
   reappear on restart.

   > Override the location with `-Dherdr-watch.state-file=/path/to/hosts.json`.

Per-host fields (bootstrap YAML uses kebab-case; the API/state file use
camelCase):

| field | default | meaning |
|---|---|---|
| `id` | — | logical name shown in the UI (must be unique) |
| `host` | — | ssh target: `~/.ssh/config` alias or `user@host` |
| `herdr-path` / `herdrPath` | `herdr` | path to `herdr` on the remote |
| `poll-interval` / `pollInterval` | `2` | remote poll cadence, seconds |
| `reconnect-delay` / `reconnectDelay` | `5` | pause before reconnecting after a drop, seconds |
| `enabled` | `true` | whether to connect this host |
| `local` | `false` | read the **local** `herdr` directly (current user, no SSH); `host` is just a label then |
| `ssh-extra-opts` / `sshExtraOpts` | — | optional extra `ssh` flags |
| `data-source` / `dataSource` | `COMMAND` | `COMMAND` — herdr CLI; `SOCKET` — herdr's unix socket; `REX` — the Rex terminal's server API (see below); `HERDR_CORE` — herdr-core, the herdr app's engine: JSON-RPC on its socket (`~/.local/state/herdr-core/default/default.sock` by default), never the `hc` CLI |
| `socket-path` / `socketPath` | — | socket for `SOCKET`/`REX`; blank → the default for a local host |
| `rex-grouping` / `rexGrouping` | `SESSION` | `REX` only: a group per Rex session, or `AGENT` — a group per agent (see below) |
| `rex-status-emoji` / `rexStatusEmoji` | `false` | `REX` only: put the agent's status emoji at the start of the Rex window label (see below) |
| `session-store` / `sessionStore` | — | which agent session store the host reaches (machine + user + `~/.claude`); blank → `local` for local hosts, `host:<id>` for remote ones. Hosts with the same store share archived sessions — see [Session archive](#session-archive) |

A **local** host needs `herdr` + `jq` on the machine running the backend; there's no
SSH, so it reads the herdr session of the user who launched herdr-watch.

### Rex

[Rex](https://www.superlogical.com/rex/docs) is a terminal multiplexer whose programs report
their state over OSC 7501 (Claude Code does this on its own). To watch this machine's Rex,
**Settings → Add host**, pick data source **rex** — the host switches to **local** (no SSH,
no host to fill in) — and save; enable/disable it with its switch in the table. For a Rex on
another machine, turn **local** off and give an ssh target and the socket path there.

herdr-watch talks to the Rex server directly — one long-lived WebSocket
(`/api/control`, subprotocol `rex.control.v1`) on its unix socket — and never runs the `rex`
CLI. It subscribes to Rex events and re-reads the state when an agent's status, a title or
the layout changes, plus a safety re-read every `pollInterval` seconds. Mapping:
Rex session → workspace, window → tab, pane → pane, and every terminal whose program
reported a status → an agent (`error` is shown as `blocked`).

**group by** (in the host form) decides what a group on the monitor is:
- **Rex session** — the group is the Rex session and carries its name; agents are listed by
  their session titles.
- **agent session** — every agent gets its own group named after its own session (the title the
  agent sets, e.g. Claude Code's conversation name), and its row shows what it's doing right now
  (the status message). No need to split agents into separate Rex sessions to tell them apart.

**status emoji** (off by default; the only thing herdr-watch ever writes to Rex). Rex's own
sidebar shows each window with the program's icon but not its state. With this on, herdr-watch
puts the status of the window's agents in front of the window label, in the dashboard's colours:
🔴 blocked (and `error`) · 🟠 working · 🔵 done · 🟢 idle. A window with several agents takes the
most urgent one; a window without agents is left alone.
- Rex's sidebar shows a window's **own** label, or, while the label is the default
  (`Window 89abcdef`), the terminal title. herdr-watch keeps that: a custom label becomes
  `🟠 <label>`, a default one becomes `🟠 <agent's title>` and follows the title as it changes.
- Rename a window in Rex as usual: the new label (without the emoji) becomes the base.
- When the agent exits, or the host is disabled, edited or herdr-watch shuts down, the labels go
  back to what they were (a default label is reset, so Rex shows the title again). After a crash
  the emoji stay until herdr-watch runs again; then a window without an agent loses its emoji
  (its label keeps the text it had).

- **Local socket:** blank uses `~/Library/Application Support/rex/server.sock` on macOS,
  `$XDG_RUNTIME_DIR/rex/server.sock` on Linux. If Rex isn't running, the host is **degraded**.
- **Remote:** the same over `ssh … socat` (one ssh connection per host); `socat` is needed on
  the remote and the socket path is required, since it depends on how Rex runs there.

---

## Session archive

Every agent conversation herdr-watch sees is recorded (`~/.config/herdr-watch/sessions.json`), and
an idle one can be **archived** — its terminal closed, freeing CPU and memory — and later
**restored** into the same conversation, in the same directory, with the same launch flags. The
**Sessions** screen lists active and archived sessions together, with filters, sorting and
columns you can choose; filter, search and sort live in the URL. Click a workspace name for every
detail of the record and the live output of its terminal (`/sessions/<id>`); the Machine column
names the runtime — `herdr tui`, `rex`, `herdr core`.

How it works:

- **Recording.** herdr reports each agent's session id (`agent_session`); Rex knows it from the
  restart command Claude Code reports itself (`claude --resume <id>`) — a command Rex had to build
  from the command line is only a *candidate*. One record per conversation per **session
  store** — a store is one user's agent storage on one machine, so herdr and Rex on the same Mac
  share it. The agent's launch flags are taken from its process command line.
- **Archive** (`idle` or `done` agents only): herdr-watch takes the current flags, copies the
  Claude Code transcript (on by default), saves all of it, then closes **only that pane**, after a
  fresh check that the same session is still there. Anything failing before the close leaves the
  terminal untouched.
- **Restore**: pick a host of the same session store (herdr or Rex); herdr-watch refuses if the session may
  already be running anywhere in the store (or a host's state is unknown), puts the transcript
  copy back if Claude deleted it, opens a workspace in the saved directory and runs
  `claude <flags> --resume <id>` (templates for `codex` and `opencode` too), then waits up to
  60 s for the agent to report the same session id.

| runtime | recorded | archive / restore |
|---|---|---|
| herdr TUI (`COMMAND`, `SOCKET` hosts) | yes (id reported by herdr) | **yes** |
| Rex (`REX` hosts) | yes (id from the restart command Claude reports) | **yes** — archive closes the agent's block; restore opens a new Rex session running the command directly |
| herdr-core (`HERDR_CORE` hosts — the herdr app's engine, `hc`) | yes (id from the `~/.claude/sessions/<pid>.json` Claude Code writes, read through the core's API) | **yes** — archive ends the agent's terminal; restore starts a new one running the command directly |

**Keep the transcripts.** Claude Code deletes transcripts older than `cleanupPeriodDays`
(30 by default), and without the transcript a conversation cannot be resumed. herdr-watch keeps a
copy under `~/.config/herdr-watch/transcripts/` when archiving (`herdr-watch.sessions.transcript-backup`,
on by default; the archive dialog has a checkbox). Raising `cleanupPeriodDays` in Claude Code's
settings works too.

**Re-pointed hosts.** If you change a host's address, socket or ssh options in Settings, its
session store is marked *unconfirmed*: archive and restore through it are off (and it records
nothing) until you press **confirm** — so sessions of one machine never land in another's store.

Configuration (`application.yaml`):

```yaml
herdr-watch:
  sessions:
    transcript-backup: true
    restore-timeout: 60s
    resume:                    # {args} — saved launch flags, {id} — session id
      claude: "claude {args} --resume {id}"
      codex: "codex {args} resume {id}"
      opencode: "opencode {args} --session {id}"
```

Known limit: restoring into a folder Claude Code has never trusted shows its trust dialog, which
blocks the start; the restore then ends as **Failed** after the timeout.

## API

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/stream` | SSE. First a `snapshot` (all hosts), then `host_update` / `host_remove` deltas. |
| `GET` | `/api/servers` | Host list with config + live health (drives the Settings table). |
| `GET` | `/api/claude-usage` | Current Claude subscription quota (see [Claude quota gauge](#claude-quota-gauge)). |
| `POST` | `/api/servers` | Add a host, connect it if enabled. |
| `PUT` | `/api/servers/{id}` | Edit a host (stop + start with new params). |
| `DELETE` | `/api/servers/{id}` | Remove a host, disconnect it, drop its card. |
| `GET` | `/api/sessions` | Session records; filters `state` (`all`/`active`/`archived`), `q`, `machine`, `agent`; `sort=<field>:<asc\|desc>` (default `lastActivity:desc`). |
| `GET` | `/api/sessions/{id}` | One record, with its live placements and the copyable resume command. |
| `PATCH` | `/api/sessions/{id}` | Edit `launchArgs` (conversation-choosing flags are stripped, control characters refused) and `note`. |
| `DELETE` | `/api/sessions/{id}` | Delete an archived/failed record and its transcript copy (the agent's own transcript stays). |
| `POST` | `/api/sessions/{id}/archive` | Archive (`?force=true` skips only the idle check; `?backup=false` skips the transcript copy). |
| `POST` | `/api/sessions/{id}/restore` | Restore on `{"host": "<id>"}` of the same session store → `202`, the record turns `RESTORING`, then `ACTIVE` or `FAILED`. |
| `GET` | `/api/sessions/{id}/preview` | Last lines of the session's pane (shown before archiving). |
| `GET` | `/q/health` | Health check (`/q/health/live`, `/q/health/ready`); readiness includes a fleet summary. |

Validation errors come back as `400` with field-level messages in the
interface's own voice, e.g.:

```json
{ "errors": { "host": "Enter an ssh target", "pollInterval": "Use a positive whole number" } }
```

SSE events are plain `message` events carrying `{ "type": ..., "data": ... }`;
the frontend switches on `type` (`snapshot` | `host_update` | `host_remove` |
`claude_usage` | `ping`). Unknown types are ignored, so a client written before
`claude_usage` existed keeps working unchanged.

---

## Health states

| health | color | meaning |
|---|---|---|
| `CONNECTED` | green | frames flowing, `herdr` responding |
| `DEGRADED` | amber | SSH alive but `herdr` returned no data |
| `UNREACHABLE` | grey | SSH down / reconnecting — card dims, last-known state stays visible |

---

## Claude quota gauge

Shows how much of the Claude subscription's **5-hour session window** and
**weekly window** is used up, with reset times, inline on the **local** host's
card — so a stall at 100 % is something you see coming rather than discover.

The figures belong to the Claude **account**, not to the machine, and the gauge
says so. Remote hosts never show one.

### How the numbers get in

By default: not over the network, and with no credential anywhere. Claude Code already hands
the quota to whatever `statusLine` command you configure. herdr-watch ships that
command — **`herdr-watch-statusline`**, one small binary that renders your status
line *and* records the quota from the same payload:

```
Opus 5 · high | Ctx [██░░░░░░░░] 185.3k/1.0M (19%) | +1055/-37 | Cost $8.88 · 43m (api 19m) | 5h 43% (2h13m) · 7d 18%
```

Install it, then point `statusLine` at it in `~/.claude/settings.json`:

```sh
cargo install --path statusline-rust     # or download the binary from a release
```

```json
"statusLine": {
  "type": "command",
  "command": "/Users/you/.cargo/bin/herdr-watch-statusline",
  "refreshInterval": 300
}
```

Use the **absolute** path: the shell that runs the command may not have
`~/.cargo/bin` on its `PATH`, and the failure mode is a silently blank status line.

It reads its input and nothing else — no network, no credential, no subprocess, no
repository state. Colour thresholds are arguments (`--warn-at 70 --critical-at 90`
matches the dashboard's own bands); `statusline-rust/README.md` lists the rest.

**Already have a status line you like?** There is no wrapping mode — record
alongside it instead:

```json
"command": "sh -c 'p=$(cat); printf %s \"$p\" | herdr-watch-statusline --capture-only; printf %s \"$p\" | ~/.claude/my-statusline.sh'"
```

`refreshInterval` is optional but recommended here. Claude Code's own statusline
triggers are session-scoped (a new assistant message, `/compact`, a permission-mode
change), so **quota spent by background subagents or by another session on the same
account moves the real numbers without waking the statusline**. The timer re-runs
the command anyway and catches that. A tick costs about 3 ms.

**To remove it:** point `statusLine.command` back at your own script, and
(optionally) `rm ~/.config/herdr-watch/claude-usage.json`. Nothing else persists.

**Several Claude Code sessions share this one file, and they are not all the same
version.** Older ones report figures that agree neither with the account's nor with
each other, so a reading that is not recognisably complete (no usable 5-hour window)
is ignored, and so is one that has fallen behind the record — a window that has
already reset, or a lower utilization inside the window already recorded. Neither can
be true of newer figures: utilization inside a window only grows, and reset times only
move forward. Without that, the gauge flapped between sessions on every refresh tick.

The command is on an interactive path, so it is built not to fail visibly: any
failure — unwritable path, malformed payload, no quota in the payload, an argument
it does not recognise — still leaves a line on stdout, still exits successfully, and
never writes a byte to stderr.

### Staleness is the normal state, not a bug

**The numbers only advance while a Claude Code session is running.** With no
session open, the newest reading simply ages. herdr-watch shows the capture time
next to every reading and dims the gauge once it passes
`herdr-watch.claude-usage.stale-after` (default 45 min) — old figures are still
shown, marked stale, rather than silently passing for current.

The capture time is **when the figures last changed**, not when the command last ran:
the file is left alone when the numbers come back identical. That is what
keeps the indicator honest under `refreshInterval` — a timer tick happens without
any API call in between, so the payload still carries the previous response's
figures, and re-stamping them would present hour-old numbers as current.

So a dimmed gauge means "nothing has moved for a while", which on a quiet account is
simply true — and harmless, since nothing is being consumed.

Before the command is installed nothing is rendered at all, and the API reports
`NOT_CONFIGURED`. That is not an error state.

### Second source: the account API (optional, off by default)

The statusline source has one structural hole: it only sees what a **local** Claude
Code session reports. Quota spent on another machine, or while no session was open,
is invisible — the reading just ages. Anthropic's account endpoint
(`GET /api/oauth/usage`) closes that hole, and it is also the **only** route to the
**per-model weekly windows** (Fable, Opus, …) that the gauge shows as thin rows
under the two bars.

It is off by default, because it needs a credential and an outbound request — the
two things the shipped design deliberately did without.

```yaml
herdr-watch:
  claude-usage:
    source: push        # push (default) | pull | auto
```

| `source` | what runs | what you get |
|---|---|---|
| `push` | statusline hook only | today's behaviour: no credential read, no outbound request |
| `pull` | account API only | figures that advance without a local session, plus per-model windows; the hook's readings are **not** published |
| `auto` | both | each publishes independently and the **most recently observed** reading wins; the gauge labels which one you are looking at |

Under `auto` the two sources degrade independently: if the endpoint is unreachable
or rate-limiting, its last reading is served marked stale and the hook keeps
publishing — and vice versa. Every reading carries its provenance (`statusline` /
`account api`) next to the capture time in the UI, and as `source` on the SSE event,
`GET /api/claude-usage` and `GET /api/v1/snapshot/usage`.

**Per-model windows are not tied to the winner.** They exist only in the account API's
answer, while the hook usually wins the freshness comparison — it updates whenever the
figures move, against a 5-minute poll. So the model rows are carried from the newest
*usable* account reading and stay put while the statusline reading is the one on
screen; the two windows, the source label and the capture time still belong to the
winner. When the account API degrades, its reading is marked stale and the model rows
go with it, rather than freezing on screen forever.

### Turning it on without touching the jar

Every key below is ordinary Quarkus config, so **environment variables work** — the
same route `TELEGRAM_*` and `QUARKUS_HTTP_PORT` already take. The name is the config
key uppercased with every non-alphanumeric character replaced by `_`:

```bash
export HERDR_WATCH_CLAUDE_USAGE_SOURCE=auto                        # push | pull | auto
export HERDR_WATCH_CLAUDE_USAGE_PULL_IMPERSONATE_CLAUDE_CLI=true   # pull will not start without it
java -jar herdr-watch-1.0.0-SNAPSHOT-runner.jar
```

| config key | environment variable |
|---|---|
| `herdr-watch.claude-usage.source` | `HERDR_WATCH_CLAUDE_USAGE_SOURCE` |
| `herdr-watch.claude-usage.pull.impersonate-claude-cli` | `HERDR_WATCH_CLAUDE_USAGE_PULL_IMPERSONATE_CLAUDE_CLI` |
| `herdr-watch.claude-usage.pull.poll-interval` | `HERDR_WATCH_CLAUDE_USAGE_PULL_POLL_INTERVAL` |
| `herdr-watch.claude-usage.pull.credentials-file` | `HERDR_WATCH_CLAUDE_USAGE_PULL_CREDENTIALS_FILE` |

System properties work the same way and win over the environment:
`-Dherdr-watch.claude-usage.source=auto`.

**Confirm it started** — one INFO line at boot names the endpoint and the fingerprint:

```
claude usage pull: enabled, endpoint https://api.anthropic.com/api/oauth/usage, poll 5m (client fingerprint: claude-cli/2.1.251)
```

A WARN naming `impersonate-claude-cli=false` instead means the source refused to start
(see below) — that is the fail-closed path, not a malfunction. No line at all means
`source` never reached the app.

**`impersonate-claude-cli` — read this before turning pull on.**

```yaml
    pull:
      impersonate-claude-cli: false   # default; pull will not start without it
```

The endpoint keys its rate-limit bucket on the **client fingerprint**. Requests that
do not carry Claude Code's `User-Agent` land in a far stricter bucket
([claude-code#30930](https://github.com/anthropics/claude-code/issues/30930)), so a
usable poll means sending `claude-cli/<version> (external, cli)` — that is,
presenting as a first-party client that you are not.

That is a decision worth making knowingly, so it is a **separate flag** from
`source`, and it **fails closed**: with `source: pull`/`auto` and this flag left
`false`, the pull source refuses to start, logs why, and issues no request. It will
never quietly send our own User-Agent instead.

**The credential is read, never touched.** The pull source reuses the OAuth token
Claude Code already holds — macOS Keychain (service `Claude Code-credentials`),
otherwise `~/.claude/.credentials.json`. It never writes, refreshes or deletes it;
rotation stays Claude Code's job. On a `401` the store is simply re-read on the next
tick, so a rotation is picked up without a restart. The token never reaches a log
line, at any level. If the store holds several entries — it usually does — the one
that is unexpired and carries the `user:profile` scope is selected; a stale entry is
reported as "not configured" rather than retried.

**Rate limits are taken seriously.** A rejection answered with `Retry-After` always
beats our own schedule (we wait that long plus a margin), and the backoff ceiling is
deliberately above the endpoint's longest observed penalty (~22 min) — a lower cap
would mean the source could never recover. Polling is 5 min when healthy, never
overlapping, and a rate-limited pull degrades the gauge only: host frames, health and
everything else are untouched.

**To remove the credential dependency again:** set `source: push` (or delete the
`source` line). Nothing persists, nothing to unwind — the next start reads no
credential and makes no request.

### Configuration

```yaml
herdr-watch:
  claude-usage:
    state-file: ~/.config/herdr-watch/claude-usage.json   # what the hook writes
    poll-interval: 5s                                     # mtime check; parses only on change
    stale-after: 45m                                      # age at which a reading is marked stale
    source: push                                          # push | pull | auto (see above)
    pull:                                                 # only used when source = pull | auto
      impersonate-claude-cli: false                       # fails closed: pull will not start without it
      endpoint: https://api.anthropic.com/api/oauth/usage
      keychain-service: "Claude Code-credentials"         # macOS
      credentials-file: ~/.claude/.credentials.json       # headless hosts
      poll-interval: 5m
      backoff-floor: 1m
      backoff-cap: 2h                                     # MUST exceed the endpoint's penalty window
      retry-margin: 30s                                   # added on top of a server Retry-After
```

Colour bands (70 % warning, 90 % critical) live in `usage/UsageSeverity.java` and
are mirrored in `frontend/src/lib/theme.ts` — change them as a pair.

Embedded clients that cannot hold an SSE connection can poll
`GET /api/v1/snapshot/usage` instead; see §4a of
`docs/api/herdr-watch-snapshot-protocol.md`.

---

## Notifications (Telegram)

herdr-watch can push a Telegram message when an agent **needs input** (status
`blocked`) or **finishes a task** (status `done`). Messages fire only on the
status *transition*, so a still-blocked agent isn't re-sent; the first poll after
startup is a silent baseline.

Enable it with environment variables (off by default; secrets are never written to
the host state file):

```bash
export TELEGRAM_ENABLED=true
export TELEGRAM_BOT_TOKEN=123456:ABC...      # from @BotFather
export TELEGRAM_CHAT_ID=987654321            # target chat/user id
cd backend && ./mvnw quarkus:dev
```

Fine-tune which transitions notify in `application.yaml` under
`herdr-watch.telegram` (`notify-blocked`, `notify-done`). Every notification is
also logged at INFO (`telegram: ⛔ needs input — …`), so you can confirm behaviour
without a real bot.

---

## Troubleshooting / logs

The backend logs each source's lifecycle — one line per **state change** (no
per-poll spam), so it's clear what each host is doing. Typical lines:

```
[local] source starting — target=local, herdr=/opt/homebrew/bin/herdr, poll=2s, reconnect=5s
[local] connected to local — 7 workspace(s), 5 agent(s)
[dqa1] cannot reach ssh:dqa1 (…) — retry in 5s. check: passwordless SSH to dqa1 (BatchMode), host reachable, herdr in PATH (or herdr-path), jq installed on the remote
```

| log line | meaning | what to check |
|---|---|---|
| `connected to …` | frames flowing | — |
| `reachable but herdr returned no data` (degraded) | SSH/shell ok, but herdr gave nothing | herdr installed & in `PATH` (or set `herdr-path`), `jq` present, and a herdr session is actually running for that user |
| `cannot reach …` (unreachable) | ssh/process failed | passwordless SSH (`BatchMode`), host reachable — then the herdr/jq checks above |

Set `quarkus.log.category."com.payneteasy.herdrwatch".level=DEBUG` to also see the
exact launch command per source (`[id] exec: ssh … <frame>`).

Slow or disconnected SSE clients no longer crash the stream: they drop intermediate
frames (a `DEBUG SSE client slow` note) and catch up on the next update.

---

## Layout

```
herdr-watch/
├── backend/     Quarkus 3.15 / Java 21 — SSH/local polling, Registry, SSE, host CRUD + hot reconnect
│   └── mvnw     Maven Wrapper (3.9.9) — use if system Maven < 3.8.6
├── frontend/    Vite + React + TypeScript + Tailwind + shadcn/ui
├── handoff/     design mockups, original spec (CLAUDE_CODE_INSTRUCTIONS.md), prompt & compact-screen handoff — reference only
├── statusline-rust/  herdr-watch-statusline — the Claude Code status line + quota capture
├── scripts/     maintenance helpers
├── README.md
└── CLAUDE.md
```

---

## Dev notes

- `cd frontend && npm run build` type-checks (`tsc`) and produces a production
  bundle; `npm run typecheck` runs the type-check alone.
- **Tests:** backend `cd backend && ./mvnw test` (JUnit + `@QuarkusTest`; the `test`
  profile disables Quinoa and all bootstrap hosts, so no ssh/herdr is spawned).
  Frontend `cd frontend && npm test` (Vitest + Testing Library). Both run in CI.
  The status line binary has its own suite, run in CI:
  `cargo test --manifest-path statusline-rust/Cargo.toml`.
- The frontend is driven entirely by SSE + REST — no hardcoded data.
- Keep the Source abstraction and the one-ssh-connection-per-host model intact;
  a realtime source would slot in behind the same interface.
