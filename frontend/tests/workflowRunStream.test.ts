import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {computed, ref} from 'vue';
import {chatApi} from '../src/services/chat';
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

  it('resolves PROMISED approval cards and forwards TERMINAL_OUTPUT increments into node trace', async () => {
    const originalSubscribe = WorkflowAPI.subscribeRunEvents;
    const originalFetchToolCall = chatApi.fetchToolCall;
    const pushers = new Map<string, (chunk: string) => void>();
    const fetchedCardIds: string[] = [];

    WorkflowAPI.subscribeRunEvents = (async (runId: string) => {
      const stream = sseResponse();
      pushers.set(runId, stream.push);
      return stream.response;
    }) as typeof WorkflowAPI.subscribeRunEvents;

    chatApi.fetchToolCall = (async (toolCallId: string) => {
      fetchedCardIds.push(toolCallId);
      return {
        id: toolCallId,
        type: 'PROMISE',
        toolName: 'exec_command',
        status: 'PENDING',
        interactionType: 'COMMAND_APPROVAL',
        title: '命令审批',
        allowedActions: ['APPROVE', 'REJECT'],
        version: 1,
      } as never;
    }) as typeof chatApi.fetchToolCall;

    try {
      const runId = ref<string | null>('1009');
      const state = useWorkflowRunStream({runId: computed(() => runId.value)});
      await settle();
      const push = pushers.get('1009')!;
      push(frame('READY', {}));

      // 1. 节点执行前段启动前台工具调用，随后接收 TERMINAL_OUTPUT 增量输出
      push(frame('EXECUTION_STARTED', {
        executionId: 'exec-9',
        timestamp: '2026-12-16T10:00:00Z',
        metaData: {sessionId: '2009', rootSessionId: '1009', turnId: 't-1', agentName: '执行者'},
      }));
      push(frame('TOOL_CALL_PREPARE', {
        executionId: 'exec-9',
        timestamp: '2026-12-16T10:00:01Z',
        responseId: 'resp-9',
        order: 1000,
        index: 0,
        toolCallId: 'tc-live',
        toolName: 'exec_command',
        partialArguments: '{"command":"echo hi"}',
        metaData: {sessionId: '2009', rootSessionId: '1009', turnId: 't-1'},
      }));
      push(frame('TERMINAL_OUTPUT', {
        rootSessionId: '1009',
        toolCallId: 'tc-live',
        offset: 0,
        chunk: 'line 1\n',
      }));
      await settle();
      const liveTool = state.findSubSession('2009')?.messages?.[0]?.toolCalls?.find(tc => tc.id === 'tc-live');
      assert.equal(liveTool?.liveOutput, 'line 1\n');

      // 2. 需人工审批的 PROMISED 完成事件触发 onResolveCard 并挂出审批卡片
      push(frame('TOOL_COMPLETED', {
        executionId: 'exec-9',
        requestId: 'tc-approve',
        toolName: 'exec_command',
        resultStatus: 'PROMISED',
        metaData: {sessionId: '2009', rootSessionId: '1009', turnId: 't-1'},
      }));
      await settle();
      assert.deepEqual(fetchedCardIds, ['tc-approve']);
      const approvalMsg = state.findSubSession('2009')?.messages?.[0];
      assert.equal(approvalMsg?.promptCards?.[0]?.id, 'tc-approve');
      // 测试末主动切空 runId，释放所有卡片调度器/连接避免残余定时器挂住进程
      runId.value = null;
      await settle();
    } finally {
      WorkflowAPI.subscribeRunEvents = originalSubscribe;
      chatApi.fetchToolCall = originalFetchToolCall;
    }
  });
});
