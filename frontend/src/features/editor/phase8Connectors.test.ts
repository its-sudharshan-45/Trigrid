import { describe, expect, it } from 'vitest';
import { createEditorNodeData } from './constants/nodeConfigDefaults';
import { NODE_PALETTE_SECTIONS, type WorkflowNodeType } from './constants/nodePalette';
import {
  deserializeWorkflowDefinition,
  serializeWorkflowDefinition,
} from './serialization/workflowSerializer';
import { parseWorkflowDefinition } from './serialization/workflowDefinitionSchema';
import type { EditorEdge } from './types/editorEdge';
import type { EditorNode } from './types/editorNode';

const ACCOUNT_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

function createNode(id: string, type: WorkflowNodeType): EditorNode {
  return { id, type, position: { x: 0, y: 0 }, data: createEditorNodeData(type, id) };
}

describe('phase 8 application palette and defaults', () => {
  it('lists connector nodes in the applications section', () => {
    const applications = NODE_PALETTE_SECTIONS.find((section) => section.id === 'applications');
    expect(applications?.items.map((item) => item.type)).toEqual([
      'ACTION_GOOGLE_SHEETS',
      'ACTION_SLACK',
      'ACTION_GITHUB',
    ]);
  });

  it('creates typed defaults for each connector node', () => {
    const sheets = createNode('sheets_1', 'ACTION_GOOGLE_SHEETS');
    if (sheets.data.nodeType === 'ACTION_GOOGLE_SHEETS') {
      expect(sheets.data.config.operation).toBe('READ_ROWS');
    }
    const slack = createNode('slack_1', 'ACTION_SLACK');
    if (slack.data.nodeType === 'ACTION_SLACK') {
      expect(slack.data.config.operation).toBe('SEND_MESSAGE');
    }
    const github = createNode('gh_1', 'ACTION_GITHUB');
    if (github.data.nodeType === 'ACTION_GITHUB') {
      expect(github.data.config.operation).toBe('LIST_REPOSITORIES');
    }
  });
});

describe('phase 8 serialization', () => {
  it('round-trips google sheets, slack, and github connector configs', () => {
    const sheets = createNode('sheets_1', 'ACTION_GOOGLE_SHEETS');
    if (sheets.data.nodeType === 'ACTION_GOOGLE_SHEETS') {
      sheets.data.config = {
        operation: 'APPEND_ROWS',
        connectedAccountId: ACCOUNT_ID,
        spreadsheetId: '{{trigger.body.sheetId}}',
        range: 'A1',
        values: [['{{trigger.body.name}}', '{{trigger.body.value}}']],
      };
    }
    const slack = createNode('slack_1', 'ACTION_SLACK');
    if (slack.data.nodeType === 'ACTION_SLACK') {
      slack.data.config = {
        operation: 'SEND_MESSAGE',
        connectedAccountId: ACCOUNT_ID,
        channel: 'C1',
        text: 'Done {{nodes.sheets_1.output.values}}',
      };
    }
    const github = createNode('gh_1', 'ACTION_GITHUB');
    if (github.data.nodeType === 'ACTION_GITHUB') {
      github.data.config = {
        operation: 'CREATE_ISSUE_COMMENT',
        connectedAccountId: ACCOUNT_ID,
        repo: 'octo/hello',
        issueNumber: 42,
        body: 'Confirmed at {{now}}',
      };
    }
    const nodes = [sheets, slack, github];
    const edges: EditorEdge[] = [
      { id: 'e1', source: 'sheets_1', target: 'slack_1' },
      { id: 'e2', source: 'slack_1', target: 'gh_1' },
    ];

    const serialized = serializeWorkflowDefinition({ nodes, edges });
    expect(serialized.nodes.map((n) => n.type)).toEqual([
      'ACTION_GOOGLE_SHEETS',
      'ACTION_SLACK',
      'ACTION_GITHUB',
    ]);

    const roundTripped = deserializeWorkflowDefinition(serialized);
    const restoredSlack = roundTripped.nodes.find((node) => node.id === 'slack_1');
    if (restoredSlack?.data.nodeType === 'ACTION_SLACK') {
      expect(restoredSlack.data.config.connectedAccountId).toBe(ACCOUNT_ID);
      expect(restoredSlack.data.config.text).toContain('{{nodes.sheets_1.output.values}}');
    } else {
      throw new Error('Slack node did not round-trip');
    }
    const restoredSheets = roundTripped.nodes.find((node) => node.id === 'sheets_1');
    if (restoredSheets?.data.nodeType === 'ACTION_GOOGLE_SHEETS') {
      expect(restoredSheets.data.config.values).toEqual([
        ['{{trigger.body.name}}', '{{trigger.body.value}}'],
      ]);
    }
  });

  it('rejects unknown connector operations in the runtime schema', () => {
    expect(() =>
      parseWorkflowDefinition({
        schemaVersion: 1,
        settings: { timeoutSeconds: 300 },
        nodes: [
          {
            id: 'slack_1',
            type: 'ACTION_SLACK',
            position: { x: 0, y: 0 },
            data: {
              label: 'Slack',
              config: { operation: 'DELETE_CHANNEL', connectedAccountId: ACCOUNT_ID },
            },
          },
        ],
        edges: [],
      }),
    ).toThrow();
  });
});
