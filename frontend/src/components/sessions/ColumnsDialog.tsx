import { useEffect, useRef, useState } from "react";
import { COLUMNS, defaultPrefs, type ColumnPref, type SessionPrefs } from "@/lib/sessions";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";

const LABEL = Object.fromEntries(COLUMNS.map((c) => [c.id, c.label]));

/** Переставить элемент: {@code from} встаёт на место {@code to}, остальные сдвигаются. */
export function moveItem<T>(list: T[], from: number, to: number): T[] {
  const next = [...list];
  const [item] = next.splice(from, 1);
  next.splice(to, 0, item);
  return next;
}

/** Зазор между строками, ближайший к указателю: 0 — перед первой, n — после последней. */
export function gapAt(mids: number[], y: number): number {
  let g = 0;
  while (g < mids.length && y > mids[g]) g++;
  return g;
}

/** Вставить строку {@code from} в зазор {@code gap}; зазоры вокруг неё самой ничего не меняют. */
export function moveToGap<T>(list: T[], from: number, gap: number): T[] {
  return moveItem(list, from, gap > from ? gap - 1 : gap);
}

/** Сдвиг, после которого нажатие становится перетаскиванием (иначе — обычный клик). */
const DRAG_THRESHOLD = 4;

/** {@code x}/{@code y} — указатель относительно списка: там рисуется плашка с названием столбца. */
type Drag = { pointerId: number; from: number; startY: number; gap: number; active: boolean; x: number; y: number };

