import assert from 'node:assert/strict';
import {mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {createRequire} from 'node:module';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import {
    initInstalledPlugins,
    installPluginFromDir,
    installPluginPackage,
    loadPlugins,
    pickPluginPackage,
    refreshPluginSnapshot,
    reloadInstalledPlugins,
    resetInstalledPluginsForTest,
    uninstallPlugin,
    usePluginLoadFailures,
} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import {
    clearPluginCanvasImage,
    setPluginCanvasImage,
    useBackgroundPreference
} from '../src/composables/useBackgroundPreference';
import {globalCommandRegistry, globalSlotRegistry, globalThemeService} from '../src/extensions';
import type {ElectronPluginsAPI, InstalledPluginManifest, PluginPackagePreview} from '../src/utils/platform';

const require = createRequire(import.meta.url);
const {readEntrySource} = require('../electron/plugins-manager.cjs') as {
  readEntrySource: (root: string, id: string) => {
    manifest: InstalledPluginManifest;
    source: string;
    styles: string;
  };
};

interface FakePluginRecord {
  manifest: InstalledPluginManifest;
  source: string;
  assets: Record<string, string>;
  /** 清单 styles 指向文件的文本；省略等价于空串。 */
  styles?: string;
}

function createFakePluginsBridge(initial: FakePluginRecord[]) {
  const store = new Map(initial.map(item => [item.manifest.id, item]));
  const readEntryCalls: string[] = [];
  const uninstalledCalls: string[] = [];
  const refreshCalls: string[] = [];
  let pendingInstall: FakePluginRecord | null = null;
  let pendingRefresh: FakePluginRecord | null = null;
  let refreshFails = false;
  const inspectFailures = new Map<string, {code: string; message: string}>();
  const zipInstallCalls: string[][] = [];
  let pendingPreview: PluginPackagePreview | null = null;

  const api: ElectronPluginsAPI = {
    async list() {
      return { ok: true, plugins: Array.from(store.values(), item => item.manifest) };
    },
    async inspect(pluginId) {
      const record = store.get(pluginId);
      if (!record) {
        return {
          ok: true,
          inspect: {
            ok: false,
            manifest: null,
            deps: {},
            runtime: null,
            nativeBinary: false,
            warnings: [],
            errors: [{code: 'MANIFEST_INVALID', message: `插件未安装：${pluginId}`}],
          },
        };
      }
      const failure = inspectFailures.get(pluginId);
      return {
        ok: true,
        inspect: {
          ok: !failure,
          manifest: record.manifest,
          deps: {},
          runtime: null,
          nativeBinary: false,
          warnings: [],
          errors: failure ? [failure] : [],
        },
      };
    },
    async readEntry(pluginId) {
      readEntryCalls.push(pluginId);
      const record = store.get(pluginId);
      if (!record) return { ok: false, error: `插件未安装：${pluginId}` };
      return { ok: true, manifest: record.manifest, source: record.source, styles: record.styles ?? '' };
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
    async pickZip() {
      if (!pendingPreview) return { ok: false, canceled: true };
      return { ok: true, preview: pendingPreview };
    },
    async installFromZip(permissions) {
      zipInstallCalls.push([...permissions]);
      if (!pendingPreview) return { ok: false, error: '请先选择插件安装包' };
      store.set(pendingPreview.manifest.id, {
        manifest: pendingPreview.manifest,
        source: 'export function activate() {}',
        assets: {},
      });
      return {ok: true, manifest: pendingPreview.manifest};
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
    zipInstallCalls,
    setPendingInstall(record: FakePluginRecord | null) {
      pendingInstall = record;
    },
    setPendingRefresh(record: FakePluginRecord | null) {
      pendingRefresh = record;
    },
    failRefresh(value: boolean) {
      refreshFails = value;
    },
    failInspect(pluginId: string, failure: {code: string; message: string} | null) {
      if (failure) inspectFailures.set(pluginId, failure);
      else inspectFailures.delete(pluginId);
    },
    setPendingPreview(preview: PluginPackagePreview | null) {
      pendingPreview = preview;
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
          ctx.theme.overrideTokens({ accent: { light: '#0077aa', dark: '#33ccff' } });
          const Footer = defineComponent({ render: () => h('div', bg) });
          const Panel = defineComponent({ render: () => h('div', 'beauty-panel') });
          ctx.slots.contribute('sidebar.footer', { key: 'footer', component: Footer });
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
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], undefined);

  // 点击应用后才执行真实 ESM 入口并挂载所有贡献点
  await togglePlugin('glass.beauty');
  assert.deepEqual(bridge.readEntryCalls, ['glass.beauty']);
  assert.equal(host.plugins.value[0]?.active, true, host.plugins.value[0]?.error);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#33ccff');
  assert.ok(host.pluginSlots.sidebar.sidebarFooter);
  assert.equal(host.settingsTabs[0]?.title, '界面美化');
  assert.equal(host.settingsTabs[0]?.key, 'plugin:glass.beauty:beauty');

  // 停用后彻底回收并执行插件返回的清理函数
  await togglePlugin('glass.beauty');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], undefined);
  assert.equal(host.pluginSlots.sidebar.sidebarFooter, undefined);
  assert.equal(host.settingsTabs.length, 0);
  assert.equal((globalThis as Record<string, unknown>).__lxTestDisposedCount, 1);
});

