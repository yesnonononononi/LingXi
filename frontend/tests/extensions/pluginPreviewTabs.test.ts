import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {beforeEach, test} from 'node:test';
import {computed, nextTick, ref} from 'vue';
import {useUnifiedPreviewTabs} from '../../src/composables/useUnifiedPreviewTabs';
import {
    closePluginTab,
    closePluginTabs,
    openPluginTab,
    pluginPanelTabs,
    pluginTabReveal,
    resetPluginTabs,
    updatePluginTab,
} from '../../src/plugins/pluginPreviewTabs';
import {deactivatePlugin, registerPlugin, resetPluginHost} from '../../src/plugins/pluginHost';
import {messages} from '../../src/i18n/messages';
import type {ChatSession} from '../../src/types/chat';
import type {FilePreviewOpenRequest} from '../../src/types/filePreview';
import type {ProjectPagePreviewApi} from '../../src/types/projectPagePreview';

const read = (relativePath: string): string => readFileSync(resolve(process.cwd(), relativePath), 'utf8');

beforeEach(() => {
  resetPluginTabs();
  resetPluginHost();
});

test('登记表：按插件收口、同 id 就地更新、重复打开仍重新请求激活', () => {
  openPluginTab('plugin.a', {id: 'report', title: '报告'});
  const firstSeq = pluginTabReveal.value.seq;
  assert.equal(pluginPanelTabs.length, 1);
  assert.equal(pluginPanelTabs[0]?.key, 'plugin:plugin.a:report');

  openPluginTab('plugin.a', {id: 'report', title: '报告 v2', iconPath: 'M4 4h16'});
  assert.equal(pluginPanelTabs.length, 1, '同一个 id 重复打开必须就地更新，不能在标签条里堆两份');
  assert.equal(pluginPanelTabs[0]?.title, '报告 v2');
  assert.ok(pluginTabReveal.value.seq > firstSeq, '重复打开同一个标签也要重新激活，seq 必须前进');

  // 不同插件的同名 id 是两个标签：键里有插件 id，互不覆盖
  openPluginTab('plugin.b', {id: 'report', title: '别人的报告'});
  assert.equal(pluginPanelTabs.length, 2);
  assert.deepEqual(
    pluginPanelTabs.map(tab => tab.key),
    ['plugin:plugin.a:report', 'plugin:plugin.b:report'],
  );
});

test('登记表：update 不动位置、close 只删自己的、closeAll 只清自己的插件', () => {
  openPluginTab('plugin.a', {id: 'one', title: '1'});
  openPluginTab('plugin.a', {id: 'two', title: '2'});
  openPluginTab('plugin.b', {id: 'one', title: 'B'});

  updatePluginTab('plugin.a', 'one', {title: '1 改', data: {ready: true}});
  assert.deepEqual(
    pluginPanelTabs.map(tab => tab.title),
    ['1 改', '2', 'B'],
    'update 是就地更新，标签顺序不能动',
  );
  assert.deepEqual(pluginPanelTabs[0]?.data, {ready: true});

  closePluginTab('plugin.a', 'two');
  assert.deepEqual(pluginPanelTabs.map(tab => tab.key), ['plugin:plugin.a:one', 'plugin:plugin.b:one']);

  closePluginTabs('plugin.a');
  assert.deepEqual(pluginPanelTabs.map(tab => tab.key), ['plugin:plugin.b:one'], '停用一个插件不能连带清掉别的插件');
});

