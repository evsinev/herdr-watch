import { fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { vi } from "vitest";
import { ColumnsDialog, gapAt, moveItem, moveToGap } from "./ColumnsDialog";
import { defaultPrefs } from "@/lib/sessions";

const ROW = 36;

/** jsdom не раскладывает: строки — друг под другом по 36 px, как в диалоге. */
function layoutRows() {
  const rows = within(screen.getByRole("list")).getAllByRole("listitem");
  rows.forEach((li, i) => {
    li.getBoundingClientRect = () => ({ top: i * ROW, height: ROW, bottom: (i + 1) * ROW, left: 0, right: 400, width: 400, x: 0, y: i * ROW, toJSON: () => ({}) });
    Object.defineProperty(li, "offsetTop", { configurable: true, value: i * ROW });
    Object.defineProperty(li, "offsetHeight", { configurable: true, value: ROW });
  });
  return rows;
}

const order = () => within(screen.getByRole("list")).getAllByRole("listitem").map((li) => li.dataset.testid);

describe("ColumnsDialog drag and drop", () => {
  it("moves an item into the gap under the pointer", () => {
    expect(moveItem(["a", "b", "c", "d"], 0, 2)).toEqual(["b", "c", "a", "d"]);
    expect(gapAt([18, 54, 90], 0)).toBe(0);
    expect(gapAt([18, 54, 90], 60)).toBe(2);
    expect(gapAt([18, 54, 90], 200)).toBe(3);
    expect(moveToGap(["a", "b", "c", "d"], 0, 2)).toEqual(["b", "a", "c", "d"]);
    expect(moveToGap(["a", "b", "c", "d"], 0, 4)).toEqual(["b", "c", "d", "a"]);
    expect(moveToGap(["a", "b", "c", "d"], 3, 0)).toEqual(["d", "a", "b", "c"]);
    expect(moveToGap(["a", "b", "c", "d"], 1, 1)).toEqual(["a", "b", "c", "d"]);
    expect(moveToGap(["a", "b", "c", "d"], 1, 2)).toEqual(["a", "b", "c", "d"]);
  });

  it("shows where the row goes between rows and applies the order", async () => {
    const onApply = vi.fn();
    render(<ColumnsDialog open prefs={defaultPrefs()} onClose={() => {}} onApply={onApply} />);
    const rows = layoutRows();
    const from = rows.findIndex((r) => r.dataset.testid === "column-cwd");
    const cwd = rows[from];
    fireEvent.pointerDown(cwd, { button: 0, clientY: from * ROW + 18, pointerId: 1 });
    expect(screen.queryByTestId("drop-indicator")).toBeNull();
    fireEvent.pointerMove(cwd, { clientY: 30, pointerId: 1 });   // над серединой второй строки → зазор 1
    expect(screen.getByTestId("drag-ghost")).toHaveTextContent("CWD");
    const line = screen.getByTestId("drop-indicator");
    expect(line.style.top).toBe(`${ROW}px`);                     // между первой и второй строкой
    fireEvent.pointerUp(cwd, { pointerId: 1 });
    expect(screen.queryByTestId("drop-indicator")).toBeNull();
    expect(order().slice(0, 3)).toEqual(["column-state", "column-cwd", rows[1].dataset.testid]);
    await userEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(onApply.mock.calls[0][0].columns[1].id).toBe("cwd");
  });

  it("no line and no change next to the row itself, and Escape cancels the drag, not the dialog", () => {
    const onClose = vi.fn();
    render(<ColumnsDialog open prefs={defaultPrefs()} onClose={onClose} onApply={() => {}} />);
    const before = order();
    const rows = layoutRows();
    fireEvent.pointerDown(rows[2], { button: 0, clientY: 2 * ROW + 18, pointerId: 1 });
    fireEvent.pointerMove(rows[2], { clientY: 2 * ROW + 26, pointerId: 1 });   // сдвиг, но своё место
    expect(screen.queryByTestId("drop-indicator")).toBeNull();
    fireEvent.pointerMove(rows[2], { clientY: 5, pointerId: 1 });
    expect(screen.getByTestId("drop-indicator")).toBeTruthy();
    fireEvent.keyDown(screen.getByRole("button", { name: "Apply" }), { key: "Escape" });   // как из фокуса в диалоге
    expect(screen.queryByTestId("drop-indicator")).toBeNull();
    expect(onClose).not.toHaveBeenCalled();
    fireEvent.pointerUp(rows[2], { pointerId: 1 });
    expect(order()).toEqual(before);
    fireEvent.keyDown(screen.getByRole("button", { name: "Apply" }), { key: "Escape" });   // без жеста Esc закрывает
    expect(onClose).toHaveBeenCalled();
  });

  it("a small jiggle is a click, not a drag", () => {
    render(<ColumnsDialog open prefs={defaultPrefs()} onClose={() => {}} onApply={() => {}} />);
    const rows = layoutRows();
    fireEvent.pointerDown(rows[2], { button: 0, clientY: 2 * ROW + 18, pointerId: 1 });
    fireEvent.pointerMove(rows[2], { clientY: 2 * ROW + 21, pointerId: 1 });
    expect(screen.queryByTestId("drag-ghost")).toBeNull();
    expect(rows[2]).not.toHaveAttribute("data-dragging");
    fireEvent.pointerMove(rows[2], { clientY: 2 * ROW + 26, pointerId: 1 });
    expect(screen.getByTestId("drag-ghost")).toHaveTextContent(rows[2].textContent!.match(/[A-Z][a-z ]+/)![0].trim());
    expect(rows[2]).toHaveAttribute("data-dragging");
    fireEvent.pointerUp(rows[2], { pointerId: 1 });
    expect(screen.queryByTestId("drag-ghost")).toBeNull();
  });

  it("the drag belongs to the pointer that started it", () => {
    render(<ColumnsDialog open prefs={defaultPrefs()} onClose={() => {}} onApply={() => {}} />);
    const before = order();
    const rows = layoutRows();
    fireEvent.pointerDown(rows[3], { button: 0, clientY: 3 * ROW + 18, pointerId: 1 });
    fireEvent.pointerMove(rows[3], { clientY: 5, pointerId: 1 });
    fireEvent.pointerDown(rows[5], { button: 0, clientY: 5 * ROW + 18, pointerId: 2 });   // второй палец
    fireEvent.pointerMove(rows[5], { clientY: 7 * ROW, pointerId: 2 });
    fireEvent.pointerUp(rows[5], { pointerId: 2 });
    expect(order()).toEqual(before);
    expect(screen.getByTestId("drop-indicator").style.top).toBe("0px");   // жест первого цел
    fireEvent.pointerUp(rows[3], { pointerId: 1 });
    expect(order()[0]).toBe(before[3]);
  });

  it("closing the dialog mid-drag forgets the drag", () => {
    const props = { prefs: defaultPrefs(), onClose: () => {}, onApply: () => {} };
    const { rerender } = render(<ColumnsDialog open {...props} />);
    const rows = layoutRows();
    fireEvent.pointerDown(rows[3], { button: 0, clientY: 3 * ROW + 18, pointerId: 1 });
    fireEvent.pointerMove(rows[3], { clientY: 5, pointerId: 1 });
    expect(document.body.style.cursor).toBe("grabbing");
    rerender(<ColumnsDialog open={false} {...props} />);
    expect(document.body.style.cursor).toBe("");
    rerender(<ColumnsDialog open {...props} />);
    expect(screen.queryByTestId("drag-ghost")).toBeNull();
  });

  it("a click on the switch is not a drag", async () => {
    render(<ColumnsDialog open prefs={defaultPrefs()} onClose={() => {}} onApply={() => {}} />);
    const before = order();
    await userEvent.click(screen.getByRole("switch", { name: "Show Workspace" }));
    expect(order()).toEqual(before);
    expect(screen.getByRole("switch", { name: "Show Workspace" })).toHaveAttribute("aria-checked", "false");
  });
});
