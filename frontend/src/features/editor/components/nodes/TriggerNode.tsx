import type { NodeProps } from '@xyflow/react';
import { useEditorStore } from '../../../../stores/editorStore';
import type { EditorNode } from '../../types/editorNode';
import { WorkflowNodeCard } from './WorkflowNodeCard';

export function TriggerNode({ id, data, selected }: NodeProps<EditorNode>) {
  const errors = useEditorStore((state) => state.nodeErrors[id]);
  return (
    <WorkflowNodeCard
      nodeType={data.nodeType}
      label={data.label}
      categoryLabel="Trigger"
      accent="trigger"
      selected={selected}
      hasTargetHandle={false}
      hasSourceHandle
      errors={errors}
    />
  );
}
