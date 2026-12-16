import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {
  WORKFLOW_JUDGE_FINISHED,
  WORKFLOW_JUDGE_STARTED,
  WORKFLOW_NODE_FINISHED,
  applyWorkflowJudgeNotice,
  readWorkflowEventNotice,
  type WorkflowJudgeRecordsByRun,
} from '../src/types/workflowEvent';

describe('workflow judge realtime events', () => {
  it('parses workflow.judge.started and workflow.judge.finished payloads safely', () => {
    const started = readWorkflowEventNotice(WORKFLOW_JUDGE_STARTED, {
      runId: '900',
      nodeRunId: '101',
      templateNodeId: '1001',
      title: '编码实现',
      execCount: 1,
      attempt: 1,
      outcome: null,
      reason: null,
      durationMs: null,
    });
    assert.ok(started);
    assert.equal(started.type, WORKFLOW_JUDGE_STARTED);
    assert.equal(started.runId, '900');
    assert.equal(started.nodeRunId, '101');
    assert.deepEqual(started.judge, {
      runId: '900',
      nodeRunId: '101',
      templateNodeId: '1001',
      title: '编码实现',
      execCount: 1,
      attempt: 1,
      outcome: null,
      reason: null,
      durationMs: null,
    });

    const finished = readWorkflowEventNotice(WORKFLOW_JUDGE_FINISHED, {
      runId: '900',
      nodeRunId: '101',
      templateNodeId: '1001',
      title: '编码实现',
      execCount: 1,
      attempt: 2,
      outcome: 'FAILED',
      reason: '单测未通过',
      durationMs: 325,
    });
    assert.ok(finished?.judge);
    assert.equal(finished.judge.outcome, 'FAILED');
    assert.equal(finished.judge.reason, '单测未通过');
    assert.equal(finished.judge.durationMs, '325');

    assert.equal(readWorkflowEventNotice(WORKFLOW_JUDGE_STARTED, {nodeRunId: '101'}), null);
    assert.equal(readWorkflowEventNotice('other.event', {runId: '900'}), null);
  });

  it('tracks judge fault -> retry -> pass and cleans dangling judging on node finish', () => {
    let store: WorkflowJudgeRecordsByRun = {};

    const s1 = readWorkflowEventNotice(WORKFLOW_JUDGE_STARTED, {
      runId: '900',
      nodeRunId: '101',
      title: '编码实现',
      execCount: 1,
      attempt: 1,
    })!;
    store = applyWorkflowJudgeNotice(store, s1);
    assert.equal(store['900']['101'].length, 1);
    assert.equal(store['900']['101'][0].state, 'JUDGING');

    const f1 = readWorkflowEventNotice(WORKFLOW_JUDGE_FINISHED, {
      runId: '900',
      nodeRunId: '101',
      title: '编码实现',
      execCount: 1,
      attempt: 1,
      outcome: 'FAULT',
      reason: '网关超时',
      durationMs: '1200',
    })!;
    store = applyWorkflowJudgeNotice(store, f1);
    assert.equal(store['900']['101'][0].state, 'FINISHED');
    assert.equal(store['900']['101'][0].outcome, 'FAULT');
    assert.equal(store['900']['101'][0].durationMs, '1200');

    const s2 = readWorkflowEventNotice(WORKFLOW_JUDGE_STARTED, {
      runId: '900',
      nodeRunId: '101',
      title: '编码实现',
      execCount: 1,
      attempt: 2,
    })!;
    store = applyWorkflowJudgeNotice(store, s2);
    assert.equal(store['900']['101'].length, 2);
    assert.equal(store['900']['101'][1].state, 'JUDGING');

    // 模拟断线漏掉了第 2 次的 judge.finished，直接收到 node.finished：悬空 JUDGING 应被清掉
    const nodeFinished = readWorkflowEventNotice(WORKFLOW_NODE_FINISHED, {
      runId: '900',
      nodeRunId: '101',
      status: 'SUCCEEDED',
      execCount: 1,
    })!;
    store = applyWorkflowJudgeNotice(store, nodeFinished);
    assert.equal(store['900']['101'].length, 1);
    assert.equal(store['900']['101'][0].attempt, 1);
  });
});
