import { NumberField } from '../../../../components/ui/NumberField';
import { SelectField } from '../../../../components/ui/SelectField';
import { TextAreaField } from '../../../../components/ui/TextAreaField';
import { TextField } from '../../../../components/ui/TextField';
import { LOG_LEVEL_OPTIONS, optionValue } from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { ConfigSection } from './ConfigSection';

type NotificationConfig = NodeConfigFor<'ACTION_NOTIFICATION'>;
type DelayConfig = NodeConfigFor<'ACTION_DELAY'>;
type LogConfig = NodeConfigFor<'ACTION_LOG'>;

export function NotificationConfigForm({
  config,
  onChange,
}: {
  config: NotificationConfig;
  onChange: (config: NotificationConfig) => void;
}) {
  return (
    <ConfigSection title="Notification settings">
      <TextField
        label="Title"
        value={config.title}
        onChange={(event) => onChange({ ...config, title: event.target.value })}
        placeholder="New signup"
        hint="Supports {{...}} expressions."
      />

      <TextAreaField
        label="Message"
        value={config.message}
        onChange={(event) => onChange({ ...config, message: event.target.value })}
        rows={4}
        placeholder="A new customer signed up: {{trigger.body.email}}"
        hint="Supports {{...}} expressions."
      />
    </ConfigSection>
  );
}

export function DelayConfigForm({
  config,
  onChange,
}: {
  config: DelayConfig;
  onChange: (config: DelayConfig) => void;
}) {
  return (
    <ConfigSection title="Delay settings">
      <NumberField
        label="Duration (seconds)"
        value={config.durationSeconds}
        onValueChange={(value) => {
          if (value !== undefined) {
            onChange({ ...config, durationSeconds: value });
          }
        }}
        min={1}
        max={3600}
        step={1}
        integer
        hint="Enter a whole number between 1 and 3600 seconds."
      />
    </ConfigSection>
  );
}

export function LogConfigForm({
  config,
  onChange,
}: {
  config: LogConfig;
  onChange: (config: LogConfig) => void;
}) {
  return (
    <ConfigSection title="Log settings">
      <TextAreaField
        label="Message"
        value={config.message}
        onChange={(event) => onChange({ ...config, message: event.target.value })}
        rows={4}
        placeholder="Processed signup for {{trigger.body.email}}"
        hint="Supports {{...}} expressions."
      />

      <SelectField
        label="Level"
        options={LOG_LEVEL_OPTIONS}
        value={config.level ?? 'INFO'}
        onChange={(event) => {
          const level = optionValue(LOG_LEVEL_OPTIONS, event.target.value);
          if (level !== undefined) {
            onChange({ ...config, level });
          }
        }}
        hint="Log entries default to INFO when no level is chosen."
      />
    </ConfigSection>
  );
}
