import assert from 'node:assert/strict';
import test from 'node:test';
import type {DefineComponent} from 'vue';
import {createRenderer, nextTick} from 'vue';
import {loadComponent} from './helpers/sfcModule';
import {setPreference} from '../src/i18n';
import {FILE_PREVIEW_KEY} from '../src/types/filePreview';

setPreference('zh-CN');

interface Element {
  tag: string;
  text: string;
  props: Record<string, any>;
  children: Element[];
  parent: Element | null;
  addEventListener: (...args: any[]) => void;
  removeEventListener: (...args: any[]) => void;
}

function element(tag: string, text = ''): Element {
  return {tag, text, props: {}, children: [], parent: null,
    addEventListener() {}, removeEventListener() {}};
}

function text(node: Element): string {
  if (node.tag === '#comment') return '';
  return node.text + node.children.map(text).join('');
}

function findAll(node: Element, predicate: (value: Element) => boolean, out: Element[] = []): Element[] {
  if (predicate(node)) out.push(node);
  for (const child of node.children) findAll(child, predicate, out);
  return out;
}

function renderer() {
  return createRenderer<Element, Element>({
    createElement: tag => element(tag),
    createText: value => element('#text', value),
    createComment: value => element('#comment', value),
    setText: (node, value) => { node.text = value; },
    setElementText: (node, value) => { node.text = value; node.children = []; },
    parentNode: node => node.parent,
    nextSibling: node => node.parent?.children[node.parent.children.indexOf(node) + 1] ?? null,
    patchProp: (node, key, _old, value) => { node.props[key] = value; Object.assign(node, {[key]: value}); },
    insert: (node, parent, anchor = null) => {
      if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1);
      node.parent = parent;
      const index = anchor ? parent.children.indexOf(anchor) : -1;
      if (index < 0) parent.children.push(node); else parent.children.splice(index, 0, node);
    },
    remove: node => {
      if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1);
      node.parent = null;
    }
  });
}

/** 后端随轮次视图下发的清单（`TurnViewVO.fileChanges` 同形）。 */
const ITEMS = [
  {filePath: '/ws/src/a.ts', plusLines: 5, minusLines: 2, edits: 2, created: false,
    executionId: 'e1', recordId: 'r1', diffAvailable: true},
  // 第二行 diffAvailable=false：后端重放不出差异（例如基线已过期），不是「历史轮次」。
  {filePath: '/ws/README.md', plusLines: 3, minusLines: 0, edits: 1, created: true,
    executionId: 'e1', recordId: 'r2', diffAvailable: false}
];

interface Mounted {
  root: Element;
  opened: {path: string; edit: any}[];
  requests: string[];
}

/**
 * 一次真实挂载：清单**只从 props 来**。
 *
 * <p>桩住的 {@code fetch} 不是装饰 —— 它记录「卡片有没有偷偷发请求」。
 * 曾经这里挂载后自己请求 `/a/file-edits/turns/{id}/summary`，于是加载会话时卡片迟到、
 * 列表高度二次增长，视图被强行顶走一段。这条契约必须在用例里钉住。</p>
 */
async function mountCard(t: test.TestContext, items: any[] | null = ITEMS): Promise<Mounted> {
  const component = (await loadComponent('components/chat/TurnFileChangeCard.vue', t)) as DefineComponent;
  const requests: string[] = [];
  const previousFetch = globalThis.fetch;
  globalThis.fetch = (async (input: any) => {
    requests.push(String(input));
    throw new Error('卡片不得自行发请求：清单必须随轮次视图同帧到达');
  }) as any;
  t.after(() => { globalThis.fetch = previousFetch; });

  const opened: {path: string; edit: any}[] = [];
  const app = renderer().createApp(component, {items, sessionId: 's1', isDark: true});
  app.provide(FILE_PREVIEW_KEY, (request: {sessionId?: string; path: string; edit?: any}) => opened.push({path: request.path, edit: request.edit}));
  const root = element('root');
  app.mount(root);
  t.after(() => app.unmount());
  await nextTick();
  return {root, opened, requests};
}

test('TurnFileChangeCard：清单来自 props，同一文件只渲染一行并显示净改动', async (t) => {
  const {root} = await mountCard(t);

  const rows = findAll(root, node => node.props['data-testid'] === 'turn-file-changes-row');
  assert.equal(rows.length, 2, '后端已合并同文件，前端不得再拆行');
  assert.match(text(rows[0]), /a\.ts/);
  assert.match(text(rows[0]), /\+5/);
  assert.match(text(rows[0]), /-2/);
  // 不再渲染「N 次编辑」徽标。
  assert.doesNotMatch(text(rows[0]), /次编辑/);
  assert.doesNotMatch(text(rows[1]), /次编辑/);
  // 新建文件以灰色文字「· 新」标注，不再使用绿色徽标。
  const createdMark = findAll(rows[1], node => node.props['data-testid'] === 'turn-file-changes-created');
  assert.equal(createdMark.length, 1);
  assert.equal(text(createdMark[0]), '· 新');
  assert.doesNotMatch(String(createdMark[0].props.class ?? ''), /bg-lx-success/);
});

