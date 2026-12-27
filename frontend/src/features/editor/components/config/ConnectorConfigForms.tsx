import { SelectField } from '../../../../components/ui/SelectField';
import { TextAreaField } from '../../../../components/ui/TextAreaField';
import { TextField } from '../../../../components/ui/TextField';
import type { NodeConfigFor } from '../../types/editorNode';
import { ConfigSection } from './ConfigSection';
import { ConnectedAccountPickerField } from './fields/ConnectedAccountPickerField';

type SheetsConfig = NodeConfigFor<'ACTION_GOOGLE_SHEETS'>;
type SlackConfig = NodeConfigFor<'ACTION_SLACK'>;
type GitHubConfig = NodeConfigFor<'ACTION_GITHUB'>;

const SHEETS_OPERATIONS = [
  { value: 'LIST_SPREADSHEETS', label: 'List spreadsheets' },
  { value: 'READ_ROWS', label: 'Read rows' },
  { value: 'APPEND_ROWS', label: 'Append rows' },
  { value: 'UPDATE_ROWS', label: 'Update rows' },
  { value: 'CREATE_SPREADSHEET', label: 'Create spreadsheet' },
] as const;

const SLACK_OPERATIONS = [
  { value: 'LIST_CHANNELS', label: 'List channels' },
  { value: 'SEND_MESSAGE', label: 'Send message' },
  { value: 'SEND_FORMATTED_MESSAGE', label: 'Send formatted message' },
] as const;

const GITHUB_OPERATIONS = [
  { value: 'LIST_REPOSITORIES', label: 'List repositories' },
  { value: 'LIST_ISSUES', label: 'List issues' },
  { value: 'CREATE_ISSUE', label: 'Create issue' },
  { value: 'CREATE_ISSUE_COMMENT', label: 'Create issue comment' },
] as const;

export function GoogleSheetsConfigForm({
  config,
  onChange,
}: {
  config: SheetsConfig;
  onChange: (config: SheetsConfig) => void;
}) {
  const set = (patch: Partial<SheetsConfig>) => onChange({ ...config, ...patch });
  return (
    <ConfigSection title="Google Sheets settings">
      <ConnectedAccountPickerField
        provider="google"
        value={config.connectedAccountId}
        onChange={(connectedAccountId) => set({ connectedAccountId })}
      />
      <SelectField
        label="Operation"
        options={SHEETS_OPERATIONS}
        value={config.operation}
        onChange={(event) =>
          set({ operation: event.target.value as SheetsConfig['operation'] })
        }
      />
      {config.operation !== 'LIST_SPREADSHEETS' && config.operation !== 'CREATE_SPREADSHEET' ? (
        <>
          <TextField
            label="Spreadsheet ID"
            value={config.spreadsheetId ?? ''}
            onChange={(event) => set({ spreadsheetId: event.target.value })}
            placeholder="1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms"
            hint="Supports {{...}} expressions."
            autoComplete="off"
          />
          <TextField
            label="Range"
            value={config.range ?? ''}
            onChange={(event) => set({ range: event.target.value })}
            placeholder={config.operation === 'APPEND_ROWS' || config.operation === 'READ_ROWS' ? 'A1:Z1000' : 'A1:C1'}
            hint="A1 notation. Optional for read/append."
            autoComplete="off"
          />
        </>
      ) : null}
      {config.operation === 'CREATE_SPREADSHEET' ? (
        <TextField
          label="Title"
          value={config.title ?? ''}
          onChange={(event) => set({ title: event.target.value })}
          placeholder="Monthly report"
          autoComplete="off"
        />
      ) : null}
      {config.operation === 'APPEND_ROWS' || config.operation === 'UPDATE_ROWS' ? (
        <TextField
          label="Values (JSON array of arrays)"
          value={
            typeof config.values === 'string'
              ? config.values
              : config.values === undefined
                ? ''
                : JSON.stringify(config.values)
          }
          onChange={(event) => set({ values: event.target.value })}
          placeholder='[["{{trigger.body.name}}","{{trigger.body.value}}"]]'
          hint='JSON array of arrays, or one whole-value expression like {{trigger.body.values}}.'
          autoComplete="off"
        />
      ) : null}
    </ConfigSection>
  );
}

