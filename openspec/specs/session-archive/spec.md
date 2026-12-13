# session-archive Specification

## Purpose

Records every agent conversation herdr-watch sees, one record per conversation per session
store, and lets an idle conversation be archived — its terminal closed after everything needed to
resume it is saved — and later restored into the same conversation, in the same directory, with the
same launch flags, through whichever runtime the session store is reached by.

## Requirements

### Requirement: Session records are persisted

The system SHALL persist one session record per conversation, keyed by session store, canonical agent kind and agent session id, for every agent that reports a native session id, and SHALL update it on every poll while the session is active. A session store is one user's agent storage on one machine; every host that reaches that store shares its records.

#### Scenario: New agent is seen

- **WHEN** a poll returns an agent with a session id that has no record
- **THEN** a record is created with state `ACTIVE`, the agent's cwd, workspace label, backend, launch arguments and `firstSeenAt = now`

#### Scenario: Same conversation through two hosts

- **WHEN** herdr and Rex on the same Mac, both in session store `local`, show the same Claude Code session id
- **THEN** there is one record for it, and the table shows where it is open

#### Scenario: Agent becomes busy

- **WHEN** a poll shows the agent's status change to `working`
- **THEN** `lastActivityAt` is set to the poll time

#### Scenario: Agent without a session id

- **WHEN** a poll returns an agent without a session id
- **THEN** no record is created and the agent is shown only in the live agents view

### Requirement: Archive an idle session

The system SHALL archive an active session only when its last status is `idle` or `done`, unless the request explicitly forces it, and SHALL close the session's terminal through the backend adapter after the record is saved.

#### Scenario: Archive an idle agent

- **WHEN** the user archives a session whose status is `idle`
- **THEN** the record is saved with state `ARCHIVED` and `archivedAt = now`, and the terminal is closed on the machine

#### Scenario: Archive a working agent

- **WHEN** the user archives a session whose status is `working` or `blocked` without `force`
- **THEN** the request is rejected with HTTP 409 and nothing is closed

#### Scenario: Close fails

- **WHEN** the backend fails to close the terminal
- **THEN** the record returns to state `ACTIVE` with `lastError` set

### Requirement: Session stores

The system SHALL assign every host to a session store: local hosts to the store `local` by default, each remote host to a store of its own unless the user gives several hosts the same store name. When a host's connection settings change, its store binding SHALL be unconfirmed and archive and restore through that host SHALL be refused until the user confirms it.

#### Scenario: Local herdr and Rex

- **WHEN** a local herdr host and a local Rex host are configured without a store name
- **THEN** both belong to the store `local`

#### Scenario: Host re-pointed

- **WHEN** the user changes the ssh target or socket path of a host
- **THEN** archive and restore through that host answer HTTP 409 until the user confirms its session store

### Requirement: Transcript backup

The system SHALL copy the agent transcript into herdr-watch storage when archiving, enabled by default, SHALL cancel the archive when a requested backup fails, and SHALL copy it back to the machine before restore if the original is missing.

#### Scenario: Backup on archive

- **WHEN** transcript backup is enabled and a Claude Code session is archived
- **THEN** `~/.claude/projects/<encoded cwd>/<session id>.jsonl` is copied from the machine and its storage path is saved in the record

#### Scenario: Transcript removed by cleanup

- **WHEN** a session is restored and its transcript no longer exists on the machine but a backup does
- **THEN** the backup is copied back to the original path before the agent is started

### Requirement: Restore an archived session

The system SHALL restore an archived session into a host the user picks among the hosts of the record's session store whose adapter can open terminals, by opening a terminal in the saved cwd and running the resolved resume command, and SHALL refuse to restore a session that is already running on any host of that store or whose state there is unknown.

#### Scenario: Restore succeeds

- **WHEN** the user restores an archived Claude Code session
- **THEN** a terminal is opened in the saved cwd, `claude <launch args> --resume <id>` is run, and once an agent with that session id appears the record becomes `ACTIVE` with `restoredAt = now`

#### Scenario: Restore into another runtime

- **WHEN** a session archived from herdr is restored and the user picks a Rex host of the same session store
- **THEN** the terminal is opened in Rex (once the Rex adapter is implemented; until then this target is shown disabled)

#### Scenario: Session already running

- **WHEN** a live agent on any host of the same session store already reports the same session id
- **THEN** the restore is rejected with HTTP 409

#### Scenario: Restore times out

- **WHEN** no agent with the session id appears within the restore timeout
- **THEN** the record becomes `FAILED` with `lastError` set and stays restorable

#### Scenario: Working directory is gone

- **WHEN** the saved cwd does not exist on the machine
- **THEN** the restore is rejected with an error naming the missing directory

### Requirement: Resume command resolution

The system SHALL build the resume command from the backend-reported resume command when present, otherwise from a configured template per agent kind with the saved launch arguments, and SHALL refuse restore when neither exists.

#### Scenario: Template with launch arguments

- **WHEN** a Codex record has launch arguments `["--model", "o4"]` and no reported resume command
- **THEN** the command is `codex --model o4 resume <id>`

#### Scenario: Unknown agent kind

- **WHEN** a record's agent kind has no template and no reported resume command
- **THEN** restore is rejected with an error naming the agent kind

### Requirement: Backend adapters

The system SHALL access herdr TUI, herdr-core and Rex through one adapter interface providing list, close and open operations, and SHALL record which backend each session belongs to.

#### Scenario: herdr TUI backend

- **WHEN** a session record has backend `HERDR_TUI`
- **THEN** archive and restore act on the same herdr instance the host is read from, over the same transport: socket API requests for a host with data source `SOCKET`, `herdr` CLI commands for a host with data source `COMMAND`

#### Scenario: Backend not implemented

- **WHEN** archive or restore is requested for a backend whose adapter is not implemented
- **THEN** the request is rejected with HTTP 501 and the action is disabled in the UI

### Requirement: Sessions API

The system SHALL expose session records over REST under `/api/sessions` with list, get, archive, restore, update (launch arguments, note) and delete operations.

#### Scenario: List with filter and sort

- **WHEN** a client calls `GET /api/sessions?state=archived&sort=archivedAt:desc`
- **THEN** only archived records are returned, newest archive first, each with its live status merged in for active records

#### Scenario: Delete an archived record

- **WHEN** a client deletes an archived record
- **THEN** the record and its transcript backup are removed, and the agent's own transcript on the machine is left untouched
