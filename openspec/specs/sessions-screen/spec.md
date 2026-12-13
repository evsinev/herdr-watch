# sessions-screen Specification

## Purpose

A Sessions screen in the herdr-watch web UI that lists active and archived agent sessions in
one table, with filtering, sorting, per-browser column preferences and row actions to archive,
restore, copy the resume command and delete.

## Requirements

### Requirement: Sessions table

The UI SHALL provide a Sessions screen that lists active and archived session records in one table, with a state badge on each row.

#### Scenario: Mixed list

- **WHEN** the user opens the Sessions screen
- **THEN** active and archived sessions are shown together, each row marked `Active`, `Archived`, `Restoring` or `Failed`, and active rows also show the live agent status

### Requirement: Available columns

The table SHALL offer at least these columns: state, live status, agent, workspace label, cwd, machine, backend, session id, branch, launch arguments, last activity, archived at, restored at, first seen, note, actions.

#### Scenario: Default columns

- **WHEN** the user opens the screen with no saved preferences
- **THEN** state, agent, workspace label, cwd, machine, last activity, archived at and actions are visible, in that order

#### Scenario: Session id column

- **WHEN** the session id column is visible
- **THEN** it shows a shortened id with a copy button that copies the full id

### Requirement: Filtering

The table SHALL filter by state (all, active, archived) and by free text matched against cwd, workspace label, session id and branch, and SHALL allow filtering by machine and agent kind.

#### Scenario: Show only archived

- **WHEN** the user selects the `Archived` state filter
- **THEN** only archived rows are shown and the URL contains `state=archived`

#### Scenario: Text filter

- **WHEN** the user types `paynet-17` into the filter
- **THEN** only rows whose cwd, label, session id or branch contain `paynet-17` are shown

### Requirement: Sorting

The table SHALL sort by any column marked sortable, in both directions, with last activity descending as the default.

#### Scenario: Sort by archive date

- **WHEN** the user clicks the `Archived at` column header
- **THEN** rows are sorted by archive date, rows without an archive date go last, and the URL contains `sort=archivedAt:desc` or `sort=archivedAt:asc`

### Requirement: Column preferences

The UI SHALL let the user choose which columns are visible and in what order, SHALL save this choice in the browser, and SHALL offer a reset to defaults.

#### Scenario: Hide and reorder

- **WHEN** the user hides the `machine` column and moves `cwd` before `agent`, then reloads the page
- **THEN** the table shows the same columns in the same order

#### Scenario: New column after upgrade

- **WHEN** a new version adds a column that is not in the saved preferences
- **THEN** the saved order is kept and the new column is added at the end, hidden

#### Scenario: Reset

- **WHEN** the user chooses reset in the preferences dialog
- **THEN** the default columns and order are restored

### Requirement: Row actions

The table SHALL offer archive on active rows, restore on archived and failed rows, and copy resume command and delete on archived rows, with a confirmation before archive and delete.

#### Scenario: Archive from the table

- **WHEN** the user clicks archive on an idle active row
- **THEN** a confirmation shows the last lines of the pane, and after confirming the row changes to `Archived`

#### Scenario: Archive not allowed

- **WHEN** an active row's status is `working` or `blocked`
- **THEN** the archive action is disabled with a tooltip explaining why

#### Scenario: Pick where to restore

- **WHEN** the user clicks restore on an archived row
- **THEN** a dialog offers the hosts of the record's session store, the last host preselected, hosts whose adapter cannot open shown disabled with the reason

#### Scenario: Restore from the table

- **WHEN** the user clicks restore on an archived row
- **THEN** the row shows `Restoring` and changes to `Active` once the agent reappears, or to `Failed` with the error

#### Scenario: Copy resume command

- **WHEN** the user chooses copy resume command on an archived row
- **THEN** the clipboard gets `cd '<cwd>' && <resolved resume command>`