export function SlackConfigForm({
  config,
  onChange,
}: {
  config: SlackConfig;
  onChange: (config: SlackConfig) => void;
}) {
  const set = (patch: Partial<SlackConfig>) => onChange({ ...config, ...patch });
  return (
    <ConfigSection title="Slack settings">
      <ConnectedAccountPickerField
        provider="slack"
        value={config.connectedAccountId}
        onChange={(connectedAccountId) => set({ connectedAccountId })}
      />
      <SelectField
        label="Operation"
        options={SLACK_OPERATIONS}
        value={config.operation}
        onChange={(event) => set({ operation: event.target.value as SlackConfig['operation'] })}
      />
      {config.operation !== 'LIST_CHANNELS' ? (
        <>
          <TextField
            label="Channel ID"
            value={config.channel ?? ''}
            onChange={(event) => set({ channel: event.target.value })}
            placeholder="C0123456789"
            hint="Use List channels first to find IDs. Supports {{...}} expressions."
            autoComplete="off"
          />
          <TextAreaField
            label={config.operation === 'SEND_FORMATTED_MESSAGE' ? 'Fallback text' : 'Message text'}
            value={config.text ?? ''}
            onChange={(event) => set({ text: event.target.value })}
            placeholder="Build finished: {{trigger.body.status}}"
            rows={3}
          />
          {config.operation === 'SEND_MESSAGE' ? (
            <TextField
              label="Thread timestamp (optional)"
              value={config.threadTs ?? ''}
              onChange={(event) => set({ threadTs: event.target.value })}
              placeholder="1712345678.000100"
              autoComplete="off"
            />
          ) : null}
          {config.operation === 'SEND_FORMATTED_MESSAGE' ? (
            <TextField
              label="Blocks (JSON array)"
              value={
                typeof config.blocks === 'string'
                  ? config.blocks
                  : config.blocks === undefined
                    ? ''
                    : JSON.stringify(config.blocks)
              }
              onChange={(event) => set({ blocks: event.target.value })}
              placeholder='[{"type":"section","text":{"type":"mrkdwn","text":"*Hello*"}}]'
              hint="Slack Block Kit blocks as a JSON array; the text above is the fallback."
              autoComplete="off"
            />
          ) : null}
        </>
      ) : null}
    </ConfigSection>
  );
}

export function GitHubConfigForm({
  config,
  onChange,
}: {
  config: GitHubConfig;
  onChange: (config: GitHubConfig) => void;
}) {
  const set = (patch: Partial<GitHubConfig>) => onChange({ ...config, ...patch });
  return (
    <ConfigSection title="GitHub settings">
      <ConnectedAccountPickerField
        provider="github"
        value={config.connectedAccountId}
        onChange={(connectedAccountId) => set({ connectedAccountId })}
      />
      <SelectField
        label="Operation"
        options={GITHUB_OPERATIONS}
        value={config.operation}
        onChange={(event) => set({ operation: event.target.value as GitHubConfig['operation'] })}
      />
      {config.operation !== 'LIST_REPOSITORIES' ? (
        <TextField
          label="Repository (owner/repo)"
          value={config.repo ?? ''}
          onChange={(event) => set({ repo: event.target.value })}
          placeholder="octocat/hello-world"
          autoComplete="off"
        />
      ) : null}
      {config.operation === 'CREATE_ISSUE' ? (
        <>
          <TextField
            label="Title"
            value={config.title ?? ''}
            onChange={(event) => set({ title: event.target.value })}
            placeholder="Bug: {{trigger.body.summary}}"
            autoComplete="off"
          />
          <TextAreaField
            label="Body (optional)"
            value={config.body ?? ''}
            onChange={(event) => set({ body: event.target.value })}
            rows={3}
          />
          <TextField
            label="Labels (comma-separated, optional)"
            value={config.labels ?? ''}
            onChange={(event) => set({ labels: event.target.value })}
            placeholder="bug,triage"
            autoComplete="off"
          />
        </>
      ) : null}
      {config.operation === 'CREATE_ISSUE_COMMENT' ? (
        <>
          <TextField
            label="Issue number"
            value={String(config.issueNumber ?? '')}
            onChange={(event) => set({ issueNumber: event.target.value })}
            placeholder="42"
            hint="Supports {{...}} expressions."
            autoComplete="off"
          />
          <TextAreaField
            label="Comment body"
            value={config.body ?? ''}
            onChange={(event) => set({ body: event.target.value })}
            rows={3}
          />
        </>
      ) : null}
    </ConfigSection>
  );
}
