import type { DragEvent } from 'react';
import { useEditorStore } from '../../../stores/editorStore';
import { NODE_DRAG_MIME, NODE_PALETTE_SECTIONS } from '../constants/nodePalette';
import type { NodePaletteSectionId, WorkflowNodeType } from '../constants/nodePalette';
import { hasTriggerNode } from '../utils/connectionRules';
import { NodeTypeIcon } from './nodes/NodeTypeIcon';

const SECTION_ICON_CLASSES: Record<NodePaletteSectionId, string> = {
  triggers: 'border-cyan-500/30 bg-cyan-500/10 text-cyan-300',
  conditions: 'border-amber-500/30 bg-amber-500/10 text-amber-300',
  actions: 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300',
  applications: 'border-sky-500/30 bg-sky-500/10 text-sky-300',
  advanced: 'border-violet-500/30 bg-violet-500/10 text-violet-300',
};

export function NodePalette() {
  const triggerExists = useEditorStore((state) => hasTriggerNode(state.nodes));
  const nodeCount = useEditorStore((state) => state.nodes.length);
  const addNode = useEditorStore((state) => state.addNode);

  function handleDragStart(event: DragEvent<HTMLButtonElement>, nodeType: WorkflowNodeType) {
    event.dataTransfer.setData(NODE_DRAG_MIME, nodeType);
    event.dataTransfer.effectAllowed = 'copy';
  }

  // Keyboard/switch activation adds the node at a cascading default position;
  // drag-and-drop remains the pointer path. Without this, non-drag users
  // could not add nodes at all (the items were unfocusable divs).
  function handleActivate(item: { type: WorkflowNodeType; label: string }, disabled: boolean) {
    if (disabled) {
      return;
    }
    addNode({
      type: item.type,
      label: item.label,
      position: {
        x: 80 + (nodeCount % 4) * 240,
        y: 80 + Math.floor(nodeCount / 4) * 160,
      },
    });
  }

  return (
    <aside
      aria-label="Node palette"
      className="shrink-0 border-b border-slate-800 bg-slate-900/50 p-4 lg:flex lg:w-64 lg:flex-col lg:overflow-y-auto lg:border-b-0 lg:border-r"
    >
      <div>
        <p className="text-[11px] font-semibold uppercase tracking-[0.2em] text-slate-500">
          Builder
        </p>
        <h2 className="mt-1 text-sm font-semibold text-white">Node palette</h2>
        <p className="mt-1.5 text-xs leading-relaxed text-slate-400">
          Drag a block onto the canvas to add it.
        </p>
      </div>

      <div className="mt-4 space-y-5">
        {NODE_PALETTE_SECTIONS.map((section) => {
          const headingId = `node-palette-${section.id}`;
          const iconClasses = SECTION_ICON_CLASSES[section.id];
          const triggersDisabled = section.id === 'triggers' && triggerExists;

          return (
            <section key={section.id} aria-labelledby={headingId}>
              <h3
                id={headingId}
                className="text-[11px] font-semibold uppercase tracking-[0.18em] text-slate-500"
              >
                {section.label}
              </h3>
              {triggersDisabled ? (
                <p className="mt-1 text-[11px] leading-snug text-slate-500">
                  Only one trigger per workflow. Remove the current trigger to add another.
                </p>
              ) : null}
              <ul className="mt-2 grid gap-2 sm:grid-cols-2 lg:grid-cols-1">
                {section.items.map((item) => (
                  <li key={item.type}>
                    <button
                      type="button"
                      draggable={!triggersDisabled}
                      onDragStart={
                        triggersDisabled
                          ? undefined
                          : (event) => handleDragStart(event, item.type)
                      }
                      onClick={() => handleActivate(item, triggersDisabled)}
                      aria-disabled={triggersDisabled || undefined}
                      data-testid={`palette-item-${item.type}`}
                      title={
                        triggersDisabled
                          ? 'Only one trigger is allowed per workflow'
                          : 'Drag onto the canvas, or press Enter to add'
                      }
                      className={[
                        'group flex w-full items-start gap-2.5 rounded-xl border px-3 py-2.5 text-left transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cyan-400',
                        triggersDisabled
                          ? 'cursor-not-allowed border-slate-800/80 bg-slate-950/30 opacity-50'
                          : 'cursor-grab border-slate-700/80 bg-slate-950/60 hover:border-cyan-500/50 hover:bg-slate-900 active:cursor-grabbing',
                      ].join(' ')}
                    >
                      <span
                        aria-hidden="true"
                        className={`mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border ${iconClasses}`}
                      >
                        <NodeTypeIcon type={item.type} className="h-3.5 w-3.5" />
                      </span>
                      <div className="min-w-0 flex-1">
                        <p className="text-xs font-semibold text-slate-100">{item.label}</p>
                        <p className="mt-0.5 text-[11px] leading-snug text-slate-400">
                          {item.description}
                        </p>
                      </div>
                      <svg
                        viewBox="0 0 16 16"
                        fill="currentColor"
                        aria-hidden="true"
                        className="mt-0.5 h-4 w-4 shrink-0 text-slate-600 transition group-hover:text-slate-400"
                      >
                        <circle cx="5" cy="3" r="1.25" />
                        <circle cx="11" cy="3" r="1.25" />
                        <circle cx="5" cy="8" r="1.25" />
                        <circle cx="11" cy="8" r="1.25" />
                        <circle cx="5" cy="13" r="1.25" />
                        <circle cx="11" cy="13" r="1.25" />
                      </svg>
                    </button>
                  </li>
                ))}
              </ul>
            </section>
          );
        })}
      </div>
    </aside>
  );
}
