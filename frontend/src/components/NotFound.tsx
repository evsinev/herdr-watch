import { Link, useLocation } from "react-router";

/** Any path that matches no screen. */
export function NotFound() {
  const { pathname } = useLocation();
  return (
    <div className="mx-auto max-w-grid px-7 py-16 text-center">
      <h1 className="font-sans text-[20px] font-semibold text-ink">Not found</h1>
      <p className="mt-2 font-mono text-[13px] text-muted">{pathname}</p>
      <Link to="/monitor" className="mt-6 inline-block font-sans text-[13px] text-accent">
        Go to Monitor
      </Link>
    </div>
  );
}
