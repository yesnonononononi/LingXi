import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {createRenderer, defineComponent, h, nextTick, type Component} from 'vue';
import {loadComponent} from '../helpers/sfcModule';
import {
  declarePreviewPanelSlots,
  globalSlotRegistry,
  type PreviewPanelContentOwner,
} from '../../src/extensions';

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

const label = (value: string) => defineComponent({render: () => h('i', value)});

beforeEach(() => {
  globalSlotRegistry.reset();
});

test('预览面板扩展点按声明的四种分派语义注册（chain / keyed / list / list）', () => {
  declarePreviewPanelSlots(globalSlotRegistry);
  const kinds = {
    'preview.panel.content': 'chain',
    'preview.tab.icon': 'keyed',
    'preview.panel.topbarActions': 'list',
    'preview.panel.fileActions': 'list',
  } as const;
  for (const [name, kind] of Object.entries(kinds)) {
    assert.equal(globalSlotRegistry.readDeclaration(name)?.kind, kind, `${name} 的分派语义被改动了`);
  }
});

test('内容区 chain 槽位：插件按 owner 抢占渲染，未命中回落宿主内置视图', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  declarePreviewPanelSlots(globalSlotRegistry);

  const PluginView = defineComponent({
    props: {matched: {type: Object, required: true}, kind: {type: String, required: true}},
    render() {
      const {path} = this.matched as {path: string};
      return h('b', `${this.kind}:${path}`);
    },
  });
  globalSlotRegistry.contribute(
    'preview.panel.content',
    {
      key: 'pdf',
      priority: 10,
      // 只看扩展名：宿主仍按 kind 分组，插件自己决定要不要接管这份内容
      select: (owner: PreviewPanelContentOwner) =>
        (owner.tab?.title.endsWith('.pdf') ? {path: owner.tab.targetId} : null),
      component: PluginView as never,
    } as never,
    'demo',
  );

  const mount = async (owner: PreviewPanelContentOwner) => {
    render(
      h(SlotOutlet, {name: 'preview.panel.content', kind: 'chain', owner}, {default: () => 'HOST'}),
      root,
    );
    await nextTick();
    await nextTick();
    return collectText();
  };

  const base: PreviewPanelContentOwner = {
    kind: 'file',
    isDark: false,
    sessionId: 1,
    tab: {key: 'file:a', kind: 'file', targetId: 'report.pdf', title: 'report.pdf'},
    tabs: [],
    actions: {
      activateTab: () => undefined,
      closeTab: () => undefined,
      createNewTab: () => undefined,
      sendToChat: () => undefined,
      openTab: () => undefined,
    },
  };

  assert.match(await mount(base), /^file:report\.pdf$/, 'select 命中时必须由插件渲染');
  assert.equal(
    await mount({...base, tab: {key: 'file:b', kind: 'file', targetId: 'a.ts', title: 'a.ts'}}),
    'HOST',
    'select 未命中时必须回落宿主内置视图',
  );
  render(null, root);
});

test('标签图标 keyed 槽位：按类型分派，未命中回落宿主图标', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  declarePreviewPanelSlots(globalSlotRegistry);
  globalSlotRegistry.contribute(
    'preview.tab.icon',
    {key: 'file-icon', entryKey: 'file', component: label('PLUGIN')} as never,
    'demo',
  );

  const mount = async (kind: 'file' | 'plan') => {
    render(
      h(
        SlotOutlet,
        {
          name: 'preview.tab.icon',
          kind: 'keyed',
          entryKey: kind,
          owner: {kind, isDark: false, tab: {key: `${kind}:x`, kind, targetId: 'x', title: 'x'}},
        },
        {default: () => 'HOST'},
      ),
      root,
    );
    await nextTick();
    await nextTick();
    return collectText();
  };

  assert.equal(await mount('file'), 'PLUGIN');
  assert.equal(await mount('plan'), 'HOST');
  render(null, root);
});

test('顶栏与文件工具栏 list 槽位：多个插件按 order 稳定排列', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  declarePreviewPanelSlots(globalSlotRegistry);
  globalSlotRegistry.contribute('preview.panel.topbarActions', {key: 'b', order: 20, component: label('B')} as never, 'p1');
  globalSlotRegistry.contribute('preview.panel.topbarActions', {key: 'a', order: 10, component: label('A')} as never, 'p2');

  render(
    h(SlotOutlet, {
      name: 'preview.panel.topbarActions',
      kind: 'list',
      owner: {isDark: false, kind: 'file', sessionId: null, treeVisible: true},
    }),
    root,
  );
  await nextTick();
  await nextTick();
  assert.equal(collectText(), 'AB');
  render(null, root);
});
