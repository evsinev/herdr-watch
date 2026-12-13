import { useCallback, useEffect, useState } from "react";
import { Navigate, Route, Routes, useLocation, useNavigate } from "react-router";
import { Header } from "@/components/Header";
import { MonitorView } from "@/components/monitor/MonitorView";
import { CompactView } from "@/components/compact/CompactView";
import { SettingsView } from "@/components/settings/SettingsView";
import { SessionsView } from "@/components/sessions/SessionsView";
import { NotFound } from "@/components/NotFound";
import { useSse } from "@/hooks/useSse";
import { useLocalHosts } from "@/hooks/useLocalHosts";
import { loadCompactLabel, saveCompactLabel } from "@/lib/prefs";

/** Kiosk URL for the wall display: Compact, fullscreen, no header. Must keep working. */
export const KIOSK_PATH = "/compact/full";

export default function App() {
  const location = useLocation();
  const navigate = useNavigate();
  const kiosk = location.pathname.replace(/\/+$/, "") === KIOSK_PATH;
  const [compactLabel, setCompactLabel] = useState(loadCompactLabel);
  const { hosts, usage, connected } = useSse();
  // Квота — свойство аккаунта: рисуем её только на карточке локального хоста.
  const localHosts = useLocalHosts([...hosts.keys()]);

  useEffect(() => saveCompactLabel(compactLabel), [compactLabel]);

  // "offline" с грейс-периодом: не мигаем на старте, показываем обрыв через ~1.5с
  const [offline, setOffline] = useState(false);
  useEffect(() => {
    if (connected) {
      setOffline(false);
      return;
    }
    const t = setTimeout(() => setOffline(true), 1500);
    return () => clearTimeout(t);
  }, [connected]);

  // Reflect offline onto <html> so CSS can keep the header (its disconnect banner)
  // visible even in fullscreen, where the header is otherwise hidden.
  useEffect(() => {
    document.documentElement.toggleAttribute("data-offline", offline);
  }, [offline]);

  // Leaving the kiosk view (Esc) lands on the regular Compact screen.
  const exitFull = useCallback(() => navigate("/compact", { replace: true }), [navigate]);

  // In the kiosk view don't render the header at all — a clean board.
  // Exception: when offline, show it so its "disconnected" banner is visible.
  const showHeader = !kiosk || offline;

  return (
    <div className="min-h-screen bg-page text-ink">
      {showHeader && <Header hosts={hosts} offline={offline} />}
      <main>
        <Routes>
          <Route path="/" element={<Navigate to="/monitor" replace />} />
          <Route path="/agents" element={<Navigate to="/monitor" replace />} />
          <Route
            path="/monitor"
            element={<MonitorView hosts={hosts} usage={usage} localHosts={localHosts} />}
          />
          <Route
            path="/compact"
            element={<CompactView hosts={hosts} usage={usage} label={compactLabel} />}
          />
          <Route
            path={KIOSK_PATH}
            element={
              <CompactView
                hosts={hosts}
                usage={usage}
                label={compactLabel}
                forceFull
                onExitFull={exitFull}
              />
            }
          />
          <Route
            path="/settings"
            element={
              <SettingsView compactLabel={compactLabel} onCompactLabel={setCompactLabel} />
            }
          />
          <Route path="/sessions" element={<SessionsView />} />
          <Route path="/sessions/:id" element={<SessionsView />} />
          <Route path="*" element={<NotFound />} />
        </Routes>
      </main>
    </div>
  );
}
