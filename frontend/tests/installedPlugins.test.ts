import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import {
  initInstalledPlugins,
  installPluginFromDir,
  refreshPluginSnapshot,
  reloadInstalledPlugins,
  resetInstalledPluginsForTest,
  uninstallPlugin,
} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import type {ElectronPluginsAPI, InstalledPluginManifest} from '../src/utils/platform';

interface FakePluginRecord {
  manifest: InstalledPluginManifest;
  source: string;
  assets: Record<string, string>;
}

function createFakePluginsBridge(initial: FakePluginRecord[]) {
  const store = new Map(initial.map(item => [item.manifest.id, item]));
  const readEntryCalls: string[] = [];
  const uninstalledCalls: string[] = [];
  const refreshCalls: string[] = [];
  let pendingInstall: FakePluginRecord | null = null;
  let pendingRefresh: FakePluginRecord | null = null;
  let refreshFails = false;

  const api: ElectronPluginsAPI = {
    async list() {
      return { ok: true, plugins: Array.from(store.values(), item => item.manifest) };
    },
    async readEntry(pluginId) {
      readEntryCalls.push(pluginId);
      const record = store.get(pluginId);
      if (!record) return { ok: false, error: `插件未安装：${pluginId}` };
      return { ok: true, manifest: record.manifest, source: record.source };
    },
    async readAsset(request) {
      const record = store.get(request.id);
      const dataUrl = record?.assets[request.path];
      if (!dataUrl) return { ok: false, error: `资源不存在：${request.path}` };
      return { ok: true, dataUrl };
    },
    async installFromDir() {
      if (!pendingInstall) return { ok: false, canceled: true };
      store.set(pendingInstall.manifest.id, pendingInstall);
      return { ok: true, manifest: pendingInstall.manifest };
    },
    async refresh(pluginId) {
      refreshCalls.push(pluginId);
      if (refreshFails) return { ok: false, error: '源目录已不存在：D:\\gone' };
      if (!pendingRefresh || !store.has(pluginId)) return { ok: false, error: `插件未安装：${pluginId}` };
      store.set(pluginId, pendingRefresh);
      return { ok: true, manifest: pendingRefresh.manifest };
    },
    async uninstall(pluginId) {
      uninstalledCalls.push(pluginId);
      store.delete(pluginId);
      return { ok: true };
    },
    async openDir() {
      return { ok: true };
    },
  };

  return {
    store,
    readEntryCalls,
    uninstalledCalls,
    refreshCalls,
    setPendingInstall(record: FakePluginRecord | null) {
      pendingInstall = record;
    },
    setPendingRefresh(record: FakePluginRecord | null) {
      pendingRefresh = record;
    },
    failRefresh(value: boolean) {
      refreshFails = value;
    },
    api,
  };
}

function installTestGlobals(api: ElectronPluginsAPI) {
  const globals = globalThis as Record<string, unknown>;
  const prevWindow = globals.window;
  const prevStorage = globals.localStorage;
  const prevDocument = globals.document;
  const prevDisposeCounter = globals.__lxTestDisposedCount;
  const storageMap = new Map<string, string>();
  const styleNodes: Array<{ attrs: Record<string, string>; textContent: string; remove: () => void }> = [];

  globals.window = { electronAPI: { plugins: api } };
  globals.localStorage = {
    getItem: (k: string) => storageMap.get(k) ?? null,
    setItem: (k: string, v: string) => { storageMap.set(k, String(v)); },
    removeItem: (k: string) => { storageMap.delete(k); },
  };
  globals.document = {
    head: {
      querySelectorAll: () => [...styleNodes],
      appendChild: (node: { attrs: Record<string, string>; remove: () => void }) => { styleNodes.push(node); },
    },
    createElement: () => {
      const attrs: Record<string, string> = {};
      const node = {
        attrs,
        textContent: '',
        setAttribute: (k: string, v: string) => { attrs[k] = v; },
        getAttribute: (k: string) => attrs[k] ?? null,
        remove: () => {
          const idx = styleNodes.indexOf(node);
          if (idx >= 0) styleNodes.splice(idx, 1);
        },
      };
      return node;
    },
  };
  globals.__lxTestDisposedCount = 0;

  return {
    styleNodes,
    restore() {
      if (prevWindow === undefined) delete globals.window;
      else globals.window = prevWindow;
      if (prevStorage === undefined) delete globals.localStorage;
      else globals.localStorage = prevStorage;
      if (prevDocument === undefined) delete globals.document;
      else globals.document = prevDocument;
      if (prevDisposeCounter === undefined) delete globals.__lxTestDisposedCount;
      else globals.__lxTestDisposedCount = prevDisposeCounter;
    },
  };
}

