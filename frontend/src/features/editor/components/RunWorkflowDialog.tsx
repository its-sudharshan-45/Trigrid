import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import type { RunWorkflowResult } from '../../executions/api/executionApi';

type RunWorkflowDialogProps = {
  isDirty: boolean;
  onClose: () => void;
  onRun: (payload: unknown) => Promise<RunWorkflowResult>;
};

export function RunWorkflowDialog({ isDirty, onClose, onRun }: RunWorkflowDialogProps) {
  const [payloadText, setPayloadText] = useState('{}');
  const [formError, setFormError] = useState<string | null>(null);
  const [runError, setRunError] = useState<string | null>(null);
  const [result, setResult] = useState<RunWorkflowResult | null>(null);
  const [running, setRunning] = useState(false);

  async function handleRun() {
    setFormError(null);
    setRunError(null);
    setResult(null);

    let payload: unknown;
    try {
      payload = JSON.parse(payloadText);
    } catch {
      setFormError('Payload is not valid JSON.');
      return;
    }

    setRunning(true);
    try {
      const started = await onRun(payload);
      setResult(started);
    } catch (error: unknown) {
      setRunError(extractApiError(error).message);
    } finally {
      setRunning(false);
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 p-4"
      role="presentation"
      // While a run is in flight the backdrop must not close the dialog:
      // the Close button is disabled for the same reason, and the
      // result/error would otherwise land in an unmounted component.
      onClick={running ? undefined : onClose}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="Run workflow"
        className="w-full max-w-lg rounded-2xl border border-slate-700 bg-slate-900 p-6 shadow-xl"
        onClick={(event) => event.stopPropagation()}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !running) {
            onClose();
          }
        }}
      >
        <h2 className="text-lg font-semibold text-white">Run workflow</h2>
        <p className="mt-1 text-sm text-slate-400">
          Runs the latest saved version with real actions. The payload becomes{' '}
          <code className="text-cyan-300">trigger.body</code> in expressions.
        </p>

        {isDirty ? (
          <div className="mt-4">
            <Alert tone="error">
              You have unsaved changes. Save the workflow before running it so the latest
              version is executed.
            </Alert>
          </div>
        ) : null}

        {formError !== null ? (
          <div className="mt-4">
            <Alert tone="error">{formError}</Alert>
          </div>
        ) : null}
        {runError !== null ? (
          <div className="mt-4">
            <Alert tone="error">{runError}</Alert>
          </div>
        ) : null}
        {result !== null ? (
          <div className="mt-4">
            <Alert tone="success">
              Execution started with status {result.status}.{' '}
              <Link
                to={`/executions/${result.executionId}`}
                className="font-semibold underline"
                onClick={onClose}
              >
                View execution
              </Link>
            </Alert>
          </div>
        ) : null}

        <div className="mt-4 space-y-1.5">
          <label htmlFor="run-payload" className="block text-sm font-medium text-slate-200">
            Payload (JSON, optional)
          </label>
          <textarea
            id="run-payload"
            value={payloadText}
            onChange={(event) => setPayloadText(event.target.value)}
            rows={6}
            spellCheck={false}
            className="block w-full rounded-lg border border-slate-700 bg-slate-950 px-3.5 py-2.5 font-mono text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
          />
        </div>

        <div className="mt-5 flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose} disabled={running}>
            Close
          </Button>
          <Button onClick={() => void handleRun()} disabled={isDirty || running}>
            {running ? 'Starting...' : 'Run workflow'}
          </Button>
        </div>
      </div>
    </div>
  );
}
