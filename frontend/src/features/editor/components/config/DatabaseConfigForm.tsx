import { SelectField } from '../../../../components/ui/SelectField';
import { TextField } from '../../../../components/ui/TextField';
import { DATABASE_OPERATION_OPTIONS, optionValue } from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { omitField } from '../../utils/omitField';
import { ConfigSection } from './ConfigSection';
import { JsonObjectField } from './fields/JsonField';

type DatabaseConfig = NodeConfigFor<'ACTION_DATABASE'>;

export function DatabaseConfigForm({
  config,
  onChange,
}: {
  config: DatabaseConfig;
  onChange: (config: DatabaseConfig) => void;
}) {
  return (
    <ConfigSection title="Database settings">
      <SelectField
        label="Operation"
        options={DATABASE_OPERATION_OPTIONS}
        value={config.operation}
        onChange={(event) => {
          const operation = optionValue(DATABASE_OPERATION_OPTIONS, event.target.value);
          if (operation === undefined || operation === config.operation) {
            return;
          }
          if (operation === 'UPSERT') {
            onChange({ ...config, operation, fields: config.fields ?? {} });
          } else {
            onChange({ ...omitField(config, 'fields'), operation });
          }
        }}
      />

      <TextField
        label="Collection"
        value={config.collection}
        onChange={(event) => onChange({ ...config, collection: event.target.value })}
        placeholder="customers"
        hint="Lowercase letters, digits, underscores, or hyphens (max 80 characters)."
      />

      <TextField
        label="Key"
        value={config.key}
        onChange={(event) => onChange({ ...config, key: event.target.value })}
        placeholder="{{trigger.body.email}}"
        hint="Record key. Supports {{...}} expressions."
      />

      {config.operation === 'UPSERT' ? (
        <JsonObjectField
          label="Fields"
          value={config.fields}
          onChange={(fields) =>
            onChange(
              fields === undefined ? omitField(config, 'fields') : { ...config, fields },
            )
          }
          placeholder={'{\n  "status": "active"\n}'}
          hint="JSON object of fields to store. Required for upsert."
          rows={4}
        />
      ) : null}
    </ConfigSection>
  );
}