let restoreGlobals: (() => void) | null = null;

beforeEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
});

afterEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
  restoreGlobals?.();
  restoreGlobals = null;
});

test('安装插件在应用前不执行代码，应用后注入样式/槽位/设置 Tab，停用后完整撤销', async () => {
  const bridge = createFakePluginsBridge([
    {
      manifest: {
        id: 'glass.beauty',
        name: '玻璃界面美化',
        version: '2.0.0',
        main: 'index.js',
        hostApiVersion: '2',
        description: '仅加载界面美化插件',
        author: 'LingXi',
      },
      assets: {
        'bg.png': 'data:image/png;base64,QUJD',
      },
      source: `
        export async function apply(ctx) {
          const { defineComponent, h } = globalThis.LingXi.vue;
          const bg = await ctx.resolveAsset('bg.png');
          ctx.registerStyle('theme', ':root { --test-bg: url(' + bg + '); }');
          const Footer = defineComponent({ render: () => h('div', 'glass-footer') });
          const Panel = defineComponent({ render: () => h('div', 'beauty-panel') });
          ctx.registerSlot('sidebar', { sidebarFooter: Footer });
          ctx.registerSettingsTab({ id: 'beauty', title: '界面美化', component: Panel });
          return () => { globalThis.__lxTestDisposedCount += 1; };
        }
      `,
    },
  ]);

  const env = installTestGlobals(bridge.api);
  restoreGlobals = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();

  // 安装但未应用：不读取/执行入口代码
  assert.equal(bridge.readEntryCalls.length, 0);
  assert.equal(host.plugins.value[0]?.id, 'glass.beauty');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(host.settingsTabs.length, 0);
  assert.equal(env.styleNodes.length, 0);

  // 点击应用后才执行真实 ESM 入口并挂载所有贡献点
  await togglePlugin('glass.beauty');
  assert.deepEqual(bridge.readEntryCalls, ['glass.beauty']);
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(env.styleNodes.length, 1);
  assert.ok(host.pluginSlots.sidebar.sidebarFooter);
  assert.equal(host.settingsTabs[0]?.title, '界面美化');
  assert.equal(host.settingsTabs[0]?.key, 'plugin:glass.beauty:beauty');

  // 停用后彻底回收并执行插件返回的清理函数
  await togglePlugin('glass.beauty');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(host.pluginSlots.sidebar.sidebarFooter, undefined);
  assert.equal(host.settingsTabs.length, 0);
  assert.equal((globalThis as Record<string, unknown>).__lxTestDisposedCount, 1);
});

