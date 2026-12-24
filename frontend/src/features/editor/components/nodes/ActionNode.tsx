import type { NodeProps } from '@xyflow/react';
import { useEditorStore } from '../../../../stores/editorStore';
import type { EditorNode } from '../../types/editorNode';
import { WorkflowNodeCard } from './WorkflowNodeCard';

export function ActionNode({ id, data, selected }: NodeProps<EditorNode>) {
  const errors = useEditorStore((state) => state.nodeErrors[id]);
  return (
    <WorkflowNodeCard
      nodeType={data.nodeType}
      label={data.label}
      categoryLabel="Action"
      accent="action"
      selected={selected}
      hasTargetHandle
      hasSourceHandle
      errors={errors}
    />
  );
}
