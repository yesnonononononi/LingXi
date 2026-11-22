import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import {globalSlotRegistry, globalThemeService} from '../src/extensions';
import type {ElectronHostFsAPI, ElectronPluginsAPI, InstalledPluginManifest} from '../src/utils/platform';

const PLUGIN_DIR = resolve(process.cwd(), '../plugins/wallpaper-engine');

function loadWallpaperPlugin(): { manifest: InstalledPluginManifest; source: string } {
  const raw = JSON.parse(readFileSync(resolve(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
    schemaVersion: number;
    id: string;
    name: string;
    version: string;
    description: string;
    author: string;
    frontend: { main: string };
  };
  return {
    manifest: {
      schemaVersion: raw.schemaVersion,
      id: raw.id,
      name: raw.name,
      version: raw.version,
      main: raw.frontend.main,
      hostApiVersion: '3',
      description: raw.description,
      author: raw.author,
    },
    source: readFileSync(resolve(PLUGIN_DIR, raw.frontend.main), 'utf8'),
  };
}

let restoreGlobals: (() => void) | null = null;

beforeEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
});

afterEach(() => {
  restoreGlobals?.();
  restoreGlobals = null;
});

test('Steam 壁纸工坊插件通过通用 hostFs 能力注册设置 Tab、挂载 app.background.surface，停用后完整回收', async () => {
  const pkg = loadWallpaperPlugin();
  const storageMap = new Map<string, string>();
  const styleNodes: Array<{ remove: () => void }> = [];

  const pluginsApi: ElectronPluginsAPI = {
    async list() {
      return { ok: true, plugins: [pkg.manifest] };
    },
    async readEntry() {
      return { ok: true, manifest: pkg.manifest, source: pkg.source };
    },
    async readAsset() {
      return { ok: false, error: 'none' };
    },
    async installFromDir() {
      return { ok: false, canceled: true };
    },
    async refresh() {
      return { ok: true, manifest: pkg.manifest };
    },
    async uninstall() {
      return { ok: true };
    },
    async openDir() {
      return { ok: true };
    },
  };

  const hostFsApi: ElectronHostFsAPI = {
    async pickDirectory() {
      return { ok: true, grantId: 'grant1', dir: 'D:\\Steam\\431960' };
    },
    async listGrants() {
      return { ok: true, items: [{ grantId: 'grant1', dir: 'D:\\Steam\\431960', updatedAt: 1 }] };
    },
    async readDir() {
      return { ok: true, entries: [{ name: '2001', isDirectory: true, size: 0, mtime: 1 }] };
    },
    async readText() {
      return {
        ok: true,
        content: JSON.stringify({ title: 'Neon City', type: 'video', file: 'city.mp4', preview: 'preview.jpg' }),
      };
    },
    async importFile() {
      return {
        ok: true,
        item: {
          fileName: '2001_city.mp4',
          ext: '.mp4',
          size: 1024,
          mtime: 1,
          mediaUrl: 'lx-media://plugin-data/wallpaper-engine/2001_city.mp4',
        },
      };
    },
    async listDataFiles() {
      return { ok: true, items: [] };
    },
    async deleteDataFile() {
      return { ok: true, deleted: true };
    },
  };

  const globals = globalThis as Record<string, unknown>;
  const prevWindow = globals.window;
  const prevStorage = globals.localStorage;
  const prevDocument = globals.document;

  globals.window = { electronAPI: { plugins: pluginsApi, hostFs: hostFsApi } };
  globals.localStorage = {
    getItem: (k: string) => storageMap.get(k) ?? null,
    setItem: (k: string, v: string) => { storageMap.set(k, String(v)); },
    removeItem: (k: string) => { storageMap.delete(k); },
  };
  globals.document = {
    head: {
      querySelectorAll: () => [...styleNodes],
      appendChild: (node: { remove: () => void }) => { styleNodes.push(node); },
    },
    createElement: () => {
      const node = {
        textContent: '',
        setAttribute: () => {},
        remove: () => {
          const idx = styleNodes.indexOf(node);
          if (idx >= 0) styleNodes.splice(idx, 1);
        },
      };
      return node;
    },
  };
  restoreGlobals = () => {
    globals.window = prevWindow;
    globals.localStorage = prevStorage;
    globals.document = prevDocument;
  };

  storageMap.set(
    'lx_plugin_data:wallpaper-engine:config',
    JSON.stringify({
      enabled: true,
      activeId: '2001_city.mp4',
      activeMediaUrl: 'lx-media://plugin-data/wallpaper-engine/2001_city.mp4',
      activeKind: 'video',
      shade: 40,
      fit: 'cover',
      muted: true,
    }),
  );

  await initInstalledPlugins();
  await togglePlugin('wallpaper-engine');

  const host = usePluginHost();
  assert.equal(host.settingsTabs.length, 1);
  assert.equal(host.settingsTabs[0]?.title, 'Steam 壁纸');
  assert.equal(
    globalSlotRegistry.listEntries('app.background.surface').some(e => e.key === 'wallpaper-engine/steam-wallpaper-surface'),
    true,
  );
  assert.equal(
    globalSlotRegistry.listEntries('conversation.input.shell').some(e => e.key === 'wallpaper-engine/wallpaper-glass-input-shell'),
    true,
  );
  assert.equal(
    globalSlotRegistry.listEntries('settings.modal.shell').some(e => e.key === 'wallpaper-engine/wallpaper-glass-settings-shell'),
    true,
  );
  assert.ok(globalThemeService.getSnapshot().overrides['surface-sidebar']);
  assert.equal(styleNodes.length, 1);

  // 切换到插件内部的「液态玻璃」Tab 并调节模糊半径
  const tabComp = host.settingsTabs[0]?.component as unknown as {
    setup?: () => () => { children?: unknown[] };
  };
  const renderTab = tabComp?.setup?.();
  assert.ok(renderTab);

  const collectNodes = (node: unknown, out: Array<{ props?: Record<string, unknown> }> = []) => {
    if (!node || typeof node !== 'object') return out;
    if (Array.isArray(node)) {
      for (const item of node) collectNodes(item, out);
      return out;
    }
    const vnode = node as { props?: Record<string, unknown>; children?: unknown };
    out.push(vnode);
    if (vnode.children) collectNodes(vnode.children, out);
    return out;
  };

  const glassTabBtn = collectNodes(renderTab()).find(n => n.props?.['data-we-subtab'] === 'glass');
  assert.ok(glassTabBtn);
  (glassTabBtn.props?.onClick as () => void)();

  const blurSlider = collectNodes(renderTab()).find(n => n.props?.['data-we-glass-range'] === 'blur');
  assert.ok(blurSlider);
  (blurSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '28' } });
  assert.match(globalThemeService.getSnapshot().overrides['material-chrome-backdrop'] ?? '', /^blur\(28px\)/);

  // 切换到插件内部的「字体颜色」Tab 并应用自定义颜色，不改宿主源码即可覆盖字体令牌

  const fontTabBtn = collectNodes(renderTab()).find(n => n.props?.['data-we-subtab'] === 'font');
  assert.ok(fontTabBtn);
  (fontTabBtn.props?.onClick as () => void)();

  const primaryPicker = collectNodes(renderTab()).find(n => n.props?.['data-we-color'] === 'primary');
  assert.ok(primaryPicker);
  (primaryPicker.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#ff6699' } });
  assert.equal(globalThemeService.getSnapshot().overrides['text-primary'], '#ff6699');
  // 浅色文字同时自动把表面/浮层令牌切为深色半透明，避免亮色模式下白字撞白底
  assert.match(globalThemeService.getSnapshot().overrides['surface'] ?? '', /^rgba\(15, 23, 42/);

  await togglePlugin('wallpaper-engine');
  assert.equal(host.settingsTabs.length, 0);
  assert.equal(globalSlotRegistry.listEntries('app.background.surface').length, 0);
  assert.equal(globalSlotRegistry.listEntries('conversation.input.shell').length, 0);
  assert.equal(globalSlotRegistry.listEntries('settings.modal.shell').length, 0);
  assert.equal(globalThemeService.getSnapshot().overrides['surface-sidebar'], undefined);
  assert.equal(globalThemeService.getSnapshot().overrides['text-primary'], undefined);
  assert.equal(styleNodes.length, 0);
});
