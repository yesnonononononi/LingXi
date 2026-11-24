import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {effectScope, ref} from 'vue';
import {useWorkspaceFileTree} from '../src/composables/useWorkspaceFileTree';
import type {WorkspaceDirEntry} from '../src/types/filePreview';

/**
 * 工作区文件浏览标签的守卫。
 *
 * <p>只钉两件容易静默坏掉的事：树按需列目录（连同「已加载不重复请求」）、
 * 以及 files 标签从卡片到面板的接线。样式与文案不在这里守。</p>
 */

const ROOT = path.resolve(import.meta.dirname, '..');
const read = (relative: string): string => fs.readFileSync(path.join(ROOT, relative), 'utf8');

interface StubApi {
  listPreviewDir?: (request: { sessionId: string; path: string; offset?: number }) => Promise<unknown>;
  searchPreviewFiles?: (request: { sessionId: string; keyword: string }) => Promise<unknown>;
}

const ok = <T>(data: T) => ({ok: true as const, data});
const flush = () => new Promise<void>(resolve => setImmediate(resolve));
const wait = (ms: number) => new Promise<void>(resolve => setTimeout(resolve, ms));

/** 目录内容按主进程口径给出：目录在前、同类按名字排序。 */
const TREE: Record<string, WorkspaceDirEntry[]> = {
  '': [
    {name: 'src', path: 'src', dir: true},
    {name: 'a.ts', path: 'a.ts', dir: false}
  ],
  src: [
    {name: 'chat', path: 'src/chat', dir: true},
    {name: 'main.ts', path: 'src/main.ts', dir: false}
  ],
  'src/chat': []
};

/** 主进程分页口径：按 offset 切一页，`total` 是可浏览总数。 */
const PAGE = 200;
const page = (request: { path: string; offset?: number }, all: WorkspaceDirEntry[]) => {
  const offset = request.offset ?? 0;
  const entries = all.slice(offset, offset + PAGE);
  return ok({path: request.path, entries, total: all.length, hasMore: offset + entries.length < all.length, capped: false});
};

function fixture(api: StubApi, sessionId = '1001') {
  (globalThis as unknown as {window: unknown}).window = {
    electronAPI: api,
    location: {origin: 'http://localhost:5173'},
    setTimeout,
    clearTimeout
  };
  const session = ref(sessionId);
  const scope = effectScope();
  const feed = scope.run(() => useWorkspaceFileTree(() => session.value))!;
  return {session, scope, feed};
}

test('目录树按需列目录：挂载只读根目录，展开才读子目录，已加载的不重复请求', async () => {
  const calls: string[] = [];
  const {feed, scope} = fixture({
    listPreviewDir: async (request) => {
      calls.push(request.path);
      return page(request, TREE[request.path] ?? []);
    }
  });
  // 先读一次（界面的真实顺序：挂载即渲染空树，数据随后到），用来钉「写回必须经过 ref」——
  // 拿到节点原对象再改字段不会触发响应式，这一读之后树就会永远停在空。
  assert.equal(feed.rows.value.length, 0, '挂载瞬间还是空树');
  await flush();
  assert.deepEqual(calls, [''], '挂载只允许读一次根目录');
  assert.deepEqual(feed.rows.value.map(row => row.name), ['src', 'a.ts']);
  assert.deepEqual(feed.rows.value.map(row => row.depth), [0, 0]);

  feed.toggleDir('src');
  await flush();
  assert.deepEqual(calls, ['', 'src'], '展开才请求子目录');
  assert.deepEqual(feed.rows.value.map(row => `${row.depth}:${row.name}`), ['0:src', '1:chat', '1:main.ts', '0:a.ts']);

  feed.toggleDir('src');
  feed.toggleDir('src');
  await flush();
  assert.deepEqual(calls, ['', 'src'], '折叠再展开不能重复请求已加载的目录');
  scope.stop();
});

test('空目录给占位行，不是「什么都没有」', async () => {
  const {feed, scope} = fixture({
    listPreviewDir: async (request) => page(request, TREE[request.path] ?? [])
  });
  await flush();
  feed.toggleDir('src');
  await flush();
  feed.toggleDir('src/chat');
  await flush();
  const placeholder = feed.rows.value.find(row => row.placeholder);
  assert.ok(placeholder, '展开的空目录必须有一行可读的占位');
  assert.equal(placeholder.depth, 2);
  scope.stop();
});

