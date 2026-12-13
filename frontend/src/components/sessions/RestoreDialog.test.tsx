import { render, screen, waitFor } from "@testing-library/react";
import { vi } from "vitest";
import { RestoreDialog } from "./SessionDialogs";
import { archived, placement, server } from "@/test/sessionFixtures";

vi.mock("@/lib/api", () => ({
  restoreSession: vi.fn(),
  archiveSession: vi.fn(),
  previewSession: vi.fn(),
  deleteSession: vi.fn(),
  errorText: (e: unknown) => String(e),
}));

const s = archived("x", 1, { lastPlacement: placement({ hostId: "local2" }) });
const noop = () => {};

describe("RestoreDialog target choice", () => {
  it("picks the last host once the host list arrives after opening", async () => {
    const { rerender } = render(<RestoreDialog session={s} servers={[]} onClose={noop} onDone={noop} />);
    expect(screen.getByRole("button", { name: "Restore" })).toBeDisabled();
    rerender(
      <RestoreDialog session={s} servers={[server({ id: "local" }), server({ id: "local2" })]} onClose={noop} onDone={noop} />,
    );
    await waitFor(() => expect(screen.getByRole("radio", { name: /local2/ })).toBeChecked());
    expect(screen.getByRole("button", { name: "Restore on local2" })).toBeEnabled();
  });

  it("does not submit to a host that became unavailable", async () => {
    const { rerender } = render(
      <RestoreDialog session={s} servers={[server({ id: "local2" })]} onClose={noop} onDone={noop} />,
    );
    await waitFor(() => expect(screen.getByRole("button", { name: "Restore on local2" })).toBeEnabled());
    rerender(
      <RestoreDialog session={s} servers={[server({ id: "local2", health: "UNREACHABLE" })]} onClose={noop} onDone={noop} />,
    );
    await waitFor(() => expect(screen.getByRole("button", { name: "Restore" })).toBeDisabled());
    expect(screen.getByRole("radio", { name: /local2/ })).toBeDisabled();
    expect(screen.getByRole("radio", { name: /local2/ })).not.toBeChecked();   // выбор снят, а не просто заблокирован
  });
});
