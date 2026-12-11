import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {nextTick, reactive} from 'vue';
import type {ChatMessage} from '../src/types/chat';
import {collectDockedPendingInteractions} from '../src/utils/promptCardGroups';

if (typeof globalThis.localStorage === 'undefined') {
  const store = new Map<string, string>();
  (globalThis as Record<string, unknown>).localStorage = {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => { store.set(key, String(value)); },
    removeItem: (key: string) => { store.delete(key); },
    clear: () => { store.clear(); },
  };
}

const requireCjs = createRequire(import.meta.url);
const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: Record<string, unknown>) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  findAll: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode[];
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
};

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
}

function collectText(node: MemoryNode): string {
  return [node.text, ...node.children.map(collectText)].filter(Boolean).join(' ');
}

function buildMixedMessage(): ChatMessage {
  return {
    id: 'assistant-mixed',
    turnId: 'turn-1',
    role: 'assistant',
    timestamp: 1000,
    content: '需要处理以下交互：',
    isComplete: false,
    isSuspended: true,
    toolCalls: [
      { id: 'cmd-pending', toolName: 'execute_command', status: 'pending', order: 1, responseId: 'r1' },
      { id: 'cmd-done', toolName: 'execute_command', status: 'success', order: 2, responseId: 'r1' },
      { id: 'plan-pending', toolName: 'exit_plan_mode', status: 'pending', order: 3, responseId: 'r1' },
    ],
    promptCards: [
      {
        id: 'cmd-pending',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        allowedActions: ['APPROVE', 'REJECT'],
        content: { kind: 'COMMAND', command: 'npm test', intention: '运行单测' },
      },
      {
        id: 'cmd-done',
        conversationId: '42',
        type: 'PROMISE',
        status: 'completed',
        allowedActions: [],
        content: { kind: 'COMMAND', command: 'git status', intention: '检查仓库' },
        rawOutput: { outcome: 'APPROVED' },
      },
      {
        id: 'plan-pending',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        allowedActions: ['APPROVE', 'REJECT'],
        content: { kind: 'PLAN', title: '重构计划', text: '## 步骤\n\n1. 测试' },
      },
    ],
  };
}

test('启用 dockPendingInteractionCards 后，消息流只留已决卡与 PLAN，未决审批进入底部 Dock', t => {
  const MessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue', { realPlanCards: true });
  const PendingDock = harness.componentFromSrc('components/chat/PendingInteractionDock.vue', { realPlanCards: true });
  const message = buildMixedMessage();

  const messageRoot = harness.mountComponent(t, MessageItem, {
    message,
    sessionId: '42',
    isDark: false,
    dockPendingInteractionCards: true,
  });

  const messageCommands = harness.findAll(
    messageRoot,
    node => node.props['data-testid'] === 'command-approval-entry-toggle',
  );
  assert.equal(messageCommands.length, 1, '消息流应仅保留已决命令审批');
  assert.ok(collectText(messageCommands[0]!).includes('检查仓库'));

  const messagePlans = harness.findAll(
    messageRoot,
    node => node.props['data-testid'] === 'plan-approval-group',
  );
  assert.equal(messagePlans.length, 1, '未决 PLAN 审批仍须留在消息流');

  const collected = collectDockedPendingInteractions([message]);
  const dockRoot = harness.mountComponent(t, PendingDock, {
    entries: collected.entries,
    toolCalls: collected.toolCalls,
    sessionId: '42',
    isDark: false,
  });

  const dockNode = harness.find(dockRoot, node => node.props['data-testid'] === 'pending-interaction-dock');
  assert.ok(dockNode, '底部 Dock 应渲染未决审批');
  assert.ok(collectText(dockNode).includes('运行单测'), '底部 Dock 应直接渲染未决命令审批内容');
  assert.equal(
    harness.find(dockRoot, node => node.props['data-testid'] === 'plan-approval-group'),
    undefined,
    'PLAN 不得进入底部 Dock',
  );
});

test('未启用 dockPendingInteractionCards（如子会话）时，消息流保持原样渲染全部卡片', t => {
  const MessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue', { realPlanCards: true });
  const messageRoot = harness.mountComponent(t, MessageItem, {
    message: buildMixedMessage(),
    sessionId: '42',
    isDark: false,
  });

  const messageCommands = harness.findAll(
    messageRoot,
    node => node.props['data-testid'] === 'command-approval-entry-toggle',
  );
  assert.equal(messageCommands.length, 2, '默认模式应继续在消息流渲染全部命令审批');
});

