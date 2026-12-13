import type { ApiErrors, ClaudeUsage, HostRequest, ServerView, SessionView } from "./types";

const BASE = "/api/servers";

/** Ошибка CRUD с field-level сообщениями от бэкенда ({ errors: {...} }). */
export class ApiError extends Error {
  errors: Record<string, string>;
  constructor(errors: Record<string, string>) {
    super("request failed");
    this.name = "ApiError";
    this.errors = errors;
  }
}

async function readBody(res: Response): Promise<unknown> {
  const text = await res.text();
  return text ? JSON.parse(text) : null;
}

async function ensureOk<T>(res: Response): Promise<T> {
  const body = await readBody(res);
  if (!res.ok) {
    const errors = (body as ApiErrors | null)?.errors ?? {
      _: `Request failed (HTTP ${res.status})`,
    };
    throw new ApiError(errors);
  }
  return body as T;
}

export async function getServers(): Promise<ServerView[]> {
  return ensureOk<ServerView[]>(await fetch(BASE));
}

/**
 * Текущая квота Claude. SSE шлёт `claude_usage` только при ИЗМЕНЕНИИ, поэтому
 * только что подключившемуся клиенту первый снапшот нужно взять здесь.
 */
export async function getClaudeUsage(): Promise<ClaudeUsage> {
  return ensureOk<ClaudeUsage>(await fetch("/api/claude-usage"));
}

export async function createServer(req: HostRequest): Promise<ServerView> {
  return ensureOk<ServerView>(
    await fetch(BASE, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(req),
    }),
  );
}

export async function updateServer(id: string, req: HostRequest): Promise<ServerView> {
  return ensureOk<ServerView>(
    await fetch(`${BASE}/${encodeURIComponent(id)}`, {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(req),
    }),
  );
}

export async function deleteServer(id: string): Promise<void> {
  const res = await fetch(`${BASE}/${encodeURIComponent(id)}`, { method: "DELETE" });
  if (!res.ok) {
    const body = (await readBody(res)) as ApiErrors | null;
    throw new ApiError(body?.errors ?? { _: `Request failed (HTTP ${res.status})` });
  }
}

// --- /api/sessions ---

const SESSIONS = "/api/sessions";

export async function getSessions(): Promise<SessionView[]> {
  return ensureOk<SessionView[]>(await fetch(SESSIONS));
}

/** Архив: проверки, флаги, копия транскрипта, закрытие терминала. */
export async function archiveSession(
  id: string,
  opts: { force?: boolean; backup?: boolean } = {},
): Promise<SessionView> {
  const q = new URLSearchParams();
  if (opts.force) q.set("force", "true");
  if (opts.backup !== undefined) q.set("backup", String(opts.backup));
  const qs = q.toString();
  return ensureOk<SessionView>(
    await fetch(`${SESSIONS}/${encodeURIComponent(id)}/archive${qs ? `?${qs}` : ""}`, { method: "POST" }),
  );
}

/** Восстановление на хост того же хранилища; ответ — запись в RESTORING. */
export async function restoreSession(id: string, host: string | null): Promise<SessionView> {
  return ensureOk<SessionView>(
    await fetch(`${SESSIONS}/${encodeURIComponent(id)}/restore`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ host }),
    }),
  );
}

export async function previewSession(id: string, lines = 15): Promise<string> {
  const r = await ensureOk<{ text: string }>(
    await fetch(`${SESSIONS}/${encodeURIComponent(id)}/preview?lines=${lines}`),
  );
  return r.text;
}

export async function deleteSession(id: string): Promise<void> {
  const res = await fetch(`${SESSIONS}/${encodeURIComponent(id)}`, { method: "DELETE" });
  if (!res.ok) {
    const body = (await readBody(res)) as ApiErrors | null;
    throw new ApiError(body?.errors ?? { _: `Request failed (HTTP ${res.status})` });
  }
}

/** Первое сообщение ошибки API — для строки состояния/диалога. */
export function errorText(err: unknown): string {
  if (err instanceof ApiError) {
    const first = Object.values(err.errors)[0];
    return first ?? "Request failed";
  }
  return err instanceof Error ? err.message : String(err);
}