/** Видимость и порядок колонок; хранится в этом браузере (task 5.4). */
export function ColumnsDialog({
  open,
  prefs,
  onClose,
  onApply,
}: {
  open: boolean;
  prefs: SessionPrefs;
  onClose: () => void;
  onApply: (p: SessionPrefs) => void;
}) {
  const [draft, setDraft] = useState<ColumnPref[]>(prefs.columns);
  const [drag, setDrag] = useState<Drag | null>(null);
  useEffect(() => {
    if (open) setDraft(prefs.columns);
    else setDrag(null);   // закрыли посреди жеста (Cancel с клавиатуры) — жест забыт, курсор и Esc отпущены
  }, [open, prefs.columns]);

  const move = (i: number, d: number) => {
    const next = [...draft];
    [next[i], next[i + d]] = [next[i + d], next[i]];
    setDraft(next);
  };

  // Перетаскивание указателем (не HTML5 drag and drop: тот рисует полупрозрачный снимок строки вместе с
  // таблицей под диалогом). Строка остаётся на месте приглушённой, у курсора — плашка с названием,
  // между строк — линия, куда столбец встанет; ничто не закрывает соседние строки.
  // Кнопки ↑↓ остаются для клавиатуры.
  const listRef = useRef<HTMLUListElement>(null);
  const rows = () => Array.from(listRef.current?.querySelectorAll<HTMLElement>("[data-row]") ?? []);

  const onPointerDown = (e: React.PointerEvent<HTMLLIElement>, i: number) => {
    if (e.button !== 0 || drag) return;   // жест уже идёт — второй палец его не перехватывает
    const t = e.target as HTMLElement;
    if (t.closest("button,[role=switch]")) return;              // переключатель и стрелки — свои клики
    if (e.pointerType === "touch" && !t.closest("[data-handle]")) return;   // на сенсоре — только за ручку
    try {
      e.currentTarget.setPointerCapture?.(e.pointerId);   // события идут строке, даже если курсор ушёл с неё
    } catch {
      // указатель уже отпущен — перетаскивание работает и без захвата
    }
    setDrag({ pointerId: e.pointerId, from: i, startY: e.clientY, gap: i, active: false, x: 0, y: 0 });
  };

  const onPointerMove = (e: React.PointerEvent<HTMLLIElement>) => {
    if (!drag || e.pointerId !== drag.pointerId) return;
    const dy = e.clientY - drag.startY;
    const active = drag.active || Math.abs(dy) >= DRAG_THRESHOLD;
    if (!active) return;
    e.preventDefault();
    const mids = rows().map((r) => {
      const b = r.getBoundingClientRect();
      return b.top + b.height / 2;
    });
    const box = listRef.current?.getBoundingClientRect();
    setDrag({ ...drag, active, gap: gapAt(mids, e.clientY), x: e.clientX - (box?.left ?? 0), y: e.clientY - (box?.top ?? 0) });
  };

  const finish = (e: React.PointerEvent, commit: boolean) => {
    if (!drag || e.pointerId !== drag.pointerId) return;   // отпустили другой палец — жест первого продолжается
    if (drag.active && commit) setDraft((d) => moveToGap(d, drag.from, drag.gap));
    setDrag(null);
  };

  useEffect(() => {
    if (!drag?.active) return;
    const esc = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.stopPropagation();   // Esc отменяет перетаскивание, а не закрывает диалог
        setDrag(null);
      }
    };
    window.addEventListener("keydown", esc, true);
    document.body.style.cursor = "grabbing";
    return () => {
      window.removeEventListener("keydown", esc, true);
      document.body.style.cursor = "";
    };
  }, [drag?.active]);

  // линия вставки: верх строки gap либо низ последней; у самой строки (ничего не меняет) — не рисуется
  let indicatorTop: number | null = null;
  if (drag?.active && drag.gap !== drag.from && drag.gap !== drag.from + 1) {
    const r = rows();
    if (drag.gap < r.length) indicatorTop = r[drag.gap].offsetTop;
    else if (r.length) indicatorTop = r[r.length - 1].offsetTop + r[r.length - 1].offsetHeight;
  }

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-[460px]">
        <div className="p-6">
        <DialogHeader>
          <DialogTitle>Table columns</DialogTitle>
          <DialogDescription>Visibility and order — drag a row or use the arrows. Saved in this browser.</DialogDescription>
        </DialogHeader>
        <ul ref={listRef} className="relative flex select-none flex-col">
          {draft.map((c, i) => {
            const lifted = drag?.active && drag.from === i;
            return (
              <li
                key={c.id}
                data-row={i}
                data-testid={`column-${c.id}`}
                onPointerDown={(e) => onPointerDown(e, i)}
                onPointerMove={onPointerMove}
                onPointerUp={(e) => finish(e, true)}
                onPointerCancel={(e) => finish(e, false)}
                data-dragging={lifted ? "" : undefined}
                className={`flex h-9 items-center gap-2.5 rounded px-1 ${
                  lifted
                    ? "cursor-grabbing bg-accent/[0.06] opacity-40"
                    : drag?.active
                      ? ""
                      : "cursor-grab hover:bg-white/[0.03]"
                }`}
              >
                <span
                  data-handle
                  aria-hidden="true"
                  className="touch-none font-mono text-[13px] text-muted-2"
                  title="Drag to reorder"
                >
                  ⠿
                </span>
                <Switch
                  checked={c.visible}
                  aria-label={`Show ${LABEL[c.id]}`}
                  onCheckedChange={(v) => setDraft(draft.map((x, j) => (j === i ? { ...x, visible: v } : x)))}
                />
                <span className={`flex-1 font-sans text-[13px] ${c.visible ? "text-ink" : "text-muted"}`}>{LABEL[c.id]}</span>
                <Button size="sm" variant="outline" aria-label={`Move ${LABEL[c.id]} up`} disabled={i === 0} onClick={() => move(i, -1)}>
                  ↑
                </Button>
                <Button
                  size="sm"
                  variant="outline"
                  aria-label={`Move ${LABEL[c.id]} down`}
                  disabled={i === draft.length - 1}
                  onClick={() => move(i, 1)}
                >
                  ↓
                </Button>
              </li>
            );
          })}
          {drag?.active && (
            <div
              data-testid="drag-ghost"
              aria-hidden="true"
              className="pointer-events-none absolute z-30 -translate-y-1/2 whitespace-nowrap rounded-md border border-accent/50 bg-[#1c2028] px-2.5 py-1 font-sans text-[12.5px] text-ink shadow-lg shadow-black/60"
              style={{ left: drag.x + 14, top: drag.y }}
            >
              ⠿ {LABEL[draft[drag.from].id]}
            </div>
          )}
          {indicatorTop !== null && (
            <div
              data-testid="drop-indicator"
              aria-hidden="true"
              className="pointer-events-none absolute inset-x-0 z-20 flex -translate-y-1/2 items-center"
              style={{ top: indicatorTop }}
            >
              <span className="h-2 w-2 rounded-full border-2 border-accent bg-card" />
              <span className="h-0.5 flex-1 rounded bg-accent" />
            </div>
          )}
        </ul>
        <DialogFooter className="mt-4">
          <Button variant="ghost" onClick={() => setDraft(defaultPrefs().columns)}>
            Reset to defaults
          </Button>
          <Button variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button onClick={() => onApply({ ...prefs, columns: draft })}>Apply</Button>
        </DialogFooter>
        </div>
      </DialogContent>
    </Dialog>
  );
}
