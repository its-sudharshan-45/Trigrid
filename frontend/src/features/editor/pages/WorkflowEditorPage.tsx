import { useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate, useParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import { useEditorStore } from '../../../stores/editorStore';
import type { WorkflowDefinition } from '../../../types/workflow';
import {
  activateWorkflow,
  deactivateWorkflow,
  getWorkflow,
  updateWorkflow,
} from '../../workflows/api/workflowApi';
import type {
  WorkflowDetail,
  WorkflowStatusResult,
} from '../../workflows/api/workflowApi';
import { ConfigurationPanel } from '../components/ConfigurationPanel';
import { EditorCanvas } from '../components/EditorCanvas';
import { EditorHeader } from '../components/EditorHeader';
import type { EditorStatusAction } from '../components/EditorHeader';
import { NodePalette } from '../components/NodePalette';
import { RunWorkflowDialog } from '../components/RunWorkflowDialog';
import { UnsavedChangesDialog } from '../components/UnsavedChangesDialog';
import { runWorkflow } from '../../executions/api/executionApi';
import {
  deserializeWorkflowDefinition,
  serializeWorkflowDefinition,
} from '../serialization/workflowSerializer';
import type { NodeErrorsByNodeId } from '../types/nodeValidation';
import { extractWorkflowValidationErrors } from '../utils/workflowValidationErrors';

const DEFAULT_WORKFLOW_NAME = 'Untitled workflow';
const WORKFLOW_NOT_FOUND_MESSAGE = 'This workflow could not be found. It may have been deleted.';

type EditorWorkflow = Pick<
  WorkflowDetail,
  'id' | 'name' | 'description' | 'status' | 'latestVersion'
>;

type EditorErrorState = {
  message: string;
  details: string[];
};

function readWorkflowName(state: unknown): string | null {
  if (typeof state !== 'object' || state === null || !('workflowName' in state)) {
    return null;
  }

  const { workflowName } = state;
  if (typeof workflowName !== 'string') {
    return null;
  }

  const trimmed = workflowName.trim();
  return trimmed === '' ? null : trimmed;
}

function toEditorWorkflow(workflow: EditorWorkflow): EditorWorkflow {
  return {
    id: workflow.id,
    name: workflow.name,
    status: workflow.status,
    latestVersion: workflow.latestVersion,
    ...(workflow.description !== undefined ? { description: workflow.description } : {}),
  };
}

function applyValidationErrors(error: unknown): EditorErrorState {
  const apiError = extractApiError(error);
  const issues = extractWorkflowValidationErrors(error);
  const latestState = useEditorStore.getState();
  const existingNodeIds = new Set(latestState.nodes.map((node) => node.id));
  const nodeErrors: NodeErrorsByNodeId = {};
  const details = [...issues.generalErrors];

  for (const [nodeId, errors] of Object.entries(issues.nodeErrors)) {
    if (existingNodeIds.has(nodeId)) {
      nodeErrors[nodeId] = errors;
    } else {
      for (const nodeError of errors) {
        details.push(`Node "${nodeId}": ${nodeError.message}`);
      }
    }
  }

  latestState.setNodeErrors(nodeErrors);
  return { message: apiError.message, details };
}

function activationNotice(result: WorkflowStatusResult): string {
  if (result.activeVersion !== undefined && result.activeVersion !== null) {
    return `Workflow activated as version ${result.activeVersion}.`;
  }
  return 'Workflow activated.';
}

export function WorkflowEditorPage() {
  const location = useLocation();
  const navigate = useNavigate();
  const params = useParams();
  const workflowId = params.workflowId;
  const fallbackName = readWorkflowName(location.state) ?? DEFAULT_WORKFLOW_NAME;

  const setGraph = useEditorStore((state) => state.setGraph);
  const resetGraph = useEditorStore((state) => state.resetGraph);
  const isDirty = useEditorStore((state) => state.isDirty);

  const [workflow, setWorkflow] = useState<EditorWorkflow | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [isSaving, setIsSaving] = useState(false);
  const [statusAction, setStatusAction] = useState<EditorStatusAction | null>(null);
  const [editorError, setEditorError] = useState<EditorErrorState | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [unsavedDialogOpen, setUnsavedDialogOpen] = useState(false);
  const [runDialogOpen, setRunDialogOpen] = useState(false);

  // Router reuses this component across workflowId changes, so async
  // save/activate/deactivate completions must not apply to a different
  // workflow than the one they started for.
  const activeWorkflowIdRef = useRef<string | null>(null);
  activeWorkflowIdRef.current = workflow?.id ?? workflowId ?? null;

  // The editor store is a module singleton: clear the previous workflow's
  // graph when leaving the editor so it cannot flash into the next mount
  // (or survive into the next user's session after a 401).
  useEffect(() => {
    return () => {
      resetGraph();
    };
  }, [resetGraph]);

  useEffect(() => {
    if (workflowId === undefined || workflowId === '') {
      resetGraph();
      setWorkflow(null);
      setLoading(false);
      setLoadError(WORKFLOW_NOT_FOUND_MESSAGE);
      setEditorError(null);
      setNotice(null);
      setStatusAction(null);
      setUnsavedDialogOpen(false);
      return;
    }

    let active = true;
    setLoading(true);
    setLoadError(null);
    setEditorError(null);
    setNotice(null);
    setStatusAction(null);
    setUnsavedDialogOpen(false);
    setWorkflow(null);
    resetGraph();

    getWorkflow(workflowId)
      .then((detail) => {
        if (!active) {
          return;
        }
        const graph = deserializeWorkflowDefinition(detail.definition);
        setGraph(graph.nodes, graph.edges, graph.settings);
        setWorkflow(
          toEditorWorkflow({
            id: detail.id,
            name: detail.name,
            status: detail.status,
            latestVersion: detail.latestVersion,
            ...(detail.description !== undefined ? { description: detail.description } : {}),
          }),
        );
      })
      .catch((error: unknown) => {
        if (!active) {
          return;
        }
        setLoadError(extractApiError(error).message);
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, [workflowId, reloadKey, resetGraph, setGraph]);

  useEffect(() => {
    if (isDirty) {
      setNotice(null);
    }
  }, [isDirty]);

  useEffect(() => {
    if (!isDirty) {
      return undefined;
    }

    function handleBeforeUnload(event: BeforeUnloadEvent) {
      event.preventDefault();
      event.returnValue = '';
    }

    window.addEventListener('beforeunload', handleBeforeUnload);
    return () => {
      window.removeEventListener('beforeunload', handleBeforeUnload);
    };
  }, [isDirty]);

  async function handleSave() {
    if (workflow === null || isSaving || statusAction !== null) {
      return;
    }

    const snapshotState = useEditorStore.getState();
    let definition: WorkflowDefinition;
    try {
      definition = serializeWorkflowDefinition({
        nodes: snapshotState.nodes,
        edges: snapshotState.edges,
        settings: snapshotState.settings,
      });
    } catch (error: unknown) {
      const message =
        error instanceof Error ? error.message : 'The workflow definition could not be serialized.';
      setNotice(null);
      setEditorError({ message, details: [] });
      return;
    }

    const serializedSnapshot = JSON.stringify(definition);
    setIsSaving(true);
    setEditorError(null);
    setNotice(null);
    snapshotState.clearNodeErrors();

    const savingWorkflowId = workflow.id;
    try {
      const updated = await updateWorkflow(workflow.id, {
        name: workflow.name,
        ...(workflow.description !== undefined ? { description: workflow.description } : {}),
        baseVersion: workflow.latestVersion,
        definition,
      });

      if (activeWorkflowIdRef.current !== savingWorkflowId) {
        return;
      }
      setWorkflow(
        toEditorWorkflow({
          id: updated.id,
          name: updated.name,
          status: updated.status,
          latestVersion: updated.latestVersion,
          ...(updated.description !== undefined ? { description: updated.description } : {}),
        }),
      );

      const latestState = useEditorStore.getState();
      let unchanged = false;
      try {
        unchanged =
          JSON.stringify(
            serializeWorkflowDefinition({
              nodes: latestState.nodes,
              edges: latestState.edges,
              settings: latestState.settings,
            }),
          ) === serializedSnapshot;
      } catch {
        unchanged = false;
      }
      if (unchanged) {
        latestState.markClean();
      }
      latestState.clearNodeErrors();
      setNotice(`Workflow saved as version ${updated.latestVersion}.`);
    } catch (error: unknown) {
      if (activeWorkflowIdRef.current === savingWorkflowId) {
        setEditorError(applyValidationErrors(error));
      }
    } finally {
      setIsSaving(false);
    }
  }

  async function handleActivate() {
    if (
      workflow === null ||
      workflow.status === 'ACTIVE' ||
      isDirty ||
      isSaving ||
      statusAction !== null
    ) {
      return;
    }

    setStatusAction('activate');
    setEditorError(null);
    setNotice(null);
    useEditorStore.getState().clearNodeErrors();

    const activatingWorkflowId = workflow.id;
    try {
      const result = await activateWorkflow(workflow.id);
      if (activeWorkflowIdRef.current !== activatingWorkflowId) {
        return;
      }
      setWorkflow((current) =>
        current === null || current.id !== activatingWorkflowId
          ? current
          : { ...current, status: result.status },
      );
      setNotice(activationNotice(result));
    } catch (error: unknown) {
      if (activeWorkflowIdRef.current === activatingWorkflowId) {
        setEditorError(applyValidationErrors(error));
      }
    } finally {
      setStatusAction(null);
    }
  }

  async function handleDeactivate() {
    if (
      workflow === null ||
      workflow.status !== 'ACTIVE' ||
      isSaving ||
      statusAction !== null
    ) {
      return;
    }

    setStatusAction('deactivate');
    setEditorError(null);
    setNotice(null);

    const deactivatingWorkflowId = workflow.id;
    try {
      const result = await deactivateWorkflow(workflow.id);
      if (activeWorkflowIdRef.current !== deactivatingWorkflowId) {
        return;
      }
      setWorkflow((current) =>
        current === null || current.id !== deactivatingWorkflowId
          ? current
          : { ...current, status: result.status },
      );
      setNotice('Workflow deactivated.');
    } catch (error: unknown) {
      if (activeWorkflowIdRef.current === deactivatingWorkflowId) {
        setEditorError({ message: extractApiError(error).message, details: [] });
      }
    } finally {
      setStatusAction(null);
    }
  }

  function handleDiscardChanges() {
    setUnsavedDialogOpen(false);
    resetGraph();
    navigate('/workflows');
  }

  const workflowName = workflow?.name ?? fallbackName;
  const hasBanner = loadError !== null || editorError !== null || notice !== null;

  return (
    <div className="flex h-screen flex-col overflow-hidden bg-slate-950 text-slate-100">
      <EditorHeader
        workflowName={workflowName}
        workflowStatus={workflow?.status ?? null}
        isDirty={isDirty}
        onBackRequest={() => setUnsavedDialogOpen(true)}
        onSave={() => {
          void handleSave();
        }}
        canSave={workflow !== null && !loading}
        isSaving={isSaving}
        onActivate={() => {
          void handleActivate();
        }}
        onDeactivate={() => {
          void handleDeactivate();
        }}
        onRunRequest={() => setRunDialogOpen(true)}
        statusAction={statusAction}
      />

      {hasBanner ? (
        <div className="shrink-0 space-y-2 border-b border-slate-800 bg-slate-950 px-4 py-3 sm:px-6">
          {loadError !== null ? (
            <Alert tone="error">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <p>{loadError}</p>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => setReloadKey((value) => value + 1)}
                >
                  Retry
                </Button>
              </div>
            </Alert>
          ) : null}

          {editorError !== null ? (
            <Alert tone="error">
              <p className="font-medium">{editorError.message}</p>
              {editorError.details.length > 0 ? (
                <ul className="mt-1.5 list-disc space-y-1 pl-5 text-xs">
                  {editorError.details.map((detail) => (
                    <li key={detail}>{detail}</li>
                  ))}
                </ul>
              ) : null}
            </Alert>
          ) : null}

          {notice !== null ? (
            <Alert tone="success">
              <p>{notice}</p>
            </Alert>
          ) : null}
        </div>
      ) : null}

      <main className="flex min-h-0 flex-1 flex-col overflow-y-auto lg:flex-row lg:overflow-hidden">
        <NodePalette />

        <section
          aria-label="Workflow canvas area"
          className="relative flex min-h-[420px] min-w-0 flex-1 lg:min-h-0"
        >
          <EditorCanvas />

          {loading ? (
            <div
              role="status"
              className="absolute inset-0 z-20 flex items-center justify-center bg-slate-950/70 p-6"
            >
              <p className="rounded-xl border border-slate-700 bg-slate-900/95 px-4 py-3 text-sm font-medium text-slate-200 shadow-xl">
                Loading workflow...
              </p>
            </div>
          ) : null}
        </section>

        <ConfigurationPanel />
      </main>

      {unsavedDialogOpen ? (
        <UnsavedChangesDialog
          onStay={() => setUnsavedDialogOpen(false)}
          onDiscard={handleDiscardChanges}
        />
      ) : null}

      {runDialogOpen && workflow !== null ? (
        <RunWorkflowDialog
          isDirty={isDirty}
          onClose={() => setRunDialogOpen(false)}
          onRun={async (payload) => runWorkflow(workflow.id, payload)}
        />
      ) : null}
    </div>
  );
}
