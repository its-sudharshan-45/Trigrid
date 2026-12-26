import { useEffect, useState } from 'react';
import { SelectField } from '../../../../../components/ui/SelectField';
import type { SelectOption } from '../../../../../components/ui/SelectField';
import { TextField } from '../../../../../components/ui/TextField';
import { listIntegrations } from '../../../../integrations/api/integrationApi';
import type { Integration } from '../../../../integrations/api/integrationApi';

/**
 * Phase 7: pick one of the owner's ACTIVE HTTP_API integrations, or paste an
 * integration UUID manually (same pattern as the Phase 6 sub-workflow
 * picker). Falls back silently to the manual field when the list cannot be
 * loaded.
 */
export function IntegrationPickerField({
  value,
  onChange,
}: {
  value?: string;
  onChange: (integrationId: string | undefined) => void;
}) {
  const [integrations, setIntegrations] = useState<Integration[]>([]);

  useEffect(() => {
    let active = true;
    listIntegrations()
      .then((items) => {
        if (active) {
          setIntegrations(items);
        }
      })
      .catch(() => {
        if (active) {
          setIntegrations([]);
        }
      });
    return () => {
      active = false;
    };
  }, []);

  const options: SelectOption[] = [{ value: '', label: 'None — direct URL' }];
  for (const integration of integrations) {
    if (integration.type === 'HTTP_API' && integration.status === 'ACTIVE') {
      options.push({ value: integration.id, label: integration.name });
    }
  }
  if (value && !options.some((option) => option.value === value)) {
    options.push({ value, label: `Saved integration ${value.slice(0, 8)}…` });
  }

  return (
    <>
      <SelectField
        label="Integration"
        options={options}
        value={value ?? ''}
        onChange={(event) => onChange(event.target.value === '' ? undefined : event.target.value)}
        hint="Optional HTTP API integration for base URL and authentication."
      />
      <TextField
        label="Integration ID"
        value={value ?? ''}
        onChange={(event) =>
          onChange(event.target.value === '' ? undefined : event.target.value)
        }
        placeholder="Optional"
        hint="Or paste an integration UUID directly."
        autoComplete="off"
      />
    </>
  );
}
