import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from "react-router";
import { vi } from "vitest";
import { SessionsView } from "./SessionsView";
import { PREFS_KEY } from "@/lib/sessions";
import { archived, placement, server, session } from "@/test/sessionFixtures";

const api = vi.hoisted(() => ({
  sessions: [] as unknown[],
  servers: [] as unknown[],
  restore: vi.fn(),
  archive: vi.fn(),
  preview: vi.fn(),
}));

vi.mock("@/lib/api", () => ({
  getSessions: () => Promise.resolve(api.sessions),
  getServers: () => Promise.resolve(api.servers),
  previewSession: (...a: unknown[]) => api.preview(...a),
  archiveSession: (...a: unknown[]) => api.archive(...a),
  restoreSession: (...a: unknown[]) => api.restore(...a),
  deleteSession: () => Promise.resolve(),
  errorText: (e: unknown) => String(e),
}));

function Where() {
  const loc = useLocation();
  const nav = useNavigate();
  return (
    <>
      <output data-testid="url">{loc.pathname + loc.search}</output>
      <button onClick={() => nav(-1)}>browser back</button>
    </>
  );
}

function renderAt(url: string) {
  return render(
    <MemoryRouter initialEntries={[url]}>
      <Routes>
        <Route path="/sessions" element={<SessionsView />} />
        <Route path="/sessions/:id" element={<SessionsView />} />
      </Routes>
      <Where />
    </MemoryRouter>,
  );
}

const url = () => screen.getByTestId("url").textContent;
const stateTab = (name: RegExp) => within(screen.getByRole("group", { name: "State" })).getByRole("button", { name });
const bodyRows = () => within(screen.getAllByRole("rowgroup")[1]).getAllByRole("row");

beforeEach(() => {
  localStorage.clear();
  api.restore.mockReset().mockResolvedValue({});
  api.archive.mockReset().mockResolvedValue({});
  api.preview.mockReset().mockResolvedValue("$ claude\n> done");
  api.sessions = [
    session({ id: "active-a", workspaceLabel: "paynet 17", cwd: "/Users/u/svn/paynet-17", lastActivityAt: 300 }),
    session({ id: "busy-b", workspaceLabel: "busy", placements: [placement({ status: "working" })], liveStatus: "working", lastActivityAt: 400 }),
    archived("arch-x", 500, { workspaceLabel: "grafana nuc", lastActivityAt: 200 }),
    archived("arch-y", 100, { workspaceLabel: "cassandra", lastActivityAt: 100 }),
  ];
  api.servers = [server({ id: "local" }), server({ id: "m1", dataSource: "rex" })];
});