test('刷新快照：重注册回收旧实例副作用，启用态插件自动用新入口重激活', async () => {
  const baseManifest: InstalledPluginManifest = {
    schemaVersion: 3,
    id: 'glass.beauty',
    name: '玻璃界面美化',
    version: '2.0.0',
    main: 'index.js',
    hostApiVersion: '3',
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
          ctx.theme.overrideTokens({ accent: { light: '#111111', dark: '#111111' } });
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
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#111111');

  // 源码改了：重刷快照后整插件重注册，旧令牌层被真实回收、新版生效
  bridge.setPendingRefresh({
    manifest: { ...baseManifest, version: '2.1.0' },
    assets: {},
    source: `
      export function apply(ctx) {
        ctx.theme.overrideTokens({ accent: { light: '#222222', dark: '#222222' } });
        return () => { globalThis.__lxTestDisposedCount += 1; };
      }
    `,
  });
  const refreshed = await refreshPluginSnapshot('glass.beauty');
  assert.deepEqual(bridge.refreshCalls, ['glass.beauty']);
  assert.equal(refreshed.version, '2.1.0');
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#222222', '旧实例的令牌必须被回收，新版生效');
  assert.equal((globalThis as Record<string, unknown>).__lxTestDisposedCount, 1);
  assert.equal(host.plugins.value[0]?.active, true, '启用态插件刷新后必须自动用新入口重激活');
  assert.equal(host.plugins.value[0]?.version, '2.1.0');

  // 刷新失败（源目录没了）：抛可读错误，已装插件与其启用态不受影响
  bridge.failRefresh(true);
  await assert.rejects(() => refreshPluginSnapshot('glass.beauty'), /源目录已不存在/);
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#222222');
});

test('支持默认函数导出、目录安装、磁盘删除后重扫移除与卸载清理', async () => {
  const bridge = createFakePluginsBridge([]);
  const env = installTestGlobals(bridge.api);
  restoreGlobals = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();

  bridge.setPendingInstall({
    manifest: {
      schemaVersion: 3,
      id: 'default.fn',
      name: '默认导出插件',
      version: '1.0.0',
      main: 'index.js',
      hostApiVersion: '3',
      description: '',
      author: '',
    },
    assets: {},
    source: `
      export default function(ctx) {
        ctx.theme.overrideTokens({ accent: { light: '#333333', dark: '#333333' } });
      }
    `,
  });

  const installed = await installPluginFromDir();
  assert.equal(installed?.id, 'default.fn');
  await togglePlugin('default.fn');
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#333333');

  // 模拟磁盘移除后重新扫描，应自动注销并清理令牌层
  bridge.store.delete('default.fn');
  await reloadInstalledPlugins();
  assert.equal(host.plugins.value.length, 0);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], undefined);

  // 再次安装后按此前偏好自动激活，走显式卸载应清掉激活状态并调用 IPC uninstall
  await installPluginFromDir();
  assert.equal(host.plugins.value[0]?.active, true);
  await uninstallPlugin('default.fn');
  assert.deepEqual(bridge.uninstalledCalls, ['default.fn']);
  assert.equal(host.plugins.value.length, 0);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], undefined);

  // 卸载后再重装应回到默认的未应用状态
  await installPluginFromDir();
  assert.equal(host.plugins.value[0]?.active, false);
});

