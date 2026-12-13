import { useEffect, useState, type ReactNode } from "react";
import { ApiError, createServer, updateServer } from "@/lib/api";
import type { DataSourceMode, HostRequest, RexGrouping, ServerView } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";

interface Props {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  editing: ServerView | null;
  onSaved: () => void;
}

interface FormState {
  id: string;
  host: string;
  herdrPath: string;
  poll: string;
  reconnect: string;
  enabled: boolean;
  local: boolean;
  dataSource: DataSourceMode;
  socketPath: string;
  rexGrouping: RexGrouping;
  rexStatusEmoji: boolean;
  sessionStore: string;
}

const DEFAULTS: FormState = {
  id: "",
  host: "",
  herdrPath: "herdr",
  poll: "2",
  reconnect: "5",
  enabled: true,
  local: false,
  dataSource: "command",
  socketPath: "",
  rexGrouping: "session",
  rexStatusEmoji: false,
  sessionStore: "",
};

export function HostFormModal({ open, onOpenChange, editing, onSaved }: Props) {
  const [form, setForm] = useState<FormState>(DEFAULTS);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open) return;
    setErrors({});
    if (editing) {
      setForm({
        id: editing.id,
        host: editing.host,
        herdrPath: editing.herdrPath || "herdr",
        poll: String(editing.pollInterval),
        reconnect: String(editing.reconnectDelay),
        enabled: editing.enabled,
        local: editing.local,
        dataSource: editing.dataSource,
        socketPath: editing.socketPath ?? "",
        rexGrouping: editing.rexGrouping ?? "session",
        rexStatusEmoji: editing.rexStatusEmoji ?? false,
        sessionStore: editing.sessionStore ?? "",
      });
    } else {
      setForm(DEFAULTS);
    }
  }, [open, editing]);

  const set = (patch: Partial<FormState>) => {
    setForm((f) => ({ ...f, ...patch }));
    const cleared = Object.keys(patch).flatMap((k) => FIELD_ERRORS[k as keyof FormState] ?? []);
    if (cleared.length) {
      setErrors((e) => {
        const next = { ...e };
        for (const k of cleared) delete next[k];
        return next;
      });
    }
  };

  const validate = (): Record<string, string> => {
    const e: Record<string, string> = {};
    if (!form.id.trim()) e.id = "Enter a name for this host";
    if (!form.local && !form.host.trim()) e.host = "Enter an ssh target";
    if (!/^\d+$/.test(form.poll.trim()) || +form.poll < 1)
      e.poll = "Use a positive whole number";
    if (!/^\d+$/.test(form.reconnect.trim()) || +form.reconnect < 1)
      e.reconnect = "Use a positive whole number";
    if (form.dataSource === "rex" && !form.local && !form.socketPath.trim())
      e.socketPath = "Enter the Rex server socket path on that host";
    if (form.sessionStore.trim() && !SESSION_STORE.test(form.sessionStore.trim()))
      e.sessionStore = "Use letters, digits, . _ : - (up to 64)";
    return e;
  };

  const submit = async () => {
    const e = validate();
    if (Object.keys(e).length) {
      setErrors(e);
      return;
    }
    setSaving(true);
    const req: HostRequest = {
      id: editing ? editing.id : form.id.trim(),
      host: form.host.trim(),
      herdrPath: form.herdrPath.trim() || "herdr",
      pollInterval: Number(form.poll),
      reconnectDelay: Number(form.reconnect),
      enabled: form.enabled,
      local: form.local,
      dataSource: form.dataSource,
      socketPath:
        form.dataSource !== "command" ? form.socketPath.trim() || null : null,
      rexGrouping: form.rexGrouping,
      rexStatusEmoji: form.dataSource === "rex" && form.rexStatusEmoji,
      sessionStore: form.sessionStore.trim() || null,
    };
    try {
      if (editing) await updateServer(editing.id, req);
      else await createServer(req);
      onSaved();
    } catch (err) {
      if (err instanceof ApiError) setErrors(mapServerErrors(err.errors));
      else setErrors({ _: "Save failed — check the backend logs." });
    } finally {
      setSaving(false);
    }
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent>
        <div className="p-5">
          <DialogHeader>
            <DialogTitle>{editing ? `Edit ${editing.id}` : "Add host"}</DialogTitle>
            <DialogDescription>
              Saves to config · takes effect on (re)connect
            </DialogDescription>
          </DialogHeader>

          <div className="mt-4 flex flex-col gap-3.5">
            <Field label="id" hint="logical name shown in the UI" error={errors.id}>
              <Input
                value={form.id}
                placeholder="m3-local"
                invalid={!!errors.id}
                readOnly={!!editing}
                disabled={!!editing}
                onChange={(e) => set({ id: e.target.value })}
              />
            </Field>

            <Field label="data source" hint="what to read on this host, and how">
              <select
                value={form.dataSource}
                onChange={(e) => {
                  const mode = e.target.value as DataSourceMode;
                  // Rex обычно смотрят на этой же машине: новый хост сразу делаем local
                  set((mode === "rex" || mode === "herdr_core") && !editing ? { dataSource: mode, local: true } : { dataSource: mode });
                }}
                className="h-9 w-full rounded-md border border-line-strong bg-field px-3 font-mono text-[13px] text-ink transition-colors focus-visible:border-accent focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-accent"
              >
                <option value="command">command — spawn herdr CLI (bash/ssh + jq)</option>
                <option value="socket">socket — connect to herdr's unix socket directly</option>
                <option value="rex">rex — Rex terminal, via its server API</option>
                <option value="herdr_core">herdr-core — herdr app (hc), via its API</option>
              </select>
            </Field>

            <label className="flex cursor-pointer items-center gap-2.5">
              <Switch
                checked={form.local}
                onCheckedChange={(v) => set({ local: v })}
              />
              <span className="font-sans text-[12.5px] text-ink-2">
                local — {RUNTIME_NAME[form.dataSource]} on this machine (no SSH)
              </span>
            </label>

            {form.local ? (
              <div className="rounded-md border border-accent/30 bg-accent/[0.06] px-3 py-2 font-sans text-[12px] leading-relaxed text-ink-3">
                {form.dataSource === "rex"
                  ? "Connects straight to the Rex server running on this machine, as your user — no SSH, no host to fill in."
                  : form.dataSource === "herdr_core"
                    ? "Connects straight to herdr-core (the herdr app's engine) on this machine, as your user — no SSH, no host to fill in."
                    : "Reads the herdr session of the user running herdr-watch on this machine — no SSH, no host to fill in."}
              </div>
            ) : (
              <Field label="host" hint="ssh alias or user@host" error={errors.host}>
                <Input
                  value={form.host}
                  placeholder="dqa1  ·  deploy@10.0.0.4"
                  invalid={!!errors.host}
                  onChange={(e) => set({ host: e.target.value })}
                />
              </Field>
            )}

            {form.dataSource === "rex" && (
              <Field label="group by" hint="what a group on the monitor stands for">
                <select
                  value={form.rexGrouping}
                  onChange={(e) => set({ rexGrouping: e.target.value as RexGrouping })}
                  className="h-9 w-full rounded-md border border-line-strong bg-field px-3 font-mono text-[13px] text-ink transition-colors focus-visible:border-accent focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-accent"
                >
                  <option value="session">Rex session — group named after the Rex session</option>
                  <option value="agent">agent session — one group per agent, named after its session</option>
                </select>
              </Field>
            )}

            {form.dataSource === "rex" && (
              <label className="flex cursor-pointer items-start gap-2.5">
                <Switch
                  checked={form.rexStatusEmoji}
                  onCheckedChange={(v) => set({ rexStatusEmoji: v })}
                />
                <span className="font-sans text-[12.5px] leading-snug text-ink-2">
                  status emoji — prefix Rex window labels with the agent's status
                  (🔴 blocked · 🟠 working · 🔵 done · 🟢 idle), so it shows in Rex's sidebar.
                  Writes to Rex; labels are restored when this host stops.
                </span>
              </label>
            )}

            {form.dataSource === "command" ? (
              <Field label="herdr-path" hint="path to herdr on the host">
                <Input
                  value={form.herdrPath}
                  placeholder="herdr"
                  onChange={(e) => set({ herdrPath: e.target.value })}
                />
              </Field>
            ) : (
              <Field
                label="socket path"
                hint={socketHint(form.dataSource, form.local)}
                error={errors.socketPath}
              >
                <Input
                  value={form.socketPath}
                  placeholder={
                    form.dataSource === "rex"
                      ? form.local
                        ? REX_LOCAL_SOCKET
                        : "/run/user/1000/rex/server.sock"
                      : form.dataSource === "herdr_core"
                        ? HERDR_CORE_SOCKET
                        : "~/.config/herdr/herdr.sock"
                  }
                  invalid={!!errors.socketPath}
                  onChange={(e) => set({ socketPath: e.target.value })}
                />
              </Field>
            )}

            <Field
              label="session store"
              hint="hosts with the same store share conversations: archive in one, restore in another"
              error={errors.sessionStore}
            >
              <Input
                value={form.sessionStore}
                placeholder={form.local ? "local" : `host:${form.id.trim() || "<id>"}`}
                invalid={!!errors.sessionStore}
                onChange={(e) => set({ sessionStore: e.target.value })}
              />
            </Field>

            <div className="flex gap-3">
              <Field className="flex-1" label="poll interval (s)" error={errors.poll}>
                <Input
                  value={form.poll}
                  placeholder="2"
                  inputMode="numeric"
                  invalid={!!errors.poll}
                  onChange={(e) => set({ poll: e.target.value })}
                />
              </Field>
              <Field
                className="flex-1"
                label="reconnect delay (s)"
                error={errors.reconnect}
              >
                <Input
                  value={form.reconnect}
                  placeholder="5"
                  inputMode="numeric"
                  invalid={!!errors.reconnect}
                  onChange={(e) => set({ reconnect: e.target.value })}
                />
              </Field>
            </div>

            <label className="flex cursor-pointer items-center gap-2.5 pt-1">
              <Switch
                checked={form.enabled}
                onCheckedChange={(v) => set({ enabled: v })}
              />
              <span className="font-sans text-[12.5px] text-ink-2">
                enabled — connect this host
              </span>
            </label>

            {errors._ && (
              <div className="font-mono text-[11.5px] text-danger">{errors._}</div>
            )}
          </div>

          <DialogFooter className="mt-6">
            <Button variant="outline" onClick={() => onOpenChange(false)} disabled={saving}>
              Cancel
            </Button>
            <Button onClick={submit} disabled={saving}>
              {editing ? "Save changes" : "Add host"}
            </Button>
          </DialogFooter>
        </div>
      </DialogContent>
    </Dialog>
  );
}

