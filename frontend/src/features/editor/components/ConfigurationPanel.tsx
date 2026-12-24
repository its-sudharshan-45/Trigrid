import { TextField } from '../../../components/ui/TextField';
import { useEditorStore } from '../../../stores/editorStore';
import { findPaletteItem } from '../constants/nodePalette';
import type { WorkflowNodeType } from '../constants/nodePalette';
import { NodeConfigForm } from './config/NodeConfigForm';
import { NodeTypeIcon } from './nodes/NodeTypeIcon';

type NodeCategory = 'trigger' | 'condition' | 'action';

const CATEGORY_ICON_STYLES: Record<NodeCategory, string> = {
  trigger: 'border-cyan-500/30 bg-cyan-500/10 text-cyan-300',
  condition: 'border-amber-500/30 bg-amber-500/10 text-amber-300',
  action: 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300',
};

function getNodeCategory(type: WorkflowNodeType): NodeCategory {
  if (type.startsWith('TRIGGER_')) {
    return 'trigger';
  }
  if (type === 'CONDITION') {
    return 'condition';
  }
  return 'action';
}

export function ConfigurationPanel() {
  const selectedNode = useEditorStore(
    (state) => state.nodes.find((node) => node.id === state.selectedNodeId) ?? null,
  );
  const updateNodeLabel = useEditorStore((state) => state.updateNodeLabel);

  const typeLabel =
    selectedNode === null
      ? null
      : findPaletteItem(selectedNode.data.nodeType)?.label ?? 'Node';

  return (
    <aside
      aria-label="Node configuration"
      className="shrink-0 border-t border-slate-800 bg-slate-900/50 p-4 lg:w-96 lg:overflow-y-auto lg:border-l lg:border-t-0"
    >
      <div>
        <p className="text-[11px] font-semibold uppercase tracking-[0.2em] text-slate-500">
          Inspector
        </p>
        <h2 className="mt-1 text-sm font-semibold text-white">Configuration</h2>
      </div>

      {selectedNode === null ? (
        <div className="mt-4 rounded-xl border border-dashed border-slate-700 bg-slate-950/50 p-4">
          <p className="text-sm font-medium text-slate-200">Select a node to configure it.</p>
          <p className="mt-1.5 text-xs leading-relaxed text-slate-400">
            Choose a node on the canvas to edit its label and settings.
          </p>
        </div>
      ) : (
        <div className="mt-4 space-y-4">
          <div className="rounded-xl border border-slate-800 bg-slate-950/60 p-3.5">
            <div className="flex items-center gap-2.5">
              <span
                aria-hidden="true"
                className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border ${
                  CATEGORY_ICON_STYLES[getNodeCategory(selectedNode.data.nodeType)]
                }`}
              >
                <NodeTypeIcon type={selectedNode.data.nodeType} className="h-4 w-4" />
              </span>
              <div className="min-w-0">
                <p className="truncate text-xs font-semibold text-slate-200">{typeLabel}</p>
                <p className="truncate font-mono text-[11px] text-slate-500">
                  {selectedNode.id}
                </p>
              </div>
            </div>

            <div className="mt-3">
              <TextField
                label="Label"
                value={selectedNode.data.label}
                onChange={(event) => updateNodeLabel(selectedNode.id, event.target.value)}
                placeholder="Node label"
              />
            </div>
          </div>

          <NodeConfigForm key={selectedNode.id} node={selectedNode} />
        </div>
      )}
    </aside>
  );
}
