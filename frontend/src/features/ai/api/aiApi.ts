import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';
import type { WorkflowDefinition } from '../../../types/workflow';
import {
  createDefaultWorkflowSettings,
} from '../../editor/constants/workflowDefaults';
import { createDefaultNodeConfig } from '../../editor/constants/nodeConfigDefaults';
import { NODE_PALETTE_SECTIONS } from '../../editor/constants/nodePalette';
import type { WorkflowNodeType } from '../../editor/constants/nodePalette';
import {
  workflowDefinitionSchema,
  workflowNodeSchema,
} from '../../editor/serialization/workflowDefinitionSchema';

/** Phase 9: AI workflow builder API. Generation returns a draft only; approve saves an inactive draft. */

const SUPPORTED_TYPES = new Set<string>(
  NODE_PALETTE_SECTIONS.flatMap((section) => section.items.map((item) => item.type)),
);

const aiValidationErrorSchema = z.object({
  nodeId: z.string().optional(),
  code: z.string(),
  message: z.string(),
  suggestion: z.string().optional(),
});

const nodeSuggestionSchema = z.object({
  nodeId: z.string(),
  message: z.string(),
});

const validationReportSchema = z.object({
  valid: z.boolean(),
  errors: z.array(aiValidationErrorSchema),
  nodeSuggestions: z.array(nodeSuggestionSchema).optional(),
  aiConfigured: z.boolean().optional(),
});

const missingCredentialSchema = z.object({
  nodeId: z.string().optional(),
  kind: z.string(),
  message: z.string(),
});

const generateResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    name: z.string(),
    description: z.string().optional(),
    definition: z.unknown(),
    validation: validationReportSchema.optional(),
    missingCredentials: z.array(missingCredentialSchema).optional(),
    unsupportedRequirements: z.array(z.string()).optional(),
    assumptions: z.array(z.string()).optional(),
    nodeSuggestions: z.array(nodeSuggestionSchema).optional(),
  }),
});

const validationResponseSchema = z.object({
  success: z.literal(true),
  data: validationReportSchema,
});

const suggestResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    suggestions: z.array(z.object({
      source: z.string(),
      target: z.string(),
      sourceHandle: z.string().optional(),
      reason: z.string().optional(),
    })),
    rejected: z.array(z.object({
      source: z.string().optional(),
      target: z.string().optional(),
      sourceHandle: z.string().optional(),
      reason: z.string(),
    })).optional(),
    notes: z.array(z.string()).optional(),
  }),
});

const debugResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    executionId: z.string(),
    status: z.string().optional(),
    failedNodeId: z.string().optional(),
    summary: z.string().optional(),
    confirmedCauses: z.array(z.string()).optional(),
    possibleCauses: z.array(z.string()).optional(),
    suggestedActions: z.array(z.string()).optional(),
    retryAdvice: z.string().optional(),
  }),
});

const statusResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    configured: z.boolean(),
    model: z.string().optional(),
  }),
});

const approveResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    id: z.string(),
    name: z.string(),
    status: z.string(),
    latestVersion: z.number(),
  }).passthrough(),
});

export type AiValidationError = z.infer<typeof aiValidationErrorSchema>;
export type AiNodeSuggestion = z.infer<typeof nodeSuggestionSchema>;
export type AiValidationReport = z.infer<typeof validationReportSchema>;
export type AiMissingCredential = z.infer<typeof missingCredentialSchema>;
export type SuggestedConnection = z.infer<typeof suggestResponseSchema>['data']['suggestions'][number];
export type RejectedConnection = NonNullable<z.infer<typeof suggestResponseSchema>['data']['rejected']>[number];
export type AiDebugExplanation = z.infer<typeof debugResponseSchema>['data'];

export type AiGeneratedWorkflow = {
  name: string;
  description?: string;
  definition: WorkflowDefinition;
  droppedNodes: string[];
  validation?: AiValidationReport;
  missingCredentials: AiMissingCredential[];
  unsupportedRequirements: string[];
  assumptions: string[];
  nodeSuggestions: AiNodeSuggestion[];
};

export type AiSuggestConnectionsResult = {
  suggestions: SuggestedConnection[];
  rejected: RejectedConnection[];
  notes: string[];
};

