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
 * 气泡内轮次标记渲染守卫。
 *
 * <p>两条口径都在这里钉住：一、只认轮次快照（`goalId`），不看输入区当前状态；
 * 二、标签在**气泡里面**、与正文同一行（`🎯 1111`），不是气泡外侧的独立标记。
 * 历史的 `/plan` 标签已随 `submitMode` 一起删除：`/plan` 只是单轮指令，不再有持久模式快照。</p>
 */
test('气泡内轮次标记：只认快照、落在气泡里与正文同一行', t => {
  const ChatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue');
  const mount = (message: Record<string, unknown>) => harness.mountComponent(t, ChatMessageItem, {
    message: { id: 'u1', role: 'user', content: '1111', timestamp: 0, ...message },
    isDark: false,
  });

  // 1. 目标轮次：🎯 必须落在气泡内、且在正文节点里（同一行渲染成 `🎯 1111`）
  const goalRoot = mount({ goalId: '9001' });
  const goalBubble = harness.find(goalRoot, testId('user-message-bubble'));
  assert.ok(goalBubble, '必须渲染 user-message-bubble');
  assert.equal(harness.findAll(goalBubble, testId('user-message-goal-tag')).length, 1, '目标标签必须落在气泡内部');
  const goalText = harness.find(goalRoot, testId('user-message-text'));
  assert.ok(goalText, '必须渲染 user-message-text');
  const goalTag = harness.find(goalText, testId('user-message-goal-tag'));
  assert.ok(goalTag && goalTag.text.includes('🎯'), '标签与正文同一行');
  const textRun = harness.findAll(goalText, node => node.tag === '#text').map(node => node.text).join('');
  assert.ok(textRun.includes('1111'), '正文不得被标签顶掉');
  // 顺序：标签必须在正文之前（渲染成 `🎯 1111`，不是 `1111 🎯`）
  const tagIndex = goalText.children.findIndex(node => node.props?.['data-testid'] === 'user-message-goal-tag');
  const textIndex = goalText.children.findIndex(node => node.tag === '#text' && node.text.includes('1111'));
  assert.ok(tagIndex >= 0 && textIndex > tagIndex, '标签必须排在正文之前');

  // 2. 没有目标就没有标记：/plan、/ask 发送意图标签已随 submitMode 一起删除
  const bareRoot = mount({});
  assert.equal(harness.find(bareRoot, testId('user-message-goal-tag')), undefined, '没有目标不出标签');
  assert.equal(harness.find(bareRoot, testId('user-message-plan-tag')), undefined, '/plan 标签已删除');
  assert.equal(harness.find(bareRoot, testId('user-message-ask-tag')), undefined, '/ask 标签已删除');
});
