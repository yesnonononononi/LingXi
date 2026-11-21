import assert from 'node:assert/strict';
import {mkdtempSync, rmSync} from 'node:fs';
import {createRequire} from 'node:module';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import type {VNode} from 'vue';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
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
    async readEntry(pluginId) {
      const entry = readEntrySource(pluginsRoot, pluginId);
      return { ok: true, manifest: entry.manifest, source: entry.source };
    },
    async readAsset(req) {
      return { ok: true, dataUrl: readAssetDataUrl(pluginsRoot, req.id, req.path) };
    },
    async installFromDir() {
      return { ok: false, canceled: true };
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

test('液态玻璃主题包插件可安装、应用注入整套样式/槽位/设置页 Tab、实时调参并完整卸载回收', async () => {
  tempRoot = mkdtempSync(join(tmpdir(), 'lx-liquid-glass-'));
  const pluginSourceDir = resolve(process.cwd(), '../plugins/liquid-glass-theme');
  installFromDir(tempRoot, pluginSourceDir);

  const env = setupEnv(tempRoot);
  restoreEnv = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();

  // 安装后未应用前不执行插件代码
  assert.equal(host.plugins.value.length, 1);
  assert.equal(host.plugins.value[0]?.id, 'liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(host.settingsTabs.length, 0);

  // 点击应用后加载插件
  await togglePlugin('liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(env.styleNodes.length, 1);

  const initialCss = env.styleNodes[0]?.textContent ?? '';
  assert.match(initialCss, /--lx-canvas:\s*#070b14/);
  assert.match(initialCss, /html\.light,\s*html\[data-theme="light"\]/);
  assert.match(initialCss, /backdrop-filter:\s*blur\(20px\)/);
  assert.match(initialCss, /aside\[data-slot="sidebar"\]/);
  assert.match(initialCss, /\[data-slot="chat-input-card"\]/);

  // 槽位组件真实挂载且可渲染 VNode
  const bgSlot = host.pluginSlots.background.surface as unknown as { render?: () => VNode };
  assert.ok(bgSlot?.render);
  const bgVnode = bgSlot.render();
  assert.equal(bgVnode.props?.class, 'lx-lg-aurora');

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
  assert.ok(usageNodes.some(n => n.children === '42.5%'));
  assert.ok(usageNodes.some(n => n.props?.role === 'tooltip'));

  // 设置页 Tab 注册，并可通过面板控件实时修改色调、模糊度与槽位开关
  assert.equal(host.settingsTabs.length, 1);
  assert.equal(host.settingsTabs[0]?.key, 'plugin:liquid-glass-theme:appearance');
  assert.equal(host.settingsTabs[0]?.title, '液态玻璃');

  const panelComp = host.settingsTabs[0]?.component as unknown as { render?: () => VNode };
  assert.ok(panelComp?.render);

  const vnodes = collectVNodes(panelComp.render());
  const auroraSwatch = vnodes.find(n => n.props?.['data-lg-palette'] === 'aurora');
  const blurSlider = vnodes.find(n => n.props?.type === 'range' && n.props?.max === 36);
  const auroraToggle = vnodes.find(n => n.props?.['data-lg-toggle'] === 'auroraBg');
  assert.ok(auroraSwatch && blurSlider && auroraToggle);

  (auroraSwatch.props?.onClick as () => void)();
  (blurSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '32' } });
  (auroraToggle.props?.onClick as () => void)();

  assert.equal(env.styleNodes.length, 1);
  const updatedCss = env.styleNodes[0]?.textContent ?? '';
  assert.match(updatedCss, /--lx-canvas:\s*#0a0816/);
  assert.match(updatedCss, /backdrop-filter:\s*blur\(32px\)/);
  assert.equal(host.pluginSlots.background.surface, undefined);

  const savedRaw = env.storageMap.get('lx_plugin_data:liquid-glass-theme:config');
  assert.ok(savedRaw);
  const saved = JSON.parse(savedRaw) as { palette: string; blurPx: number; auroraBg: boolean };
  assert.equal(saved.palette, 'aurora');
  assert.equal(saved.blurPx, 32);
  assert.equal(saved.auroraBg, false);

  // 停用后全部样式、槽位与设置页 Tab 彻底回收
  await togglePlugin('liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(host.pluginSlots.background.surface, undefined);
  assert.equal(host.pluginSlots.chatInput.contextUsage, undefined);
  assert.equal(host.settingsTabs.length, 0);
});