test('SettingsModal 已接入插件动态设置 Tab 与停用回落，PluginsTab 已接通跳转', () => {
  const modal = readFileSync(resolve(process.cwd(), 'src/views/settings/SettingsModal.vue'), 'utf8');
  assert.match(modal, /v-for="tab in pluginSettingsTabs"/);
  assert.match(modal, /<PluginErrorBoundary\s+v-else-if="activePluginTab"[\s\S]*?<component[\s\S]*?:is="activePluginTab\.component"/);
  assert.match(modal, /activeTab\.value = 'plugins'/);
  assert.match(modal, /<PluginsTab @open-tab="activeTab = \$event" \/>/);

  // 「刷新快照」必须走重刷链路，不能被改回只重读 manifest 的「重新扫描清单」
  const pluginsTab = readFileSync(resolve(process.cwd(), 'src/views/settings/tabs/PluginsTab.vue'), 'utf8');
  assert.match(pluginsTab, /@click="handleRefresh\(plugin\)"/);
  assert.match(pluginsTab, /refreshPluginSnapshot\(plugin\.id\)/);
  assert.match(pluginsTab, /:disabled="busyId === plugin\.id \|\| !plugin\.sourceDir"/);

  // 槽位切换必须走全局下拉：原生 <select> 没有键盘导航与 aria，面板也不受主题材质控制
  assert.doesNotMatch(pluginsTab, /<select\b/);
  assert.match(pluginsTab, /<SettingsSelect[\s\S]{0,600}@update:model-value="handleSelectSingle\(item\.slot, \$event\)"/);
  assert.match(pluginsTab, /setSingleSlotSelection\(slotName, value \|\| undefined\)/);

  // 头部只留一个三点菜单：四个动作都必须在菜单项里，别被顺手简化掉某一项
  assert.match(pluginsTab, /<ActionMenu :items="pluginActions" label="插件操作" \/>/);
  for (const label of ['打开插件目录', '重新扫描清单', '从目录安装', '安装插件包']) {
    assert.ok(pluginsTab.includes(`'${label}`), `菜单项缺失：${label}`);
  }
  // 头部说明与「已启用 N 个」计数已经按产品要求删除，回归不加回来
  assert.doesNotMatch(pluginsTab, /已启用 \{\{ activeCount \}\} 个/);
  assert.doesNotMatch(pluginsTab, /插件可改变界面、增加设置页 Tab 或扩展交互能力/);
});

