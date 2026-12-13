import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { vi } from "vitest";
import type { ServerView } from "@/lib/types";
import { HostRow } from "./HostRow";

const base: ServerView = {
  id: "nuc-2",
  host: "nuc-2-nuc",
  herdrPath: "herdr",
  pollInterval: 2,
  reconnectDelay: 5,
  enabled: true,
  sshExtraOpts: null,
  local: false,
  dataSource: "command",
  socketPath: null,
  rexGrouping: "session",
  rexStatusEmoji: false,
  sessionStore: null,
  effectiveSessionStore: "host:nuc-2",
  sessionStoreConfirmed: true,
  health: "CONNECTED",
  lastUpdate: 1,
};

const noop = () => {};

describe("HostRow session store", () => {
  it("shows the effective store and no warning when confirmed", () => {
    render(<HostRow server={base} cols="1fr" onEdit={noop} onRemove={noop} onToggle={noop} onConfirmStore={noop} />);
    expect(screen.getByText("store host:nuc-2")).toBeInTheDocument();
    expect(screen.queryByText("store unconfirmed")).not.toBeInTheDocument();
  });

  it("warns about a re-pointed host and confirms on click", async () => {
    const onConfirm = vi.fn();
    render(
      <HostRow
        server={{ ...base, sessionStoreConfirmed: false }}
        cols="1fr"
        onEdit={noop}
        onRemove={noop}
        onToggle={noop}
        onConfirmStore={onConfirm}
      />,
    );
    expect(screen.getByText("store unconfirmed")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "confirm" }));
    expect(onConfirm).toHaveBeenCalledOnce();
  });
});