test('大目录分页：首屏一页 + 「显示更多」按 offset 追加，到底后不再请求', async () => {
  const big = Array.from({length: 450}, (_, index) => ({
    name: `file-${String(index).padStart(3, '0')}.ts`,
    path: `big/file-${String(index).padStart(3, '0')}.ts`,
    dir: false
  }));
  const requests: Array<{path: string; offset: number}> = [];
  const {feed, scope} = fixture({
    listPreviewDir: async (request) => {
      const content = request.path === '' ? [{name: 'big', path: 'big', dir: true}] : big;
      requests.push({path: request.path, offset: request.offset ?? 0});
      return page(request, content);
    }
  });
  await flush();
  feed.toggleDir('big');
  await flush();
  const firstPage = feed.rows.value.filter(row => row.path.startsWith('big/file-'));
  assert.equal(firstPage.length, 200, '大目录首屏只渲染一页，不是整目录');
  const more = feed.rows.value.find(row => row.more);
  assert.ok(more, '还有剩余条目时必须给「显示更多」');
  assert.equal(more.parentPath, 'big', '「显示更多」必须指向所属目录');

  feed.loadMore('big');
  await flush();
  assert.equal(feed.rows.value.filter(row => row.path.startsWith('big/file-')).length, 400, '翻页是在已有条目后追加');
  feed.loadMore('big');
  await flush();
  assert.equal(feed.rows.value.filter(row => row.path.startsWith('big/file-')).length, 450, '最后一页按剩余条数收敛');
  assert.ok(!feed.rows.value.some(row => row.more), '到底之后不再显示「显示更多」');
  assert.deepEqual(requests, [
    {path: '', offset: 0},
    {path: 'big', offset: 0},
    {path: 'big', offset: 200},
    {path: 'big', offset: 400}
  ], '翻页偏移必须是已加载条数，到底后不再发请求');
  scope.stop();
});

test('筛选走主进程递归搜索，清空关键词回到树', async () => {
  const searched: string[] = [];
  const {feed, scope} = fixture({
    listPreviewDir: async (request) => page(request, TREE[request.path] ?? []),
    searchPreviewFiles: async (request) => {
      searched.push(request.keyword);
      return ok({results: [{name: 'deep.ts', path: 'src/chat/deep.ts', dir: false}], truncated: false});
    }
  });
  await flush();
  feed.keyword.value = 'deep';
  await wait(320);
  assert.deepEqual(searched, ['deep']);
  assert.deepEqual(feed.rows.value.map(row => `${row.name}@${row.path}`), ['deep.ts@src/chat/deep.ts']);

  feed.keyword.value = '';
  await wait(320);
  assert.deepEqual(feed.rows.value.map(row => row.name), ['src', 'a.ts'], '清空筛选必须回到目录树，而不是空白');
  scope.stop();
});

test('切换会话后，旧会话晚到的目录结果不能覆盖新树', async () => {
  let releaseOld: (() => void) | undefined;
  const {session, feed, scope} = fixture({
    listPreviewDir: async (request) => {
      if (request.sessionId === '1001') {
        await new Promise<void>(resolve => { releaseOld = resolve; });
        return page(request, [{name: 'old.ts', path: 'old.ts', dir: false}]);
      }
      return page(request, [{name: 'new.ts', path: 'new.ts', dir: false}]);
    }
  });
  session.value = '2002';
  await flush();
  releaseOld?.();
  await flush();
  assert.deepEqual(feed.rows.value.map(row => row.name), ['new.ts'], '旧会话结果必须被丢弃');
  scope.stop();
});

test('主进程分页切片：末页收敛、offset 越界、超出可浏览上限', async () => {
  const {createRequire} = await import('node:module');
  const require = createRequire(import.meta.url);
  const {paginateDirectory} = require('../electron/file-preview.cjs') as {
    paginateDirectory: (entries: WorkspaceDirEntry[], offset: number) => {
      entries: WorkspaceDirEntry[]; total: number; hasMore: boolean;
    };
  };
  const entries = Array.from({length: 450}, (_, index) => ({
    name: `f${index}.ts`, path: `f${index}.ts`, dir: false
  }));

  const first = paginateDirectory(entries, 0);
  assert.equal(first.entries.length, 200);
  assert.equal(first.total, 450);
  assert.equal(first.hasMore, true);

  const last = paginateDirectory(entries, 400);
  assert.equal(last.entries.length, 50, '末页只回剩余条数');
  assert.equal(last.hasMore, false, '末页不能再报「还有更多」');

  const beyond = paginateDirectory(entries, 600);
  assert.equal(beyond.entries.length, 0);
  assert.equal(beyond.hasMore, false, 'offset 越界必须收敛，不能无限翻页');

  const huge = Array.from({length: 5000}, (_, index) => ({
    name: `h${index}.ts`, path: `h${index}.ts`, dir: false
  }));
  const capped = paginateDirectory(huge, 1800);
  assert.equal(capped.total, 2000, '超出可浏览上限时 total 封顶');
  assert.equal(capped.entries.length, 200);
  assert.equal(capped.hasMore, false, '到可浏览上限就到底，别让人一直点');
});

