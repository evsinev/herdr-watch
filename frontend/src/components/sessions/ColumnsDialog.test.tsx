import { fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { vi } from "vitest";
import { ColumnsDialog, moveItem } from "./ColumnsDialog";
import { defaultPrefs } from "@/lib/sessions";

/** jsdom не даёт DataTransfer — достаточно заглушки с setData. */
function dataTransfer() {
  const data: Record<string, string> = {};
  return { effectAllowed: "", setData: (k: string, v: string) => (data[k] = v), getData: (k: string) => data[k] };
}

describe("ColumnsDialog drag and drop", () => {
  it("moveItem puts the dragged item at the drop position", () => {
    expect(moveItem(["a", "b", "c", "d"], 0, 2)).toEqual(["b", "c", "a", "d"]);
    expect(moveItem(["a", "b", "c", "d"], 3, 0)).toEqual(["d", "a", "b", "c"]);
  });

  it("reorders columns by dragging a row onto another and applies the order", async () => {
    const onApply = vi.fn();
    render(<ColumnsDialog open prefs={defaultPrefs()} onClose={() => {}} onApply={onApply} />);
    const dt = dataTransfer();
    fireEvent.dragStart(screen.getByTestId("column-cwd"), { dataTransfer: dt });
    fireEvent.dragOver(screen.getByTestId("column-state"), { dataTransfer: dt });
    fireEvent.drop(screen.getByTestId("column-state"), { dataTransfer: dt });
    const order = within(screen.getByRole("list")).getAllByRole("listitem").map((li) => li.dataset.testid);
    expect(order.slice(0, 3)).toEqual(["column-cwd", "column-state", "column-agent"]);
    await userEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(onApply.mock.calls[0][0].columns[0].id).toBe("cwd");
  });
});
