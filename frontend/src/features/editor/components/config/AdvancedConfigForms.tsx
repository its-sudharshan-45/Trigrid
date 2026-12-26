import { useEffect, useState } from 'react';
import { Button } from '../../../../components/ui/Button';
import { NumberField } from '../../../../components/ui/NumberField';
import { SelectField } from '../../../../components/ui/SelectField';
import { TextField } from '../../../../components/ui/TextField';
import { listWorkflows } from '../../../workflows/api/workflowApi';
import {
  FAILURE_POLICY_OPTIONS,
  TRANSFORM_OP_OPTIONS,
  optionValue,
} from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { ConfigSection } from './ConfigSection';

type ParallelConfig = NodeConfigFor<'CONTROL_PARALLEL'>;
type LoopConfig = NodeConfigFor<'CONTROL_LOOP'>;
type SetVariableConfig = NodeConfigFor<'ACTION_SET_VARIABLE'>;
type TransformConfig = NodeConfigFor<'ACTION_TRANSFORM'>;
type SubWorkflowConfig = NodeConfigFor<'ACTION_SUB_WORKFLOW'>;

type AssignmentRowsProps = {
  assignments: Record<string, string | number | boolean>;
  onChange: (assignments: Record<string, string | number | boolean>) => void;
  valueLabel: string;
};

function AssignmentRows({ assignments, onChange, valueLabel }: AssignmentRowsProps) {
  const entries = Object.entries(assignments);
  function update(index: number, name: string, value: string) {
    const next: Record<string, string | number | boolean> = {};
    entries.forEach(([key, current], i) => {
      next[i === index ? name : key] = i === index ? value : current;
    });
    onChange(next);
  }
  return (
    <div className="space-y-2">
      {entries.map(([name, value], index) => (
        <div key={index} className="flex gap-2">
          <TextField
            label={`Name ${index + 1}`}
            value={name}
            onChange={(event) => update(index, event.target.value, String(value))}
          />
          <TextField
            label={valueLabel}
            value={String(value)}
            onChange={(event) => update(index, name, event.target.value)}
            placeholder="{{trigger.body.email}}"
          />
          <Button
            variant="secondary"
            size="sm"
            aria-label={`Remove assignment ${index + 1}`}
            onClick={() =>
              onChange(Object.fromEntries(entries.filter((_, i) => i !== index)))
            }
          >
            Remove
          </Button>
        </div>
      ))}
      <Button
        variant="secondary"
        size="sm"
        onClick={() => onChange({ ...assignments, [`value${entries.length + 1}`]: '' })}
      >
        Add assignment
      </Button>
    </div>
  );
}

export function ParallelConfigForm({
  config,
  onChange,
}: {
  config: ParallelConfig;
  onChange: (config: ParallelConfig) => void;
}) {
  return (
    <ConfigSection
      title="Parallel settings"
      description="Each outgoing edge is a branch. Branches run concurrently and converge at a Join node."
    >
      <SelectField
        label="Branch failure policy"
        options={FAILURE_POLICY_OPTIONS}
        value={config.failurePolicy ?? 'COLLECT'}
        onChange={(event) => {
          const failurePolicy = optionValue(FAILURE_POLICY_OPTIONS, event.target.value);
          if (failurePolicy !== undefined) {
            onChange({ ...config, failurePolicy });
          }
        }}
      />
    </ConfigSection>
  );
}

export function JoinConfigForm() {
  return (
    <ConfigSection
      title="Join settings"
      description="Waits for all incoming branches to finish, then continues. Connect every parallel branch into this node."
    >
      <p className="text-xs leading-relaxed text-slate-400">
        Branches that were skipped by a condition do not block the join.
      </p>
    </ConfigSection>
  );
}

export function LoopConfigForm({
  config,
  onChange,
}: {
  config: LoopConfig;
  onChange: (config: LoopConfig) => void;
}) {
  return (
    <ConfigSection
      title="Loop settings"
      description="Connect body nodes from the body handle and the continuation from done. Inside the body, use {{loop.item}} and {{loop.index}}."
    >
      <TextField
        label="Source array"
        value={config.source}
        onChange={(event) => onChange({ ...config, source: event.target.value })}
        placeholder="{{trigger.body.items}}"
        hint="Must resolve to an array. Supports {{...}} expressions."
      />
      <NumberField
        label="Maximum iterations"
        value={config.maxIterations}
        onValueChange={(value) => {
          if (value !== undefined) {
            onChange({ ...config, maxIterations: value });
          }
        }}
        min={1}
        max={1000}
        step={1}
        integer
        hint="Defaults to 100. Exceeding the limit fails the execution."
      />
    </ConfigSection>
  );
}

