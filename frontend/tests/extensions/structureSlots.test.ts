import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {createRenderer, defineComponent, h, nextTick, type Component} from 'vue';
import {loadComponent} from '../helpers/sfcModule';
import {STRUCTURE_SLOT_NAMES, globalSlotRegistry} from '../../src/extensions';

interface TestNode {
  tag: string;
  text?: string;
  children: TestNode[];
}

function createMemoryRenderer() {
  const root: TestNode = {tag: 'root', children: []};
  const {render} = createRenderer<TestNode, TestNode>({
    createElement: tag => ({tag, children: []}),
    createText: text => ({tag: '#text', text, children: []}),
    createComment: text => ({tag: '#comment', text, children: []}),
    setElementText(el, text) {
      el.children = text ? [{tag: '#text', text, children: []}] : [];
    },
    setText(node, text) {
      node.text = text;
    },
    insert(child, parent, anchor) {
      const prevParent = (child as unknown as {parent?: TestNode}).parent;
      if (prevParent) {
        const oldIdx = prevParent.children.indexOf(child);
        if (oldIdx >= 0) prevParent.children.splice(oldIdx, 1);
      }
      (child as unknown as {parent?: TestNode}).parent = parent;
      if (anchor) {
        const idx = parent.children.indexOf(anchor);
        if (idx >= 0) {
          parent.children.splice(idx, 0, child);
          return;
        }
      }
      parent.children.push(child);
    },
    remove(child) {
      const parent = (child as unknown as {parent?: TestNode}).parent;
      if (!parent) return;
      const idx = parent.children.indexOf(child);
      if (idx >= 0) parent.children.splice(idx, 1);
    },
    parentNode: node => (node as unknown as {parent?: TestNode}).parent ?? null,
    nextSibling(node) {
      const parent = (node as unknown as {parent?: TestNode}).parent;
      if (!parent) return null;
      const idx = parent.children.indexOf(node);
      return idx >= 0 && idx + 1 < parent.children.length ? parent.children[idx + 1] : null;
    },
    patchProp() {},
  });

  function collectText(node: TestNode = root): string {
    if (node.tag === '#text') return node.text ?? '';
    if (node.tag === '#comment') return '';
    return node.children.map(collectText).join('');
  }

  return {root, render, collectText};
}

beforeEach(() => {
  globalSlotRegistry.reset();
});

test('6 个结构点与功能点支持 contribute -> 渲染 -> dispose -> 回落内置实现', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();

  const singleSlots = [
    'conversation.input.shell',
    'conversation.sidebar.surface',
    'shell.titlebar',
    'conversation.process.panel',
  ] as const;

  for (const slotName of singleSlots) {
    render(
      h(SlotOutlet, {name: slotName, kind: 'single'}, {default: () => `BUILTIN:${slotName}`}),
      root,
    );
    assert.equal(collectText(), `BUILTIN:${slotName}`);

    const PluginComp = defineComponent({
      setup(_, {slots}) {
        return () => h('div', [`PLUGIN:${slotName}(`, slots.default?.(), ')']);
      },
    });
    const dispose = globalSlotRegistry.contribute(slotName, {key: 'custom', component: PluginComp} as never, 'test-theme');
    await nextTick();
    assert.equal(collectText(), `PLUGIN:${slotName}(BUILTIN:${slotName})`);

    dispose();
    await nextTick();
    assert.equal(collectText(), `BUILTIN:${slotName}`);
  }

  // hoc 类：插件包裹默认实现，仍能拿到宿主内置内容（用户气泡就是靠这条保住正文）
  for (const hocSlot of ['conversation.message.bubble', 'conversation.input.popoverShell'] as const) {
    render(
      h(SlotOutlet, {name: hocSlot, kind: 'hoc'}, {default: () => `BUILTIN:${hocSlot}`}),
      root,
    );
    assert.equal(collectText(), `BUILTIN:${hocSlot}`);

    const Wrapper = defineComponent({
      setup(_, {slots}) {
        return () => h('div', [`WRAP:${hocSlot}(`, slots.default?.(), ')']);
      },
    });
    const dispose = globalSlotRegistry.contribute(hocSlot, {key: 'wrap', component: Wrapper} as never, 'test-theme');
    await nextTick();
    assert.equal(collectText(), `WRAP:${hocSlot}(BUILTIN:${hocSlot})`);

    dispose();
    await nextTick();
    assert.equal(collectText(), `BUILTIN:${hocSlot}`);
  }

  // list 类：settings.general.item 与 shell.overlay
  for (const listSlot of ['settings.general.item', 'shell.overlay'] as const) {
    render(
      h(SlotOutlet, {name: listSlot, kind: 'list'}, {default: () => 'BASE'}),
      root,
    );
    assert.equal(collectText(), 'BASE');

    const Extra = defineComponent({render: () => h('span', `+${listSlot}`)});
    const dispose = globalSlotRegistry.contribute(listSlot, {key: 'ext', component: Extra} as never, 'test-plugin');
    await nextTick();
    assert.equal(collectText(), `BASE+${listSlot}`);

    dispose();
    await nextTick();
    assert.equal(collectText(), 'BASE');
  }

  assert.equal(STRUCTURE_SLOT_NAMES.length, 9);
  render(null, root);
});
