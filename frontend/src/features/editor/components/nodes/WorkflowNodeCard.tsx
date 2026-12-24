import { Handle, Position } from '@xyflow/react';
import type { WorkflowNodeType } from '../../constants/nodePalette';
import type { NodeValidationError } from '../../types/nodeValidation';
import { NodeTypeIcon } from './NodeTypeIcon';

type NodeAccent = 'trigger' | 'condition' | 'action';

const ACCENT_STYLES: Record<
  NodeAccent,
  {
    idleFrame: string;
    selectedFrame: string;
    icon: string;
    caption: string;
    handle: string;
  }
> = {
  trigger: {
    idleFrame: 'border-cyan-500/30 hover:border-cyan-400/60',
    selectedFrame: 'border-cyan-400/80 ring-2 ring-cyan-400/30',
    icon: 'border-cyan-500/30 bg-cyan-500/10 text-cyan-300',
    caption: 'text-cyan-300',
    handle: '!border-slate-950 !bg-cyan-400',
  },
  condition: {
    idleFrame: 'border-amber-500/30 hover:border-amber-400/60',
    selectedFrame: 'border-amber-400/80 ring-2 ring-amber-400/30',
    icon: 'border-amber-500/30 bg-amber-500/10 text-amber-300',
    caption: 'text-amber-300',
    handle: '!border-slate-950 !bg-amber-400',
  },
  action: {
    idleFrame: 'border-emerald-500/30 hover:border-emerald-400/60',
    selectedFrame: 'border-emerald-400/80 ring-2 ring-emerald-400/30',
    icon: 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300',
    caption: 'text-emerald-300',
    handle: '!border-slate-950 !bg-emerald-400',
  },
};

type BranchHandle = {
  id: string;
  label: string;
};

type WorkflowNodeCardProps = {
  nodeType: WorkflowNodeType;
  label: string;
  categoryLabel: string;
  accent: NodeAccent;
  selected: boolean;
  hasTargetHandle: boolean;
  hasSourceHandle: boolean;
  branchHandles?: readonly BranchHandle[];
  errors?: readonly NodeValidationError[];
};

const ERROR_FRAME = 'border-rose-500/80 ring-2 ring-rose-500/30';

export function WorkflowNodeCard({
  nodeType,
  label,
  categoryLabel,
  accent,
  selected,
  hasTargetHandle,
  hasSourceHandle,
  branchHandles = [],
  errors = [],
}: WorkflowNodeCardProps) {
  const styles = ACCENT_STYLES[accent];
  const hasBranchHandles = branchHandles.length > 0;
  const hasErrors = errors.length > 0;

  return (
    <div
      data-node-type={nodeType}
      data-has-errors={hasErrors ? 'true' : undefined}
      className={[
        'group relative w-60 rounded-xl border bg-slate-900/95 px-3.5 py-3 text-left shadow-xl shadow-slate-950/50 backdrop-blur transition',
        hasErrors ? ERROR_FRAME : selected ? styles.selectedFrame : styles.idleFrame,
      ].join(' ')}
    >
      {hasTargetHandle ? (
        <Handle
          type="target"
          position={Position.Left}
          className={`!h-3 !w-3 !border-2 ${styles.handle}`}
        />
      ) : null}

      <div className="flex items-center gap-3">
        <span
          aria-hidden="true"
          className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border ${styles.icon}`}
        >
          <NodeTypeIcon type={nodeType} className="h-5 w-5" />
        </span>
        <div className="min-w-0 flex-1">
          <p className="truncate text-sm font-semibold text-white" title={label}>
            {label}
          </p>
          <p
            className={`mt-0.5 text-[10px] font-semibold uppercase tracking-[0.16em] ${styles.caption}`}
          >
            {categoryLabel}
          </p>
        </div>
      </div>

      {hasBranchHandles ? (
        <div className="-mx-3.5 mt-3 border-t border-slate-800/80 pt-2">
          {branchHandles.map((branch) => (
            <div
              key={branch.id}
              className="relative flex h-5 items-center justify-end pr-3"
            >
              <span className="pointer-events-none text-[10px] font-semibold tracking-wide text-amber-200">
                {branch.label}
              </span>
              <Handle
                type="source"
                id={branch.id}
                position={Position.Right}
                className={`!h-3 !w-3 !border-2 ${styles.handle}`}
              />
            </div>
          ))}
        </div>
      ) : hasSourceHandle ? (
        <Handle
          type="source"
          position={Position.Right}
          className={`!h-3 !w-3 !border-2 ${styles.handle}`}
        />
      ) : null}

      {hasErrors ? (
        <div
          role="alert"
          className="mt-2.5 rounded-lg border border-rose-500/40 bg-rose-500/10 px-2.5 py-2"
        >
          <p className="text-[10px] font-semibold uppercase tracking-[0.14em] text-rose-300">
            Validation error
          </p>
          <ul className="mt-1 space-y-1">
            {errors.map((error, index) => (
              <li
                key={`${error.code ?? 'ERROR'}-${index}`}
                title={error.code ?? undefined}
                className="text-[11px] leading-snug text-rose-100"
              >
                {error.message}
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </div>
  );
}