test('只剩最后一条也要能翻出来（分页边界）', async () => {
  const entries = Array.from({length: 201}, (_, index) => ({
    name: `only-${index}.ts`, path: `edge/only-${index}.ts`, dir: false
  }));
  const {feed, scope} = fixture({
    listPreviewDir: async (request) => page(request, request.path === ''
      ? [{name: 'edge', path: 'edge', dir: true}]
      : entries)
  });
  await flush();
  feed.toggleDir('edge');
  await flush();
  assert.equal(feed.rows.value.filter(row => row.path.startsWith('edge/only-')).length, 200);
  assert.ok(feed.rows.value.some(row => row.more), '剩 1 条也必须留「显示更多」');
  feed.loadMore('edge');
  await flush();
  assert.equal(feed.rows.value.filter(row => row.path.startsWith('edge/only-')).length, 201, '最后一条不能丢');
  assert.ok(!feed.rows.value.some(row => row.more));
  scope.stop();
});

test('搜索遍历：时间预算到点回已找到的，被取代时立刻退出', async () => {
  const fsMod = await import('node:fs');
  const os = await import('node:os');
  const {createRequire} = await import('node:module');
  const require = createRequire(import.meta.url);
  const {walkWorkspace} = require('../electron/file-preview.cjs') as {
    walkWorkspace: (root: string, keyword: string, options: {
      budgetMs: number; isStale: () => boolean;
    }) => Promise<{ results: WorkspaceDirEntry[]; truncated: boolean; partial: boolean }>;
  };
  const root = fsMod.mkdtempSync(path.join(os.tmpdir(), 'lx-walk-'));
  try {
    for (let index = 0; index < 5; index += 1) {
      fsMod.mkdirSync(path.join(root, `dir-${index}`));
      fsMod.writeFileSync(path.join(root, `dir-${index}`, `hit-${index}.ts`), '');
    }
    fsMod.writeFileSync(path.join(root, 'hit-root.ts'), '');

    const complete = await walkWorkspace(root, 'hit', {budgetMs: 10_000, isStale: () => false});
    assert.equal(complete.results.length, 6, '预算充足时必须扫完整棵树');
    assert.equal(complete.partial, false);

    const expired = await walkWorkspace(root, 'hit', {budgetMs: -1, isStale: () => false});
    assert.equal(expired.partial, true, '预算为负必须立刻标记为部分结果');
    assert.equal(expired.results.length, 0, '一轮都没走完就不该报结果');

    const stale = await walkWorkspace(root, 'hit', {budgetMs: 10_000, isStale: () => true});
    assert.equal(stale.partial, false, '被新搜索取代不算「结果不全」，前端会丢弃这份');
    assert.equal(stale.results.length, 0, '被取代的遍历必须立刻停手');
  } finally {
    fsMod.rmSync(root, {recursive: true, force: true});
  }
});

test('会话工作目录缓存：TTL 内只打一次后端，清空后重新解析', async () => {
  const {createRequire} = await import('node:module');
  const require = createRequire(import.meta.url);
  const module_ = require('../electron/file-preview.cjs') as {
    listWorkspaceDirectory: (request: {sessionId: string; baseUrl: string; path: string}) => Promise<unknown>;
    clearWorkspaceRootCache: () => void;
  };
  module_.clearWorkspaceRootCache();
  const requested: string[] = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (input: string) => {
    requested.push(String(input));
    const body = String(input).includes('/session/')
      ? {code: 1, data: {workspaceId: 77}}
      : {code: 1, data: {hostDir: path.resolve(import.meta.dirname)}};
    return {ok: true, json: async () => body} as unknown as Response;
  }) as typeof fetch;
  try {
    const request = {sessionId: '9001', baseUrl: 'http://localhost:8088', path: ''};
    await module_.listWorkspaceDirectory(request);
    assert.equal(requested.length, 2, '首次解析要打会话 + 工作空间两次');
    await module_.listWorkspaceDirectory(request);
    assert.equal(requested.length, 2, 'TTL 内同一个会话不能再打后端');
    module_.clearWorkspaceRootCache();
    await module_.listWorkspaceDirectory(request);
    assert.equal(requested.length, 4, '清空缓存后必须重新解析');
  } finally {
    globalThis.fetch = originalFetch;
    module_.clearWorkspaceRootCache();
  }
});

