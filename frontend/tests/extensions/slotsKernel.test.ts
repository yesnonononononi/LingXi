import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {type Component, createRenderer, defineComponent, h, nextTick} from 'vue';
import {loadComponent} from '../helpers/sfcModule';
import {
    CommandRegistry,
    defineEvent,
    EventBus,
    resolveChainMatch,
    resolveHocEntries,
    resolveKeyedEntry,
    resolveListEntries,
    resolveSingleEntry,
    SlotRegistry,
} from '../../src/extensions';

declare module '../../src/extensions/slots/contract' {
  interface SlotMap {
    'test.single': {readonly kind: 'single'; readonly owner: {readonly label?: string}};
    'test.list': {readonly kind: 'list'; readonly owner: {readonly text: string}};
    'test.keyed': {readonly kind: 'keyed'; readonly owner: {readonly value: string}; readonly entryKey: 'alpha' | 'beta'};
    'test.chain': {readonly kind: 'chain'; readonly owner: {readonly count: number}; readonly matched: {readonly doubled: number}};
    'test.hoc': {readonly kind: 'hoc'; readonly owner: {readonly tag?: string}};
  }
}

declare module '../../src/extensions/events/defineEvent' {
  interface ExtEvents {
    'test/notify': {readonly kind: 'emit'; readonly payload: {readonly msg: string}};
    'test/intercept': {readonly kind: 'bail'; readonly payload: {readonly key: string}};
    'test/transform': {readonly kind: 'waterfall'; readonly payload: {text: string}; readonly result: string};
  }
}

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

let registry: SlotRegistry;

beforeEach(() => {
  registry = new SlotRegistry();
});

test('single 槽位：缺省回落内置、多候选不静默覆盖且支持显式选择', () => {
  const CompA = defineComponent({render: () => h('span', 'A')});
  const CompB = defineComponent({render: () => h('span', 'B')});

  // 缺省态
  const empty = resolveSingleEntry(registry.listEntries('test.single'));
  assert.equal(empty.status, 'default');

  // 单一候选胜出
  const disposeA = registry.contribute('test.single', {key: 'main', component: CompA}, 'plugin-a');
  const singleWin = resolveSingleEntry(registry.listEntries('test.single'));
  assert.equal(singleWin.status, 'selected');
  if (singleWin.status === 'selected') {
    assert.equal(singleWin.entry.key, 'plugin-a/main');
  }

  // 多候选竞争且无选择：暴露 conflict（回落内置），绝不静默后写覆盖
  const disposeB = registry.contribute('test.single', {key: 'main', component: CompB}, 'plugin-b');
  const conflict = resolveSingleEntry(registry.listEntries('test.single'));
  assert.equal(conflict.status, 'conflict');
  if (conflict.status === 'conflict') {
    assert.equal(conflict.candidates.length, 2);
  }

  // 显式选择 plugin-a/main
  const selected = resolveSingleEntry(registry.listEntries('test.single'), 'plugin-a/main');
  assert.equal(selected.status, 'selected');
  if (selected.status === 'selected') {
    assert.equal(selected.entry.key, 'plugin-a/main');
  }

  // 显式选择 host/default 回落内置
  const forcedDefault = resolveSingleEntry(registry.listEntries('test.single'), 'host/default');
  assert.equal(forcedDefault.status, 'default');

  // 卸载 B 后恢复单一候选 A；卸载 A 后回落内置
  disposeB();
  assert.equal(resolveSingleEntry(registry.listEntries('test.single')).status, 'selected');
  disposeA();
  assert.equal(resolveSingleEntry(registry.listEntries('test.single')).status, 'default');
});

test('list 槽位按 order 升序与注册序稳定排列', () => {
  const Dummy = defineComponent({render: () => h('div')});
  registry.contribute('test.list', {key: 'c', order: 20, component: Dummy}, 'p1');
  registry.contribute('test.list', {key: 'a', order: 10, component: Dummy}, 'p2');
  registry.contribute('test.list', {key: 'b', order: 10, component: Dummy}, 'p3');

  const resolved = resolveListEntries(registry.listEntries('test.list'));
  assert.deepEqual(resolved.map(item => item.key), ['p2/a', 'p3/b', 'p1/c']);
});

