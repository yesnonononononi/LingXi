import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {
  filterTeamSubSessions,
  isMainListSession,
  isWorkflowNodeSubSession,
} from '../src/utils/sessionVisibility';

describe('workflow node sub-session isolation', () => {
  it('excludes WORKFLOW_NODE from main list and marks workflow node sub-sessions', () => {
    assert.equal(isMainListSession({isDraft: false, source: 'USER'}), true);
    assert.equal(isMainListSession({isDraft: false, source: 'SCHEDULED'}), false);
    assert.equal(isMainListSession({isDraft: false, source: 'SIDE'}), false);
    assert.equal(isMainListSession({isDraft: false, source: 'WORKFLOW_NODE'}), false);

    assert.equal(isWorkflowNodeSubSession({source: 'WORKFLOW_NODE'}), true);
    assert.equal(isWorkflowNodeSubSession({source: 'USER'}), false);
    assert.equal(isWorkflowNodeSubSession({}), false);
    assert.equal(isWorkflowNodeSubSession(null), false);
  });

  it('filters out WORKFLOW_NODE while keeping team sub-sessions and legacy entries without source', () => {
    const subSessions = [
      {id: '101', source: 'WORKFLOW_NODE', name: '步骤一'},
      {id: '102', source: 'USER', name: '架构师'},
      {id: '103', name: '旧委派子代理'},
      {id: '104', source: 'WORKFLOW_NODE', name: '步骤二'},
    ];
    const filtered = filterTeamSubSessions(subSessions);
    assert.deepEqual(filtered.map(item => item.id), ['102', '103']);
    assert.deepEqual(filterTeamSubSessions(null), []);
    assert.deepEqual(filterTeamSubSessions(undefined), []);
  });
});
