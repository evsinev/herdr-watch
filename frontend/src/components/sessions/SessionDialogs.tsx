import { useEffect, useState } from "react";
import { archiveSession, deleteSession, errorText, previewSession, restoreSession } from "@/lib/api";
import type { ServerView, SessionView } from "@/lib/types";
import { restoreTargets } from "@/lib/sessions";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";

interface DialogProps {
  session: SessionView | null;
  onClose: () => void;
  onDone: () => void;
}

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <>
      <div className="font-sans text-[12px] text-muted">{label}</div>
      <div className="min-w-0 break-all font-mono text-[12px] text-ink-2">{children}</div>
    </>
  );
}

function ErrorLine({ text }: { text: string | null }) {
  return text ? (
    <div role="alert" className="font-mono text-[11.5px] text-danger">
      {text}
    </div>
  ) : null;
}

/** Архив: что закроется, последние строки панели, копия транскрипта (task 5.5). */
export function ArchiveDialog({ session: s, onClose, onDone }: DialogProps) {
  const [preview, setPreview] = useState<string | null>(null);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [backup, setBackup] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const claude = s?.agentKind === "claude";
  const placement = s?.placements.find((p) => p.confirmed) ?? null;

  useEffect(() => {
    if (!s) return;
    setPreview(null);
    setPreviewError(null);
    setError(null);
    setBackup(true);
    let alive = true;
    previewSession(s.id, 40)
      .then((t) => alive && setPreview(t))
      .catch((e) => alive && setPreviewError(errorText(e)));
    return () => {
      alive = false;
    };
  }, [s, attempt]);

  // закрыть панель можно только увидев её: предпросмотр — защита от ложного idle (design, Risks)
  const previewReady = preview !== null && previewError === null;

  const submit = async () => {
    if (!s || !previewReady) return;
    setBusy(true);
    setError(null);
    try {
      await archiveSession(s.id, { backup: claude ? backup : undefined });
      onDone();
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={!!s} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="w-[min(1180px,calc(100vw-48px))] max-w-none">
        <div className="p-6">
        <DialogHeader>
          <DialogTitle>Archive this session?</DialogTitle>
          <DialogDescription>
            {s?.workspaceLabel ?? s?.cwd} · {s?.agentKind} · {placement?.hostId}
          </DialogDescription>
        </DialogHeader>
        {s && (
          <div className="flex flex-col gap-4">
            <div className="grid grid-cols-[130px_1fr] gap-x-4 gap-y-2">
              <Field label="Directory">{s.cwd}</Field>
              <Field label="Session id">{s.agentSessionId}</Field>
              <Field label="Closes">
                pane {placement?.paneId} on {placement?.hostId} — only this pane
              </Field>
            </div>
            <div className="flex flex-col gap-1.5">
              <div className="font-sans text-[11px] uppercase tracking-[0.1em] text-muted">Last lines of the pane</div>
              <pre
                aria-label="Pane preview"
                className="max-h-[52vh] min-h-[200px] overflow-auto whitespace-pre rounded-md border border-line bg-field p-3 font-mono text-[11.5px] leading-[1.45] text-ink-3"
              >
                {preview ?? (previewError ? "" : "loading…")}
              </pre>
              {previewError && (
                <div className="flex items-center gap-2">
                  <ErrorLine text={`Could not read the pane: ${previewError}. Archive needs the preview.`} />
                  <Button size="sm" variant="outline" onClick={() => setAttempt((n) => n + 1)}>
                    Retry
                  </Button>
                </div>
              )}
            </div>
            <label className="flex cursor-pointer items-start gap-2.5">
              <input
                type="checkbox"
                className="mt-0.5 h-4 w-4 accent-[#378ADD]"
                checked={claude && backup}
                disabled={!claude}
                onChange={(e) => setBackup(e.target.checked)}
              />
              <span className="flex flex-col gap-0.5">
                <span className="font-sans text-[12.5px] text-ink-2">Keep a copy of the transcript</span>
                <span className="font-sans text-[11.5px] text-muted">
                  {claude
                    ? "Claude Code deletes transcripts after cleanupPeriodDays (30 by default). The copy goes back before restoring."
                    : "Transcript copies are supported for Claude Code sessions only."}
                </span>
              </span>
            </label>
            <ErrorLine text={error} />
          </div>
        )}
        <DialogFooter className="mt-5">
          <Button variant="outline" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <span title={previewReady ? undefined : "Wait for the pane preview"}>
            <Button onClick={submit} disabled={busy || !previewReady}>
              {busy ? "Archiving…" : "Archive and close the terminal"}
            </Button>
          </span>
        </DialogFooter>
        </div>
      </DialogContent>
    </Dialog>
  );
}

/** Восстановление: выбор хоста того же хранилища сессий (task 5.5). */
export function RestoreDialog({ session: s, servers, onClose, onDone }: DialogProps & { servers: ServerView[] }) {
  const targets = s ? restoreTargets(s, servers) : [];
  const usable = targets.filter((t) => !t.disabledReason).map((t) => t.server.id);
  const firstOk = usable[0] ?? null;
  const [host, setHost] = useState<string | null>(firstOk);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const usableKey = usable.join(",");

  useEffect(() => setError(null), [s?.id]);
  // список хостов пришёл или поменялся: выбор остаётся, только если он всё ещё доступен
  useEffect(() => {
    setHost((h) => (h && usable.includes(h) ? h : firstOk));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s?.id, usableKey]);

  const chosen = host && usable.includes(host) ? host : null;

  const submit = async () => {
    if (!s || !chosen) return;
    setBusy(true);
    setError(null);
    try {
      await restoreSession(s.id, chosen);
      onDone();
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={!!s} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-[600px]">
        <div className="p-6">
        <DialogHeader>
          <DialogTitle>Restore {s?.workspaceLabel ?? "session"}</DialogTitle>
          <DialogDescription>
            {s?.agentKind} · {s?.cwd} · session store {s?.sessionStore}
          </DialogDescription>
        </DialogHeader>
        {s && (
          <div className="flex flex-col gap-3">
            <fieldset className="flex flex-col gap-2">
              <legend className="mb-2 font-sans text-[11px] uppercase tracking-[0.1em] text-muted">Where</legend>
              {targets.length === 0 && (
                <div className="font-sans text-[12.5px] text-muted">
                  No enabled host is in session store {s.sessionStore}.
                </div>
              )}
              {targets.map(({ server, disabledReason }) => (
                <label
                  key={server.id}
                  className={`flex items-start gap-3 rounded-md border px-3 py-2.5 ${
                    host === server.id ? "border-accent/50 bg-accent/[0.08]" : "border-line"
                  } ${disabledReason ? "opacity-55" : "cursor-pointer"}`}
                >
                  <input
                    type="radio"
                    name="restore-target"
                    className="mt-1 accent-[#378ADD]"
                    value={server.id}
                    checked={host === server.id}
                    disabled={!!disabledReason}
                    onChange={() => setHost(server.id)}
                  />
                  <span className="flex flex-col gap-0.5">
                    <span className="font-sans text-[13px] text-ink">
                      <span className="font-mono">{server.id}</span> · {server.dataSource === "rex" ? "rex" : server.dataSource === "herdr_core" ? "herdr core" : "herdr tui"}
                      {server.local ? " · this machine" : ` · ${server.host}`}
                    </span>
                    <span className="font-sans text-[11.5px] text-muted">
                      {disabledReason ?? (server.id === s.lastPlacement?.hostId ? "where it ran last" : "same session store")}
                    </span>
                  </span>
                </label>
              ))}
            </fieldset>
            {s.resumeCommandLine && (
              <pre className="whitespace-pre-wrap break-all rounded-md border border-line bg-field p-2.5 font-mono text-[11.5px] text-ink-3">
                {s.resumeCommandLine}
              </pre>
            )}
            <ErrorLine text={error} />
          </div>
        )}
        <DialogFooter className="mt-5">
          <Button variant="outline" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button onClick={submit} disabled={busy || !chosen}>
            {busy ? "Starting…" : chosen ? `Restore on ${chosen}` : "Restore"}
          </Button>
        </DialogFooter>
        </div>
      </DialogContent>
    </Dialog>
  );
}

/** Удаление архивной записи и её копии; транскрипт на машине остаётся. */
export function DeleteDialog({ session: s, onClose, onDone }: DialogProps) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => setError(null), [s?.id]);

  const submit = async () => {
    if (!s) return;
    setBusy(true);
    setError(null);
    try {
      await deleteSession(s.id);
      onDone();
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={!!s} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-[520px]">
        <div className="p-6">
        <DialogHeader>
          <DialogTitle>Delete this record?</DialogTitle>
          <DialogDescription>{s?.workspaceLabel ?? s?.cwd}</DialogDescription>
        </DialogHeader>
        <p className="font-sans text-[12.5px] text-ink-3">
          The record and herdr-watch&apos;s transcript copy are removed. The agent&apos;s own transcript on the
          machine is left untouched. This cannot be undone.
        </p>
        <ErrorLine text={error} />
        <DialogFooter className="mt-5">
          <Button variant="outline" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="danger" onClick={submit} disabled={busy}>
            {busy ? "Deleting…" : "Delete record"}
          </Button>
        </DialogFooter>
        </div>
      </DialogContent>
    </Dialog>
  );
}