test('keyed 槽位按 entryKey 分派，同 entryKey 冲突装载即抛', () => {
  const CompAlpha = defineComponent({render: () => h('div', 'alpha')});
  const CompAlphaDup = defineComponent({render: () => h('div', 'dup')});

  const dispose = registry.contribute(
    'test.keyed',
    {key: 'alpha-1', entryKey: 'alpha', component: CompAlpha},
    'plugin-a',
  );
  const hit = resolveKeyedEntry(registry.listEntries('test.keyed'), 'alpha');
  assert.equal(hit?.key, 'plugin-a/alpha-1');
  assert.equal(resolveKeyedEntry(registry.listEntries('test.keyed'), 'beta'), undefined);

  assert.throws(
    () =>
      registry.contribute(
        'test.keyed',
        {key: 'alpha-2', entryKey: 'alpha', component: CompAlphaDup},
        'plugin-b',
      ),
    /插件冲突/,
  );

  dispose();
  assert.equal(resolveKeyedEntry(registry.listEntries('test.keyed'), 'alpha'), undefined);
});

test('chain 槽位按 priority 升序执行纯选择器并透传 matched', () => {
  const Low = defineComponent({render: () => h('div', 'low')});
  const High = defineComponent({render: () => h('div', 'high')});

  registry.contribute(
    'test.chain',
    {
      key: 'low-priority',
      priority: 50,
      select: owner => (owner.count > 0 ? {doubled: owner.count * 2} : null),
      component: Low,
    },
    'plugin-low',
  );
  registry.contribute(
    'test.chain',
    {
      key: 'high-priority',
      priority: 200,
      select: owner => (owner.count >= 5 ? {doubled: owner.count * 10} : null),
      component: High,
    },
    'plugin-high',
  );

  // count=5 时 priority=200 先命中（越大越先）
  const matchHigh = resolveChainMatch(registry.listEntries('test.chain'), {count: 5});
  assert.equal(matchHigh?.entry.key, 'plugin-high/high-priority');
  assert.deepEqual(matchHigh?.matched, {doubled: 50});

  // count=2 时 priority=200 返回 null，回落到 priority=50
  const matchLow = resolveChainMatch(registry.listEntries('test.chain'), {count: 2});
  assert.equal(matchLow?.entry.key, 'plugin-low/low-priority');
  assert.deepEqual(matchLow?.matched, {doubled: 4});
});

test('hoc 槽位按 order 与 entryKey 过滤包裹层级', () => {
  const Wrap = defineComponent({render: () => h('div')});
  registry.contribute('test.hoc', {key: 'outer', order: 10, component: Wrap}, 'p1');
  registry.contribute('test.hoc', {key: 'only-a', order: 20, entryKey: 'alpha', component: Wrap}, 'p2');

  assert.deepEqual(
    resolveHocEntries(registry.listEntries('test.hoc'), 'alpha').map(e => e.key),
    ['p1/outer', 'p2/only-a'],
  );
  assert.deepEqual(
    resolveHocEntries(registry.listEntries('test.hoc'), 'beta').map(e => e.key),
    ['p1/outer'],
  );
});