test('TurnFileChangeCard：已删除文件将文件名置灰且不渲染已删除徽标，未删除用纯黑不加粗', async (t) => {
  const {root} = await mountCard(t, [
    {...ITEMS[0], deleted: true},
    {...ITEMS[1], deleted: false},
  ]);

  const names = findAll(root, node => node.props['data-testid'] === 'turn-file-changes-name');
  assert.equal(names.length, 2);
  assert.match(String(names[0].props.class ?? ''), /text-lx-faint/);
  assert.match(String(names[1].props.class ?? ''), /text-lx-primary/);
  assert.match(String(names[1].props.class ?? ''), /font-normal/);
  assert.equal(findAll(root, node => node.props['data-testid'] === 'turn-file-changes-deleted').length, 0);
});

test('TurnFileChangeCard：不自行请求汇总，数据只走 props', async (t) => {
  const {requests} = await mountCard(t);

  assert.deepEqual(requests, [], '卡片挂载后不得再发任何请求（否则清单会迟到并二次撑高列表）');
});

test('TurnFileChangeCard：点行带着记录定位打开差异视图，不可点开的行没有入口', async (t) => {
  const {root, opened} = await mountCard(t);

  const rows = findAll(root, node => node.props['data-testid'] === 'turn-file-changes-row');
  rows[0].props.onClick();
  assert.deepEqual(opened, [{path: '/ws/src/a.ts', edit: {executionId: 'e1', recordId: 'r1'}}],
    '最新轮次有差异正文，点行必须带着两个标识');

  // 第二行 diffAvailable=false（后端重放不出差异）：点了也不能打开一个空白面板。
  rows[1].props.onClick?.();
  assert.equal(opened.length, 1, '差异不可用的行不得打开预览');
});

test('TurnFileChangeCard：空清单整卡不渲染，不占位', async (t) => {
  const {root} = await mountCard(t, []);

  assert.equal(findAll(root, node => node.props['data-testid'] === 'turn-file-changes').length, 0);
});

test('TurnFileChangeCard：执行标识唯一时给回滚入口，混了两个执行就不给', async (t) => {
  const single = await mountCard(t);
  const buttons = findAll(single.root, node => node.props['data-testid'] === 'turn-file-changes-rollback');
  assert.equal(buttons.length, 1, '同一执行才允许整批回滚');
  assert.match(text(buttons[0]), /回滚/);

  // 数据异常（一卡两个执行）时宁可不给入口：按钮会把回滚落到「别人的执行」上。
  const mixed = await mountCard(t, [...ITEMS, {...ITEMS[0], filePath: '/ws/b.ts', executionId: 'e2'}]);
  assert.equal(findAll(mixed.root,
    node => node.props['data-testid'] === 'turn-file-changes-rollback').length, 0);
});

test('TurnFileChangeCard：审查入口打开首个可看差异的行，全都没差异时不给入口', async (t) => {
  const {root, opened} = await mountCard(t);

  const buttons = findAll(root, node => node.props['data-testid'] === 'turn-file-changes-review');
  assert.equal(buttons.length, 1, '有差异正文时才给审查入口');
  assert.match(text(buttons[0]), /审查/);
  buttons[0].props.onClick();
  assert.equal(opened.length, 1);
  assert.equal(opened[0].path, '/ws/src/a.ts', '审查从第一份可看的差异进面板，右侧清单随请求带过去');

  // 整轮都重放不出差异：审查按钮不给，免点开一块空白面板。
  const blank = await mountCard(t, ITEMS.map(item => ({...item, diffAvailable: false})));
  assert.equal(findAll(blank.root,
    node => node.props['data-testid'] === 'turn-file-changes-review').length, 0);
});

test('TurnFileChangeCard：挂载后不进入勾选态，勾选框只在点入口后出现', async (t) => {
  const {root} = await mountCard(t);

  assert.equal(findAll(root, node => node.props['data-testid'] === 'turn-file-change-check').length, 0,
    '勾选框是显式动作之后才有的，不能一挂载就摆在清单里');
  assert.equal(findAll(root, node => node.props['data-testid'] === 'turn-file-changes-rollback-actions').length, 0,
    '确认条同样只在勾选态出现');
});

test('TurnFileChangeCard：「已回滚」标记只来自后端 rolledBack，不在前端推断', async (t) => {
  const {root} = await mountCard(t, [
    {...ITEMS[0], rolledBack: true},
    {...ITEMS[1]}
  ]);

  const rows = findAll(root, node => node.props['data-testid'] === 'turn-file-changes-row');
  assert.equal(findAll(rows[0], node => node.props['data-testid'] === 'turn-file-changes-rolled-back').length, 1);
  assert.match(text(rows[0]), /已回滚/);
  assert.equal(findAll(rows[1], node => node.props['data-testid'] === 'turn-file-changes-rolled-back').length, 0);
});