test('C4 声明式 manifest v3：contributes.commands 与 contributes.canvasImage 真实生效、异常回滚与停用回收', async () => {
  const bridge = createFakePluginsBridge([
    {
      manifest: {
        schemaVersion: 3,
        id: 'decl.pack',
        name: 'Declarative Pack',
        version: '1.0.0',
        main: null,
        hostApiVersion: '3',
        description: '',
        author: '',
        contributes: {
          commands: [
            {id: 'wave', name: 'wave', desc: '挥手', insertText: '你好，请帮我检查这段代码'},
            {id: 'noop', name: 'noop', desc: '无动作声明不注册'},
          ],
          canvasImage: [{id: 'bg-sky', label: '天空', source: 'assets/sky.png'}],
        },
      },
      source: '',
      assets: {'assets/sky.png': 'data:image/png;base64,AAAA'},
    },
    {
      manifest: {
        schemaVersion: 3,
        id: 'decl.broken',
        name: 'Broken Entry',
        version: '1.0.0',
        main: 'missing.js',
        hostApiVersion: '3',
        description: '',
        author: '',
        contributes: {
          commands: [{id: 'ghost', name: 'ghost', insertText: 'should rollback'}],
          canvasImage: [{id: 'bg-ghost', label: '幽灵', source: 'assets/sky.png'}],
        },
      },
      source: '',
      assets: {'assets/sky.png': 'data:image/png;base64,AAAA'},
    },
  ]);

  const env = installTestGlobals(bridge.api);
  try {
    await initInstalledPlugins();
    const {hasBackground} = useBackgroundPreference();
    assert.equal(hasBackground.value, false);

    await togglePlugin('decl.pack');
    const cmd = globalCommandRegistry.list().find(c => c.key === 'decl.pack/wave');
    assert.ok(cmd);
    assert.equal(globalCommandRegistry.list().some(c => c.key === 'decl.pack/noop'), false);

    let inserted = '';
    let focused = false;
    await cmd.run({
      getText: () => '',
      setText(text: string) {
        inserted = text;
      },
      appendText() {},
      focusInput() {
        focused = true;
      },
    });
    assert.equal(inserted, '你好，请帮我检查这段代码');
    assert.equal(focused, true);
    assert.equal(hasBackground.value, true);
    // 壁纸只走偏好通道（--lx-canvas-image 唯一写者），不得再往槽位塞空组件占位
    assert.deepEqual(globalSlotRegistry.listEntries('app.background.image'), []);

    await togglePlugin('decl.pack');
    assert.equal(globalCommandRegistry.list().some(c => c.key === 'decl.pack/wave'), false);
    assert.equal(hasBackground.value, false);

    // 入口读取失败时，前面已注册的声明式命令与壁纸必须回滚，不得残留
    bridge.store.delete('decl.broken');
    bridge.store.set('decl.broken', {
      manifest: {
        schemaVersion: 3,
        id: 'decl.broken',
        name: 'Broken Entry',
        version: '1.0.0',
        main: 'missing.js',
        hostApiVersion: '3',
        description: '',
        author: '',
        contributes: {
          commands: [{id: 'ghost', name: 'ghost', insertText: 'should rollback'}],
          canvasImage: [{id: 'bg-ghost', label: '幽灵', source: 'assets/sky.png'}],
        },
      },
      source: 'export function broken() {}',
      assets: {'assets/sky.png': 'data:image/png;base64,AAAA'},
    });
    await reloadInstalledPlugins();
    await togglePlugin('decl.broken');
    assert.equal(globalCommandRegistry.list().some(c => c.key === 'decl.broken/ghost'), false);
    assert.equal(hasBackground.value, false);
  } finally {
    env.restore();
  }
});

/**
 * 多插件壁纸的所有权语义：卸载 A 只能回收 A 的声明。
 * 旧实现是「一个全局 URL + 卸载时置 null」，两个插件各带壁纸时，先装的退出会把后装的图一起抹掉。
 */
test('C4 声明式壁纸按插件所有权回收：卸载一个插件不得清掉另一个插件的壁纸', () => {
  const {hasBackground} = useBackgroundPreference();
  clearPluginCanvasImage('owner-a');
  clearPluginCanvasImage('owner-b');
  setPluginCanvasImage('owner-a', 'data:image/png;base64,AAAA');
  setPluginCanvasImage('owner-b', 'data:image/png;base64,BBBB');
  assert.equal(hasBackground.value, true, '两个插件都声明了壁纸');

  clearPluginCanvasImage('owner-a');
  assert.equal(hasBackground.value, true, 'B 仍在声明，不得因 A 退出而变空');

  clearPluginCanvasImage('owner-b');
  assert.equal(hasBackground.value, false, '全部回收后回到默认表面');
});

/** G-4：IPC 入口读取把 manifest.frontend.styles 指向的样式表文本一起带出来。 */
test('G-4 read-entry 返回清单声明的 styles 文本，未声明时为空串', () => {
  const root = mkdtempSync(join(tmpdir(), 'lx-entry-styles-'));
  try {
    const withStyles = join(root, 'with-styles');
    mkdirSync(join(withStyles, 'dist'), {recursive: true});
    writeFileSync(join(withStyles, 'manifest.json'), JSON.stringify({
      schemaVersion: 3,
      id: 'with-styles',
      name: '带样式',
      version: '1.0.0',
      frontend: {main: 'dist/index.js', styles: 'dist/index.css'},
    }));
    writeFileSync(join(withStyles, 'dist/index.js'), 'export function apply() {}');
    writeFileSync(join(withStyles, 'dist/index.css'), '.lx-card-a1b2c3{color:red}');

    const loaded = readEntrySource(root, 'with-styles');
    assert.equal(loaded.manifest.styles, 'dist/index.css');
    assert.equal(loaded.styles, '.lx-card-a1b2c3{color:red}');
    assert.match(loaded.source, /export function apply/);

    // 清单没声明 styles 的老插件：样式串为空，不抛错
    const noStyles = join(root, 'no-styles');
    mkdirSync(noStyles, {recursive: true});
    writeFileSync(join(noStyles, 'manifest.json'), JSON.stringify({
      schemaVersion: 3,
      id: 'no-styles',
      name: '无样式',
      version: '1.0.0',
      frontend: {main: 'index.js'},
    }));
    writeFileSync(join(noStyles, 'index.js'), 'export function apply() {}');
    const plain = readEntrySource(root, 'no-styles');
    assert.equal(plain.manifest.styles, null);
    assert.equal(plain.styles, '');

    // 声明了但文件缺失：同样按空串处理，入口照常可加载
    writeFileSync(join(noStyles, 'manifest.json'), JSON.stringify({
      schemaVersion: 3,
      id: 'no-styles',
      name: '无样式',
      version: '1.0.0',
      frontend: {main: 'index.js', styles: 'dist/gone.css'},
    }));
    assert.equal(readEntrySource(root, 'no-styles').styles, '');
  } finally {
    rmSync(root, {recursive: true, force: true});
  }
});

