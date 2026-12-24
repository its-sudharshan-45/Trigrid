import { useId, useRef, useState } from 'react';
import { Button } from '../../../../../components/ui/Button';

type KeyValueEditorProps = {
  label: string;
  description?: string;
  itemLabel: string;
  addLabel: string;
  value: Record<string, string> | undefined;
  onChange: (value: Record<string, string> | undefined) => void;
};

type KeyValueRow = {
  id: number;
  key: string;
  value: string;
};

function recordsEqual(
  left: Record<string, string> | undefined,
  right: Record<string, string> | undefined,
): boolean {
  return JSON.stringify(left ?? null) === JSON.stringify(right ?? null);
}

function rowsToRecord(rows: readonly KeyValueRow[]): Record<string, string> | undefined {
  const record: Record<string, string> = {};
  for (const row of rows) {
    const key = row.key.trim();
    if (key !== '') {
      record[key] = row.value;
    }
  }
  return Object.keys(record).length === 0 ? undefined : record;
}

const INPUT_CLASSES =
  'block w-full min-w-0 rounded-lg border border-slate-700 bg-slate-950 px-2.5 py-2 text-xs text-slate-100 placeholder:text-slate-600 focus:border-cyan-400 focus:outline-none focus:ring-2 focus:ring-cyan-500/30';

export function KeyValueEditor({
  label,
  description,
  itemLabel,
  addLabel,
  value,
  onChange,
}: KeyValueEditorProps) {
  const labelId = useId();
  const nextRowIdRef = useRef(0);
  const createRow = (key: string, entryValue: string): KeyValueRow => {
    const row = { id: nextRowIdRef.current, key, value: entryValue };
    nextRowIdRef.current += 1;
    return row;
  };
  const [rows, setRows] = useState<KeyValueRow[]>(() =>
    Object.entries(value ?? {}).map(([key, entryValue]) => createRow(key, entryValue)),
  );

  function applyRows(nextRows: KeyValueRow[]) {
    setRows(nextRows);
    const nextValue = rowsToRecord(nextRows);
    if (!recordsEqual(nextValue, value)) {
      onChange(nextValue);
    }
  }

  function handleRowChange(id: number, field: 'key' | 'value', nextValue: string) {
    applyRows(
      rows.map((row) => (row.id === id ? { ...row, [field]: nextValue } : row)),
    );
  }

  function handleAddRow() {
    applyRows([...rows, createRow('', '')]);
  }

  function handleRemoveRow(id: number) {
    applyRows(rows.filter((row) => row.id !== id));
  }

  return (
    <div className="space-y-2" role="group" aria-labelledby={labelId}>
      <div>
        <p id={labelId} className="text-sm font-medium text-slate-200">
          {label}
        </p>
        {description ? <p className="mt-0.5 text-xs text-slate-400">{description}</p> : null}
      </div>

      {rows.length === 0 ? (
        <p className="rounded-lg border border-dashed border-slate-700 bg-slate-950/40 px-3 py-2 text-xs text-slate-500">
          No {itemLabel}s added.
        </p>
      ) : (
        <div className="space-y-2">
          {rows.map((row, index) => (
            <div key={row.id} className="flex items-center gap-1.5">
              <input
                type="text"
                aria-label={`${itemLabel} ${index + 1} key`}
                placeholder="Key"
                value={row.key}
                onChange={(event) => handleRowChange(row.id, 'key', event.target.value)}
                className={INPUT_CLASSES}
              />
              <input
                type="text"
                aria-label={`${itemLabel} ${index + 1} value`}
                placeholder="Value"
                value={row.value}
                onChange={(event) => handleRowChange(row.id, 'value', event.target.value)}
                className={INPUT_CLASSES}
              />
              <button
                type="button"
                aria-label={`Remove ${itemLabel} ${index + 1}`}
                onClick={() => handleRemoveRow(row.id)}
                className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-slate-700 bg-slate-900 text-slate-400 transition hover:border-rose-500/60 hover:text-rose-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-rose-400"
              >
                <svg
                  viewBox="0 0 16 16"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="1.75"
                  aria-hidden="true"
                  className="h-3.5 w-3.5"
                >
                  <path d="m4 4 8 8M12 4l-8 8" strokeLinecap="round" />
                </svg>
              </button>
            </div>
          ))}
        </div>
      )}

      <Button variant="secondary" size="sm" onClick={handleAddRow}>
        {addLabel}
      </Button>
    </div>
  );
}