/** Личный сервер Rex на macOS (на Linux бэкенд берёт $XDG_RUNTIME_DIR/rex/server.sock). */
const REX_LOCAL_SOCKET = "~/Library/Application Support/rex/server.sock";

/** Сокет herdr-core той же учётки (сессия hc «default») — и локально, и на удалённой машине. */
const HERDR_CORE_SOCKET = "~/.local/state/herdr-core/default/default.sock";

const RUNTIME_NAME: Record<DataSourceMode, string> = {
  command: "herdr",
  socket: "herdr",
  rex: "Rex",
  herdr_core: "herdr-core",
};

function socketHint(mode: DataSourceMode, local: boolean): string {
  if (mode === "herdr_core") return "blank → herdr-core's default socket";
  if (mode === "rex") {
    return local ? "blank → Rex's default socket" : "Rex server.sock path on the remote host";
  }
  return local ? "blank → ~/.config/herdr/herdr.sock" : "herdr.sock path on the remote host";
}

/** Правка поля снимает его ошибку — иначе «Enter an ssh target» висит и после ввода. */
const FIELD_ERRORS: Partial<Record<keyof FormState, string[]>> = {
  id: ["id"],
  host: ["host"],
  poll: ["poll"],
  reconnect: ["reconnect"],
  local: ["host", "socketPath"],
  socketPath: ["socketPath"],
  dataSource: ["socketPath"],
  sessionStore: ["sessionStore"],
};

/** Имя хранилища сессий — как на сервере (HostDef.SESSION_STORE). */
const SESSION_STORE = /^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$/;

/** Серверные ключи (pollInterval/reconnectDelay) → ключи полей формы (poll/reconnect). */
function mapServerErrors(errors: Record<string, string>): Record<string, string> {
  const m: Record<string, string> = {};
  for (const [k, v] of Object.entries(errors)) {
    if (k === "pollInterval") m.poll = v;
    else if (k === "reconnectDelay") m.reconnect = v;
    else m[k] = v;
  }
  return m;
}

function Field({
  label,
  hint,
  error,
  className,
  children,
}: {
  label: string;
  hint?: string;
  error?: string;
  className?: string;
  children: ReactNode;
}) {
  return (
    <div className={className}>
      <div className="mb-1 flex items-baseline gap-2">
        <span className="font-sans text-[12px] text-ink-3">{label}</span>
        {hint && <span className="font-sans text-[11px] text-muted-3">{hint}</span>}
      </div>
      {children}
      {error && <div className="mt-1 font-mono text-[11.5px] text-danger">{error}</div>}
    </div>
  );
}
