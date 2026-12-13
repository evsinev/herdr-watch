/**
 * Sessions — active and archived agent sessions (openspec change add-session-archive).
 * Routing lands first (task 1); the table arrives with task 5.
 */
export function SessionsView() {
  return (
    <div className="mx-auto max-w-grid px-7 py-6">
      <h1 className="font-sans text-[20px] font-semibold text-ink">Sessions</h1>
      <p className="mt-2 font-sans text-[13px] text-muted">
        Active and archived agent sessions will be listed here.
      </p>
    </div>
  );
}
