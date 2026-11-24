import assert from 'node:assert/strict';
import {test} from 'node:test';
import {computed, nextTick, ref} from 'vue';
import {useUnifiedPreviewTabs} from '../src/composables/useUnifiedPreviewTabs';
import {openPluginTab, resetPluginTabs} from '../src/plugins/pluginPreviewTabs';
import type {ChatSession} from '../src/types/chat';
import type {ProjectPagePreviewApi, ProjectPageTab} from '../src/types/projectPagePreview';

interface Harness {
  host: ReturnType<typeof useUnifiedPreviewTabs>;
  tabs: ReturnType<typeof ref<ProjectPageTab[]>>;
  activeTabId: ReturnType<typeof ref<string>>;
  closeCalls: string[];
}

function buildHost(initial: Partial<ProjectPageTab>[] = []): Harness {
  resetPluginTabs();
  const tabs = ref(initial.map((patch, index) => ({
    id: `page-${index + 1}`,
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
  })) as ProjectPageTab[]);
  const activeTabId = ref<string>(tabs.value[0]?.id ?? '');
  const closeCalls: string[] = [];
  const pagePreview = {
    open: ref(false),
    tabs,
    activeTabId,
    activeTab: computed(() => tabs.value.find(tab => tab.id === activeTabId.value)),
    addressInput: computed(() => ''),
    committedUrl: computed(() => ''),
    loadState: computed(() => 'idle'),
    generation: ref(0),
    addressError: ref(''),
    statusText: computed(() => ''),
    diagnoseText: computed(() => ''),
    openAddress: () => undefined,
    updateAddress: () => undefined,
    createTab: () => undefined,
    activateTab: (id: string) => { activeTabId.value = id; },
    closeTab: (id: string) => { closeCalls.push(id); },
    goBack: () => undefined,
    goForward: () => undefined,
    reload: () => undefined,
    stop: () => undefined,
    showWithAgent: () => undefined,
    dismissAgentGlow: () => undefined,
    pauseAgent: () => undefined,
    resumeAgent: () => undefined,
    hide: () => undefined,
    close: () => undefined,
    updateLayout: () => undefined,
    applyState: () => undefined,
  } as unknown as ProjectPagePreviewApi;

  const host = useUnifiedPreviewTabs({
    fileTabs: ref([]),
    activeFileId: ref(''),
    filePreviewOpen: ref(false),
    openFilePreview: () => undefined,
    closeFileTab: () => undefined,
    pagePreview,
    sessions: () => [] as readonly ChatSession[],
    t: key => key,
  });
  return {host, tabs, activeTabId, closeCalls};
}

test('空白浏览页当前时，插件标签顶掉它的位子：只剩插件标签、激活是插件、且不去关主进程的页', async () => {
  const {host, closeCalls} = buildHost([{url: ''}]);
  await nextTick();
  assert.equal(host.activeTabKey.value, 'page:page-1');

  openPluginTab('design-prototype', {id: 'canvas-1', title: '设计原型'});
  await nextTick();

  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:design-prototype:canvas-1'], '空白浏览页必须退场，不能并排');
  assert.equal(host.activeTabKey.value, 'plugin:design-prototype:canvas-1', '必须切到插件标签（否则用户点完还停在空白页）');
  assert.deepEqual(closeCalls, [], '不许 closeTab：主进程关掉最后一个标签会立刻补建一个空白页，把激活抢回去');
});

test('已导航的浏览页不被顶掉：插件标签并排加在后面', async () => {
  const {host} = buildHost([{url: 'https://example.com'}]);
  await nextTick();

  openPluginTab('design-prototype', {id: 'canvas-1', title: '设计原型'});
  await nextTick();

  assert.deepEqual(
    host.unifiedTabs.value.map(tab => tab.key),
    ['page:page-1', 'plugin:design-prototype:canvas-1'],
    '正在看的页面不能被吞掉',
  );
  assert.equal(host.activeTabKey.value, 'plugin:design-prototype:canvas-1');
});

test('下一次新建标签页复用被顶掉的空白页，不再多建一个', async () => {
  const {host, tabs} = buildHost([{url: ''}]);
  await nextTick();
  openPluginTab('design-prototype', {id: 'canvas-1', title: '设计原型'});
  await nextTick();
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:design-prototype:canvas-1']);

  host.createNewTab();
  await nextTick();

  assert.equal(tabs.value.length, 1, '不该再建第二个空白页');
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:design-prototype:canvas-1', 'page:page-1'], '接回来的空白页排在插件标签之后（新标签页照例往右加）');
  assert.equal(host.activeTabKey.value, 'page:page-1');
});