test('多条待审批进入 PendingInteractionDock 时折叠为单卡翻页，不堆叠多张展开卡', async t => {
  const PendingDock = harness.componentFromSrc('components/chat/PendingInteractionDock.vue', { realPlanCards: true });
  const message: ChatMessage = {
    id: 'assistant-multi-cmd',
    turnId: 'turn-2',
    role: 'assistant',
    timestamp: 2000,
    content: '',
    isComplete: false,
    isSuspended: true,
    toolCalls: [
      { id: 'cmd-1', toolName: 'execute_command', status: 'pending', order: 1, responseId: 'r1' },
      { id: 'cmd-2', toolName: 'execute_command', status: 'pending', order: 2, responseId: 'r1' },
    ],
    promptCards: [
      {
        id: 'cmd-1',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        allowedActions: ['APPROVE', 'REJECT'],
        content: { kind: 'COMMAND', command: 'ls -a', intention: '列出目录' },
      },
      {
        id: 'cmd-2',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        allowedActions: ['APPROVE', 'REJECT'],
        content: { kind: 'COMMAND', command: 'pwd', intention: '查看当前目录' },
      },
    ],
  };

  const entries = reactive(collectDockedPendingInteractions([message]).entries);
  const dockRoot = harness.mountComponent(t, PendingDock, {
    entries,
    toolCalls: message.toolCalls,
    sessionId: '42',
    isDark: false,
  });

  assert.ok(harness.find(dockRoot, node => node.props['data-testid'] === 'command-approval-deck'));
  assert.equal(
    harness.findAll(dockRoot, node => node.props['data-testid'] === 'command-approval-entry-toggle').length,
    0,
    '折叠叠卡模式下不得平铺 entry-toggle',
  );
  const progress = () => harness.find(dockRoot, node => node.props['data-testid'] === 'approval-progress');
  assert.equal(collectText(progress()!).trim(), '1 / 2');

  const dockText1 = collectText(dockRoot);
  assert.equal(dockText1.includes('互动卡片'), false, 'Dock 不应再包一层「互动卡片」外壳');
  assert.equal(dockText1.includes('命令审批'), false, 'Dock 不应再渲染「命令审批」分组头');
  assert.ok(dockText1.includes('ls -a'));
  assert.ok(dockText1.includes('列出目录'));
  assert.equal(dockText1.includes('意图：'), false, '极简卡片不应渲染「意图：」前缀');
  assert.ok(dockText1.includes('拒绝'));
  assert.ok(dockText1.includes('批准'));
  assert.equal(dockText1.includes('pwd'), false, '第二条命令不应同时渲染');

  const nextBtn = harness.find(dockRoot, node => node.props['data-testid'] === 'approval-next')!;
  (nextBtn.props.onClick as () => void)();
  await nextTick();

  assert.equal(collectText(progress()!).trim(), '2 / 2');
  const dockText2 = collectText(dockRoot);
  assert.ok(dockText2.includes('pwd'));
  assert.ok(dockText2.includes('查看当前目录'));
  assert.equal(dockText2.includes('ls -a'), false, '切到第二条后第一条应隐藏');

  const prevBtn = harness.find(dockRoot, node => node.props['data-testid'] === 'approval-previous')!;
  (prevBtn.props.onClick as () => void)();
  await nextTick();
  assert.equal(collectText(progress()!).trim(), '1 / 2');
  assert.ok(collectText(dockRoot).includes('ls -a'));

  // 第一条离开待决后，自动对齐到剩余一条并隐藏翻页控件
  entries.splice(0, 1);
  await nextTick();
  assert.ok(collectText(dockRoot).includes('pwd'));
  assert.equal(progress(), undefined);
  assert.equal(harness.find(dockRoot, node => node.props['data-testid'] === 'approval-next'), undefined);
});

