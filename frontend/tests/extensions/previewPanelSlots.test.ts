import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {beforeEach, test} from 'node:test';
import {type Component, createRenderer, defineComponent, h, nextTick} from 'vue';
import {loadComponent} from '../helpers/sfcModule';
import {
    declarePreviewPanelSlots,
    globalSlotRegistry,
    type PreviewNewTabCardOwner,
    type PreviewPanelContentOwner,
    type PreviewPanelOverlayOwner,
    type PreviewPanelTabMenuOwner,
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

test('预览面板扩展点按声明的六种分派语义注册（chain / keyed / list × 5）', () => {
  declarePreviewPanelSlots(globalSlotRegistry);
  const kinds = {
    'preview.panel.content': 'chain',
    'preview.tab.icon': 'keyed',
    'preview.panel.topbarActions': 'list',
    'preview.panel.fileActions': 'list',
    'preview.tab.contextMenu': 'list',
    'preview.panel.overlay': 'list',
    'preview.newTab.cards': 'list',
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
test('标签右键菜单 list 槽位：插件行拿到宿主注入的菜单 owner 与动作', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  declarePreviewPanelSlots(globalSlotRegistry);

  let seen: PreviewPanelTabMenuOwner | null = null;
  const PluginRow = defineComponent({
    props: {tab: {type: Object, required: true}, actions: {type: Object, required: true}},
    setup(props) {
      seen = props as unknown as PreviewPanelTabMenuOwner;
      return () => h('i', `pin:${(props.tab as {title: string}).title}`);
    },
  });
  globalSlotRegistry.contribute('preview.tab.contextMenu', {key: 'pin', component: PluginRow} as never, 'p1');

  let closed = 0;
  const closeMenu = () => {
    closed += 1;
  };
  const tab = {key: 'file:a', kind: 'file', targetId: 'a.ts', title: 'a.ts'} as const;
  render(
    h(SlotOutlet, {
      name: 'preview.tab.contextMenu',
      kind: 'list',
      owner: {
        isDark: false,
        tab,
        tabs: [tab],
        sessionId: null,
        actions: {
          closeTab: () => undefined,
          closeOthers: () => undefined,
          closeAll: () => undefined,
          copyPath: () => undefined,
          closeMenu,
        },
      } satisfies PreviewPanelTabMenuOwner,
    }),
    root,
  );
  await nextTick();
  await nextTick();
  assert.equal(collectText(), 'pin:a.ts', '插件行必须渲染进菜单容器');
  assert.equal(seen?.actions.closeMenu, closeMenu, '插件行必须能用宿主动作收起菜单，不能自己 emit');
  seen?.actions.closeMenu();
  assert.equal(closed, 1);
  render(null, root);
});
test('常驻层 list 槽位：宿主面板在内容区之外始终挂载它，插件自己决定显隐', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  declarePreviewPanelSlots(globalSlotRegistry);

  let seen: PreviewPanelOverlayOwner | null = null;
  const AlwaysMounted = defineComponent({
    props: {activeTabKey: {type: String, required: true}, actions: {type: Object, required: true}},
    setup(props) {
      seen = props as unknown as PreviewPanelOverlayOwner;
      return () => h('i', `overlay:${props.activeTabKey}`);
    },
  });
  globalSlotRegistry.contribute('preview.panel.overlay', {key: 'canvas', component: AlwaysMounted} as never, 'p1');

  render(
    h(SlotOutlet, {
      name: 'preview.panel.overlay',
      kind: 'list',
      owner: {
        isDark: false,
        sessionId: null,
        activeTabKey: 'plugin:demo:canvas',
        tabs: [],
        actions: {
          activateTab: () => undefined,
          closeTab: () => undefined,
          createNewTab: () => undefined,
          sendToChat: () => undefined,
          openTab: () => undefined,
        },
        ensureSession: undefined,
      } satisfies PreviewPanelOverlayOwner,
    }),
    root,
  );
  await nextTick();
  await nextTick();
  assert.equal(collectText(), 'overlay:plugin:demo:canvas', '常驻层必须渲染出插件视图');
  assert.ok(seen, '插件视图必须拿到 owner');
  render(null, root);

  const panel = readFileSync(resolve(process.cwd(), 'src/components/chat/FilePreviewPanel.vue'), 'utf8');
  assert.match(panel, /<SlotOutlet name="preview\.panel\.overlay" kind="list" :owner="overlaySlotProps" \/>/, '面板必须挂载常驻层槽位');
  assert.match(panel, /class="panel-overlay"[\s\S]{0,200}preview\.panel\.overlay/, '常驻层要有自己的一层容器（绝对定位、不吃指针事件）');
  assert.match(panel, /\.panel-overlay \{[^}]*position: absolute;[^}]*pointer-events: none;/, '常驻层必须是覆盖层且默认不吃指针事件，否则会挡住内容区的点击');
});

test('新标签页卡片 list 槽位：插件声明自己的入口卡片，宿主只提供「是哪一页」', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  declarePreviewPanelSlots(globalSlotRegistry);

  let seen: PreviewNewTabCardOwner | null = null;
  const DesignCard = defineComponent({
    props: {tabId: {type: String, required: true}},
    setup(props) {
      seen = props as unknown as PreviewNewTabCardOwner;
      return () => h('i', `card:${props.tabId}`);
    },
  });
  globalSlotRegistry.contribute('preview.newTab.cards', {key: 'design', component: DesignCard} as never, 'p1');

  render(
    h(SlotOutlet, {name: 'preview.newTab.cards', kind: 'list', owner: {isDark: false, tabId: 'new-3'}}),
    root,
  );
  await nextTick();
  await nextTick();
  assert.equal(collectText(), 'card:new-3', '插件卡片必须渲染进工具卡片网格');
  assert.equal(seen?.tabId, 'new-3', '卡片要拿到空白页 id，才能用 replaceKey 原地替换');

  // 没插件贡献时不能冒出空卡片：宿主模板里只有出口，没有内置设计卡片兜底
  globalSlotRegistry.reset();
  declarePreviewPanelSlots(globalSlotRegistry);
  const view = readFileSync(resolve(process.cwd(), 'src/components/chat/NewPreviewTabView.vue'), 'utf8');
  assert.match(view, /<SlotOutlet name="preview\.newTab\.cards" kind="list" :owner="cardSlotProps" \/>/, '新标签页必须挂卡片出口');
  render(null, root);
});

test('标签右键菜单接入：宿主在标签上拦住原生菜单，菜单容器也归宿主', () => {
  const panel = readFileSync(resolve(process.cwd(), 'src/components/chat/FilePreviewPanel.vue'), 'utf8');
  assert.match(
    panel,
    /@contextmenu\.prevent\.stop="openTabMenu\(tab, \$event\)"/,
    '不拦原生菜单，右键标签会弹出浏览器菜单而不是插件可加的菜单',
  );
  assert.match(panel, /<PreviewTabContextMenu[\s\S]{0,220}?:tab="tabMenu\.tab"/, '菜单容器必须由宿主渲染，插件只能往插槽加行');
});
