import { useEffect, useState } from 'react';
import { SelectField } from '../../../../../components/ui/SelectField';
import type { SelectOption } from '../../../../../components/ui/SelectField';
import { TextField } from '../../../../../components/ui/TextField';
import { listConnectedAccounts } from '../../../../connectors/api/connectorApi';
import type { ConnectedAccount } from '../../../../connectors/api/connectorApi';

/**
 * Phase 8: pick one of the owner's CONNECTED accounts for a provider, or paste
 * an account UUID manually (same fallback pattern as IntegrationPickerField).
 */
export function ConnectedAccountPickerField({
  provider,
  value,
  onChange,
}: {
  provider: string;
  value?: string;
  onChange: (connectedAccountId: string) => void;
}) {
  const [accounts, setAccounts] = useState<ConnectedAccount[]>([]);

  useEffect(() => {
    let active = true;
    listConnectedAccounts(provider)
      .then((items) => {
        if (active) setAccounts(items);
      })
      .catch(() => {
        if (active) setAccounts([]);
      });
    return () => {
      active = false;
    };
  }, [provider]);

  const options: SelectOption[] = [{ value: '', label: 'Select a connected account…' }];
  for (const account of accounts) {
    const identity = account.email ?? account.displayName ?? account.externalAccountId;
    options.push({
      value: account.id,
      label: `${identity} (${account.status})`,
    });
  }
  if (value && !options.some((option) => option.value === value)) {
    options.push({ value, label: `Saved account ${value.slice(0, 8)}…` });
  }

  return (
    <>
      <SelectField
        label="Connected account"
        options={options}
        value={value ?? ''}
        onChange={(event) => onChange(event.target.value)}
        hint="Connect the application account from the Integrations page first."
      />
      <TextField
        label="Connected account ID"
        value={value ?? ''}
        onChange={(event) => onChange(event.target.value)}
        placeholder="UUID of a connected account"
        hint="Or paste a connected-account UUID directly."
        autoComplete="off"
      />
    </>
  );
}
