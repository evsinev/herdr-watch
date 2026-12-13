import { render, screen, within } from "@testing-library/react";
import { archived } from "@/test/sessionFixtures";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { vi } from "vitest";
import App from "./App";

// The routes, not the data: no SSE or REST in these tests.
vi.mock("@/hooks/useSse", () => ({
  useSse: () => ({ hosts: new Map(), usage: null, connected: true }),
}));
vi.mock("@/hooks/useLocalHosts", () => ({ useLocalHosts: () => new Set<string>() }));
const api = vi.hoisted(() => ({ sessions: [] as unknown[] }));
vi.mock("@/lib/api", () => ({
  getServers: () => Promise.resolve([]),
  getSessions: () => Promise.resolve(api.sessions),
  previewSession: () => Promise.resolve(""),
  errorText: (e: unknown) => String(e),
}));

function Where() {
  const { pathname } = useLocation();
  return <output data-testid="path">{pathname}</output>;
}

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
      <Where />
    </MemoryRouter>,
  );
}

const path = () => screen.getByTestId("path").textContent;
const nav = () => screen.getByRole("navigation");

// Each screen's own content, so a route that renders nothing (or the wrong view) fails.
const monitorShown = () => screen.getByText(/no hosts · waiting for stream/);
const settingsShown = () => screen.getByRole("heading", { name: "Hosts" });
const compactToolbar = () => screen.queryByText(/Fullscreen/);

describe("screen routes", () => {
  it("redirects / to /monitor", () => {
    renderAt("/");
    expect(path()).toBe("/monitor");
    expect(monitorShown()).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Monitor" })).toHaveAttribute("aria-current", "page");
  });

  it("keeps /agents as an alias of /monitor", () => {
    renderAt("/agents");
    expect(path()).toBe("/monitor");
    expect(monitorShown()).toBeInTheDocument();
  });

  it("renders the screen of the URL it is loaded on", () => {
    renderAt("/sessions");
    expect(path()).toBe("/sessions");
    expect(screen.getByRole("heading", { name: "Sessions" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sessions" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Monitor" })).not.toHaveAttribute("aria-current");
  });

  it("renders Compact on /compact with its toolbar", () => {
    renderAt("/compact");
    expect(compactToolbar()).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Compact" })).toHaveAttribute("aria-current", "page");
  });

  it("renders Settings on /settings", () => {
    renderAt("/settings");
    expect(settingsShown()).toBeInTheDocument();
  });

  it("opens a session's details from its own URL (reload or shared link)", async () => {
    api.sessions = [archived("rec-1", 1, { workspaceLabel: "grafana" })];
    renderAt("/sessions/rec-1?state=archived");
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByRole("heading", { name: "grafana" })).toBeInTheDocument();
    expect(path()).toBe("/sessions/rec-1");
    api.sessions = [];
  });

  it("shows not-found with a link to /monitor for an unknown path", () => {
    renderAt("/nope/deeper");
    expect(screen.getByRole("heading", { name: "Not found" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Go to Monitor" })).toHaveAttribute("href", "/monitor");
  });

  it("navigates between screens with links", async () => {
    renderAt("/monitor");
    expect(monitorShown()).toBeInTheDocument();
    await userEvent.click(screen.getByRole("link", { name: "Settings" }));
    expect(path()).toBe("/settings");
    expect(settingsShown()).toBeInTheDocument();
    expect(screen.queryByText(/no hosts · waiting for stream/)).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Settings" })).toHaveAttribute("aria-current", "page");
  });

  it("keeps the kiosk URL /compact/full without the header", () => {
    renderAt("/compact/full");
    expect(path()).toBe("/compact/full");
    expect(screen.queryByRole("navigation")).not.toBeInTheDocument();
    // the forced view has no toolbar — only the board
    expect(compactToolbar()).not.toBeInTheDocument();
  });

  it("leaves the kiosk view for /compact on Escape", async () => {
    renderAt("/compact/full");
    await userEvent.keyboard("{Escape}");
    expect(path()).toBe("/compact");
    expect(nav()).toBeInTheDocument();
    expect(compactToolbar()).toBeInTheDocument();
  });
});
