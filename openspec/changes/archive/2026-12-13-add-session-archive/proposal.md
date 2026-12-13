# Add session archive and Sessions screen

## Why

The herdr server on the developer Mac uses noticeable CPU because every agent session ever opened stays alive as panes in one herdr session. There is no way to put an idle agent conversation away and get it back later. Coding agents can already resume their own conversations from a session id (`claude --resume <id>`, `codex resume <id>`, `opencode --session <id>`), so archiving needs only two facts: the exact working directory and the agent session id. herdr-watch already sees every agent on every machine, which makes it the natural place to archive a session, close its terminal, and later restore it through whichever runtime is in use (herdr TUI, herdr-core or Rex).

The web UI also has no routing: after a page reload the user always lands on the first screen, which gets in the way of a second screen.

## What Changes

- **Session records.** herdr-watch persists a record for every agent session it sees: machine, backend, agent kind, agent session id, cwd, workspace label, branch, launch arguments, state, and timestamps (first seen, last activity, archived, restored).
- **Archive action.** Archiving checks that the agent is `idle` or `done`, saves the record (and optionally a copy of the agent transcript), then closes the terminal through the backend adapter.
- **Restore action.** Restoring checks that the session is not already running, opens a terminal in the saved cwd through a backend adapter, and runs the agent's resume command with the saved launch arguments.
- **Backend adapters.** One interface (`listAgents`, `closeSession`, `openSession`) with implementations for herdr TUI (first), herdr-core and Rex.
- **Sessions screen.** A new screen with a table of active and archived sessions: a state badge, filtering by state and text, sorting by any sortable column, and per-user settings for which columns are shown and in what order.
- **Client-side routing.** URL routes for each screen, with table state kept in query parameters, so a reload or a shared link opens the same screen with the same filter and sort.

## Capabilities

### New Capabilities

- `session-archive`: persisting agent session records, archiving, restoring, backend adapters, resume command templates.
- `sessions-screen`: the Sessions table UI, filtering, sorting, column preferences, row actions.
- `ui-routing`: client-side routes, URL-held view state, server-side SPA fallback.

### Modified Capabilities

None. The existing agents view and the JSON API used by herdr-glance and the Android client keep their current behaviour.

## Impact

- **Backend (Quarkus):** new persistence for session records, new REST endpoints under `/api/sessions`, adapter layer for herdr TUI / herdr-core / Rex, SPA fallback for non-API paths.
- **Frontend (React):** router dependency, new `/sessions` route, new table component with preferences stored in `localStorage`.
- **Machines:** archive/restore runs commands on the target machine over the existing SSH channel (`herdr pane close`, `herdr workspace create`, `hc run`, file copy of transcripts).
- **Agent configuration:** Claude Code deletes old transcripts after `cleanupPeriodDays` (30 by default); long-lived archives need either a larger value or the transcript backup option.
