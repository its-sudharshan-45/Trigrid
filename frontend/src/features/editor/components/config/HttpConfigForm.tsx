import { NumberField } from '../../../../components/ui/NumberField';
import { SelectField } from '../../../../components/ui/SelectField';
import { TextField } from '../../../../components/ui/TextField';
import { HTTP_METHOD_OPTIONS, optionValue } from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { omitField } from '../../utils/omitField';
import { ConfigSection } from './ConfigSection';
import { JsonField } from './fields/JsonField';
import { KeyValueEditor } from './fields/KeyValueEditor';

type HttpConfig = NodeConfigFor<'ACTION_HTTP_REQUEST'>;

export function HttpConfigForm({
  config,
  onChange,
}: {
  config: HttpConfig;
  onChange: (config: HttpConfig) => void;
}) {
  return (
    <ConfigSection title="HTTP request settings">
      <SelectField
        label="Method"
        options={HTTP_METHOD_OPTIONS}
        value={config.method}
        onChange={(event) => {
          const method = optionValue(HTTP_METHOD_OPTIONS, event.target.value);
          if (method !== undefined) {
            onChange({ ...config, method });
          }
        }}
      />

      <TextField
        label="URL"
        value={config.url}
        onChange={(event) => onChange({ ...config, url: event.target.value })}
        placeholder="https://api.example.com/users/{{trigger.body.id}}"
        hint="Supports {{...}} expressions."
      />

      <TextField
        label="Integration ID"
        value={config.integrationId ?? ''}
        onChange={(event) => {
          const integrationId = event.target.value;
          onChange(
            integrationId === ''
              ? omitField(config, 'integrationId')
              : { ...config, integrationId },
          );
        }}
        placeholder="Optional"
        hint="Optional UUID of an HTTP integration."
      />

      <NumberField
        label="Timeout (ms)"
        value={config.timeoutMs}
        onValueChange={(timeoutMs) => {
          if (timeoutMs === undefined) {
            if (config.timeoutMs !== undefined) {
              onChange(omitField(config, 'timeoutMs'));
            }
            return;
          }
          onChange({ ...config, timeoutMs });
        }}
        min={1}
        step={1}
        integer
        placeholder="15000"
        hint="Optional positive timeout in milliseconds. Leave blank for the default."
      />

      <KeyValueEditor
        label="Headers"
        description="Optional request headers."
        itemLabel="header"
        addLabel="Add header"
        value={config.headers}
        onChange={(headers) =>
          onChange(
            headers === undefined
              ? omitField(config, 'headers')
              : { ...config, headers },
          )
        }
      />

      <KeyValueEditor
        label="Query parameters"
        description="Optional URL query parameters."
        itemLabel="query parameter"
        addLabel="Add parameter"
        value={config.query}
        onChange={(query) =>
          onChange(
            query === undefined ? omitField(config, 'query') : { ...config, query },
          )
        }
      />

      <JsonField
        label="Body"
        value={config.body}
        onChange={(body) =>
          onChange(body === undefined ? omitField(config, 'body') : { ...config, body })
        }
        placeholder={'{\n  "email": "{{trigger.body.email}}"\n}'}
        hint="Optional JSON request body. Expressions are resolved inside strings."
        rows={4}
      />
    </ConfigSection>
  );
}
