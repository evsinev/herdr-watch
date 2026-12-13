import { useEffect, useState } from "react";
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

/** Видимость и порядок колонок; хранится в этом браузере (task 5.4). */
/** Переставить элемент: {@code from} встаёт на место {@code to}, остальные сдвигаются. */
export function moveItem<T>(list: T[], from: number, to: number): T[] {
  const next = [...list];
  const [item] = next.splice(from, 1);
  next.splice(to, 0, item);
  return next;
}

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
  useEffect(() => {
    if (open) setDraft(prefs.columns);
  }, [open, prefs.columns]);

  const move = (i: number, d: number) => {
    const next = [...draft];
    [next[i], next[i + d]] = [next[i + d], next[i]];
    setDraft(next);
  };

  // перетаскивание строк (HTML5 drag and drop); кнопки ↑↓ остаются для клавиатуры
  const [dragFrom, setDragFrom] = useState<number | null>(null);
  const [dragOver, setDragOver] = useState<number | null>(null);
  const drop = (to: number) => {
    if (dragFrom === null || dragFrom === to) return;
    setDraft(moveItem(draft, dragFrom, to));
  };

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-[460px]">
        <div className="p-6">
        <DialogHeader>
          <DialogTitle>Table columns</DialogTitle>
          <DialogDescription>Visibility and order — drag a row or use the arrows. Saved in this browser.</DialogDescription>
        </DialogHeader>
        <ul className="flex flex-col">
          {draft.map((c, i) => (
            <li
              key={c.id}
              draggable
              data-testid={`column-${c.id}`}
              onDragStart={(e) => {
                setDragFrom(i);
                e.dataTransfer.effectAllowed = "move";
                e.dataTransfer.setData("text/plain", c.id);
              }}
              onDragOver={(e) => {
                e.preventDefault();
                setDragOver(i);
              }}
              onDragLeave={() => setDragOver((o) => (o === i ? null : o))}
              onDrop={(e) => {
                e.preventDefault();
                drop(i);
                setDragFrom(null);
                setDragOver(null);
              }}
              onDragEnd={() => {
                setDragFrom(null);
                setDragOver(null);
              }}
              className={`flex h-9 cursor-grab items-center gap-2.5 rounded px-1 active:cursor-grabbing ${
                dragOver === i && dragFrom !== null && dragFrom !== i ? "bg-accent/15" : ""
              } ${dragFrom === i ? "opacity-50" : ""}`}
            >
              <span aria-hidden="true" className="select-none font-mono text-[13px] text-muted-2" title="Drag to reorder">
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
          ))}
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
