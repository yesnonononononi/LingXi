import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';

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
  listeners: Record<string, Array<(event: unknown) => void>>;
  children: MemoryNode[];
}

const testId = (id: string) => (node: MemoryNode) => node.props['data-testid'] === id;

/**
 * 发送意图标签渲染守卫。
 *
 * <p>两条口径都在这里钉住：一、只认轮次快照，不看输入区当前模式；二、标签在**气泡里面**、
 * 与正文同一行（`/plan 1111`），不是气泡外侧的独立标记。</p>
 */
test('气泡内发送意图标签：只认快照、落在气泡里与正文同一行', t => {
  const ChatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue');
  const mount = (message: Record<string, unknown>) => harness.mountComponent(t, ChatMessageItem, {
    message: { id: 'u1', role: 'user', content: '1111', timestamp: 0, ...message },
    isDark: false,
  });

  // 1. PLAN：#plan 标签必须在气泡内、且在正文节点里（同一行渲染成 `/plan 1111`）
  const planRoot = mount({ submitMode: 'PLAN' });
  const planBubble = harness.find(planRoot, testId('user-message-bubble'));
  assert.ok(planBubble, '必须渲染 user-message-bubble');
  assert.equal(harness.findAll(planBubble, testId('user-message-plan-tag')).length, 1, '/plan 标签必须落在气泡内部');
  const planText = harness.find(planRoot, testId('user-message-text'));
  assert.ok(planText, '必须渲染 user-message-text');
  const planTag = harness.find(planText, testId('user-message-plan-tag'));
  assert.ok(planTag && planTag.text.includes('/plan'), '标签与正文同一行');
  const textRun = harness.findAll(planText, node => node.tag === '#text').map(node => node.text).join('');
  assert.ok(textRun.includes('1111'), '正文不得被标签顶掉');
  // 顺序：/plan 必须在正文之前（渲染成 `/plan 1111`，不是 `1111 /plan`）
  const tagIndex = planText.children.findIndex(node => node.props?.['data-testid'] === 'user-message-plan-tag');
  const textIndex = planText.children.findIndex(node => node.tag === '#text' && node.text.includes('1111'));
  assert.ok(tagIndex >= 0 && textIndex > tagIndex, '标签必须排在正文之前');

  // 2. AUTO：没有标记就是没有标记，不挂 /auto
  const autoRoot = mount({ submitMode: 'AUTO' });
  assert.equal(harness.find(autoRoot, testId('user-message-plan-tag')), undefined, 'AUTO 不出标签');
  const legacyRoot = mount({});
  assert.equal(harness.find(legacyRoot, testId('user-message-goal-tag')), undefined, '老数据无快照时不猜');

  // 3. 目标轮次：🎯 同样落在气泡内
  const goalRoot = mount({ goalId: '9001' });
  const goalBubble = harness.find(goalRoot, testId('user-message-bubble'));
  assert.ok(goalBubble);
  assert.equal(harness.findAll(goalBubble, testId('user-message-goal-tag')).length, 1, '目标标签必须落在气泡内部');
});
