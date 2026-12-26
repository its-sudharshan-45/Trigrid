import type { NodeProps } from '@xyflow/react';
import { useEditorStore } from '../../../../stores/editorStore';
import type { EditorNode } from '../../types/editorNode';
import { WorkflowNodeCard } from './WorkflowNodeCard';

const LOOP_HANDLES = [
  { id: 'body', label: 'body' },
  { id: 'done', label: 'done' },
] as const;

export function LoopNode({ id, data, selected }: NodeProps<EditorNode>) {
  const errors = useEditorStore((state) => state.nodeErrors[id]);
  return (
    <WorkflowNodeCard
      nodeType={data.nodeType}
      label={data.label}
      categoryLabel="Loop"
      accent="condition"
      selected={selected}
      hasTargetHandle
      hasSourceHandle={false}
      branchHandles={LOOP_HANDLES}
      errors={errors}
    />
  );
}