function asRecord(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

/**
 * Tolerantly normalizes a backend-sanitized AI draft into the typed editor
 * definition: unsupported/malformed nodes are dropped (reported in
 * `droppedNodes`), missing config fields are filled from editor defaults,
 * and edges pointing at dropped nodes are removed. The backend validator
 * remains authoritative — this only makes the draft renderable/editable.
 */
export function normalizeAiDefinition(raw: unknown): { definition: WorkflowDefinition; droppedNodes: string[] } {
  const root = asRecord(raw) ?? {};
  const droppedNodes: string[] = [];
  const rawNodes = Array.isArray(root.nodes) ? root.nodes : [];
  const keptNodes: unknown[] = [];
  const keptIds = new Set<string>();

  rawNodes.forEach((rawNode, index) => {
    const node = asRecord(rawNode);
    const type = typeof node?.type === 'string' ? node.type : '';
    const id = typeof node?.id === 'string' && node.id !== '' ? node.id : `node_${index + 1}`;
    if (node === null || !SUPPORTED_TYPES.has(type) || keptIds.has(id)) {
      droppedNodes.push(type !== '' ? `${type} (${id})` : id);
      return;
    }
    const data = asRecord(node.data) ?? {};
    const rawConfig = asRecord(data.config) ?? {};
    const defaults = createDefaultNodeConfig(type as WorkflowNodeType) as Record<string, unknown>;
    const candidate = {
      id,
      type,
      position: asRecord(node.position) ?? { x: 80 + keptIds.size * 280, y: 80 },
      data: {
        label: typeof data.label === 'string' && data.label !== '' ? data.label : type,
        config: { ...defaults, ...rawConfig },
        ...(asRecord(data.retry) ? { retry: data.retry } : {}),
      },
    };
    const parsed = workflowNodeSchema.safeParse(candidate);
    if (!parsed.success) {
      droppedNodes.push(`${type} (${id})`);
      return;
    }
    keptIds.add(id);
    keptNodes.push(parsed.data);
  });

  const rawEdges = Array.isArray(root.edges) ? root.edges : [];
  const keptEdges = rawEdges.flatMap((rawEdge, index) => {
    const edge = asRecord(rawEdge);
    if (edge === null) return [];
    const source = typeof edge.source === 'string' ? edge.source : '';
    const target = typeof edge.target === 'string' ? edge.target : '';
    if (!keptIds.has(source) || !keptIds.has(target) || source === target) return [];
    const handle = typeof edge.sourceHandle === 'string' ? edge.sourceHandle : undefined;
    return [{
      id: typeof edge.id === 'string' && edge.id !== '' ? edge.id : `edge_${index + 1}`,
      source,
      target,
      ...(handle === 'true' || handle === 'false' || handle === 'body' || handle === 'done'
        ? { sourceHandle: handle as 'true' | 'false' | 'body' | 'done' }
        : {}),
    }];
  });

  const definition = workflowDefinitionSchema.parse({
    schemaVersion: 1,
    settings: asRecord(root.settings) ?? createDefaultWorkflowSettings(),
    nodes: keptNodes,
    edges: keptEdges,
  });
  return { definition, droppedNodes };
}

export async function getAiStatus(): Promise<{ configured: boolean; model?: string }> {
  const response = await apiClient.get<unknown>('/ai/status');
  return statusResponseSchema.parse(response.data).data;
}

export async function generateWorkflow(
  prompt: string,
  existingDefinition?: WorkflowDefinition,
): Promise<AiGeneratedWorkflow> {
  const response = await apiClient.post<unknown>('/ai/workflows/generate', {
    prompt,
    ...(existingDefinition !== undefined ? { existingDefinition } : {}),
  });
  const data = generateResponseSchema.parse(response.data).data;
  const { definition, droppedNodes } = normalizeAiDefinition(data.definition);
  return {
    name: data.name,
    ...(data.description !== undefined ? { description: data.description } : {}),
    definition,
    droppedNodes,
    ...(data.validation !== undefined ? { validation: data.validation } : {}),
    missingCredentials: data.missingCredentials ?? [],
    unsupportedRequirements: data.unsupportedRequirements ?? [],
    assumptions: data.assumptions ?? [],
    nodeSuggestions: data.nodeSuggestions ?? [],
  };
}

export async function validateWorkflowWithAi(definition: WorkflowDefinition): Promise<AiValidationReport> {
  const response = await apiClient.post<unknown>('/ai/workflows/validate', { definition });
  return validationResponseSchema.parse(response.data).data;
}

export async function suggestConnections(definition: WorkflowDefinition): Promise<AiSuggestConnectionsResult> {
  const response = await apiClient.post<unknown>('/ai/workflows/suggest-connections', { definition });
  const data = suggestResponseSchema.parse(response.data).data;
  return {
    suggestions: data.suggestions,
    rejected: data.rejected ?? [],
    notes: data.notes ?? [],
  };
}

/** Explicit approval: saves the reviewed draft as an inactive workflow (never activates or runs it). */
export async function approveGeneratedWorkflow(input: {
  name: string;
  description?: string;
  definition: WorkflowDefinition;
}): Promise<{ id: string; name: string; status: string; latestVersion: number }> {
  const response = await apiClient.post<unknown>('/ai/workflows/approve', input);
  return approveResponseSchema.parse(response.data).data;
}

export async function explainExecution(executionId: string): Promise<AiDebugExplanation> {
  const response = await apiClient.post<unknown>(
    `/ai/executions/${encodeURIComponent(executionId)}/explain`,
  );
  return debugResponseSchema.parse(response.data).data;
}
