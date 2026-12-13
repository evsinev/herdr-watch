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

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-[460px]">
        <div className="p-6">
        <DialogHeader>
          <DialogTitle>Table columns</DialogTitle>
          <DialogDescription>Visibility and order, saved in this browser.</DialogDescription>
        </DialogHeader>
        <ul className="flex flex-col">
          {draft.map((c, i) => (
            <li key={c.id} className="flex h-9 items-center gap-2.5 px-1">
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
