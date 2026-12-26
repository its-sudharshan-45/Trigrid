import { CheckboxField } from '../../../../components/ui/CheckboxField';
import { NumberField } from '../../../../components/ui/NumberField';
import { SelectField } from '../../../../components/ui/SelectField';
import { TextField } from '../../../../components/ui/TextField';
import {
  APP_EVENT_OPTIONS,
  optionValue,
  SCHEDULE_MODE_OPTIONS,
} from '../../constants/configOptions';
import type { ScheduleMode } from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { omitField } from '../../utils/omitField';
import { ConfigSection } from './ConfigSection';

type WebhookConfig = NodeConfigFor<'TRIGGER_WEBHOOK'>;
type ScheduleConfig = NodeConfigFor<'TRIGGER_SCHEDULE'>;
type AppEventConfig = NodeConfigFor<'TRIGGER_APP_EVENT'>;

export function WebhookConfigForm({
  config,
  onChange,
}: {
  config: WebhookConfig;
  onChange: (config: WebhookConfig) => void;
}) {
  return (
    <ConfigSection
      title="Webhook settings"
      description="Incoming requests to this trigger can require a verified signature."
    >
      <CheckboxField
        label="Require signature"
        checked={config.requireSignature === true}
        onChange={(event) =>
          onChange({ ...config, requireSignature: event.target.checked })
        }
        hint="Reject requests that do not include a valid signature. The signing secret is shown once when the workflow is activated (and can be rotated from the Workflows page)."
      />
      <NumberField
        label="Deduplicate identical bodies (seconds)"
        value={config.dedupeIdenticalBodiesSeconds}
        onValueChange={(dedupeIdenticalBodiesSeconds) => {
          if (dedupeIdenticalBodiesSeconds === undefined) {
            if (config.dedupeIdenticalBodiesSeconds !== undefined) {
              onChange(omitField(config, 'dedupeIdenticalBodiesSeconds'));
            }
            return;
          }
          onChange({ ...config, dedupeIdenticalBodiesSeconds });
        }}
        min={0}
        max={300}
        step={1}
        integer
        placeholder="0"
        hint="Optional 0–300. Identical bodies without an event ID are merged within this window."
      />
    </ConfigSection>
  );
}

export function ManualConfigForm() {
  return (
    <ConfigSection title="Manual settings">
      <p className="rounded-xl border border-dashed border-slate-700 bg-slate-950/50 p-3 text-xs leading-relaxed text-slate-400">
        This trigger has no additional settings. Run the workflow manually to start it.
      </p>
    </ConfigSection>
  );
}

function isCronMode(config: ScheduleConfig): boolean {
  return config.cron !== undefined;
}

export function ScheduleConfigForm({
  config,
  onChange,
}: {
  config: ScheduleConfig;
  onChange: (config: ScheduleConfig) => void;
}) {
  const mode: ScheduleMode = isCronMode(config) ? 'cron' : 'interval';

  function handleModeChange(value: string) {
    const nextMode = optionValue(SCHEDULE_MODE_OPTIONS, value);
    if (nextMode === undefined || nextMode === mode) {
      return;
    }

    if (nextMode === 'cron') {
      const base = omitField(config, 'intervalSeconds');
      onChange({ ...base, cron: '0 0 9 * * *' });
    } else {
      const base = omitField(config, 'cron');
      onChange({ ...base, intervalSeconds: 300 });
    }
  }

  return (
    <ConfigSection title="Schedule settings">
      <SelectField
        label="Schedule mode"
        options={SCHEDULE_MODE_OPTIONS}
        value={mode}
        onChange={(event) => handleModeChange(event.target.value)}
      />

      {mode === 'cron' ? (
        <TextField
          label="Cron expression"
          value={config.cron ?? ''}
          onChange={(event) => onChange({ ...config, cron: event.target.value })}
          placeholder="0 0 9 * * *"
          hint="Six-field cron expression with seconds first, for example 0 0 9 * * *."
        />
      ) : (
        <NumberField
          label="Interval (seconds)"
          value={config.intervalSeconds}
          onValueChange={(value) =>
            onChange(
              value === undefined
                ? omitField(config, 'intervalSeconds')
                : { ...config, intervalSeconds: value },
            )
          }
          min={60}
          step={1}
          integer
          placeholder="300"
          hint="Minimum 60 seconds."
        />
      )}

      <TextField
        label="Time zone"
        value={config.timezone ?? ''}
        onChange={(event) => {
          const timezone = event.target.value;
          onChange(
            timezone === '' ? omitField(config, 'timezone') : { ...config, timezone },
          );
        }}
        placeholder="UTC"
        hint="IANA time zone, for example UTC or Asia/Kolkata."
      />
    </ConfigSection>
  );
}

export function AppEventConfigForm({
  config,
  onChange,
}: {
  config: AppEventConfig;
  onChange: (config: AppEventConfig) => void;
}) {
  return (
    <ConfigSection
      title="App event settings"
      description="Start the workflow when an internal application event is published."
    >
      <SelectField
        label="Event name"
        options={APP_EVENT_OPTIONS}
        value={config.eventName}
        onChange={(event) => {
          const eventName = optionValue(APP_EVENT_OPTIONS, event.target.value);
          if (eventName !== undefined) {
            onChange({ ...config, eventName });
          }
        }}
      />
    </ConfigSection>
  );
}
