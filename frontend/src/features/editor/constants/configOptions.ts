import type { SelectOption } from '../../../components/ui/SelectField';
import type { ConditionOperator } from '../../../types/workflow';

export const APP_EVENT_OPTIONS = [
  { value: 'USER_REGISTERED', label: 'User registered (USER_REGISTERED)' },
] as const satisfies readonly SelectOption[];

export const SCHEDULE_MODE_OPTIONS = [
  { value: 'interval', label: 'Fixed interval' },
  { value: 'cron', label: 'Cron expression' },
] as const satisfies readonly SelectOption[];

export type ScheduleMode = (typeof SCHEDULE_MODE_OPTIONS)[number]['value'];

export const CONDITION_LOGIC_OPTIONS = [
  { value: 'AND', label: 'Match all rules (AND)' },
  { value: 'OR', label: 'Match any rule (OR)' },
] as const satisfies readonly SelectOption[];

export const CONDITION_OPERATOR_OPTIONS = [
  { value: 'EQUALS', label: 'Equals' },
  { value: 'NOT_EQUALS', label: 'Not equals' },
  { value: 'GREATER_THAN', label: 'Greater than' },
  { value: 'LESS_THAN', label: 'Less than' },
  { value: 'CONTAINS', label: 'Contains' },
  { value: 'IS_EMPTY', label: 'Is empty' },
  { value: 'IS_NOT_EMPTY', label: 'Is not empty' },
] as const satisfies readonly { value: ConditionOperator; label: string }[];

export const CONDITION_VALUE_TYPE_OPTIONS = [
  { value: 'string', label: 'Text' },
  { value: 'number', label: 'Number' },
  { value: 'boolean', label: 'Boolean' },
] as const satisfies readonly SelectOption[];

export type ConditionValueType = (typeof CONDITION_VALUE_TYPE_OPTIONS)[number]['value'];

export const CONDITION_BOOLEAN_OPTIONS = [
  { value: 'true', label: 'True' },
  { value: 'false', label: 'False' },
] as const satisfies readonly SelectOption[];

export const HTTP_METHOD_OPTIONS = [
  { value: 'GET', label: 'GET' },
  { value: 'POST', label: 'POST' },
  { value: 'PUT', label: 'PUT' },
  { value: 'PATCH', label: 'PATCH' },
  { value: 'DELETE', label: 'DELETE' },
] as const satisfies readonly SelectOption[];

export const OUTBOUND_WEBHOOK_METHOD_OPTIONS = [
  { value: 'POST', label: 'POST' },
  { value: 'PUT', label: 'PUT' },
  { value: 'PATCH', label: 'PATCH' },
  { value: 'DELETE', label: 'DELETE' },
] as const satisfies readonly SelectOption[];

export const DATABASE_OPERATION_OPTIONS = [
  { value: 'READ', label: 'Read' },
  { value: 'UPSERT', label: 'Upsert' },
  { value: 'DELETE', label: 'Delete' },
] as const satisfies readonly SelectOption[];

export const LOG_LEVEL_OPTIONS = [
  { value: 'DEBUG', label: 'Debug' },
  { value: 'INFO', label: 'Info' },
  { value: 'WARN', label: 'Warning' },
  { value: 'ERROR', label: 'Error' },
] as const satisfies readonly SelectOption[];

export const FAILURE_POLICY_OPTIONS = [
  { value: 'COLLECT', label: 'Collect all branches, then fail if any failed (COLLECT)' },
  { value: 'FAIL_FAST', label: 'Cancel remaining branches on first failure (FAIL_FAST)' },
] as const satisfies readonly SelectOption[];

export const TRANSFORM_OP_OPTIONS = [
  { value: 'UPPERCASE', label: 'Uppercase' },
  { value: 'LOWERCASE', label: 'Lowercase' },
  { value: 'TRIM', label: 'Trim whitespace' },
] as const satisfies readonly SelectOption[];

export function optionValue<T extends string>(
  options: readonly { value: T; label: string }[],
  value: string,
): T | undefined {
  return options.find((option) => option.value === value)?.value;
}
