import { useEffect, useState } from "react";
import { errorText, previewSession } from "@/lib/api";
import type { SessionView } from "@/lib/types";
import { ACTING_RUNTIMES, absolute, ago, archiveBlock, restoreBlock, runtimeLabel } from "@/lib/sessions";
import { statusOf } from "@/lib/theme";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";

function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <>
      <div className="font-sans text-[12px] text-muted">{label}</div>
      <div className="min-w-0 break-all font-mono text-[12px] text-ink-2">{children ?? "—"}</div>
    </>
  );
}

function Section({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="flex flex-col gap-2">
      <h3 className="font-sans text-[11px] uppercase tracking-[0.1em] text-muted">{title}</h3>
      {children}
    </section>
  );
}

function when(t: number | null) {
  return t === null ? "—" : `${ago(t)} · ${absolute(t)}`;
}

/** Терминал доступен: разговор открыт ровно в одной подтверждённой панели herdr tui или rex. */
function terminalBlock(s: SessionView): string | null {
  const confirmed = s.placements.filter((p) => p.confirmed);
  if (s.placements.length === 0) return "The session is not open anywhere — there is no terminal to show.";
  if (confirmed.length === 0) return "Its runtime has not confirmed the session id — the terminal is not read.";
  if (confirmed.length > 1) return `Open in ${confirmed.length} places — close the extra ones to see the terminal.`;
  if (!ACTING_RUNTIMES.includes(confirmed[0].backend)) return `Reading the terminal is not supported for ${runtimeLabel(confirmed[0].backend)} yet.`;
  return null;
}

/**
 * Все параметры записи и что сейчас выдаёт её терминал (открывается кликом по workspace,
 * адрес /sessions/<id>). Терминал перечитывается каждые 5 с, пока карточка открыта.
 */