/** G-4 端到端：激活时把清单样式的文本注入宿主，停用后随插件一起消失。 */
test('G-4 插件激活时注入清单样式，停用后整节点回收', async () => {
  const bridge = createFakePluginsBridge([
    {
      manifest: {
        schemaVersion: 3,
        id: 'bundle.styled',
        name: '构建插件',
        version: '1.0.0',
        main: 'dist/index.js',
        styles: 'dist/index.css',
        hostApiVersion: '3',
        description: '',
        author: '',
      },
      assets: {},
      styles: '.lx-card-a1b2c3{color:red}',
      source: 'export function apply() {}',
    },
  ]);
  const env = installTestGlobals(bridge.api);
  restoreGlobals = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();
  assert.equal(env.styleNodes.length, 0, '未应用前不注入样式');

  await togglePlugin('bundle.styled');
  assert.equal(host.plugins.value[0]?.active, true, host.plugins.value[0]?.error);
  assert.equal(env.styleNodes.length, 1);
  assert.equal(env.styleNodes[0]?.attrs['data-lx-plugin'], 'bundle.styled');
  assert.equal(env.styleNodes[0]?.attrs['data-lx-key'], 'bundle');
  assert.equal(env.styleNodes[0]?.textContent, '.lx-card-a1b2c3{color:red}');

  await togglePlugin('bundle.styled');
  assert.equal(env.styleNodes.length, 0, '停用后不得留下孤儿样式节点');
});

test('体检不过的插件整体跳过：不注册、不激活，失败原因交界面显示', async () => {
  const bridge = createFakePluginsBridge([
    {
      manifest: {
        id: 'broken.plugin',
        name: '坏插件',
        version: '1.0.0',
        main: 'index.js',
        hostApiVersion: '2',
        description: '依赖缺失',
        author: 'LingXi',
      },
      source: 'export function activate() {}',
      assets: {},
    },
  ]);
  const globals = installTestGlobals(bridge.api);
  restoreGlobals = globals.restore;
  bridge.failInspect('broken.plugin', {code: 'DEP_MISSING', message: '插件声明了依赖 node-pty，但 deps 下没有安装'});

  await reloadInstalledPlugins();

  assert.equal(usePluginHost().plugins.value.some(item => item.id === 'broken.plugin'), false);
  // 入口一次都不许读：体检不过就不该碰到插件代码
  assert.deepEqual(bridge.readEntryCalls, []);
  const failures = usePluginLoadFailures();
  assert.equal(failures.value.length, 1);
  assert.equal(failures.value[0].id, 'broken.plugin');
  assert.equal(failures.value[0].code, 'DEP_MISSING');
  assert.match(failures.value[0].message, /node-pty/);
});

