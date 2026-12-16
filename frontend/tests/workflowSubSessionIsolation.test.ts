import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {
  filterTeamSubSessions,
  findChildSessionById,
  isMainListSession,
  isWorkflowNodeSubSession,
  partitionSubSessions,
} from '../src/utils/sessionVisibility';

describe('workflow session source isolation', () => {
  it('keeps WORKFLOW root sessions in main list and marks WORKFLOW sub-sessions for team filtering', () => {
    assert.equal(isMainListSession({isDraft: false, source: 'USER'}), true);
    assert.equal(isMainListSession({isDraft: false, source: 'WORKFLOW'}), true);
    assert.equal(isMainListSession({isDraft: false, source: 'SCHEDULED'}), false);
    assert.equal(isMainListSession({isDraft: false, source: 'SIDE'}), false);

    assert.equal(isWorkflowNodeSubSession({source: 'WORKFLOW'}), true);
    assert.equal(isWorkflowNodeSubSession({source: 'USER'}), false);
    assert.equal(isWorkflowNodeSubSession({}), false);
    assert.equal(isWorkflowNodeSubSession(null), false);
  });

  it('partitions sub-sessions into team vs workflow node groups and resolves by string id', () => {
    const subSessions = [
      {id: '101', source: 'WORKFLOW', name: '步骤一'},
      {id: '102', source: 'USER', name: '架构师'},
      {id: '103', name: '旧委派子代理'},
      {id: '104', source: 'WORKFLOW', name: '步骤二'},
    ];
    const partitioned = partitionSubSessions(subSessions);
    assert.deepEqual(partitioned.teamSubSessions.map(item => item.id), ['102', '103']);
    assert.deepEqual(partitioned.workflowNodeSessions.map(item => item.id), ['101', '104']);
    assert.equal(findChildSessionById(subSessions, '104')?.name, '步骤二');
    assert.equal(findChildSessionById(subSessions, 999), null);

    const filtered = filterTeamSubSessions(subSessions);
    assert.deepEqual(filtered.map(item => item.id), ['102', '103']);
    assert.deepEqual(filterTeamSubSessions(null), []);
    assert.deepEqual(filterTeamSubSessions(undefined), []);
  });
});