test('刷新快照：重注册回收旧实例副作用，启用态插件自动用新入口重激活', async () => {
  const baseManifest: InstalledPluginManifest = {
    id: 'glass.beauty',
    name: '玻璃界面美化',
    version: '2.0.0',
    main: 'index.js',
    hostApiVersion: '2',
    description: '',
    author: '',
    sourceDir: 'D:/repo/plugins/glass-beauty',
  };
  const bridge = createFakePluginsBridge([
    {
      manifest: baseManifest,
      assets: {},
      source: `
        export function apply(ctx) {
          ctx.registerStyle('theme', '.v1 { color: red; }');
          return () => { globalThis.__lxTestDisposedCount += 1; };
        }
      `,
    },
  ]);
  const env = installTestGlobals(bridge.api);
  restoreGlobals = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();
  // 安装来源要透到管理页，否则「刷新快照」按钮无从判断可点性
  assert.equal(host.plugins.value[0]?.sourceDir, 'D:/repo/plugins/glass-beauty');

  await togglePlugin('glass.beauty');
  assert.equal(env.styleNodes.length, 1);
  assert.match(env.styleNodes[0]?.textContent ?? '', /\.v1/);

  // 源码改了：重刷快照后整插件重注册，旧样式被真实回收、新版只有一份
  bridge.setPendingRefresh({
    manifest: { ...baseManifest, version: '2.1.0' },
    assets: {},
    source: `
      export function apply(ctx) {
        ctx.registerStyle('theme', '.v2 { color: blue; }');
        return () => { globalThis.__lxTestDisposedCount += 1; };
      }
    `,
  });
  const refreshed = await refreshPluginSnapshot('glass.beauty');
  assert.deepEqual(bridge.refreshCalls, ['glass.beauty']);
  assert.equal(refreshed.version, '2.1.0');
  assert.equal(env.styleNodes.length, 1, '旧实例的样式必须被回收，不能叠成两份');
  assert.match(env.styleNodes[0]?.textContent ?? '', /\.v2/);
  assert.equal((globalThis as Record<string, unknown>).__lxTestDisposedCount, 1);
  assert.equal(host.plugins.value[0]?.active, true, '启用态插件刷新后必须自动用新入口重激活');
  assert.equal(host.plugins.value[0]?.version, '2.1.0');

  // 刷新失败（源目录没了）：抛可读错误，已装插件与其启用态不受影响
  bridge.failRefresh(true);
  await assert.rejects(() => refreshPluginSnapshot('glass.beauty'), /源目录已不存在/);
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(env.styleNodes.length, 1);
});

test('支持默认函数导出、目录安装、磁盘删除后重扫移除与卸载清理', async () => {
  const bridge = createFakePluginsBridge([]);
  const env = installTestGlobals(bridge.api);
  restoreGlobals = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();

  bridge.setPendingInstall({
    manifest: {
      id: 'default.fn',
      name: '默认导出插件',
      version: '1.0.0',
      main: 'index.js',
      hostApiVersion: '2',
      description: '',
      author: '',
    },
    assets: {},
    source: `
      export default function(ctx) {
        ctx.registerStyle('s', '.x { color: red; }');
      }
    `,
  });

  const installed = await installPluginFromDir();
  assert.equal(installed?.id, 'default.fn');
  await togglePlugin('default.fn');
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(env.styleNodes.length, 1);

  // 模拟磁盘移除后重新扫描，应自动注销并清理样式
  bridge.store.delete('default.fn');
  await reloadInstalledPlugins();
  assert.equal(host.plugins.value.length, 0);
  assert.equal(env.styleNodes.length, 0);

  // 再次安装后按此前偏好自动激活，走显式卸载应清掉激活状态并调用 IPC uninstall
  await installPluginFromDir();
  assert.equal(host.plugins.value[0]?.active, true);
  await uninstallPlugin('default.fn');
  assert.deepEqual(bridge.uninstalledCalls, ['default.fn']);
  assert.equal(host.plugins.value.length, 0);
  assert.equal(env.styleNodes.length, 0);

  // 卸载后再重装应回到默认的未应用状态
  await installPluginFromDir();
  assert.equal(host.plugins.value[0]?.active, false);
});

test('SettingsModal 已接入插件动态设置 Tab 与停用回落，PluginsTab 已接通跳转', () => {
  const modal = readFileSync(resolve(process.cwd(), 'src/views/settings/SettingsModal.vue'), 'utf8');
  assert.match(modal, /v-for="tab in pluginSettingsTabs"/);
  assert.match(modal, /<component\s+v-else-if="activePluginTab"\s+:is="activePluginTab\.component"/);
  assert.match(modal, /activeTab\.value = 'plugins'/);
  assert.match(modal, /<PluginsTab v-else-if="activeTab === 'plugins'" @open-tab="activeTab = \$event" \/>/);

  // 「刷新快照」必须走重刷链路，不能被改回只重读 manifest 的「重新扫描清单」
  const pluginsTab = readFileSync(resolve(process.cwd(), 'src/views/settings/tabs/PluginsTab.vue'), 'utf8');
  assert.match(pluginsTab, /@click="handleRefresh\(plugin\)"/);
  assert.match(pluginsTab, /refreshPluginSnapshot\(plugin\.id\)/);
  assert.match(pluginsTab, /:disabled="busyId === plugin\.id \|\| !plugin\.sourceDir"/);
});
