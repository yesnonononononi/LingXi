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
  listPreviewDir?: (request: { sessionId: string; path: string }) => Promise<unknown>;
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
      return ok({path: request.path, entries: TREE[request.path] ?? [], truncated: false});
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
    listPreviewDir: async (request) => ok({path: request.path, entries: TREE[request.path] ?? [], truncated: false})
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

test('筛选走主进程递归搜索，清空关键词回到树', async () => {
  const searched: string[] = [];
  const {feed, scope} = fixture({
    listPreviewDir: async (request) => ok({path: request.path, entries: TREE[request.path] ?? [], truncated: false}),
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
        return ok({path: '', entries: [{name: 'old.ts', path: 'old.ts', dir: false}], truncated: false});
      }
      return ok({path: '', entries: [{name: 'new.ts', path: 'new.ts', dir: false}], truncated: false});
    }
  });
  session.value = '2002';
  await flush();
  releaseOld?.();
  await flush();
  assert.deepEqual(feed.rows.value.map(row => row.name), ['new.ts'], '旧会话结果必须被丢弃');
  scope.stop();
});

test('目录树接线：卡片/工具栏按钮 -> 面板级 treeVisible -> 树只通过宿主入口开文件', () => {
  const newTabView = read('src/components/chat/NewPreviewTabView.vue');
  assert.match(newTabView, /data-testid="new-tab-open-files"[\s\S]{0,240}emit\('openFiles'\)/, '新标签页必须有「文件」卡片');

  const panel = read('src/components/chat/FilePreviewPanel.vue');
  assert.match(panel, /<WorkspaceFileTree\s+v-if="showTree"[\s\S]{0,200}:sessionId="props\.sessionId"/, '面板必须把树渲染成自己的右侧列');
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
