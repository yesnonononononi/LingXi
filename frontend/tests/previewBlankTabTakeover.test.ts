import assert from 'node:assert/strict';
import {test, type TestContext} from 'node:test';
import {computed, nextTick, ref, watch} from 'vue';
import {useUnifiedPreviewTabs} from '../src/composables/useUnifiedPreviewTabs';
import {openPluginTab, resetPluginTabs} from '../src/plugins/pluginPreviewTabs';
import type {ChatSession} from '../src/types/chat';
import type {ProjectPagePreviewApi, ProjectPageTab} from '../src/types/projectPagePreview';

interface Harness {
  host: ReturnType<typeof useUnifiedPreviewTabs>;
  tabs: ReturnType<typeof ref<ProjectPageTab[]>>;
  activeTabId: ReturnType<typeof ref<string>>;
  open: ReturnType<typeof ref<boolean>>;
  closeCalls: string[];
  createCalls: number;
}

function installDesktopProjectPageBridge(t: TestContext): void {
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
  Object.defineProperty(globalThis, 'window', {
    configurable: true,
    value: {
      desktopAPI: {
        projectPage: {
          command: () => Promise.resolve({ok: true, data: {}}),
        },
      },
    },
  });
  t.after(() => {
    if (previous) Object.defineProperty(globalThis, 'window', previous);
    else Reflect.deleteProperty(globalThis, 'window');
  });
}

function createBlankPageTab(id: string, patch: Partial<ProjectPageTab> = {}): ProjectPageTab {
  return {
    id,
    url: '',
    title: '',
    favicon: '',
    loadState: 'idle',
    isLoading: false,
    errorCode: 0,
    errorDescription: '',
    canGoBack: false,
    canGoForward: false,
    ...patch,
  };
}

function buildHost(initial: Partial<ProjectPageTab>[] = []): Harness {
  resetPluginTabs();
  let seq = initial.length;
  const open = ref(initial.length > 0);
  const tabs = ref(initial.map((patch, index) => createBlankPageTab(`page-${index + 1}`, patch)));
  const activeTabId = ref<string>(tabs.value[0]?.id ?? '');
  const closeCalls: string[] = [];
  const harness: Harness = {
    host: undefined as unknown as ReturnType<typeof useUnifiedPreviewTabs>,
    tabs,
    activeTabId,
    open,
    closeCalls,
    createCalls: 0,
  };

  const createTab = (): void => {
    harness.createCalls += 1;
    const next = createBlankPageTab(`page-${++seq}`);
    tabs.value = [...tabs.value, next];
    activeTabId.value = next.id;
  };

  watch(open, value => {
    if (value && tabs.value.length === 0) {
      createTab();
    }
  }, {flush: 'sync'});

  const pagePreview = {
    open,
    tabs,
    activeTabId,
    activeTab: computed(() => tabs.value.find(tab => tab.id === activeTabId.value)),
    addressInput: computed(() => ''),
    committedUrl: computed(() => ''),
    loadState: computed(() => 'idle'),
    generation: ref(1),
    addressError: ref(''),
    statusText: computed(() => ''),
    diagnoseText: computed(() => ''),
    openAddress: () => undefined,
    updateAddress: () => undefined,
    createTab,
    activateTab: (id: string) => { activeTabId.value = id; },
    closeTab: (id: string) => {
      closeCalls.push(id);
      const index = tabs.value.findIndex(tab => tab.id === id);
      if (index === -1) return;
      const remaining = tabs.value.filter(tab => tab.id !== id);
      tabs.value = remaining;
      if (activeTabId.value === id) {
        activeTabId.value = remaining[index]?.id ?? remaining[index - 1]?.id ?? '';
      }
    },
    goBack: () => undefined,
    goForward: () => undefined,
    reload: () => undefined,
    stop: () => undefined,
    showWithAgent: () => undefined,
    dismissAgentGlow: () => undefined,
    pauseAgent: () => undefined,
    resumeAgent: () => undefined,
    hide: () => { open.value = false; },
    close: () => {
      open.value = false;
      tabs.value = [];
      activeTabId.value = '';
    },
    updateLayout: () => undefined,
    applyState: () => undefined,
  } as unknown as ProjectPagePreviewApi;

  harness.host = useUnifiedPreviewTabs({
    fileTabs: ref([]),
    activeFileId: ref(''),
    filePreviewOpen: ref(false),
    openFilePreview: () => undefined,
    closeFileTab: () => undefined,
    pagePreview,
    sessions: () => [] as readonly ChatSession[],
    t: key => key,
  });
  return harness;
}

