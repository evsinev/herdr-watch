# ui-routing Specification

## Purpose

Gives every screen of the herdr-watch web UI its own URL and keeps table view state in the
query string, so a reload or a shared link opens the same screen in the same state; the server
answers client routes with the frontend.

## Requirements

### Requirement: Screen routes

The UI SHALL give every screen its own URL path and SHALL render the screen that matches the current URL on load.

#### Scenario: Reload on the Sessions screen

- **WHEN** the user is on `/sessions` and reloads the page
- **THEN** the Sessions screen is shown, not the first screen

#### Scenario: Root path

- **WHEN** the user opens `/`
- **THEN** the UI redirects to `/monitor`, and `/agents` also redirects to `/monitor`

#### Scenario: Unknown path

- **WHEN** the user opens a path that matches no screen
- **THEN** a not-found view with a link to `/monitor` is shown

#### Scenario: Kiosk URL

- **WHEN** the user opens `/compact/full`
- **THEN** the Compact screen is shown fullscreen without the header, as before

### Requirement: View state in the URL

The UI SHALL keep table filter, sort and search text in query parameters and SHALL restore them from the URL on load, and browser back and forward SHALL move between these states.

#### Scenario: Shared link

- **WHEN** the user opens `/sessions?state=archived&sort=archivedAt:desc&q=nuc`
- **THEN** the table opens with the archived filter, sorted by archive date descending, filtered by `nuc`

#### Scenario: Back button

- **WHEN** the user changes the state filter from `All` to `Archived` and presses back
- **THEN** the filter returns to `All`

### Requirement: Server-side SPA fallback

The server SHALL return the frontend's `index.html` for any GET request outside `/api` and static assets, so that client routes survive a reload.

#### Scenario: Direct request to a client route

- **WHEN** the browser requests `/sessions` from the server
- **THEN** the response is `index.html` with HTTP 200

#### Scenario: Unknown API path

- **WHEN** a client requests an unknown path under `/api`
- **THEN** the response is HTTP 404, not `index.html`
