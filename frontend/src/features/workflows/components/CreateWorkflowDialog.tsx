import { useState } from 'react';
import type { ChangeEvent, FormEvent, KeyboardEvent } from 'react';
import { z } from 'zod';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextAreaField } from '../../../components/ui/TextAreaField';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import type { FieldErrors } from '../../../lib/apiErrors';
import { zodFieldErrors } from '../../../lib/validation';
import type { WorkflowDefinition } from '../../../types/workflow';
import { createWorkflow } from '../api/workflowApi';
import type { CreatedWorkflow } from '../api/workflowApi';

/**
 * A valid draft that passes save-time (light) validation: one manual trigger and
 * one log action. Users can replace the JSON before creating the workflow.
 */
export const DEFAULT_WORKFLOW_DEFINITION: WorkflowDefinition = {
  schemaVersion: 1,
  settings: {
    timeoutSeconds: 300,
    retryPolicy: {
      maxRetries: 3,
      initialDelayMs: 5000,
      multiplier: 2,
      maxDelayMs: 60000,
      jitter: 0.1,
    },
  },
  nodes: [
    {
      id: 'trigger_1',
      type: 'TRIGGER_MANUAL',
      position: { x: 80, y: 160 },
      data: { label: 'Manual trigger', config: {} },
    },
    {
      id: 'log_1',
      type: 'ACTION_LOG',
      position: { x: 360, y: 160 },
      data: {
        label: 'Log run',
        config: { message: 'Workflow started', level: 'INFO' },
      },
    },
  ],
  edges: [{ id: 'edge_1', source: 'trigger_1', target: 'log_1' }],
};

const DEFAULT_DEFINITION_TEXT = JSON.stringify(DEFAULT_WORKFLOW_DEFINITION, null, 2);

const createWorkflowFormSchema = z.object({
  name: z
    .string()
    .trim()
    .min(1, 'Name is required.')
    .max(150, 'Name must be at most 150 characters.'),
  description: z.string().trim().max(1000, 'Description must be at most 1000 characters.'),
  definitionText: z.string().trim().min(1, 'Definition is required.'),
});

type CreateWorkflowFormValues = z.infer<typeof createWorkflowFormSchema>;

const INITIAL_VALUES: CreateWorkflowFormValues = {
  name: '',
  description: '',
  definitionText: DEFAULT_DEFINITION_TEXT,
};

function parseDefinition(text: string): { definition?: Record<string, unknown>; error?: string } {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return { error: 'Definition must be valid JSON.' };
  }
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return { error: 'Definition must be a JSON object.' };
  }
  return { definition: parsed as Record<string, unknown> };
}

type CreateWorkflowDialogProps = {
  onClose: () => void;
  onCreated: (workflow: CreatedWorkflow) => void;
};

export function CreateWorkflowDialog({ onClose, onCreated }: CreateWorkflowDialogProps) {
  const [values, setValues] = useState<CreateWorkflowFormValues>(INITIAL_VALUES);
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  function clearFieldError(field: keyof CreateWorkflowFormValues) {
    setFieldErrors((previous) => {
      if (previous[field] === undefined) {
        return previous;
      }
      const next = { ...previous };
      delete next[field];
      return next;
    });
  }

  function handleChange(field: keyof CreateWorkflowFormValues) {
    return (event: ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => {
      const value = event.target.value;
      setValues((previous) => ({ ...previous, [field]: value }));
      clearFieldError(field);
    };
  }

  function handleClose() {
    if (!submitting) {
      onClose();
    }
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === 'Escape' && !submitting) {
      event.stopPropagation();
      onClose();
    }
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting) {
      return;
    }

    const parsed = createWorkflowFormSchema.safeParse(values);
    if (!parsed.success) {
      setFieldErrors(zodFieldErrors(parsed.error));
      setFormError('Please fix the highlighted fields and try again.');
      return;
    }

    const definitionResult = parseDefinition(parsed.data.definitionText);
    if (definitionResult.error !== undefined || definitionResult.definition === undefined) {
      const message = definitionResult.error ?? 'Definition must be a JSON object.';
      setFieldErrors({ definitionText: message });
      setFormError(message);
      return;
    }

    setFieldErrors({});
    setFormError(null);
    setSubmitting(true);
    try {
      const created = await createWorkflow({
        name: parsed.data.name,
        ...(parsed.data.description === '' ? {} : { description: parsed.data.description }),
        definition: definitionResult.definition,
      });
      onCreated(created);
    } catch (error) {
      const apiError = extractApiError(error);
      const nextFieldErrors = { ...apiError.fieldErrors };
      const definitionError = nextFieldErrors.definition;
      if (definitionError !== undefined) {
        nextFieldErrors.definitionText = definitionError;
        delete nextFieldErrors.definition;
      }
      setFieldErrors(nextFieldErrors);
      setFormError(apiError.message);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center overflow-y-auto bg-slate-950/80 p-4"
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          handleClose();
        }
      }}
      onKeyDown={handleKeyDown}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby="create-workflow-heading"
        className="w-full max-w-2xl rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-xl"
      >
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2 id="create-workflow-heading" className="text-lg font-semibold text-white">
              Create workflow
            </h2>
            <p className="mt-1 text-sm text-slate-400">
              Start from the default draft definition or paste your own workflow JSON.
            </p>
          </div>
          <Button
            variant="secondary"
            onClick={handleClose}
            disabled={submitting}
            aria-label="Close create workflow dialog"
            className="px-3 py-1.5"
          >
            ✕
          </Button>
        </div>

        <form onSubmit={handleSubmit} noValidate className="mt-5 space-y-5">
          {formError !== null ? <Alert tone="error">{formError}</Alert> : null}

          <TextField
            label="Name"
            name="name"
            type="text"
            autoComplete="off"
            autoFocus
            maxLength={150}
            placeholder="Customer onboarding"
            value={values.name}
            onChange={handleChange('name')}
            error={fieldErrors.name}
          />

          <TextField
            label="Description"
            name="description"
            type="text"
            autoComplete="off"
            maxLength={1000}
            placeholder="What this workflow does"
            value={values.description}
            onChange={handleChange('description')}
            error={fieldErrors.description}
          />

          <TextAreaField
            label="Definition JSON"
            name="definition"
            rows={14}
            spellCheck={false}
            className="font-mono text-xs leading-relaxed"
            hint="Save-time validation accepts incomplete drafts but rejects unknown node types or malformed documents."
            value={values.definitionText}
            onChange={handleChange('definitionText')}
            error={fieldErrors.definitionText}
          />

          <div className="flex justify-end gap-3">
            <Button variant="secondary" onClick={handleClose} disabled={submitting}>
              Cancel
            </Button>
            <Button type="submit" disabled={submitting}>
              {submitting ? 'Creating…' : 'Create workflow'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