test('slots.inject 响应声明/重声明/卸载且拦截同一槽位重入声明', () => {
  const Dummy = defineComponent({render: () => h('div')});
  let injectRuns = 0;

  // 在 inject 回调中向同一槽位 contribute 是标准用法
  const disposeInject = registry.inject('test.list', () => {
    injectRuns += 1;
    return registry.contribute('test.list', {key: `item-${injectRuns}`, component: Dummy}, 'p1');
  });
  assert.equal(injectRuns, 0);
  assert.equal(registry.listEntries('test.list').length, 0);

  // 声明后立即执行一次
  const disposeDecl1 = registry.declareSlot('test.list', {kind: 'list'});
  assert.equal(injectRuns, 1);
  assert.equal(registry.listEntries('test.list').length, 1);
  assert.equal(registry.listEntries('test.list')[0].key, 'p1/item-1');

  // 重声明时先回收旧产物再重新执行
  const disposeDecl2 = registry.declareSlot('test.list', {kind: 'list'});
  assert.equal(injectRuns, 2);
  assert.equal(registry.listEntries('test.list').length, 1);
  assert.equal(registry.listEntries('test.list')[0].key, 'p1/item-2');

  // 移除声明后自动回收注入产物
  disposeDecl2();
  assert.equal(registry.listEntries('test.list').length, 0);

  // 重入守卫：在 inject 回调内再次 declareSlot 同一槽位必须抛错
  const disposeBadInject = registry.inject('test.single', () => {
    registry.declareSlot('test.single', {kind: 'single'});
  });
  assert.throws(() => registry.declareSlot('test.single', {kind: 'single'}), /重入/);

  disposeBadInject();
  disposeInject();
  disposeDecl1();
});

test('SlotOutlet 支持默认兜底、hoc 包裹与渲染崩溃自动退位回落内置', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();

  registry.declareSlot('test.single', {kind: 'single'});
  registry.declareSlot('test.hoc', {kind: 'hoc'});

  const HocWrap = defineComponent({
    setup(_, {slots}) {
      return () => h('div', ['[', slots.default?.(), ']']);
    },
  });
  const CrashingPlugin = defineComponent({
    setup() {
      throw new Error('插件组件崩溃');
    },
  });

  // 1. 缺省渲染默认插槽
  render(
    h(
      SlotOutlet,
      {name: 'test.single', hoc: 'test.hoc', registry},
      {default: () => 'BUILTIN'},
    ),
    root,
  );
  assert.equal(collectText(), 'BUILTIN');

  // 2. 挂入 hoc 包裹
  const disposeHoc = registry.contribute('test.hoc', {key: 'wrap', component: HocWrap}, 'glass');
  await nextTick();
  assert.equal(collectText(), '[BUILTIN]');

  // 3. 挂入崩溃插件组件：应捕获错误、自动退位并回落 BUILTIN
  registry.contribute('test.single', {key: 'broken', component: CrashingPlugin}, 'bad-plugin');
  await nextTick();
  await nextTick();
  assert.equal(collectText(), '[BUILTIN]');
  assert.equal(registry.listErrors().length, 1);
  assert.equal(registry.listErrors()[0].key, 'bad-plugin/broken');
  assert.equal(registry.listEntries('test.single')[0].abdicated, true);

  disposeHoc();
  render(null, root);
});

test('SlotOutlet list 与 hoc 单条目崩溃时仅隔离该条目，不影响同槽位其它插件与内置内容', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const registry = new SlotRegistry();
  registry.declareSlot('test.list', {kind: 'list'} as never);
  registry.declareSlot('test.hoc', {kind: 'hoc'} as never);

  const OkItem = defineComponent({render: () => h('span', 'OK-ITEM')});
  const BoomItem = defineComponent({
    setup() {
      throw new Error('list item boom');
    },
  });
  const OkHoc = defineComponent({
    setup(_, {slots}) {
      return () => ['(', slots.default?.(), ')'];
    },
  });
  const BoomHoc = defineComponent({
    setup() {
      throw new Error('hoc boom');
    },
  });

  const {root, render, collectText} = createMemoryRenderer();
  registry.contribute('test.list', {key: 'ok', order: 1, component: OkItem}, 'p1');
  registry.contribute('test.list', {key: 'bad', order: 2, component: BoomItem}, 'p2');
  registry.contribute('test.hoc', {key: 'ok-wrap', order: 1, component: OkHoc}, 'p1');
  registry.contribute('test.hoc', {key: 'bad-wrap', order: 2, component: BoomHoc}, 'p2');

  render(
    h(SlotOutlet, {name: 'test.list', kind: 'list', hoc: 'test.hoc', registry}, {default: () => 'BASE'}),
    root,
  );
  await nextTick();
  await nextTick();

  assert.equal(collectText(), '(BASEOK-ITEM)');
  assert.equal(registry.listEntries('test.list')[1].abdicated, true);
  assert.equal(registry.listErrors().length, 2);
  assert.equal(registry.listErrors().some(e => e.key === 'p2/bad-wrap'), true);

  render(null, root);
});

