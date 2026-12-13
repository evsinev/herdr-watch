import { useCallback, useEffect, useRef, useState } from "react";
import { errorText, getSessions } from "@/lib/api";
import type { SessionView } from "@/lib/types";

/**
 * Записи сессий с опросом (task 5.6): раз в {@code idleMs}, а пока есть строки в переходе
 * (RESTORING/ARCHIVING) — раз в {@code busyMs}, чтобы «Restoring» сменился без перезагрузки.
 */
export function useSessions(idleMs = 5000, busyMs = 1000) {
  const [sessions, setSessions] = useState<SessionView[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const busyRef = useRef(false);

  const refresh = useCallback(async () => {
    try {
      const list = await getSessions();
      setSessions(list);
      setError(null);
      busyRef.current = list.some((s) => s.state === "RESTORING" || s.state === "ARCHIVING");
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    let alive = true;
    let timer: ReturnType<typeof setTimeout>;
    const tick = async () => {
      await refresh();
      if (alive) timer = setTimeout(tick, busyRef.current ? busyMs : idleMs);
    };
    void tick();
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [refresh, idleMs, busyMs]);

  return { sessions, error, loading, refresh };
}
