import assert from 'node:assert/strict';
import {existsSync, mkdtempSync, rmSync} from 'node:fs';
import {createRequire} from 'node:module';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import type {VNode} from 'vue';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import {globalSlotRegistry, globalThemeService} from '../src/extensions';
import type {ElectronPluginsAPI} from '../src/utils/platform';

const require = createRequire(import.meta.url);
const {
  installFromDir,
  listInstalledPlugins,
  readEntrySource,
  readAssetDataUrl,
} = require('../electron/plugins-manager.cjs') as {
  installFromDir: (root: string, sourceDir: string) => unknown;
  listInstalledPlugins: (root: string) => Array<{
    id: string;
    name: string;
    version: string;
    main: string;
    hostApiVersion: string;
    description: string;
    author: string;
  }>;
  readEntrySource: (root: string, id: string) => {
    manifest: {
      id: string;
      name: string;
      version: string;
      main: string;
      hostApiVersion: string;
      description: string;
      author: string;
    };
    source: string;
    styles: string;
  };
  readAssetDataUrl: (root: string, id: string, rel: string) => string;
};

interface FakeStyleEl {
  attrs: Record<string, string>;
  textContent: string;
  setAttribute: (k: string, v: string) => void;
  getAttribute: (k: string) => string | null;
  remove: () => void;
}

function setupEnv(pluginsRoot: string) {
  const globals = globalThis as Record<string, unknown>;
  const prevWindow = globals.window;
  const prevStorage = globals.localStorage;
  const prevDocument = globals.document;
  const storageMap = new Map<string, string>();
  const styleNodes: FakeStyleEl[] = [];

  const api: ElectronPluginsAPI = {
    async list() {
      return { ok: true, plugins: listInstalledPlugins(pluginsRoot) };
    },
    // 宿主注册前先体检（deps / node 运行时 / 权限声明）：这里等价替身，清单合法即通过
    async inspect(pluginId) {
      const entry = readEntrySource(pluginsRoot, pluginId);
      return {
        ok: true,
        inspect: { ok: true, manifest: entry.manifest, deps: {}, runtime: null, nativeBinary: false, warnings: [] },
      };
    },
    async readEntry(pluginId) {
      const entry = readEntrySource(pluginsRoot, pluginId);
      return { ok: true, manifest: entry.manifest, source: entry.source, styles: entry.styles };
    },
    async readAsset(req) {
      return { ok: true, dataUrl: readAssetDataUrl(pluginsRoot, req.id, req.path) };
    },
    async installFromDir() {
      return { ok: false, canceled: true };
    },
    async refresh() {
      return { ok: false, error: '测试环境不刷新快照' };
    },
    async uninstall() {
      return { ok: true };
    },
    async openDir() {
      return { ok: true };
    },
  };

  globals.window = { electronAPI: { plugins: api } };
  globals.localStorage = {
    getItem: (k: string) => storageMap.get(k) ?? null,
    setItem: (k: string, v: string) => { storageMap.set(k, String(v)); },
    removeItem: (k: string) => { storageMap.delete(k); },
  };
  globals.document = {
    head: {
      querySelectorAll: () => [...styleNodes],
      appendChild: (node: FakeStyleEl) => { styleNodes.push(node); },
    },
    createElement: () => {
      const attrs: Record<string, string> = {};
      const node: FakeStyleEl = {
        attrs,
        textContent: '',
        setAttribute: (k, v) => { attrs[k] = v; },
        getAttribute: k => attrs[k] ?? null,
        remove: () => {
          const idx = styleNodes.indexOf(node);
          if (idx >= 0) styleNodes.splice(idx, 1);
        },
      };
      return node;
    },
  };

  return {
    storageMap,
    styleNodes,
    restore() {
      if (prevWindow === undefined) delete globals.window;
      else globals.window = prevWindow;
      if (prevStorage === undefined) delete globals.localStorage;
      else globals.localStorage = prevStorage;
      if (prevDocument === undefined) delete globals.document;
      else globals.document = prevDocument;
    },
  };
}

function collectVNodes(node: unknown, out: VNode[] = []): VNode[] {
  if (!node || typeof node !== 'object') return out;
  if (Array.isArray(node)) {
    for (const child of node) collectVNodes(child, out);
    return out;
  }
  const vnode = node as VNode;
  out.push(vnode);
  if (Array.isArray(vnode.children)) collectVNodes(vnode.children, out);
  return out;
}

let tempRoot: string | null = null;
let restoreEnv: (() => void) | null = null;

beforeEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
});

afterEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
  restoreEnv?.();
  restoreEnv = null;
  if (tempRoot) {
    rmSync(tempRoot, { recursive: true, force: true });
    tempRoot = null;
  }
});

const PLUGIN_SOURCE_DIR = resolve(process.cwd(), '../plugins/claude-code-theme');

/** 第三方插件不入本仓：目录缺失时用例跳过，别人克隆下来不会因此变红。 */
const runWithPlugin = (name: string, fn: () => unknown) => {
  const runner = existsSync(PLUGIN_SOURCE_DIR) ? test : test.skip;
  runner(name, fn);
};

