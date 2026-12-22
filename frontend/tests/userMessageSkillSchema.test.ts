import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';

/**
 * 用户气泡里的技能选择（inputSchemas: skill）：只展示技能名的加粗文本块。
 *
 * <p>技能正文是后端注入模型输入的内容，不属于用户消息；回放必须看不到它，
 * 所以这里既盯「技能名有渲染」，也盯「没有正文文本片段」。</p>
 */

const requireCjs = createRequire(import.meta.url);
const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: Record<string, unknown>) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
  text: (node: MemoryNode) => string;
};

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
}

test('用户气泡按 inputSchemas 渲染技能名的加粗文本块，且不铺技能正文', t => {
  const ChatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue');
  const root = harness.mountComponent(t, ChatMessageItem, {
    message: {
      id: 'u-skill',
      role: 'user',
      content: '',
      timestamp: Date.now(),
      inputSchemas: [{type: 'skill', name: 'algorithmic-art'}],
    },
    isDark: false,
  });

  const container = harness.find(root, n => n.props['data-testid'] === 'user-message-skills');
  assert.ok(container, '必须渲染 user-message-skills 容器');
  assert.ok(String(container!.props.class ?? '').includes('font-semibold'), '技能块必须是加粗文本');
  assert.equal(harness.text(container!).trim(), 'algorithmic-art', '只显示技能名，不带提示词模板文案');

  const block = harness.find(container!, n => n.props['data-testid'] === 'user-message-skill');
  assert.ok(block, '技能名文本块缺失');
  assert.equal(harness.find(root, n => n.props['data-testid'] === 'user-message-text'), undefined,
    '技能选择不产生正文文本片段');
});
