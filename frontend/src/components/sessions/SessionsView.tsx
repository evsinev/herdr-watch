import { useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useParams, useSearchParams } from "react-router";
import {
  flexRender,
  getCoreRowModel,
  useReactTable,
  type ColumnDef as TableColumn,
} from "@tanstack/react-table";
import { getServers } from "@/lib/api";
import type { ServerView, SessionState, SessionView } from "@/lib/types";
import {
  COLUMNS,
  absolute,
  ago,
  archiveBlock,
  filterSessions,
  loadPrefs,
  machineOf,
  machinesOf,
  parseQuery,
  restoreBlock,
  runtimeLabel,
  savePrefs,
  shortId,
  sortSessions,
  toParams,
  type ColumnId,
  type SessionPrefs,
  type StateFilter,
  type ViewQuery,
} from "@/lib/sessions";
import { useSessions } from "@/hooks/useSessions";
import { STATUS, badgeStyle, statusOf } from "@/lib/theme";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { ColumnsDialog } from "./ColumnsDialog";
import { ArchiveDialog, DeleteDialog, RestoreDialog } from "./SessionDialogs";
import { SessionDetails } from "./SessionDetails";

const STATE_COLOR: Record<SessionState, string> = {
  ACTIVE: "#c8ccd2",
  ARCHIVING: STATUS.working.color,
  RESTORING: STATUS.working.color,
  ARCHIVED: "#7a808a",
  FAILED: STATUS.blocked.color,
};

const STATE_TABS: { key: StateFilter; label: string }[] = [
  { key: "all", label: "All" },
  { key: "active", label: "Active" },
  { key: "archived", label: "Archived" },
];

/** Кнопка с подсказкой; выключенная кнопка не ловит наведение, поэтому title — на обёртке. */
function ActionButton({
  label,
  blocked,
  onClick,
  variant = "outline",
}: {
  label: string;
  blocked: string | null;
  onClick: () => void;
  variant?: "outline" | "primary" | "ghost" | "danger";
}) {
  return (
    <span title={blocked ?? undefined}>
      <Button size="sm" variant={variant} disabled={!!blocked} onClick={onClick} aria-label={label}>
        {label}
      </Button>
    </span>
  );
}

function CopyButton({ text, label }: { text: string; label: string }) {
  const [done, setDone] = useState(false);
  return (
    <button
      type="button"
      aria-label={label}
      className="rounded px-1 font-mono text-[11px] text-muted hover:text-ink-2"
      onClick={() => {
        void navigator.clipboard?.writeText(text).then(() => {
          setDone(true);
          setTimeout(() => setDone(false), 1200);
        });
      }}
    >
      {done ? "copied" : "copy"}
    </button>
  );
}

/**
 * Sessions — активные и архивные разговоры агентов (openspec change add-session-archive, раздел 5).
 * Фильтр, поиск и сортировка живут в URL (перезагрузка и ссылка открывают то же), колонки — в
 * localStorage. Действия проверяет сервер; здесь кнопки только выключаются заранее с подсказкой.
 */