export function SetVariableConfigForm({
  config,
  onChange,
}: {
  config: SetVariableConfig;
  onChange: (config: SetVariableConfig) => void;
}) {
  return (
    <ConfigSection
      title="Variable settings"
      description="Assignments become workflow variables other nodes can read as {{variables.name}}."
    >
      <AssignmentRows
        assignments={config.assignments}
        onChange={(assignments) => onChange({ ...config, assignments })}
        valueLabel="Value"
      />
    </ConfigSection>
  );
}

export function TransformConfigForm({
  config,
  onChange,
}: {
  config: TransformConfig;
  onChange: (config: TransformConfig) => void;
}) {
  const operations = config.operations ?? [];
  function updateOperation(index: number, patch: Partial<(typeof operations)[number]>) {
    onChange({
      ...config,
      operations: operations.map((op, i) => (i === index ? { ...op, ...patch } : op)),
    });
  }
  return (
    <ConfigSection
      title="Transform settings"
      description="Assignments copy template values into the output object; operations transform a source string into a named output field."
    >
      <AssignmentRows
        assignments={config.assignments ?? {}}
        onChange={(assignments) => onChange({ ...config, assignments })}
        valueLabel="Value"
      />
      <div className="space-y-2">
        {operations.map((op, index) => (
          <div key={index} className="space-y-2 rounded-xl border border-slate-800 bg-slate-950/50 p-3">
            <SelectField
              label="Operation"
              options={TRANSFORM_OP_OPTIONS}
              value={op.op}
              onChange={(event) => {
                const nextOp = optionValue(TRANSFORM_OP_OPTIONS, event.target.value);
                if (nextOp !== undefined) {
                  updateOperation(index, { op: nextOp });
                }
              }}
            />
            <TextField
              label="Source"
              value={op.source}
              onChange={(event) => updateOperation(index, { source: event.target.value })}
              placeholder="{{trigger.body.name}}"
            />
            <TextField
              label="Target field"
              value={op.target}
              onChange={(event) => updateOperation(index, { target: event.target.value })}
              placeholder="upperName"
            />
          </div>
        ))}
        <Button
          variant="secondary"
          size="sm"
          onClick={() =>
            onChange({
              ...config,
              operations: [...operations, { op: 'UPPERCASE', source: '', target: '' }],
            })
          }
        >
          Add operation
        </Button>
      </div>
    </ConfigSection>
  );
}

export function SubWorkflowConfigForm({
  config,
  onChange,
}: {
  config: SubWorkflowConfig;
  onChange: (config: SubWorkflowConfig) => void;
}) {
  const [workflowOptions, setWorkflowOptions] = useState<Array<{ value: string; label: string }>>([
    { value: '', label: 'Select an active workflow…' },
  ]);

  useEffect(() => {
    let active = true;
    listWorkflows({ size: 100, status: 'ACTIVE' })
      .then((result) => {
        if (!active) return;
        setWorkflowOptions([
          { value: '', label: 'Select an active workflow…' },
          ...result.items.map((workflow) => ({ value: workflow.id, label: workflow.name })),
        ]);
      })
      .catch(() => {
        if (active) {
          setWorkflowOptions([{ value: '', label: 'Select an active workflow…' }]);
        }
      });
    return () => {
      active = false;
    };
  }, []);

  const options =
    config.workflowId &&
    !workflowOptions.some((option) => option.value === config.workflowId)
      ? [...workflowOptions, { value: config.workflowId, label: config.workflowId }]
      : workflowOptions;

  const inputEntries = Object.entries(config.input ?? {});
  return (
    <ConfigSection
      title="Sub-workflow settings"
      description="Runs the selected ACTIVE workflow owned by you. Its node outputs are available as {{nodes.<this node>.output.outputs}}."
    >
      <SelectField
        label="Workflow"
        options={options}
        value={config.workflowId}
        onChange={(event) => onChange({ ...config, workflowId: event.target.value })}
      />
      <TextField
        label="Workflow ID"
        value={config.workflowId}
        onChange={(event) => onChange({ ...config, workflowId: event.target.value })}
        placeholder="UUID"
        hint="Must belong to you and be ACTIVE when the parent runs."
      />
      <AssignmentRows
        assignments={Object.fromEntries(
          inputEntries.map(([name, value]) => [name, typeof value === 'string' ? value : String(value)]),
        )}
        onChange={(assignments) => onChange({ ...config, input: { ...assignments } })}
        valueLabel="Input value"
      />
    </ConfigSection>
  );
}