describe("Sessions screen", () => {
  it("opens with the filter, sort and search from a shared link", async () => {
    renderAt("/sessions?state=archived&sort=archivedAt:desc&q=nuc");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    expect(within(bodyRows()[0]).getByText("grafana nuc")).toBeInTheDocument();
    expect(stateTab(/Archived/)).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByRole("columnheader", { name: /Archived/ })).toHaveAttribute("aria-sort", "descending");
  });

  it("puts the state filter in the URL and back returns to All", async () => {
    renderAt("/sessions");
    await waitFor(() => expect(bodyRows()).toHaveLength(4));
    await userEvent.click(stateTab(/^Archived/));
    expect(url()).toBe("/sessions?state=archived");
    expect(bodyRows()).toHaveLength(2);
    await userEvent.click(screen.getByRole("button", { name: "browser back" }));
    expect(url()).toBe("/sessions");
    expect(bodyRows()).toHaveLength(4);
  });

  it("sorts by a header click, empty archive dates last", async () => {
    renderAt("/sessions");
    await waitFor(() => expect(bodyRows()).toHaveLength(4));
    await userEvent.click(within(screen.getByRole("columnheader", { name: /Archived/ })).getByRole("button"));
    expect(url()).toBe("/sessions?sort=archivedAt%3Adesc");
    const labels = bodyRows().map((r) => within(r).getAllByRole("cell")[2].textContent);
    expect(labels).toEqual(["grafana nuc", "cassandra", "busy", "paynet 17"]);
  });

  it("disables archive for a working agent with the reason as a tooltip", async () => {
    renderAt("/sessions?q=busy");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    const archive = within(bodyRows()[0]).getByRole("button", { name: "Archive" });
    expect(archive).toBeDisabled();
    expect(archive.parentElement).toHaveAttribute("title", expect.stringMatching(/working/));
  });

  it("archives after showing the pane preview, with the transcript copy on", async () => {
    renderAt("/sessions?q=paynet");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    await userEvent.click(within(bodyRows()[0]).getByRole("button", { name: "Archive" }));
    expect(await screen.findByText(/\$ claude/)).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: /Keep a copy of the transcript/ })).toBeChecked();
    await userEvent.click(screen.getByRole("button", { name: /Archive and close/ }));
    expect(api.archive).toHaveBeenCalledWith("active-a", { backup: true });
  });

  it("cannot archive before the pane preview arrives, nor after it fails", async () => {
    let resolvePreview: (t: string) => void = () => {};
    api.preview.mockReturnValueOnce(new Promise<string>((r) => (resolvePreview = r)));
    renderAt("/sessions?q=paynet");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    await userEvent.click(within(bodyRows()[0]).getByRole("button", { name: "Archive" }));
    const confirm = await screen.findByRole("button", { name: /Archive and close/ });
    expect(confirm).toBeDisabled();
    resolvePreview("$ claude\n> idle");
    await waitFor(() => expect(confirm).toBeEnabled());

    await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
    api.preview.mockRejectedValueOnce(new Error("pane gone"));
    await userEvent.click(within(bodyRows()[0]).getByRole("button", { name: "Archive" }));
    expect(await screen.findByText(/Could not read the pane/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Archive and close/ })).toBeDisabled();
    await userEvent.click(screen.getByRole("button", { name: "Retry" }));
    await waitFor(() => expect(screen.getByRole("button", { name: /Archive and close/ })).toBeEnabled());
    expect(api.archive).not.toHaveBeenCalled();
  });

  it("shows every host a session is open on, and offers each in the filter", async () => {
    api.sessions = [session({ id: "two", placements: [placement({ hostId: "a" }), placement({ hostId: "b", paneId: "w9:p1" })] })];
    renderAt("/sessions");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    expect(within(bodyRows()[0]).getByText("a, b")).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "b" })).toBeInTheDocument();
  });

  it("restores on a host of the same store, herdr or Rex", async () => {
    renderAt("/sessions?state=archived&q=cassandra");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    await userEvent.click(within(bodyRows()[0]).getByRole("button", { name: "Restore" }));
    const local = await screen.findByRole("radio", { name: /local/ });
    expect(local).toBeChecked();
    expect(screen.getByRole("radio", { name: /m1 · rex/ })).toBeEnabled();
    await userEvent.click(screen.getByRole("radio", { name: /m1 · rex/ }));
    await userEvent.click(screen.getByRole("button", { name: "Restore on m1" }));
    expect(api.restore).toHaveBeenCalledWith("arch-y", "m1");
  });

  it("copies the resume command of an archived row", async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", { value: { writeText }, configurable: true });
    renderAt("/sessions?state=archived&q=cassandra");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    await userEvent.click(within(bodyRows()[0]).getByRole("button", { name: "Copy command" }));
    expect(writeText).toHaveBeenCalledWith("cd '/Users/u/svn/arch-y' && 'claude' '--resume' 'arch-y'");
  });

  it("hides a column and keeps the choice after a reload", async () => {
    const view = renderAt("/sessions");
    await waitFor(() => expect(bodyRows()).toHaveLength(4));
    expect(screen.getByRole("columnheader", { name: /Machine/ })).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Columns" }));
    await userEvent.click(screen.getByRole("switch", { name: "Show Machine" }));
    await userEvent.click(screen.getByRole("button", { name: "Move CWD up" }));
    await userEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(screen.queryByRole("columnheader", { name: /Machine/ })).not.toBeInTheDocument();
    expect(JSON.parse(localStorage.getItem(PREFS_KEY)!).columns[2].id).toBe("cwd");

    view.unmount();
    renderAt("/sessions");
    await waitFor(() => expect(bodyRows()).toHaveLength(4));
    expect(screen.queryByRole("columnheader", { name: /Machine/ })).not.toBeInTheDocument();
    const headers = screen.getAllByRole("columnheader").map((h) => h.textContent);
    expect(headers.indexOf("CWD")).toBeLessThan(headers.indexOf("Workspace"));
  });

  it("names the runtime of each session in the Machine column", async () => {
    api.sessions = [
      session({ id: "h" }),
      session({ id: "r", placements: [placement({ hostId: "m1", backend: "REX", confirmed: true })] }),
    ];
    renderAt("/sessions");
    await waitFor(() => expect(bodyRows()).toHaveLength(2));
    expect(screen.getByText("herdr tui")).toBeInTheDocument();
    expect(screen.getByText("rex")).toBeInTheDocument();
  });

  it("opens all details and the terminal output from the workspace name, and keeps the URL", async () => {
    api.preview.mockResolvedValue("$ claude\n> working on the netbox import");
    renderAt("/sessions?q=paynet");
    await waitFor(() => expect(bodyRows()).toHaveLength(1));
    await userEvent.click(within(bodyRows()[0]).getByRole("link", { name: "paynet 17" }));
    expect(url()).toBe("/sessions/active-a?q=paynet");
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("active-a-21516b77-75b7-44b1-8001")).toBeInTheDocument();
    expect(within(dialog).getByText("/Users/u/svn/paynet-17")).toBeInTheDocument();
    expect(await within(dialog).findByText(/working on the netbox import/)).toBeInTheDocument();
    expect(api.preview).toHaveBeenCalledWith("active-a", 60);
    await userEvent.click(within(dialog).getByRole("button", { name: "Close" }));
    expect(url()).toBe("/sessions?q=paynet");
  });

  it("opens details from a direct link and does not read a terminal that is not open", async () => {
    renderAt("/sessions/arch-x");
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText(/there is no terminal to show/)).toBeInTheDocument();
    expect(api.preview).not.toHaveBeenCalled();
  });

  it("never shows the terminal of a session whose card is no longer open", async () => {
    let answerA: (t: string) => void = () => {};
    api.preview.mockImplementation((id: string) =>
      id === "active-a" ? new Promise<string>((r) => (answerA = r)) : Promise.resolve("terminal of B"),
    );
    api.sessions = [
      session({ id: "active-a", workspaceLabel: "A" }),
      session({ id: "active-b", workspaceLabel: "B", placements: [placement({ paneId: "w2:p1" })] }),
    ];
    renderAt("/sessions/active-a");
    const cardA = await screen.findByRole("dialog");
    await userEvent.click(within(cardA).getByRole("button", { name: "Close" }));   // карточка A закрыта
    await waitFor(() => expect(url()).toBe("/sessions"));
    await userEvent.click(screen.getByRole("link", { name: "B" }));
    expect(await screen.findByText("terminal of B")).toBeInTheDocument();
    answerA("terminal of A");   // запоздавший ответ A
    await new Promise((r) => setTimeout(r, 20));
    expect(screen.queryByText("terminal of A")).not.toBeInTheDocument();
  });
});
