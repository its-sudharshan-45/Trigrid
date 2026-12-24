import type { NodeProps } from '@xyflow/react';
import { useEditorStore } from '../../../../stores/editorStore';
import type { EditorNode } from '../../types/editorNode';
import { WorkflowNodeCard } from './WorkflowNodeCard';

const BRANCH_HANDLES = [
  { id: 'true', label: 'true' },
  { id: 'false', label: 'false' },
] as const;

export function ConditionNode({ id, data, selected }: NodeProps<EditorNode>) {
  const errors = useEditorStore((state) => state.nodeErrors[id]);
  return (
    <WorkflowNodeCard
      nodeType={data.nodeType}
      label={data.label}
      categoryLabel="Branch"
      accent="condition"
      selected={selected}
      hasTargetHandle
      hasSourceHandle={false}
      branchHandles={BRANCH_HANDLES}
      errors={errors}
    />
  );
}
