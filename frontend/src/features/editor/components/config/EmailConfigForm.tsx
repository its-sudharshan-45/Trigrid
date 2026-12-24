import { TextAreaField } from '../../../../components/ui/TextAreaField';
import { TextField } from '../../../../components/ui/TextField';
import type { NodeConfigFor } from '../../types/editorNode';
import { omitField } from '../../utils/omitField';
import { ConfigSection } from './ConfigSection';

type EmailConfig = NodeConfigFor<'ACTION_SEND_EMAIL'>;

export function EmailConfigForm({
  config,
  onChange,
}: {
  config: EmailConfig;
  onChange: (config: EmailConfig) => void;
}) {
  return (
    <ConfigSection title="Email settings">
      <TextField
        label="Integration ID"
        value={config.integrationId}
        onChange={(event) => onChange({ ...config, integrationId: event.target.value })}
        placeholder="00000000-0000-0000-0000-000000000000"
        hint="UUID of an SMTP integration."
      />

      <TextField
        label="To"
        value={config.to}
        onChange={(event) => onChange({ ...config, to: event.target.value })}
        placeholder="customer@example.com"
        hint="Supports {{...}} expressions."
      />

      <TextField
        label="CC"
        value={config.cc ?? ''}
        onChange={(event) => {
          const cc = event.target.value;
          onChange(cc === '' ? omitField(config, 'cc') : { ...config, cc });
        }}
        placeholder="optional@example.com"
        hint="Optional carbon copy recipient."
      />

      <TextField
        label="Subject"
        value={config.subject}
        onChange={(event) => onChange({ ...config, subject: event.target.value })}
        placeholder="Welcome, {{trigger.body.name}}"
      />

      <TextAreaField
        label="Body"
        value={config.body}
        onChange={(event) => onChange({ ...config, body: event.target.value })}
        rows={5}
        placeholder="Hi {{trigger.body.name}}, welcome to Trigrid!"
        hint="Supports {{...}} expressions."
      />
    </ConfigSection>
  );
}
