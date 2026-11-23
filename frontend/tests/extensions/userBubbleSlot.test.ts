import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {defineComponent, h} from 'vue';

const requireCjs = createRequire(import.meta.url);
const harness = requireCjs('../support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: Record<string, unknown>) => unknown;
  loadFromSrc: (relative: string, options?: Record<string, unknown>) => Record<string, unknown>;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  findAll: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode[];
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
};

/** 宿主组件与它依赖的槽位注册表必须共用同一模块缓存，否则拿到的是两个单例。 */
const sharedCache = new Map<string, unknown>();
const loadOptions = {sharedCache, realLoadDirs: ['extensions/slots']};

const {globalSlotRegistry} = harness.loadFromSrc('extensions/slots/registry.ts', loadOptions) as {
  globalSlotRegistry: {
    reset: () => void;
    contribute: (name: string, item: unknown, pluginId?: string) => () => void;
  };
};

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
}

const byTestId = (id: string) => (node: MemoryNode) => node.props['data-testid'] === id;
const bySlot = (name: string) => (node: MemoryNode) => node.props['data-slot'] === name;

/** 造一个只包一层、并把 owner 判据记在属性上的插件组件。 */
function createWrapper(slotMark: string) {
  return defineComponent({
    props: {hasText: {type: Boolean, default: false}},
    setup(props, {slots}) {
      return () => h('div', {
        'data-slot': slotMark,
        'data-has-text': String(props.hasText),
      }, slots.default?.());
    },
  });
}

/**
 * 用户提问气泡 hoc 插槽守卫。
 *
 * <p>关键语义：气泡是**装饰点**，允许 N 个插件同时包一层（玻璃边框、光晕、角标各管一摊）。
 * 换成 `single` 时多个候选会被判成冲突直接回落内置，插件整层消失 —— 这条差异是本用例的核心，
 * 顺手钉住「默认气泡与正文不丢」和「owner 判据真的透给了插件」。</p>
 */
test('用户气泡 hoc 槽：多插件可同时包裹，默认气泡与正文不丢', async t => {
  globalSlotRegistry.reset();
  const ChatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue', loadOptions);
  const mount = () => harness.mountComponent(t, ChatMessageItem, {
    message: {id: 'u1', role: 'user', content: '1111', timestamp: 0},
    isDark: false,
  });

  // 1. 没有插件：只有宿主自己的气泡，没有任何包裹层
  const builtinRoot = mount();
  assert.ok(harness.find(builtinRoot, byTestId('user-message-bubble')), '默认必须渲染宿主气泡');
  assert.equal(harness.findAll(builtinRoot, bySlot('plugin-bubble-wrap')).length, 0, '无插件时不得凭空多出包裹层');

  // 2. 两个插件各包一层：两层都在，宿主气泡与正文仍在内层
  const disposeOuter = globalSlotRegistry.contribute(
    'conversation.message.bubble',
    {key: 'glass-wrap', component: createWrapper('plugin-bubble-wrap'), order: 0} as never,
    'test-glass',
  );
  const disposeInner = globalSlotRegistry.contribute(
    'conversation.message.bubble',
    {key: 'badge-wrap', component: createWrapper('plugin-bubble-badge'), order: 10} as never,
    'test-badge',
  );
  await Promise.resolve();

  const wrappedRoot = mount();
  const outer = harness.find(wrappedRoot, bySlot('plugin-bubble-wrap'));
  const inner = harness.find(wrappedRoot, bySlot('plugin-bubble-badge'));
  assert.ok(outer, '排序在前的插件包裹层必须渲染（single 语义下这里会被判冲突而整层消失）');
  assert.ok(inner, '第二个插件也必须能同时包裹，不能被前一个挤掉');
  assert.equal(outer.props['data-has-text'], 'true', 'owner 契约必须把 hasText 透给插件');
  assert.ok(harness.find(inner, byTestId('user-message-bubble')), '默认气泡必须在包裹层内部');
  assert.ok(harness.find(inner, byTestId('user-message-text')), '正文必须在包裹层内部');

  // 3. 卸载插件后回到内置实现
  disposeOuter();
  disposeInner();
  const restoredRoot = mount();
  assert.equal(harness.findAll(restoredRoot, bySlot('plugin-bubble-wrap')).length, 0, '停用插件后包裹层必须彻底消失');
  assert.ok(harness.find(restoredRoot, byTestId('user-message-bubble')), '停用插件后仍渲染宿主气泡');
  globalSlotRegistry.reset();
});
