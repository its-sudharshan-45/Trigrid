import { NumberField } from '../../../../components/ui/NumberField';
import { SelectField } from '../../../../components/ui/SelectField';
import { TextField } from '../../../../components/ui/TextField';
import {
  OUTBOUND_WEBHOOK_METHOD_OPTIONS,
  optionValue,
} from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { omitField } from '../../utils/omitField';
import { ConfigSection } from './ConfigSection';
import { IntegrationPickerField } from './fields/IntegrationPickerField';
import { JsonField } from './fields/JsonField';
import { KeyValueEditor } from './fields/KeyValueEditor';

type OutboundWebhookConfig = NodeConfigFor<'ACTION_OUTBOUND_WEBHOOK'>;

/** Phase 7: outbound webhook settings (POST/PUT/PATCH/DELETE to an external URL). */
export function OutboundWebhookConfigForm({
  config,
  onChange,
}: {
  config: OutboundWebhookConfig;
  onChange: (config: OutboundWebhookConfig) => void;
}) {
  return (
    <ConfigSection
      title="Outbound webhook settings"
      description="Send the payload to an external system. Retries follow the workflow retry policy."
    >
      <SelectField
        label="Method"
        options={OUTBOUND_WEBHOOK_METHOD_OPTIONS}
        value={config.method}
        onChange={(event) => {
          const method = optionValue(OUTBOUND_WEBHOOK_METHOD_OPTIONS, event.target.value);
          if (method !== undefined) {
            onChange({ ...config, method });
          }
        }}
      />

      <TextField
        label="URL"
        value={config.url}
        onChange={(event) => onChange({ ...config, url: event.target.value })}
        placeholder="https://hooks.example.com/trigrid"
        hint="Supports {{...}} expressions. Relative paths resolve against the integration base URL."
      />

      <IntegrationPickerField
        value={config.integrationId}
        onChange={(integrationId) =>
          onChange(
            integrationId === undefined
              ? omitField(config, 'integrationId')
              : { ...config, integrationId },
          )
        }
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
          onChange(query === undefined ? omitField(config, 'query') : { ...config, query })
        }
      />

      <JsonField
        label="Body"
        value={config.body}
        onChange={(body) =>
          onChange(body === undefined ? omitField(config, 'body') : { ...config, body })
        }
        placeholder={'{\n  "event": "order.created",\n  "id": "{{trigger.body.id}}"\n}'}
        hint="Optional JSON body. Expressions are resolved inside strings."
        rows={4}
      />
    </ConfigSection>
  );
}