test('EventBus 支持 emit（吞异常）、bail（二态截断上抛）、waterfall（短路与委托）', () => {
  const bus = new EventBus();
  defineEvent('test/notify', 'emit');
  defineEvent('test/intercept', 'bail');
  defineEvent('test/transform', 'waterfall');

  // emit：单点异常记日志不阻断后续
  const seen: string[] = [];
  const origError = console.error;
  console.error = () => {};
  try {
    bus.on('test/notify', () => {
      throw new Error('emit boom');
    });
    bus.on('test/notify', payload => {
      seen.push(payload.msg);
    });
    bus.emit('test/notify', {msg: 'ok'});
    assert.deepEqual(seen, ['ok']);
  } finally {
    console.error = origError;
  }

  // bail：严格 boolean，首个 true 截断
  const trace: string[] = [];
  bus.on('test/intercept', () => {
    trace.push('first');
    return false;
  });
  bus.on('test/intercept', payload => {
    trace.push('second');
    return payload.key === 'Escape';
  });
  bus.on('test/intercept', () => {
    trace.push('third');
    return true;
  });
  assert.equal(bus.bail('test/intercept', {key: 'Escape'}), true);
  assert.deepEqual(trace, ['first', 'second']);

  // waterfall：委托 next 与不调 next 短路
  const d1 = bus.on('test/transform', (payload, next) => {
    payload.text = `[${payload.text}]`;
    return next();
  });
  assert.equal(bus.waterfall('test/transform', {text: 'hi'}, () => 'done'), 'done');

  // prepend 插到最前短路
  const d2 = bus.on('test/transform', () => 'short-circuited', {prepend: true});
  assert.equal(bus.waterfall('test/transform', {text: 'hi'}, () => 'done'), 'short-circuited');
  d2();
  d1();
});

test('CommandRegistry 同 key 或同 name 冲突装载即抛，dispose 后释放', () => {
  const commands = new CommandRegistry();
  const dispose = commands.register({key: 'help', name: 'mycmd', desc: 'desc', run() {}}, 'plugin-a');
  assert.equal(commands.list().length, 1);
  assert.equal(commands.findByName('mycmd')?.key, 'plugin-a/help');

  assert.throws(
    () => commands.register({key: 'other', name: 'mycmd', desc: 'dup name', run() {}}, 'plugin-b'),
    /命令冲突/,
  );
  assert.throws(
    () => commands.register({key: 'help', name: 'other', desc: 'dup key', run() {}}, 'plugin-a'),
    /命令冲突/,
  );

  dispose();
  assert.equal(commands.list().length, 0);
});

test('SlotOutlet chain 的 select 抛错时自动退位并回落下一候选或内置默认', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();
  const localRegistry = new SlotRegistry();
  localRegistry.declareSlot('test.chain', {kind: 'chain'} as never);

  const BadChain = defineComponent({render: () => h('span', 'BAD')});
  const GoodChain = defineComponent({render: () => h('span', 'GOOD')});

  localRegistry.contribute(
    'test.chain',
    {
      key: 'bad',
      priority: 10,
      select: () => {
        throw new Error('chain select boom');
      },
      component: BadChain,
    },
    'bad-plugin',
  );
  localRegistry.contribute(
    'test.chain',
    {
      key: 'good',
      priority: 20,
      select: owner => ((owner as {count?: number}).count === 1 ? {doubled: 2} : null),
      component: GoodChain,
    },
    'good-plugin',
  );

  render(
    h(SlotOutlet, {name: 'test.chain', kind: 'chain', owner: {count: 1}, registry: localRegistry}, {default: () => 'DEFAULT'}),
    root,
  );
  await nextTick();
  assert.equal(collectText(), 'GOOD');
  assert.equal(localRegistry.listEntries('test.chain')[0].abdicated, true);
  assert.equal(localRegistry.listErrors().length, 1);
  assert.equal(localRegistry.listErrors()[0].key, 'bad-plugin/bad');

  render(null, root);
});