function buildTabsHost() {
  const pagePreview = {
    open: ref(false),
    tabs: ref([]),
    activeTabId: ref(''),
    activeTab: computed(() => undefined),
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
    activateTab: () => undefined,
    closeTab: () => undefined,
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

  return useUnifiedPreviewTabs({
    fileTabs: ref([]),
    activeFileId: ref(''),
    filePreviewOpen: ref(false),
    openFilePreview: (_request: FilePreviewOpenRequest) => undefined,
    closeFileTab: () => undefined,
    pagePreview,
    sessions: () => [] as readonly ChatSession[],
    t: key => key,
  });
}

test('组合函数：插件开标签会进标签条、被激活，并把面板亮出来', async () => {
  const host = buildTabsHost();
  openPluginTab('plugin.a', {id: 'report', title: '数据报告', iconPath: 'M4 4h16', data: {rows: 3}});
  await nextTick();

  const tab = host.unifiedTabs.value.find(item => item.key === 'plugin:plugin.a:report');
  assert.ok(tab, '插件标签必须出现在统一标签列表里');
  assert.equal(tab.kind, 'plugin');
  assert.equal(tab.targetId, 'report');
  assert.equal(tab.pluginId, 'plugin.a', '内容渲染器要靠 pluginId 认领，不能只给通用 kind');
  assert.equal(tab.iconPath, 'M4 4h16');
  assert.deepEqual(tab.data, {rows: 3});
  assert.equal(host.activeTabKey.value, 'plugin:plugin.a:report', '插件开标签必须成为当前标签');
  assert.equal(host.previewPanelOpen.value, true, '插件开标签必须把面板亮出来，否则用户看不到');
  assert.equal(host.panelMounted.value, true, '面板此前没挂载过时必须一并挂载');
});

test('组合函数：插件不带 replaceKey 开标签时，当前空白新标签页要被顶掉（不是并排多开）', async () => {
  const host = buildTabsHost();
  host.createNewTab();
  await nextTick();
  const blank = host.unifiedTabs.value.find(item => item.kind === 'new');
  assert.ok(blank, '先要有宿主自己建的新标签页');
  assert.equal(host.activeTabKey.value, blank.key);

  // 命令面板/插件内部直接 open，不会带 replaceKey —— 但用户眼前明明是一张空白页
  openPluginTab('plugin.a', {id: 'canvas-1', title: '设计原型'});
  await nextTick();

  assert.deepEqual(
    host.unifiedTabs.value.map(item => item.key),
    ['plugin:plugin.a:canvas-1'],
    '空白新标签页必须被顶掉，不能在它旁边再开一张',
  );
  assert.equal(host.activeTabKey.value, 'plugin:plugin.a:canvas-1');
});

test('组合函数：当前不是空白页时不抢别人的标签位（插件照常新开一张）', async () => {
  const host = buildTabsHost();
  host.createNewTab();
  await nextTick();
  openPluginTab('plugin.a', {id: 'canvas-1', title: '设计原型'});
  await nextTick();

  // 现在激活的是插件页：第二个插件标签只能新开，不能把前一张顶掉
  openPluginTab('plugin.a', {id: 'canvas-2', title: '设计原型'});
  await nextTick();
  assert.deepEqual(
    host.unifiedTabs.value.map(item => item.key),
    ['plugin:plugin.a:canvas-1', 'plugin:plugin.a:canvas-2'],
    '标签体自己不能被后来者顶掉',
  );
  assert.equal(host.activeTabKey.value, 'plugin:plugin.a:canvas-2');
});

test('组合函数：replaceKey 顶掉指定的新标签页（不是并排多开）', async () => {
  const host = buildTabsHost();
  host.createNewTab();
  await nextTick();
  const orphan = host.unifiedTabs.value.find(item => item.kind === 'new');
  assert.ok(orphan, '先要有宿主自己建的新标签页');

  openPluginTab('plugin.a', {id: 'canvas', title: '设计画布', replaceKey: orphan.key});
  await nextTick();

  const keys = host.unifiedTabs.value.map(item => item.key);
  assert.deepEqual(keys, ['plugin:plugin.a:canvas'], '新标签页必须被顶掉，而不是并排多开一个');
  assert.equal(host.activeTabKey.value, 'plugin:plugin.a:canvas');
  assert.equal(pluginPanelTabs[0]?.replaceKey, undefined, 'replaceKey 只属于那一次打开，不该留在标签实体上');
});

test('组合函数：关闭插件标签走登记表，插件侧删掉标签后标签序同步清干净', async () => {
  const host = buildTabsHost();
  openPluginTab('plugin.a', {id: 'report', title: '数据报告'});
  await nextTick();

  const tab = host.unifiedTabs.value.find(item => item.key === 'plugin:plugin.a:report');
  assert.ok(tab);
  host.closeUnifiedTab(tab);
  await nextTick();

  assert.equal(pluginPanelTabs.length, 0, '关闭插件标签必须落到登记表，不能只把标签从数组里抹掉');
  // 关完最后一个标签宿主会补一个新标签页，插件标签不能再出现在列表里
  assert.equal(host.unifiedTabs.value.some(item => item.kind === 'plugin'), false);

  // 插件自己删标签（例如任务结束）时，标签序也要跟着清掉
  openPluginTab('plugin.a', {id: 'transient', title: '临时'});
  await nextTick();
  closePluginTabs('plugin.a');
  await nextTick();
  assert.equal(host.unifiedTabs.value.some(item => item.kind === 'plugin'), false);
});

test('插件上下文：ctx.previewTabs 可用，停用插件时标签一并回收', async () => {
  await registerPlugin(
    {
      id: 'demo.panel',
      name: 'Demo Panel',
      version: '1.0.0',
      activate(ctx) {
        const key = ctx.previewTabs.open({id: 'report', title: '报告'});
        ctx.previewTabs.update('report', {title: '报告 v2'});
        assert.equal(key, 'plugin:demo.panel:report');
      },
    },
    {autoActivate: true},
  );

  assert.equal(pluginPanelTabs.length, 1);
  assert.equal(pluginPanelTabs[0]?.pluginId, 'demo.panel');
  assert.equal(pluginPanelTabs[0]?.title, '报告 v2');

  deactivatePlugin('demo.panel');
  assert.equal(pluginPanelTabs.length, 0, '插件停用后不许留下点开一片空白的标签');
});

test('面板接线：插件图标与「没人认领」的占位都能渲染，文案两种语言齐备', () => {
  const panel = read('src/components/chat/FilePreviewPanel.vue');
  assert.match(panel, /v-else-if="tab\.iconPath"[\s\S]{0,200}?:d="tab\.iconPath"/, '插件标签自带图标没被渲染，标签条只剩通用图标');
  assert.match(panel, /v-if="isPluginMode"[\s\S]{0,160}?pluginTabUnavailable/, '插件标签无人接管时必须给占位文案，不能纯空白');

  const zh = messages['zh-CN'].filePreview as unknown as Record<string, string>;
  const en = messages['en-US'].filePreview as unknown as Record<string, string>;
  assert.ok(zh.pluginTabUnavailable, 'zh-CN 缺 pluginTabUnavailable');
  assert.ok(en.pluginTabUnavailable, 'en-US 缺 pluginTabUnavailable');
});