export function SessionDetails({
  session: s,
  onClose,
  onArchive,
  onRestore,
}: {
  session: SessionView | null;
  onClose: () => void;
  onArchive: (s: SessionView) => void;
  onRestore: (s: SessionView) => void;
}) {
  const [screen, setScreen] = useState<string | null>(null);
  const [screenError, setScreenError] = useState<string | null>(null);
  const blocked = s ? terminalBlock(s) : null;
  const id = s?.id;

  useEffect(() => {
    setScreen(null);
    setScreenError(null);
    if (!id || blocked) return;
    // ответ, пришедший после закрытия или смены карточки, не должен показать чужой терминал
    let alive = true;
    const load = () =>
      previewSession(id, 60)
        .then((t) => {
          if (!alive) return;
          setScreen(t);
          setScreenError(null);
        })
        .catch((e) => alive && setScreenError(errorText(e)));
    void load();
    const t = setInterval(load, 5000);
    return () => {
      alive = false;
      clearInterval(t);
    };
  }, [id, blocked]);

  return (
    <Dialog open={!!s} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="w-[min(1180px,calc(100vw-48px))] max-w-none">
        <div className="flex max-h-[calc(100vh-48px)] flex-col gap-5 overflow-y-auto p-6">
          <DialogHeader>
            <DialogTitle>{s?.workspaceLabel ?? s?.cwd ?? "Session"}</DialogTitle>
            <DialogDescription>
              {s?.agentKind} · {s?.state}
              {s?.liveStatus ? ` · ${s.liveStatus}` : ""} · session store {s?.sessionStore}
            </DialogDescription>
          </DialogHeader>
          {s && (
            <>
              <div className="grid grid-cols-1 gap-5 md:grid-cols-2">
                <Section title="Session">
                  <div className="grid grid-cols-[130px_1fr] gap-x-4 gap-y-1.5">
                    <Row label="State">{s.state}</Row>
                    <Row label="Live status">
                      {s.liveStatus ? <span style={{ color: statusOf(s.liveStatus).color }}>{s.liveStatus}</span> : "not open"}
                    </Row>
                    <Row label="Last status">{s.lastStatus}</Row>
                    <Row label="Agent">{s.agentKind}</Row>
                    <Row label="Session id">{s.agentSessionId}</Row>
                    <Row label="Reference">
                      {s.sessionRefKind} · {s.refConfidence}
                    </Row>
                    <Row label="Session store">{s.sessionStore}</Row>
                    <Row label="Record id">{s.id}</Row>
                  </div>
                </Section>
                <Section title="Where and how">
                  <div className="grid grid-cols-[130px_1fr] gap-x-4 gap-y-1.5">
                    <Row label="Directory">{s.cwd}</Row>
                    <Row label="Workspace">{s.workspaceLabel}</Row>
                    <Row label="Branch">
                      {s.branch ?? "—"}
                      {s.worktree ? " (worktree)" : ""}
                    </Row>
                    <Row label="Launch args">
                      {s.launchArgs === null ? "unknown (not captured yet)" : s.launchArgs.length ? s.launchArgs.join(" ") : "none"}
                    </Row>
                    <Row label="Resume with">{s.resumeCommandLine ?? "cannot be built yet"}</Row>
                    <Row label="Transcript copy">{s.transcriptBackup ? "kept by herdr-watch" : "none"}</Row>
                  </div>
                </Section>
                <Section title="Timeline">
                  <div className="grid grid-cols-[130px_1fr] gap-x-4 gap-y-1.5">
                    <Row label="First seen">{when(s.firstSeenAt)}</Row>
                    <Row label="Last activity">{when(s.lastActivityAt)}</Row>
                    <Row label="Archived">{when(s.archivedAt)}</Row>
                    <Row label="Restored">{when(s.restoredAt)}</Row>
                  </div>
                </Section>
                <Section title="Last error and note">
                  <div className="grid grid-cols-[130px_1fr] gap-x-4 gap-y-1.5">
                    <Row label="Last error">
                      {s.lastError ? <span className="text-danger">{s.lastError}</span> : "—"}
                    </Row>
                    <Row label="Note">{s.note}</Row>
                  </div>
                </Section>
              </div>

              <Section title="Open in">
                {s.placements.length === 0 ? (
                  <div className="font-sans text-[12.5px] text-muted">
                    Not open anywhere
                    {s.lastPlacement
                      ? ` — last seen on ${s.lastPlacement.hostId} (${runtimeLabel(s.lastPlacement.backend)}, ${s.lastPlacement.paneId})`
                      : ""}
                  </div>
                ) : (
                  <table className="w-full border-separate border-spacing-0 font-mono text-[12px] text-ink-2">
                    <thead>
                      <tr className="text-left font-sans text-[10.5px] uppercase tracking-[0.1em] text-muted">
                        {["Host", "Runtime", "Pane", "Status", "Session id", "Host state"].map((h) => (
                          <th key={h} scope="col" className="border-b border-line px-2 py-1.5 font-medium">
                            {h}
                          </th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {s.placements.map((p) => (
                        <tr key={`${p.hostId}/${p.paneId}`}>
                          <td className="px-2 py-1.5">{p.hostId}</td>
                          <td className="px-2 py-1.5">{runtimeLabel(p.backend)}</td>
                          <td className="px-2 py-1.5">{p.paneId}</td>
                          <td className="px-2 py-1.5" style={{ color: statusOf(p.status).color }}>
                            {p.status}
                          </td>
                          <td className="px-2 py-1.5">{p.confirmed ? "confirmed" : "candidate"}</td>
                          <td className="px-2 py-1.5">
                            {p.health ?? "—"}
                            {p.fresh ? "" : " · stale"}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </Section>

              <Section title="Terminal">
                {blocked ? (
                  <div className="font-sans text-[12.5px] text-muted">{blocked}</div>
                ) : (
                  <>
                    <pre
                      aria-label="Terminal output"
                      className="max-h-[50vh] min-h-[200px] overflow-auto whitespace-pre rounded-md border border-line bg-field p-3 font-mono text-[11.5px] leading-[1.45] text-ink-3"
                    >
                      {screen ?? (screenError ? "" : "loading…")}
                    </pre>
                    {screenError && (
                      <div role="alert" className="font-mono text-[11.5px] text-danger">
                        Could not read the terminal: {screenError}
                      </div>
                    )}
                    <div className="font-sans text-[11.5px] text-muted-2">refreshes every 5 s</div>
                  </>
                )}
              </Section>

              <div className="flex justify-end gap-2">
                {s.state === "ACTIVE" && (
                  <span title={archiveBlock(s) ?? undefined}>
                    <Button variant="outline" disabled={!!archiveBlock(s)} onClick={() => onArchive(s)}>
                      Archive…
                    </Button>
                  </span>
                )}
                {(s.state === "ARCHIVED" || s.state === "FAILED") && (
                  <span title={restoreBlock(s) ?? undefined}>
                    <Button disabled={!!restoreBlock(s)} onClick={() => onRestore(s)}>
                      Restore…
                    </Button>
                  </span>
                )}
              </div>
            </>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
