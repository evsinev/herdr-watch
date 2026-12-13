import {
  COLUMNS,
  DEFAULT_VISIBLE,
  archiveBlock,
  defaultPrefs,
  filterSessions,
  machineOf,
  machinesOf,
  mergePrefs,
  parseQuery,
  restoreBlock,
  restoreTargets,
  sortSessions,
  toParams,
} from "./sessions";
import { archived, placement, server, session } from "@/test/sessionFixtures";

describe("column preferences", () => {
  it("default columns are the spec's, in its order", () => {
    const visible = defaultPrefs().columns.filter((c) => c.visible).map((c) => c.id);
    expect(visible).toEqual(["state", "agent", "workspace", "cwd", "machine", "lastActivity", "archivedAt", "actions"]);
    expect(visible).toEqual(DEFAULT_VISIBLE);
  });

  it("keeps the saved order, drops unknown ids and appends new columns hidden", () => {
    const saved = {
      columns: [
        { id: "cwd", visible: true },
        { id: "gone-column", visible: true },
        { id: "agent", visible: false },
        { id: "cwd", visible: false },
      ],
      pageSize: 25,
    };
    const merged = mergePrefs(saved);
    expect(merged.columns.slice(0, 2)).toEqual([
      { id: "cwd", visible: true },
      { id: "agent", visible: false },
    ]);
    expect(merged.columns).toHaveLength(COLUMNS.length);
    expect(merged.columns.slice(2).every((c) => !c.visible)).toBe(true);
    expect(merged.pageSize).toBe(25);
    expect(mergePrefs("garbage")).toEqual(defaultPrefs());
  });
});

describe("view query in the URL", () => {
  it("round-trips and keeps links short", () => {
    const v = parseQuery(new URLSearchParams("state=archived&sort=archivedAt:desc&q=nuc"));
    expect(v.state).toBe("archived");
    expect(v.sort).toEqual({ field: "archivedAt", desc: true });
    expect(v.q).toBe("nuc");
    expect(toParams(v).toString()).toBe("state=archived&q=nuc&sort=archivedAt%3Adesc");
    expect(toParams(parseQuery(new URLSearchParams())).toString()).toBe("");
  });

  it("ignores unknown or unsortable sort fields", () => {
    expect(parseQuery(new URLSearchParams("sort=note:asc")).sort).toEqual({ field: "lastActivity", desc: true });
    expect(parseQuery(new URLSearchParams("state=weird")).state).toBe("all");
  });
});

describe("filter and sort", () => {
  const rows = [
    session({ id: "a", lastActivityAt: 300, cwd: "/Users/u/svn/paynet-17" }),
    archived("x", 400, { lastActivityAt: 200 }),
    archived("y", 150, { lastActivityAt: 100 }),
    session({ id: "b", lastActivityAt: 500, agentKind: "codex" }),
  ];

  it("filters by state, text, agent and machine", () => {
    const q = parseQuery(new URLSearchParams());
    expect(filterSessions(rows, { ...q, state: "archived" }).map((s) => s.id)).toEqual(["x", "y"]);
    expect(filterSessions(rows, { ...q, q: "PAYNET-17" }).map((s) => s.id)).toEqual(["a"]);
    expect(filterSessions(rows, { ...q, agent: "codex" }).map((s) => s.id)).toEqual(["b"]);
    expect(filterSessions(rows, { ...q, machine: "nuc" })).toEqual([]);
  });

  it("treats an empty string as empty too", () => {
    const r = [session({ id: "e", branch: "" }), session({ id: "m", branch: "main" }), session({ id: "n", branch: null })];
    expect(sortSessions(r, { field: "branch", desc: false }).map((s) => s.id)[0]).toBe("m");
    expect(sortSessions(r, { field: "branch", desc: true }).map((s) => s.id)[0]).toBe("m");
  });

  it("knows every host a session is open on", () => {
    const s = session({ placements: [placement({ hostId: "a" }), placement({ hostId: "b" })] });
    expect(machinesOf(s)).toEqual(["a", "b"]);
    expect(machineOf(s)).toBe("a, b");
    expect(machinesOf(archived("x", 1, { lastPlacement: placement({ hostId: "nuc" }) }))).toEqual(["nuc"]);
  });

  it("sorts with empty values last in both directions", () => {
    expect(sortSessions(rows, { field: "archivedAt", desc: true }).map((s) => s.id)).toEqual(["x", "y", "b", "a"]);
    expect(sortSessions(rows, { field: "archivedAt", desc: false }).map((s) => s.id)).toEqual(["y", "x", "b", "a"]);
    expect(sortSessions(rows, { field: "lastActivity", desc: true }).map((s) => s.id)).toEqual(["b", "a", "x", "y"]);
  });
});

describe("action availability", () => {
  it("archive explains why it is off", () => {
    expect(archiveBlock(session())).toBeNull();
    expect(archiveBlock(session({ placements: [placement({ status: "working" })] }))).toMatch(/working/);
    expect(archiveBlock(session({ placements: [placement({ status: "blocked" })] }))).toMatch(/waiting for input/);
    expect(archiveBlock(session({ placements: [placement({ fresh: false })] }))).toMatch(/unknown/);
    expect(archiveBlock(session({ placements: [placement({ confirmed: false })] }))).toMatch(/not confirmed/);
    expect(archiveBlock(session({ placements: [placement(), placement({ paneId: "w2:p1" })] }))).toMatch(/2 places/);
    expect(archiveBlock(session({ placements: [placement({ backend: "REX" })] }))).toBeNull();
    expect(archiveBlock(session({ placements: [placement({ backend: "HERDR_CORE" })] }))).toBeNull();
    expect(archiveBlock(session({ placements: [placement({ backend: "SOMETHING_NEW" })] }))).toMatch(/cannot archive/);
    expect(archiveBlock(session({ placements: [] }))).toMatch(/not open anywhere/);
    expect(archiveBlock(session({ cwd: null }))).toMatch(/directory/);
    // разрешено только idle/done: неизвестный статус — не свободен
    expect(archiveBlock(session({ placements: [placement({ status: "unknown" })] }))).toMatch(/unknown/);
    expect(archiveBlock(session({ placements: [placement({ status: null })] }))).toMatch(/unknown/);
    expect(archiveBlock(session({ placements: [placement({ status: "done" })] }))).toBeNull();
  });

  it("restore needs a resolvable command", () => {
    expect(restoreBlock(archived("x", 1))).toBeNull();
    expect(restoreBlock(archived("x", 1, { resumeCommandLine: null }))).toMatch(/unknown/);
    expect(restoreBlock(session())).toMatch(/Only archived/);
  });

  it("restore targets are the hosts of the same store, last host first, herdr and Rex alike", () => {
    const s = archived("x", 1, { lastPlacement: placement({ hostId: "local2" }) });
    const targets = restoreTargets(s, [
      server({ id: "local" }),
      server({ id: "local2" }),
      server({ id: "m1", dataSource: "rex" }),
      server({ id: "nuc", effectiveSessionStore: "host:nuc", local: false }),
      server({ id: "off", enabled: false }),
      server({ id: "moved", sessionStoreConfirmed: false }),
    ]);
    expect(targets.map((t) => t.server.id)).toEqual(["local2", "local", "m1", "moved"]);
    expect(targets.find((t) => t.server.id === "m1")?.disabledReason).toBeNull();
    expect(targets.find((t) => t.server.id === "moved")?.disabledReason).toMatch(/re-pointed/);
    expect(targets.find((t) => t.server.id === "local")?.disabledReason).toBeNull();
  });
});