test('空白浏览页当前时，插件标签顶掉它的位子并关闭主进程空白页：只剩插件标签、激活是插件', async () => {
  const {host, tabs, closeCalls} = buildHost([{url: ''}]);
  await nextTick();
  assert.equal(host.activeTabKey.value, 'page:page-1');

  openPluginTab('demo-plugin', {id: 'pane-1', title: '示例插件'});
  await nextTick();

  assert.deepEqual(closeCalls, ['page-1'], '被顶掉的空白页应直接关闭，避免残留隐藏子 WebView');
  assert.equal(tabs.value.length, 0, '主进程关闭最后一张空白页后不再自动补建');
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:demo-plugin:pane-1'], '空白浏览页必须退场，不能并排');
  assert.equal(host.activeTabKey.value, 'plugin:demo-plugin:pane-1', '必须切到插件标签（否则用户点完还停在空白页）');
});

test('已导航的浏览页不被顶掉：插件标签并排加在后面', async () => {
  const {host, closeCalls} = buildHost([{url: 'https://example.com'}]);
  await nextTick();

  openPluginTab('demo-plugin', {id: 'pane-1', title: '示例插件'});
  await nextTick();

  assert.deepEqual(closeCalls, []);
  assert.deepEqual(
    host.unifiedTabs.value.map(tab => tab.key),
    ['page:page-1', 'plugin:demo-plugin:pane-1'],
    '正在看的页面不能被吞掉',
  );
  assert.equal(host.activeTabKey.value, 'plugin:demo-plugin:pane-1');
});

test('插件标签与空白页共存时，关闭空白页能彻底删除，且之后仍可点击新建标签页', async t => {
  installDesktopProjectPageBridge(t);
  const harness = buildHost([]);
  const {host, tabs, closeCalls} = harness;
  await nextTick();

  openPluginTab('lingxi-terminal', {id: 'shell', title: '终端'});
  await nextTick();
  host.createNewTab();
  await nextTick();

  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:lingxi-terminal:shell', 'page:page-1']);
  assert.equal(host.activeTabKey.value, 'page:page-1');

  const blankTab = host.unifiedTabs.value.find(tab => tab.key === 'page:page-1');
  assert.ok(blankTab);
  host.closeUnifiedTab(blankTab);
  await nextTick();

  assert.deepEqual(closeCalls, ['page-1']);
  assert.equal(tabs.value.length, 0, '关闭空白页后不应再补建空白页');
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:lingxi-terminal:shell']);
  assert.equal(host.activeTabKey.value, 'plugin:lingxi-terminal:shell');
  assert.equal(host.previewPanelOpen.value, true);

  host.createNewTab();
  await nextTick();

  assert.equal(tabs.value.length, 1, '删光网页标签后点新建应能重新创建空白页');
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:lingxi-terminal:shell', 'page:page-2']);
  assert.equal(host.activeTabKey.value, 'page:page-2');
});

test('仅剩唯一空白页时关闭该标签，销毁页面并收起面板', async () => {
  const {host, tabs, closeCalls} = buildHost([{url: ''}]);
  await nextTick();

  const blankTab = host.unifiedTabs.value.find(tab => tab.key === 'page:page-1');
  assert.ok(blankTab);
  host.closeUnifiedTab(blankTab);
  await nextTick();

  assert.deepEqual(closeCalls, ['page-1']);
  assert.equal(tabs.value.length, 0);
  assert.deepEqual(host.unifiedTabs.value, []);
  assert.equal(host.activeTabKey.value, '');
  assert.equal(host.previewPanelOpen.value, false);
});

test('空白浏览页点击「文件」卡片时原地替换为「文件预览」标签并单实例复用', async t => {
  installDesktopProjectPageBridge(t);
  const {host, tabs, closeCalls} = buildHost([{url: ''}]);
  await nextTick();
  assert.equal(host.activeTabKey.value, 'page:page-1');

  host.handleNewTabAction({type: 'files', tabId: ''});
  await nextTick();

  assert.deepEqual(closeCalls, ['page-1'], '被替换的空白浏览页应同步关闭');
  assert.equal(tabs.value.length, 0);
  assert.deepEqual(host.unifiedTabs.value.map(tab => ({key: tab.key, kind: tab.kind, title: tab.title})), [
    {key: 'files:workspace', kind: 'files', title: 'filePreview.filesTabTitle'},
  ]);
  assert.equal(host.activeTabKey.value, 'files:workspace');

  // 再开一张空白页后再次点击「文件」卡片：顶掉空白页并复用已有「文件预览」标签
  host.createNewTab();
  await nextTick();
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['files:workspace', 'page:page-2']);

  host.handleNewTabAction({type: 'files', tabId: ''});
  await nextTick();
  assert.deepEqual(closeCalls, ['page-1', 'page-2']);
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['files:workspace']);
  assert.equal(host.activeTabKey.value, 'files:workspace');

  const filesTab = host.unifiedTabs.value[0]!;
  host.closeUnifiedTab(filesTab);
  await nextTick();
  assert.deepEqual(host.unifiedTabs.value, []);
  assert.equal(host.previewPanelOpen.value, false);
});