test('zip 安装分两步：先拿摘要给用户确认能力，确认后才交给主进程', async () => {
  const bridge = createFakePluginsBridge([]);
  const globals = installTestGlobals(bridge.api);
  restoreGlobals = globals.restore;
  bridge.setPendingPreview({
    manifest: {
      id: 'term.plugin',
      name: '终端',
      version: '1.0.0',
      main: 'dist/index.js',
      hostApiVersion: '3',
      description: '本机终端',
      author: 'LingXi',
      permissions: ['native'],
    },
    zipPath: 'D:/downloads/term.zip',
    entryCount: 12,
    totalBytes: 2048,
    hasIntegrity: true,
  });

  const preview = await pickPluginPackage();
  assert.ok(preview);
  // 取摘要阶段一次都不许装：用户还没看到「要 native 权限」这句话
  assert.deepEqual(bridge.zipInstallCalls, []);
  assert.deepEqual(preview.manifest.permissions, ['native']);

  const manifest = await installPluginPackage(preview);
  assert.equal(manifest.id, 'term.plugin');
  // 摘要里声明的能力整份确认，主进程按它做安装校验
  assert.deepEqual(bridge.zipInstallCalls, [['native']]);
  assert.ok(usePluginHost().plugins.value.some(item => item.id === 'term.plugin'));
});

test('内置插件登记时带上 builtin 身份：默认启用、受信，设置页才能分进「内置插件」Tab', async () => {
  const bridge = createFakePluginsBridge([
    {
      manifest: {
        id: 'lx.builtin.theme',
        name: '内置主题',
        version: '1.0.0',
        main: 'dist/index.js',
        hostApiVersion: '3',
        description: '随应用分发',
        author: 'LingXi',
        builtin: true,
        removable: false,
      },
      source: 'export function activate() {}',
      assets: {},
    },
    {
      manifest: {
        id: 'user.installed',
        name: '用户插件',
        version: '1.0.0',
        main: 'index.js',
        hostApiVersion: '3',
        description: '自己装的',
        author: 'me',
        builtin: false,
      },
      source: 'export function activate() {}',
      assets: {},
    },
  ]);
  const env = installTestGlobals(bridge.api);
  restoreGlobals = env.restore;

  await initInstalledPlugins();

  const plugins = usePluginHost().plugins.value;
  const builtin = plugins.find(item => item.id === 'lx.builtin.theme');
  const thirdParty = plugins.find(item => item.id === 'user.installed');
  // builtin 标志是分类的唯一依据：丢了它内置插件就会掉进第三方栏
  assert.equal(builtin?.builtin, true);
  // trusted 由 builtin 派生（registerPlugin 里 or），不单独暴露给界面
  // 内置随应用分发即视为用户同意启用，否则新人装完应用一片空白
  assert.equal(builtin?.active, true);
  // 卸载能力跟分类是两回事：随应用预置的一份删不掉
  assert.equal(builtin?.removable, false);
  assert.equal(thirdParty?.builtin, false);
  assert.equal(thirdParty?.active, false);
  assert.equal(thirdParty?.removable, true);
});

test('loadPlugins 单个插件 inspect 异常时仅记录失败，不中断后续插件加载', async () => {
  const bridge = createFakePluginsBridge([
    {
      manifest: {
        id: 'ok.plugin',
        name: '正常插件',
        version: '1.0.0',
        main: 'index.js',
        hostApiVersion: '3',
        description: '正常',
        author: 'LingXi',
        builtin: true,
      },
      source: 'export function activate() {}',
      assets: {},
    },
  ]);
  const flakyApi: ElectronPluginsAPI = {
    ...bridge.api,
    async inspect(pluginId) {
      if (pluginId === 'broken.inspect') {
        throw new Error('IPC 体检通道异常');
      }
      return bridge.api.inspect(pluginId);
    },
  };
  const env = installTestGlobals(flakyApi);
  restoreGlobals = env.restore;

  const brokenManifest: InstalledPluginManifest = {
    id: 'broken.inspect',
    name: '坏掉的插件',
    version: '1.0.0',
    main: 'index.js',
    hostApiVersion: '3',
    description: '会抛错',
    author: 'bad',
  };
  const okManifest: InstalledPluginManifest = {
    id: 'ok.plugin',
    name: '正常插件',
    version: '1.0.0',
    main: 'index.js',
    hostApiVersion: '3',
    description: '正常',
    author: 'LingXi',
    builtin: true,
  };

  const failures = await loadPlugins([brokenManifest, okManifest]);
  assert.equal(failures.length, 1);
  assert.equal(failures[0]?.id, 'broken.inspect');
  assert.equal(failures[0]?.code, 'LOAD_FAILED');
  assert.match(failures[0]?.message ?? '', /IPC 体检通道异常/);
  assert.equal(usePluginHost().plugins.value.some(item => item.id === 'ok.plugin' && item.active), true);
});
