import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextAreaField } from '../../../components/ui/TextAreaField';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import type { WorkflowDefinition } from '../../../types/workflow';
import { findPaletteItem } from '../../editor/constants/nodePalette';
import {
  approveGeneratedWorkflow,
  generateWorkflow,
  getAiStatus,
  suggestConnections,
  validateWorkflowWithAi,
} from '../api/aiApi';
import type {
  AiGeneratedWorkflow,
  AiSuggestConnectionsResult,
  AiValidationReport,
} from '../api/aiApi';

const EXAMPLE_PROMPT =
  'Whenever a customer registers, send a welcome email, wait 24 hours, ' +
  'check whether the profile is complete, and notify the sales team in Slack if it is incomplete.';

export function AiWorkflowPage() {
  const navigate = useNavigate();
  const [configured, setConfigured] = useState<boolean | null>(null);
  const [prompt, setPrompt] = useState('');
  const [generating, setGenerating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [draft, setDraft] = useState<AiGeneratedWorkflow | null>(null);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [validation, setValidation] = useState<AiValidationReport | null>(null);
  const [suggestions, setSuggestions] = useState<AiSuggestConnectionsResult | null>(null);
  const [suggesting, setSuggesting] = useState(false);
  const [validating, setValidating] = useState(false);
  const [approving, setApproving] = useState(false);
  const [confirmApprove, setConfirmApprove] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    getAiStatus()
      .then((status) => {
        if (active) setConfigured(status.configured);
      })
      .catch(() => {
        if (active) setConfigured(false);
      });
    return () => {
      active = false;
    };
  }, []);

  async function handleGenerate(existing?: WorkflowDefinition) {
    if (generating || prompt.trim() === '') return;
    setGenerating(true);
    setError(null);
    setNotice(null);
    setConfirmApprove(false);
    setSuggestions(null);
    try {
      const generated = await generateWorkflow(
        prompt.trim(),
        existing,
      );
      setDraft(generated);
      setName(generated.name);
      setDescription(generated.description ?? '');
      setValidation(generated.validation ?? null);
      setNotice('Draft generated. Nothing has been saved, activated, or executed — review it below, then explicitly approve to save it as an inactive draft.');
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setGenerating(false);
    }
  }

  async function handleRevalidate() {
    if (draft === null || validating) return;
    setValidating(true);
    setError(null);
    try {
      setValidation(await validateWorkflowWithAi(draft.definition));
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setValidating(false);
    }
  }

  async function handleSuggest() {
    if (draft === null || suggesting) return;
    setSuggesting(true);
    setError(null);
    try {
      setSuggestions(await suggestConnections(draft.definition));
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setSuggesting(false);
    }
  }

  function handleApplySuggestions() {
    if (draft === null || suggestions === null) return;
    const existingKeys = new Set(
      draft.definition.edges.map((edge) => `${edge.source}->${edge.target}:${edge.sourceHandle ?? ''}`),
    );
    const additions = suggestions.suggestions
      .filter((edge) => !existingKeys.has(`${edge.source}->${edge.target}:${edge.sourceHandle ?? ''}`))
      .map((edge, index) => ({
        id: `ai_edge_${draft.definition.edges.length + index + 1}`,
        source: edge.source,
        target: edge.target,
        ...(edge.sourceHandle === 'true' || edge.sourceHandle === 'false' ||
        edge.sourceHandle === 'body' || edge.sourceHandle === 'done'
          ? { sourceHandle: edge.sourceHandle as 'true' | 'false' | 'body' | 'done' }
          : {}),
      }));
    if (additions.length === 0) {
      setNotice('No new connections to apply.');
      return;
    }
    const definition: WorkflowDefinition = {
      ...draft.definition,
      edges: [...draft.definition.edges, ...additions],
    };
    setDraft({ ...draft, definition });
    setSuggestions(null);
    setNotice(`${additions.length} suggested connection(s) applied locally. Re-validate before approving.`);
    void validateWorkflowWithAi(definition)
      .then(setValidation)
      .catch(() => undefined);
  }

  async function handleApprove() {
    if (draft === null || approving || name.trim() === '') return;
    setApproving(true);
    setError(null);
    try {
      const created = await approveGeneratedWorkflow({
        name: name.trim(),
        ...(description.trim() !== '' ? { description: description.trim() } : {}),
        definition: draft.definition,
      });
      navigate(`/workflows/${created.id}/editor`, { state: { workflowName: created.name } });
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setApproving(false);
      setConfirmApprove(false);
    }
  }

  const isConfigured = configured === true;

  return (
    <div className="space-y-6">
      <header>
        <p className="text-xs font-semibold uppercase tracking-[0.2em] text-cyan-400">Automation</p>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight text-white sm:text-3xl">
          AI workflow builder
        </h1>
        <p className="mt-2 max-w-3xl text-sm text-slate-400">
          Describe what you want in plain language. Trigrid generates a draft using only supported
          nodes and your own integrations — you review, adjust, and explicitly approve before
          anything is saved. Generated workflows are never activated or executed automatically.
        </p>
      </header>

      {configured === false ? (
        <Alert tone="error">
          The AI provider is not configured on this server (set{' '}
          <code className="font-mono">TRIGRID_LLM_API_KEY</code> and{' '}
          <code className="font-mono">TRIGRID_LLM_MODEL</code>). Existing workflows are unaffected.
        </Alert>
      ) : null}
      {error !== null ? <Alert tone="error">{error}</Alert> : null}
      {notice !== null ? <Alert tone="success">{notice}</Alert> : null}

      <section className="space-y-4 rounded-2xl border border-slate-800 bg-slate-900/60 p-5">
        <TextAreaField
          label="Describe your workflow"
          name="ai-prompt"
          rows={4}
          maxLength={4000}
          placeholder={EXAMPLE_PROMPT}
          value={prompt}
          onChange={(event) => setPrompt(event.target.value)}
          hint="Be specific about the trigger, steps, conditions, and who should be notified."
        />
        <div className="flex flex-wrap items-center gap-3">
          <Button
            onClick={() => {
              void handleGenerate();
            }}
            disabled={!isConfigured || generating || prompt.trim() === ''}
          >
            {generating ? 'Generating workflow…' : draft === null ? 'Generate workflow draft' : 'Regenerate draft'}
          </Button>
          <Button
            variant="secondary"
            onClick={() => setPrompt(EXAMPLE_PROMPT)}
            disabled={generating}
          >
            Use example
          </Button>
          {generating ? (
            <p role="status" className="text-sm text-slate-400">
              Building your draft from supported Trigrid nodes…
            </p>
          ) : null}
        </div>
      </section>

      {draft !== null ? (
        <section className="space-y-5 rounded-2xl border border-slate-800 bg-slate-900/60 p-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <h2 className="text-lg font-semibold text-white">Generated draft — not saved yet</h2>
            <div className="flex flex-wrap gap-2">
              <Button variant="secondary" size="sm" onClick={() => void handleRevalidate()} disabled={validating}>
                {validating ? 'Validating…' : 'Re-validate'}
              </Button>
              <Button variant="secondary" size="sm" onClick={() => void handleSuggest()} disabled={suggesting || !isConfigured}>
                {suggesting ? 'Thinking…' : 'Suggest connections'}
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => {
                  void handleGenerate(draft.definition);
                }}
                disabled={generating || !isConfigured}
              >
                Regenerate with edits
              </Button>
            </div>
          </div>

          <div className="grid gap-4 md:grid-cols-2">
            <TextField
              label="Workflow name"
              name="ai-workflow-name"
              type="text"
              value={name}
              maxLength={150}
              onChange={(event) => setName(event.target.value)}
            />
            <TextField
              label="Description"
              name="ai-workflow-description"
              type="text"
              value={description}
              maxLength={1000}
              onChange={(event) => setDescription(event.target.value)}
            />
          </div>

          {draft.droppedNodes.length > 0 ? (
            <Alert tone="error">
              <p className="font-medium">Removed unsupported nodes (not supported by Trigrid):</p>
              <ul className="mt-1 list-disc pl-5 text-xs">
                {draft.droppedNodes.map((node) => (
                  <li key={node}>{node}</li>
                ))}
              </ul>
            </Alert>
          ) : null}

          {draft.unsupportedRequirements.length > 0 ? (
            <Alert tone="info">
              <p className="font-medium">Unsupported requirements:</p>
              <ul className="mt-1 list-disc pl-5 text-xs">
                {draft.unsupportedRequirements.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
            </Alert>
          ) : null}

          {draft.assumptions.length > 0 ? (
            <p className="text-xs text-slate-400">
              Assumptions: {draft.assumptions.join(' · ')}
            </p>
          ) : null}

          <div>
            <h3 className="text-sm font-semibold text-white">
              Nodes ({draft.definition.nodes.length}) · Connections ({draft.definition.edges.length})
            </h3>
            <ol className="mt-3 space-y-2">
              {draft.definition.nodes.map((node) => (
                <li
                  key={node.id}
                  className="flex flex-wrap items-center gap-2 rounded-lg border border-slate-800 bg-slate-950 px-3 py-2 text-sm"
                >
                  <span className="font-medium text-white">{node.data.label}</span>
                  <span className="font-mono text-xs text-slate-500">{node.id}</span>
                  <span className="rounded-full border border-cyan-500/40 bg-cyan-500/10 px-2 py-0.5 text-xs font-semibold text-cyan-300">
                    {findPaletteItem(node.type)?.label ?? node.type}
                  </span>
                </li>
              ))}
            </ol>
            {draft.definition.edges.length > 0 ? (
              <ul className="mt-2 space-y-1 text-xs text-slate-400">
                {draft.definition.edges.map((edge) => (
                  <li key={edge.id} className="font-mono">
                    {edge.source}
                    {edge.sourceHandle ? ` [${edge.sourceHandle}]` : ''} → {edge.target}
                  </li>
                ))}
              </ul>
            ) : null}
          </div>

          {draft.missingCredentials.length > 0 ? (
            <Alert tone="error">
              <p className="font-medium">Missing credentials — configure these before activating:</p>
              <ul className="mt-1 list-disc space-y-1 pl-5 text-xs">
                {draft.missingCredentials.map((missing, index) => (
                  <li key={`${missing.nodeId ?? 'node'}-${index}`}>
                    {missing.nodeId ? <code className="font-mono">{missing.nodeId}</code> : null} {missing.message}
                  </li>
                ))}
              </ul>
              <p className="mt-2">
                <Link to="/integrations" className="font-medium text-cyan-300 underline-offset-4 hover:underline">
                  Open Integrations to connect accounts →
                </Link>
              </p>
            </Alert>
          ) : null}

          {validation !== null ? (
            validation.errors.length === 0 ? (
              <Alert tone="success">Backend validation passed for this draft.</Alert>
            ) : (
              <Alert tone="error">
                <p className="font-medium">Validation issues to fix (backend is the final authority):</p>
                <ul className="mt-1 list-disc space-y-1 pl-5 text-xs">
                  {validation.errors.map((issue, index) => (
                    <li key={`${issue.code}-${index}`}>
                      {issue.nodeId ? <code className="font-mono">{issue.nodeId}</code> : null}{' '}
                      <span className="font-semibold">{issue.code}</span>: {issue.message}
                      {issue.suggestion ? <span className="text-slate-300"> — {issue.suggestion}</span> : null}
                    </li>
                  ))}
                </ul>
              </Alert>
            )
          ) : null}

          {draft.nodeSuggestions.length > 0 || (validation?.nodeSuggestions?.length ?? 0) > 0 ? (
            <div>
              <h3 className="text-sm font-semibold text-white">Node configuration suggestions</h3>
              <ul className="mt-2 space-y-1 text-sm text-slate-300">
                {[...draft.nodeSuggestions, ...(validation?.nodeSuggestions ?? [])].map((suggestion, index) => (
                  <li key={`${suggestion.nodeId}-${index}`}>
                    <code className="font-mono text-xs text-cyan-300">{suggestion.nodeId}</code> — {suggestion.message}
                  </li>
                ))}
              </ul>
            </div>
          ) : null}

          {suggestions !== null ? (
            <div className="space-y-3">
              <h3 className="text-sm font-semibold text-white">Suggested connections</h3>
              {suggestions.suggestions.length === 0 ? (
                <p className="text-sm text-slate-400">No valid new connections were suggested.</p>
              ) : (
                <ul className="space-y-1 text-sm text-slate-300">
                  {suggestions.suggestions.map((edge, index) => (
                    <li key={`${edge.source}-${edge.target}-${index}`} className="font-mono text-xs">
                      {edge.source} → {edge.target}
                      {edge.sourceHandle ? ` [${edge.sourceHandle}]` : ''}
                      {edge.reason ? <span className="font-sans text-slate-400"> — {edge.reason}</span> : null}
                    </li>
                  ))}
                </ul>
              )}
              {suggestions.rejected.length > 0 ? (
                <div>
                  <p className="text-xs font-medium text-slate-400">Rejected by deterministic rules:</p>
                  <ul className="mt-1 list-disc space-y-1 pl-5 text-xs text-rose-300">
                    {suggestions.rejected.map((edge, index) => (
                      <li key={index}>
                        {edge.source ?? '?'} → {edge.target ?? '?'}: {edge.reason}
                      </li>
                    ))}
                  </ul>
                </div>
              ) : null}
              {suggestions.notes.length > 0 ? (
                <ul className="list-disc pl-5 text-xs text-slate-400">
                  {suggestions.notes.map((note) => (
                    <li key={note}>{note}</li>
                  ))}
                </ul>
              ) : null}
              {suggestions.suggestions.length > 0 ? (
                <Button variant="secondary" size="sm" onClick={handleApplySuggestions}>
                  Apply accepted suggestions locally
                </Button>
              ) : null}
            </div>
          ) : null}

          <div className="border-t border-slate-800 pt-4">
            {!confirmApprove ? (
              <div className="flex flex-wrap items-center gap-3">
                <Button onClick={() => setConfirmApprove(true)} disabled={name.trim() === '' || approving}>
                  Approve and save as draft…
                </Button>
                <p className="text-xs text-slate-400">
                  Saving creates an inactive workflow you can edit in the visual editor. It is not
                  activated or executed.
                </p>
              </div>
            ) : (
              <Alert tone="info">
                <p>
                  Approve “<span className="font-semibold">{name.trim()}</span>” as a new inactive
                  draft workflow? You will land in the editor to finish configuring nodes and
                  credentials, then activate it yourself when ready.
                </p>
                <div className="mt-3 flex gap-2">
                  <Button size="sm" onClick={() => void handleApprove()} disabled={approving}>
                    {approving ? 'Saving…' : 'Confirm — save draft'}
                  </Button>
                  <Button variant="secondary" size="sm" onClick={() => setConfirmApprove(false)} disabled={approving}>
                    Cancel
                  </Button>
                </div>
              </Alert>
            )}
          </div>
        </section>
      ) : null}
    </div>
  );
}
