import type { KeyboardEvent } from 'react';
import { Button } from '../../../components/ui/Button';

type UnsavedChangesDialogProps = {
  onStay: () => void;
  onDiscard: () => void;
};

export function UnsavedChangesDialog({ onStay, onDiscard }: UnsavedChangesDialogProps) {
  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === 'Escape') {
      event.stopPropagation();
      onStay();
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center overflow-y-auto bg-slate-950/80 p-4"
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          onStay();
        }
      }}
      onKeyDown={handleKeyDown}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby="unsaved-changes-heading"
        aria-describedby="unsaved-changes-description"
        className="w-full max-w-md rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-xl"
      >
        <h2 id="unsaved-changes-heading" className="text-lg font-semibold text-white">
          Discard unsaved changes?
        </h2>
        <p id="unsaved-changes-description" className="mt-2 text-sm text-slate-400">
          You have unsaved changes to this workflow. If you leave now, those changes will be
          lost.
        </p>
        <div className="mt-5 flex justify-end gap-3">
          <Button variant="secondary" onClick={onStay} autoFocus>
            Stay
          </Button>
          <Button variant="danger" onClick={onDiscard}>
            Discard changes
          </Button>
        </div>
      </div>
    </div>
  );
}