runWithPlugin('Claude Code 主题包插件可安装、注入暖炭黑/米白纸张配色与槽位、实时调参并完整卸载回收', async () => {
  tempRoot = mkdtempSync(join(tmpdir(), 'lx-claude-code-'));
  installFromDir(tempRoot, PLUGIN_SOURCE_DIR);

  const env = setupEnv(tempRoot);
  restoreEnv = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();

  assert.equal(host.plugins.value.length, 1);
  assert.equal(host.plugins.value[0]?.id, 'claude-code-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(host.settingsTabs.length, 0);

  await togglePlugin('claude-code-theme');
  assert.equal(host.plugins.value[0]?.active, true, host.plugins.value[0]?.error);
  assert.equal(env.styleNodes.length, 1);

  const initialOverrides = globalThemeService.getSnapshot().overrides;
  assert.equal(initialOverrides['canvas'], '#161412');
  assert.equal(initialOverrides['accent'], '#d97757');

  // 亮色切换由 ThemeService 折叠出对应 variant，不再依赖 CSS 选择器
  globalThemeService.setPreference('light');
  assert.equal(globalThemeService.getSnapshot().overrides['canvas'], '#faf9f5');
  globalThemeService.setPreference('dark');

  // 样式来自 manifest.frontend.styles（构建期 CSS Modules）：零 !important、零 --lx-* 声明、
  // 零 [data-slot] 穿透、没有裸类名；配置值走 --cc-* 变量，配色只消费宿主令牌。
  const ownCss = env.styleNodes[0]?.textContent ?? '';
  assert.match(ownCss, /--cc-radius/);
  assert.doesNotMatch(ownCss, /!important/);
  assert.doesNotMatch(ownCss, /--lx-[a-z0-9-]+\s*:/);
  assert.doesNotMatch(ownCss, /\[data-slot=/);
  assert.doesNotMatch(ownCss, /html\.dark/);
  assert.match(ownCss, /var\(--lx-canvas\)/);
  for (const className of ownCss.matchAll(/\.(-?[a-zA-Z_][\w-]*)/g)) {
    assert.match(className[1] ?? '', /^lx-[a-z0-9-]{6,}$/i, `裸类名 ${className[1]} 会污染宿主`);
  }
  assert.ok(globalSlotRegistry.listEntries('conversation.input.shell').some(e => e.key === 'claude-code-theme/input-shell'));

  const bgSlot = host.pluginSlots.background.surface as unknown as { render?: () => VNode };
  assert.ok(bgSlot?.render);
  const bgVnode = bgSlot.render();
  assert.match(String(bgVnode.props?.class), /lx-surface-module-terminalBg-/);
  // 点阵配色随明暗态走，不能写死暗色那一套
  const vars = bgVnode.props?.style as Record<string, string>;
  assert.match(vars['--cc-grid-dot'] ?? '', /rgba\(245, 239, 232/);
  assert.equal(vars['--cc-radius'], '10px');
  globalThemeService.setPreference('light');
  const lightVars = (bgSlot.render().props?.style ?? {}) as Record<string, string>;
  assert.match(lightVars['--cc-grid-dot'] ?? '', /rgba\(26, 24, 21/);
  globalThemeService.setPreference('dark');

  const usageSlot = host.pluginSlots.chatInput.contextUsage as unknown as {
    setup?: (props: Record<string, unknown>) => () => VNode;
  };
  assert.ok(usageSlot?.setup);
  const renderUsage = usageSlot.setup({
    isDark: true,
    hasUsage: true,
    contextUsageText: '42.5% · 85K / 200K',
    contextUsageTip: '已使用 42.5%',
    contextRingDash: '16 38',
    tooltipVisible: true,
  });
  const usageNodes = collectVNodes(renderUsage());
  assert.ok(usageNodes.some(n => n.children === 'ctx: 42.5%'));
  assert.ok(usageNodes.some(n => n.props?.role === 'tooltip'));

  assert.equal(host.settingsTabs.length, 1);
  assert.equal(host.settingsTabs[0]?.key, 'plugin:claude-code-theme:appearance');
  assert.equal(host.settingsTabs[0]?.title, 'Claude Code');

  const panelComp = host.settingsTabs[0]?.component as unknown as { render?: () => VNode };
  assert.ok(panelComp?.render);

  const vnodes = collectVNodes(panelComp.render());
  const sageSwatch = vnodes.find(n => n.props?.['data-cc-palette'] === 'sage');
  const radiusSlider = vnodes.find(n => n.props?.type === 'range' && n.props?.max === 16);
  const gridToggle = vnodes.find(n => n.props?.['data-cc-toggle'] === 'terminalGrid');
  assert.ok(sageSwatch && radiusSlider && gridToggle);

  (sageSwatch.props?.onClick as () => void)();
  (radiusSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '6' } });
  (gridToggle.props?.onClick as () => void)();

  const updatedOverrides = globalThemeService.getSnapshot().overrides;
  assert.equal(updatedOverrides['accent'], '#6bbf8a');
  assert.equal(updatedOverrides['material-shell-radius'], '6px');
  assert.equal(host.pluginSlots.background.surface, undefined);

  const savedRaw = env.storageMap.get('lx_plugin_data:claude-code-theme:config');
  assert.ok(savedRaw);
  const saved = JSON.parse(savedRaw) as { palette: string; radiusPx: number; terminalGrid: boolean };
  assert.equal(saved.palette, 'sage');
  assert.equal(saved.radiusPx, 6);
  assert.equal(saved.terminalGrid, false);

  await togglePlugin('claude-code-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], undefined);
  assert.equal(host.pluginSlots.background.surface, undefined);
  assert.equal(host.pluginSlots.chatInput.contextUsage, undefined);
  assert.equal(host.settingsTabs.length, 0);
});