test('未启用 dockPendingInteractionCards 且存在多条待审批时，待审批折叠为翻页叠卡，已决仍保留条目', t => {
  const MessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue', { realPlanCards: true });
  const message: ChatMessage = {
    id: 'assistant-inline-multi',
    turnId: 'turn-3',
    role: 'assistant',
    timestamp: 3000,
    content: '',
    isComplete: false,
    isSuspended: true,
    toolCalls: [
      { id: 'cmd-p1', toolName: 'execute_command', status: 'pending', order: 1, responseId: 'r1' },
      { id: 'cmd-p2', toolName: 'execute_command', status: 'pending', order: 2, responseId: 'r1' },
      { id: 'cmd-done', toolName: 'execute_command', status: 'success', order: 3, responseId: 'r1' },
    ],
    promptCards: [
      {
        id: 'cmd-p1',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        allowedActions: ['APPROVE', 'REJECT'],
        content: { kind: 'COMMAND', command: 'ls -a', intention: '列出目录' },
      },
      {
        id: 'cmd-p2',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        allowedActions: ['APPROVE', 'REJECT'],
        content: { kind: 'COMMAND', command: 'git status', intention: '查看状态' },
      },
      {
        id: 'cmd-done',
        conversationId: '42',
        type: 'PROMISE',
        status: 'completed',
        allowedActions: [],
        content: { kind: 'COMMAND', command: 'echo ok', intention: '已完成命令' },
        rawOutput: { outcome: 'APPROVED' },
      },
    ],
  };

  const messageRoot = harness.mountComponent(t, MessageItem, {
    message,
    sessionId: '42',
    isDark: false,
    dockPendingInteractionCards: false,
  });

  assert.ok(harness.find(messageRoot, node => node.props['data-testid'] === 'command-approval-deck'));
  const progress = harness.find(messageRoot, node => node.props['data-testid'] === 'approval-progress');
  assert.equal(collectText(progress!).trim(), '1 / 2');
  const resolvedToggles = harness.findAll(
    messageRoot,
    node => node.props['data-testid'] === 'command-approval-entry-toggle',
  );
  assert.equal(resolvedToggles.length, 1);
  assert.ok(collectText(resolvedToggles[0]!).includes('已完成命令'));
});

test('同批提问里已答完的兄弟题随组进入底部 Dock，剩余问题不得卡在「准备中」', t => {
  const PendingDock = harness.componentFromSrc('components/chat/PendingInteractionDock.vue', { realPlanCards: true });
  const message: ChatMessage = {
    id: 'assistant-choice-partial',
    turnId: 'turn-choice',
    role: 'assistant',
    timestamp: 4000,
    content: '',
    isComplete: false,
    isSuspended: true,
    toolCalls: [
      { id: 'q-open', toolName: 'require_choice', status: 'pending', order: 2, responseId: '201' },
      { id: 'q-done', toolName: 'require_choice', status: 'success', order: 3, responseId: '201' },
      { id: 'q-other', toolName: 'require_choice', status: 'success', order: 4, responseId: '202' },
    ],
    promptCards: [
      {
        id: 'q-open',
        conversationId: '42',
        type: 'PROMISE',
        status: 'pending',
        version: '4',
        allowedActions: ['ANSWER'],
        content: { kind: 'CHOICE', question: '通栏右端放什么？', options: ['A', 'B'] },
      },
      {
        id: 'q-done',
        conversationId: '42',
        type: 'PROMISE',
        status: 'completed',
        version: '5',
        allowedActions: [],
        content: { kind: 'CHOICE', question: '收起态怎么办？', options: ['C', 'D'] },
        rawOutput: { outcome: 'ANSWERED', answer: 'C' },
      },
      {
        id: 'q-other',
        conversationId: '42',
        type: 'PROMISE',
        status: 'completed',
        version: '6',
        allowedActions: [],
        content: { kind: 'CHOICE', question: '另一批的问题', options: ['E'] },
        rawOutput: { outcome: 'ANSWERED', answer: 'E' },
      },
    ],
  };

  const collected = collectDockedPendingInteractions([message]);
  assert.deepEqual(collected.entries.map(item => item.id), ['card-q-open', 'card-q-done'],
    '同批已答的兄弟题必须留在组内，其它批次的已决卡不进 Dock');

  const dockRoot = harness.mountComponent(t, PendingDock, {
    entries: collected.entries,
    toolCalls: collected.toolCalls,
    sessionId: '42',
    isDark: false,
  });
  const group = harness.find(dockRoot, node => node.props['data-testid'] === 'choice-question-group');
  assert.ok(group, '待答问题必须露出作答卡');
  assert.equal(collectText(group!).includes('问题准备中'), false,
    '同批已答的兄弟题不能让剩余问题永久卡在「准备中」');
  assert.equal(
    harness.find(group!, node => node.props['role'] === 'status')?.text,
    '1 / 2',
    '题序分母必须是整批问题数，落点仍是第一道未答的题',
  );
});
