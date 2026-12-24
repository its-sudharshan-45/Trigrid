import { Button } from '../../../../components/ui/Button';
import { NumberField } from '../../../../components/ui/NumberField';
import { SelectField } from '../../../../components/ui/SelectField';
import { TextField } from '../../../../components/ui/TextField';
import type { ConditionOperator, ConditionRule } from '../../../../types/workflow';
import {
  CONDITION_BOOLEAN_OPTIONS,
  CONDITION_LOGIC_OPTIONS,
  CONDITION_OPERATOR_OPTIONS,
  CONDITION_VALUE_TYPE_OPTIONS,
  optionValue,
} from '../../constants/configOptions';
import type { ConditionValueType } from '../../constants/configOptions';
import type { NodeConfigFor } from '../../types/editorNode';
import { ConfigSection } from './ConfigSection';

type ConditionConfig = NodeConfigFor<'CONDITION'>;

function operatorRequiresRight(operator: ConditionOperator): boolean {
  return operator !== 'IS_EMPTY' && operator !== 'IS_NOT_EMPTY';
}

function getRightType(rule: ConditionRule): ConditionValueType {
  if (typeof rule.right === 'number') {
    return 'number';
  }
  if (typeof rule.right === 'boolean') {
    return 'boolean';
  }
  return 'string';
}

function applyOperator(rule: ConditionRule, operator: ConditionOperator): ConditionRule {
  if (!operatorRequiresRight(operator)) {
    return { left: rule.left, operator };
  }
  return { left: rule.left, operator, right: rule.right ?? '' };
}

function withRight(
  rule: ConditionRule,
  right: string | number | boolean,
): ConditionRule {
  return { left: rule.left, operator: rule.operator, right };
}

export function ConditionConfigForm({
  config,
  onChange,
}: {
  config: ConditionConfig;
  onChange: (config: ConditionConfig) => void;
}) {
  function updateRule(index: number, nextRule: ConditionRule) {
    onChange({
      ...config,
      rules: config.rules.map((rule, ruleIndex) =>
        ruleIndex === index ? nextRule : rule,
      ),
    });
  }

  function handleAddRule() {
    onChange({
      ...config,
      rules: [...config.rules, { left: '', operator: 'EQUALS', right: '' }],
    });
  }

  function handleRemoveRule(index: number) {
    onChange({
      ...config,
      rules: config.rules.filter((_rule, ruleIndex) => ruleIndex !== index),
    });
  }

  return (
    <ConfigSection
      title="Condition settings"
      description="Choose how rules combine, then define the values to compare."
    >
      <SelectField
        label="Logic"
        options={CONDITION_LOGIC_OPTIONS}
        value={config.logic}
        onChange={(event) => {
          const logic = optionValue(CONDITION_LOGIC_OPTIONS, event.target.value);
          if (logic !== undefined) {
            onChange({ ...config, logic });
          }
        }}
      />

      {config.rules.length === 0 ? (
        <p className="rounded-xl border border-dashed border-slate-700 bg-slate-950/50 p-3 text-xs leading-relaxed text-slate-400">
          No rules yet. Add at least one rule to define this condition.
        </p>
      ) : (
        <div className="space-y-3">
          {config.rules.map((rule, index) => {
            const rightType = getRightType(rule);
            const showRight = operatorRequiresRight(rule.operator);

            return (
              <div
                key={index}
                role="group"
                aria-label={`Rule ${index + 1}`}
                className="space-y-3 rounded-xl border border-slate-800 bg-slate-950/50 p-3"
              >
                <div className="flex items-center justify-between gap-2">
                  <p className="text-[11px] font-semibold uppercase tracking-[0.16em] text-slate-400">
                    Rule {index + 1}
                  </p>
                  <Button
                    variant="secondary"
                    size="sm"
                    aria-label={`Remove rule ${index + 1}`}
                    disabled={config.rules.length <= 1}
                    onClick={() => handleRemoveRule(index)}
                  >
                    Remove
                  </Button>
                </div>

                <TextField
                  label="Left value"
                  value={rule.left}
                  onChange={(event) =>
                    updateRule(index, { ...rule, left: event.target.value })
                  }
                  placeholder="{{trigger.body.email}}"
                  hint="Supports {{...}} expressions."
                />

                <SelectField
                  label="Operator"
                  options={CONDITION_OPERATOR_OPTIONS}
                  value={rule.operator}
                  onChange={(event) => {
                    const operator = optionValue(
                      CONDITION_OPERATOR_OPTIONS,
                      event.target.value,
                    );
                    if (operator !== undefined) {
                      updateRule(index, applyOperator(rule, operator));
                    }
                  }}
                />

                {showRight ? (
                  <>
                    <SelectField
                      label="Value type"
                      options={CONDITION_VALUE_TYPE_OPTIONS}
                      value={rightType}
                      onChange={(event) => {
                        const nextType = optionValue(
                          CONDITION_VALUE_TYPE_OPTIONS,
                          event.target.value,
                        );
                        if (nextType === undefined || nextType === rightType) {
                          return;
                        }
                        if (nextType === 'number') {
                          const right =
                            typeof rule.right === 'number' ? rule.right : 0;
                          updateRule(index, withRight(rule, right));
                        } else if (nextType === 'boolean') {
                          const right =
                            typeof rule.right === 'boolean' ? rule.right : true;
                          updateRule(index, withRight(rule, right));
                        } else {
                          const right =
                            rule.right === undefined ? '' : String(rule.right);
                          updateRule(index, withRight(rule, right));
                        }
                      }}
                    />

                    {rightType === 'boolean' ? (
                      <SelectField
                        label="Right value"
                        options={CONDITION_BOOLEAN_OPTIONS}
                        value={rule.right === true ? 'true' : 'false'}
                        onChange={(event) => {
                          const selected = optionValue(
                            CONDITION_BOOLEAN_OPTIONS,
                            event.target.value,
                          );
                          if (selected !== undefined) {
                            updateRule(index, withRight(rule, selected === 'true'));
                          }
                        }}
                      />
                    ) : rightType === 'number' ? (
                      <NumberField
                        label="Right value"
                        value={typeof rule.right === 'number' ? rule.right : undefined}
                        onValueChange={(value) => {
                          if (value !== undefined) {
                            updateRule(index, withRight(rule, value));
                          }
                        }}
                      />
                    ) : (
                      <TextField
                        label="Right value"
                        value={typeof rule.right === 'string' ? rule.right : ''}
                        onChange={(event) =>
                          updateRule(index, withRight(rule, event.target.value))
                        }
                        placeholder="Value to compare"
                      />
                    )}
                  </>
                ) : null}
              </div>
            );
          })}
        </div>
      )}

      <Button variant="secondary" size="sm" onClick={handleAddRule}>
        Add rule
      </Button>
    </ConfigSection>
  );
}