export function SessionsView() {
  const [params, setParams] = useSearchParams();
  const { id: detailsId } = useParams();
  const navigate = useNavigate();
  const view = parseQuery(params);
  const search = params.toString() ? `?${params.toString()}` : "";
  const { sessions, error, loading, refresh } = useSessions();
  const [servers, setServers] = useState<ServerView[]>([]);
  const [prefs, setPrefs] = useState<SessionPrefs>(() => loadPrefs());
  const [columnsOpen, setColumnsOpen] = useState(false);
  const [archiveFor, setArchiveFor] = useState<SessionView | null>(null);
  const [restoreFor, setRestoreFor] = useState<SessionView | null>(null);
  const [deleteFor, setDeleteFor] = useState<SessionView | null>(null);

  useEffect(() => savePrefs(prefs), [prefs]);
  // хосты для диалога восстановления: при открытии и, пока он открыт, каждые 3 с — хост, ушедший
  // в UNREACHABLE, выключится в списке до нажатия
  useEffect(() => {
    const load = () => getServers().then(setServers).catch(() => {});
    void load();
    if (!restoreFor) return;
    const t = setInterval(load, 3000);
    return () => clearInterval(t);
  }, [restoreFor]);

  /** Смена фильтра — новая запись истории (назад вернёт прежний), набор текста — замена. */
  const update = (patch: Partial<ViewQuery>, replace = false) =>
    setParams(toParams({ ...view, ...patch }), { replace });

  const rows = useMemo(() => sortSessions(filterSessions(sessions, view), view.sort), [sessions, params]); // eslint-disable-line react-hooks/exhaustive-deps
  const counts = useMemo(() => {
    const base = filterSessions(sessions, { ...view, state: "all" });
    const active = base.filter((s) => s.state === "ACTIVE" || s.state === "ARCHIVING" || s.state === "RESTORING").length;
    return { all: base.length, active, archived: base.length - active };
  }, [sessions, params]); // eslint-disable-line react-hooks/exhaustive-deps
  const machines = useMemo(
    () =>
      [
        ...new Set(
          sessions.flatMap((s) => [...machinesOf(s), s.lastPlacement?.hostId, s.sessionStore]).filter((x): x is string => !!x),
        ),
      ].sort(),
    [sessions],
  );
  const agents = useMemo(() => [...new Set(sessions.map((s) => s.agentKind))].sort(), [sessions]);

  const done = () => {
    setArchiveFor(null);
    setRestoreFor(null);
    setDeleteFor(null);
    void refresh();
  };

  const cell = (id: ColumnId, s: SessionView): React.ReactNode => {
    switch (id) {
      case "state": {
        const live = s.state === "ACTIVE" && s.liveStatus;
        return (
          <div className="flex flex-col gap-1">
            <div className="flex items-center gap-2">
              <span
                className="rounded-[4px] px-2 py-0.5 font-mono text-[10.5px] font-medium uppercase tracking-[0.04em]"
                style={badgeStyle(STATE_COLOR[s.state])}
              >
                {s.state}
              </span>
              {live && (
                <span className="flex items-center gap-1 font-mono text-[11px]" style={{ color: statusOf(s.liveStatus).color }}>
                  <span className="h-[7px] w-[7px] rounded-full" style={{ background: statusOf(s.liveStatus).color }} />
                  {s.liveStatus}
                </span>
              )}
              {s.state === "RESTORING" && <span className="font-sans text-[11px] text-muted">waiting for the agent…</span>}
            </div>
            {s.lastError && (s.state === "FAILED" || s.state === "ACTIVE") && (
              <span className="max-w-[320px] font-sans text-[11px] text-danger" title={s.lastError}>
                {s.lastError}
              </span>
            )}
          </div>
        );
      }
      case "liveStatus":
        return s.liveStatus ?? "—";
      case "agent":
        return <span className="font-mono text-[12px] text-ink-3">{s.agentKind}</span>;
      case "workspace":
        return (
          <Link
            to={{ pathname: `/sessions/${encodeURIComponent(s.id)}`, search }}
            className="font-sans text-[13px] text-ink underline-offset-2 hover:underline"
            title="All details and the terminal"
          >
            {s.workspaceLabel ?? s.cwd ?? "—"}
          </Link>
        );
      case "cwd":
        return (
          <span className="block max-w-[340px] truncate font-mono text-[11.5px] text-ink-3" title={s.cwd ?? undefined}>
            {s.cwd ?? "—"}
          </span>
        );
      case "machine": {
        const runtimes = [...new Set((s.placements.length ? s.placements : s.lastPlacement ? [s.lastPlacement] : []).map((p) => runtimeLabel(p.backend)))];
        return (
          <span className="flex items-center gap-1.5 font-mono text-[12px] text-ink-2" title={`session store ${s.sessionStore}`}>
            {machineOf(s) ?? s.sessionStore}
            {runtimes.map((r) => (
              <span key={r} className="rounded-[4px] border border-line-strong bg-white/[0.04] px-1.5 py-px text-[10.5px] text-muted">
                {r}
              </span>
            ))}
          </span>
        );
      }
      case "backend":
        return <span className="font-mono text-[11.5px] text-muted">{runtimeLabel(s.lastPlacement?.backend)}</span>;
      case "sessionId":
        return (
          <span className="flex items-center gap-1 font-mono text-[11.5px] text-ink-3" title={s.agentSessionId}>
            {shortId(s.agentSessionId)}
            <CopyButton text={s.agentSessionId} label="Copy session id" />
          </span>
        );
      case "branch":
        return <span className="font-mono text-[11.5px] text-ink-3">{s.branch ?? "—"}</span>;
      case "launchArgs":
        return (
          <span className="font-mono text-[11.5px] text-ink-3">
            {s.launchArgs === null ? "unknown" : s.launchArgs.length ? s.launchArgs.join(" ") : "none"}
          </span>
        );
      case "lastActivity":
        return <span title={absolute(s.lastActivityAt)}>{ago(s.lastActivityAt)}</span>;
      case "archivedAt":
        return <span title={absolute(s.archivedAt)}>{ago(s.archivedAt)}</span>;
      case "restoredAt":
        return <span title={absolute(s.restoredAt)}>{ago(s.restoredAt)}</span>;
      case "firstSeen":
        return <span title={absolute(s.firstSeenAt)}>{ago(s.firstSeenAt)}</span>;
      case "note":
        return <span className="font-sans text-[12px] text-ink-3">{s.note ?? ""}</span>;
      case "actions":
        return rowActions(s);
    }
  };

  function rowActions(s: SessionView): React.ReactNode {
    if (s.state === "ACTIVE") {
      return <ActionButton label="Archive" blocked={archiveBlock(s)} onClick={() => setArchiveFor(s)} />;
    }
    if (s.state === "ARCHIVED" || s.state === "FAILED") {
      return (
        <div className="flex items-center gap-1.5">
          <ActionButton label="Restore" variant="primary" blocked={restoreBlock(s)} onClick={() => setRestoreFor(s)} />
          <ActionButton
            label="Copy command"
            variant="ghost"
            blocked={s.resumeCommandLine ? null : "Launch arguments or the resume command are unknown"}
            onClick={() => void navigator.clipboard?.writeText(s.resumeCommandLine ?? "")}
          />
          <ActionButton label="Delete" variant="ghost" blocked={null} onClick={() => setDeleteFor(s)} />
        </div>
      );
    }
    return <span className="font-sans text-[11px] text-muted">in progress…</span>;
  }

  const columns = useMemo<TableColumn<SessionView>[]>(
    () => COLUMNS.map((c) => ({ id: c.id, header: c.label, cell: ({ row }) => cell(c.id, row.original) })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [sessions],
  );

  const table = useReactTable({
    data: rows,
    columns,
    getCoreRowModel: getCoreRowModel(),
    getRowId: (s) => s.id,
    state: {
      columnOrder: prefs.columns.map((c) => c.id),
      columnVisibility: Object.fromEntries(prefs.columns.map((c) => [c.id, c.visible])),
    },
  });

  const sortBy = (id: ColumnId) => {
    const def = COLUMNS.find((c) => c.id === id);
    if (!def?.sortable) return;
    const desc = view.sort.field === id ? !view.sort.desc : true;
    update({ sort: { field: id, desc } });
  };

  return (
    <div className="mx-auto flex max-w-grid flex-col gap-4 px-7 pb-12 pt-6">
      <div className="flex flex-wrap items-baseline gap-3">
        <h1 className="font-sans text-[20px] font-semibold text-ink">Sessions</h1>
        <span className="font-sans text-[13px] text-muted">active and archived agent sessions on every machine</span>
      </div>

      <div className="flex flex-wrap items-center gap-2.5">
        <div role="group" aria-label="State" className="flex overflow-hidden rounded-md border border-line-strong">
          {STATE_TABS.map((t) => (
            <button
              key={t.key}
              type="button"
              aria-pressed={view.state === t.key}
              onClick={() => update({ state: t.key })}
              className={cn(
                "h-8 px-3.5 font-sans text-[12.5px]",
                view.state === t.key ? "bg-white/10 text-ink" : "text-ink-3 hover:text-ink-2",
              )}
            >
              {t.label} <span className="text-muted">{counts[t.key]}</span>
            </button>
          ))}
        </div>
        <label className="flex h-8 max-w-[380px] flex-1 items-center gap-2 rounded-md border border-line-strong bg-field px-2.5">
          <span className="sr-only">Filter</span>
          <input
            value={view.q}
            onChange={(e) => update({ q: e.target.value }, true)}
            placeholder="cwd, workspace, session id, branch"
            className="w-full bg-transparent font-sans text-[12.5px] text-ink outline-none placeholder:text-muted-2"
          />
        </label>
        <label className="flex items-center gap-1.5 font-sans text-[12px] text-muted">
          Machine
          <select
            value={view.machine}
            onChange={(e) => update({ machine: e.target.value })}
            className="h-8 rounded-md border border-line-strong bg-card px-2 font-mono text-[12px] text-ink-2"
          >
            <option value="">all</option>
            {machines.map((m) => (
              <option key={m} value={m}>
                {m}
              </option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-1.5 font-sans text-[12px] text-muted">
          Agent
          <select
            value={view.agent}
            onChange={(e) => update({ agent: e.target.value })}
            className="h-8 rounded-md border border-line-strong bg-card px-2 font-mono text-[12px] text-ink-2"
          >
            <option value="">all</option>
            {agents.map((a) => (
              <option key={a} value={a}>
                {a}
              </option>
            ))}
          </select>
        </label>
        <Button variant="outline" className="ml-auto" onClick={() => setColumnsOpen(true)}>
          Columns
        </Button>
      </div>

      {error && (
        <div role="alert" className="font-mono text-[12px] text-danger">
          {error}
        </div>
      )}

      <div className="overflow-x-auto rounded-[10px] border border-line bg-card">
        <table className="w-full border-separate border-spacing-0">
          <thead>
            {table.getHeaderGroups().map((hg) => (
              <tr key={hg.id}>
                {hg.headers.map((h) => {
                  const id = h.column.id as ColumnId;
                  const def = COLUMNS.find((c) => c.id === id)!;
                  const active = view.sort.field === id;
                  return (
                    <th
                      key={h.id}
                      scope="col"
                      aria-sort={active ? (view.sort.desc ? "descending" : "ascending") : undefined}
                      className="whitespace-nowrap border-b border-line-strong px-3 py-2.5 text-left font-sans text-[10.5px] font-medium uppercase tracking-[0.1em] text-muted"
                    >
                      {def.sortable ? (
                        <button
                          type="button"
                          onClick={() => sortBy(id)}
                          className={cn("uppercase tracking-[0.1em]", active ? "text-ink" : "hover:text-ink-2")}
                        >
                          {flexRender(h.column.columnDef.header, h.getContext())}
                          {active ? (view.sort.desc ? " ↓" : " ↑") : ""}
                        </button>
                      ) : (
                        flexRender(h.column.columnDef.header, h.getContext())
                      )}
                    </th>
                  );
                })}
              </tr>
            ))}
          </thead>
          <tbody>
            {table.getRowModel().rows.map((r) => (
              <tr key={r.id} className="hover:bg-white/[0.025]">
                {r.getVisibleCells().map((c) => (
                  <td
                    key={c.id}
                    className={cn(
                      "border-b border-line-soft px-3 py-2.5 align-middle font-mono text-[12px] text-ink-2",
                      !prefs.wrapLines && "whitespace-nowrap",
                    )}
                  >
                    {flexRender(c.column.columnDef.cell, c.getContext())}
                  </td>
                ))}
              </tr>
            ))}
            {!loading && rows.length === 0 && (
              <tr>
                <td colSpan={prefs.columns.filter((c) => c.visible).length} className="px-3 py-8 text-center font-sans text-[13px] text-muted">
                  {sessions.length === 0 ? "No sessions recorded yet." : "No sessions match the filter."}
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
      <div className="font-sans text-[12px] text-muted-2">
        {rows.length} of {sessions.length} sessions · refreshes automatically
      </div>

      <ColumnsDialog
        open={columnsOpen}
        prefs={prefs}
        onClose={() => setColumnsOpen(false)}
        onApply={(p) => {
          setPrefs(p);
          setColumnsOpen(false);
        }}
      />
      <ArchiveDialog session={archiveFor} onClose={() => setArchiveFor(null)} onDone={done} />
      <RestoreDialog session={restoreFor} servers={servers} onClose={() => setRestoreFor(null)} onDone={done} />
      <DeleteDialog session={deleteFor} onClose={() => setDeleteFor(null)} onDone={done} />
      <SessionDetails
        session={detailsId ? sessions.find((x) => x.id === detailsId) ?? null : null}
        onClose={() => navigate({ pathname: "/sessions", search })}
        onArchive={(x) => {
          navigate({ pathname: "/sessions", search });
          setArchiveFor(x);
        }}
        onRestore={(x) => {
          navigate({ pathname: "/sessions", search });
          setRestoreFor(x);
        }}
      />
    </div>
  );
}
