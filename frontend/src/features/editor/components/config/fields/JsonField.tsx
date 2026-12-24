import { useState } from 'react';
import { TextAreaField } from '../../../../../components/ui/TextAreaField';

function formatJson(value: unknown): string {
  if (value === undefined) {
    return '';
  }
  return JSON.stringify(value, null, 2) ?? '';
}

type ParseResult<T> =
  | { ok: true; value: T }
  | { ok: false; error: string };

type JsonTextFieldProps<T> = {
  label: string;
  value: T | undefined;
  onChange: (value: T | undefined) => void;
  parse: (parsed: unknown) => ParseResult<T>;
  hint?: string;
  placeholder?: string;
  rows?: number;
};

function JsonTextField<T>({
  label,
  value,
  onChange,
  parse,
  hint,
  placeholder,
  rows = 4,
}: JsonTextFieldProps<T>) {
  const [draft, setDraft] = useState(() => formatJson(value));
  const [parseError, setParseError] = useState<string | null>(null);

  function handleChange(nextDraft: string) {
    setDraft(nextDraft);
    const trimmed = nextDraft.trim();

    if (trimmed === '') {
      setParseError(null);
      if (value !== undefined) {
        onChange(undefined);
      }
      return;
    }

    let parsed: unknown;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      setParseError('Enter valid JSON.');
      return;
    }

    const result = parse(parsed);
    if (!result.ok) {
      setParseError(result.error);
      return;
    }

    setParseError(null);
    if (JSON.stringify(result.value) !== JSON.stringify(value)) {
      onChange(result.value);
    }
  }

  return (
    <TextAreaField
      label={label}
      value={draft}
      onChange={(event) => handleChange(event.target.value)}
      error={parseError ?? undefined}
      hint={hint}
      placeholder={placeholder}
      rows={rows}
      spellCheck={false}
      className="font-mono text-xs leading-relaxed"
    />
  );
}

type JsonFieldProps = Omit<JsonTextFieldProps<unknown>, 'parse'>;

export function JsonField(props: JsonFieldProps) {
  return <JsonTextField {...props} parse={(parsed) => ({ ok: true, value: parsed })} />;
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

type JsonObjectFieldProps = Omit<JsonTextFieldProps<Record<string, unknown>>, 'parse'>;

export function JsonObjectField(props: JsonObjectFieldProps) {
  return (
    <JsonTextField
      {...props}
      parse={(parsed) =>
        isPlainObject(parsed)
          ? { ok: true, value: parsed }
          : { ok: false, error: 'Enter a JSON object.' }
      }
    />
  );
}
