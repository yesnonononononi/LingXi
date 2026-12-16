import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {computed, ref} from 'vue';
import {WorkflowAPI} from '../src/services/workflow';
import {useWorkflowRunStream} from '../src/views/workflow/useWorkflowRunStream';

/** 可控的 SSE 响应：测试自己往里推帧，不关流就不会触发掉线重连。 */
function sseResponse(): {response: Response; push: (chunk: string) => void} {
  const encoder = new TextEncoder();
  let push: (chunk: string) => void = () => undefined;
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      push = (chunk: string) => controller.enqueue(encoder.encode(chunk));
    },
  });
  return {
    response: new Response(body, {status: 200}),
    push: (chunk: string) => push(chunk),
  };
}

const frame = (event: string, data: unknown): string => `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`;

/** 让在途的异步订阅与逐帧读取跑完。 */
const settle = async (): Promise<void> => {
  for (let i = 0; i < 5; i += 1) await new Promise<void>(resolve => setTimeout(resolve, 0));
};

describe('useWorkflowRunStream', () => {
  it('subscribes per run id, routes node frames to that run containers and drops them on run switch', async () => {
    const originalSubscribe = WorkflowAPI.subscribeRunEvents;
    const requested: string[] = [];
    const pushers = new Map<string, (chunk: string) => void>();

    WorkflowAPI.subscribeRunEvents = (async (runId: string) => {
      requested.push(runId);
      const stream = sseResponse();
      pushers.set(runId, stream.push);
      return stream.response;
    }) as typeof WorkflowAPI.subscribeRunEvents;

    try {
      const runId = ref<string | null>('1001');
      const state = useWorkflowRunStream({runId: computed(() => runId.value)});
      await settle();
      assert.deepEqual(requested, ['1001']);

      // 首帧 READY 只表示连上了，没有缺口可补，不推高对账信号。
      pushers.get('1001')!(frame('READY', {}));
      await settle();
      assert.equal(state.healthState.value, 'READY');
      assert.equal(state.revision.value, 0);

      // 节点框架事件按 metaData.sessionId 直接落进该节点子会话容器，不经过任何聊天会话。
      pushers.get('1001')!(frame('EXECUTION_STARTED', {
        executionId: 'exec-1',
        timestamp: '2026-12-16T10:00:00Z',
        metaData: {sessionId: '2002', rootSessionId: '1001', agentId: '7', agentName: '实现工程师'},
      }));
      await settle();
      const container = state.findSubSession('2002');
      assert.ok(container);
      assert.equal(container.agentName, '实现工程师');
      assert.equal(container.runStatus, 'RUNNING');

      // 裁判事件归档进当前运行并推高快照对账信号：权威状态仍回查 HTTP 快照。
      pushers.get('1001')!(frame('workflow.judge.started', {
        runId: '1001',
        nodeRunId: '3003',
        templateNodeId: '9',
        title: '只读审查',
        execCount: 1,
        attempt: 1,
        outcome: null,
        reason: null,
        durationMs: null,
      }));
      await settle();
      assert.equal(state.revision.value, 1);
      assert.equal(state.judgeRecords.value['3003']?.[0]?.state, 'JUDGING');

      // 切运行即换流：旧运行的节点容器与裁判归档一并作废，不留跨运行残影。
      runId.value = '1002';
      await settle();
      assert.deepEqual(requested, ['1001', '1002']);
      assert.equal(state.findSubSession('2002'), null);
      assert.deepEqual(state.judgeRecords.value, {});
    } finally {
      WorkflowAPI.subscribeRunEvents = originalSubscribe;
    }
  });
});