test('搜索超时的提示走 partial，不与「条目过多」混用', () => {
  const tree = read('src/components/chat/WorkspaceFileTree.vue');
  assert.match(tree, /searchPartial[\s\S]{0,200}fileBrowser\.searchPartial/, '搜索超时必须有自己的提示');
  const composable = read('src/composables/useWorkspaceFileTree.ts');
  assert.match(composable, /searchPartial\.value = result\.data\.partial/, 'partial 必须从主进程结果透传');
});

test('目录树接线：卡片/工具栏按钮 -> 面板级 treeVisible -> 树只通过宿主入口开文件', () => {
  const newTabView = read('src/components/chat/NewPreviewTabView.vue');
  assert.match(newTabView, /data-testid="new-tab-open-files"[\s\S]{0,240}emit\('openFiles'\)/, '新标签页必须有「文件」卡片');

  const panel = read('src/components/chat/FilePreviewPanel.vue');
  assert.match(
    panel,
    /<SlotOutlet\s+v-if="showTree"[\s\S]{0,320}<WorkspaceFileTree[\s\S]{0,320}:sessionId="props\.sessionId"/,
    '面板必须把树渲染成自己的右侧列（槽位默认内容也要带 showTree 闸门）',
  );
  assert.match(panel, /class="topbar-actions">[\s\S]{0,600}v-if="!treeVisible"[\s\S]{0,260}data-testid="file-preview-tree-toggle"[\s\S]{0,420}emit\('toggleTree'\)/, '树关着时面板顶栏必须留一个展开入口（页面/设计/计划模式没有文件工具栏）');
  assert.doesNotMatch(panel, /class="tree-toggle is-active"/, '收展按钮不再常驻工具栏（已挪进树顶部）');
  assert.match(panel, /const showTree = computed<boolean>\(\(\) => props\.treeVisible\)/, '树对所有模式可用（页面原生视图靠 ResizeObserver 跟着缩，不靠屏蔽）');
  assert.match(panel, /@openFiles="emit\('newTabAction', \{ type: 'files', tabId: activeTargetId \}\)"/, '卡片动作必须交给宿主');
  assert.match(panel, /@toggleTree="emit\('toggleTree'\)"/, '树顶部的收展按钮必须接回宿主');

  const chatView = read('src/views/chat/ChatView.vue');
  assert.match(chatView, /:treeVisible="fileTreeOpen"/, '树的开合态必须由宿主持有');
  assert.match(chatView, /@toggleTree="toggleFileTree"/, '收展按钮必须接回宿主');

  const tree = read('src/components/chat/WorkspaceFileTree.vue');
  assert.match(tree, /inject\(FILE_PREVIEW_KEY, null\)/, '树必须走宿主注入的打开入口');
  assert.match(tree, /data-testid="file-tree-collapse"[\s\S]{0,260}emit\('toggleTree'\)/, '树的顶部最左侧必须有收展按钮');
  assert.doesNotMatch(tree, /electronAPI\?*\.previewFile/, '树不得自己读文件（会绕过标签与行定位）');

  const tabs = read('src/composables/useUnifiedPreviewTabs.ts');
  assert.match(tabs, /payload\.type === 'files'[\s\S]{0,80}openFileTree\(\)/, 'newTabAction 必须处理 files');
  assert.match(tabs, /const openFileTree = \(\): void => \{\n    fileTreeOpen\.value = true;/, '打开树只置标记，不新增标签');
});

test('插件入口卡片顶掉「空白页」：URL 还没输的浏览页也算空白', () => {
  // 宿主 `createNewTab` 走主进程建页（`openPageFromNewTab('')`），所以卡片点下去时当前页是 `page:`，
  // 只认 `new:` 的话插件标签会另开一张、空白页赖在标签条上不走。
  const tabs = read('src/composables/useUnifiedPreviewTabs.ts');
  assert.match(
    tabs,
    /const isBlankTabKey = \(key: string\): boolean => \{[\s\S]{0,420}tab\?\.url\.trim\(\) === ''/,
    '空白页判定必须覆盖「URL 为空的 page: 标签」',
  );
  assert.match(tabs, /const dropBlankTab = \(key: string\): void => \{[\s\S]{0,320}pagePreview\.closeTab\(/, '顶掉空白浏览页要连实体一起关');
  assert.match(tabs, /replaceKey \|\| \(isBlankTabKey\(activeTabKey\.value\)/, '插件 open 的落点必须先判空白页再决定顶掉谁');
  assert.doesNotMatch(tabs, /activeTabKey\.value\.startsWith\('new:'\) \? activeTabKey\.value/, '不得退回「只认 new: 标签」的旧写法');
});
