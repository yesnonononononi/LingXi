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

test('Steam 壁纸工坊插件仅挂载 app.background.media、支持批量扫描与 grant 直读，停用后完整回收', async () => {
  const pkg = loadWallpaperPlugin();
  const storageMap = new Map<string, string>();
  const styleNodes: Array<{ remove: () => void }> = [];
  let importCalls = 0;
  let batchCalls = 0;
  let readTextCalls = 0;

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
      readTextCalls += 1;
      return {
        ok: true,
        content: JSON.stringify({ title: 'Neon City', type: 'video', file: 'city.mp4', preview: 'preview.jpg' }),
      };
    },
    async readSubdirTextBatch() {
      batchCalls += 1;
      return {
        ok: true,
        items: [
          {
            dirName: '2001',
            content: JSON.stringify({ title: 'Neon City', type: 'video', file: 'city.mp4', preview: 'preview.jpg' }),
          },
          {
            dirName: '2002',
            content: JSON.stringify({ title: 'Sunset Cat', type: 'scene', file: 'scene.json', preview: 'preview.jpg' }),
          },
        ],
      };
    },
    async importFile() {
      importCalls += 1;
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
      activeId: 'grant:2001',
      activeMediaUrl: 'lx-media://grant/wallpaper-engine/grant1/2001/city.mp4',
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

  // 仅贡献 app.background.media，不再抢占主题槽位或覆盖玻璃/字体令牌
  assert.equal(
    globalSlotRegistry.listEntries('app.background.media').some(e => e.key === 'wallpaper-engine/steam-wallpaper-media'),
    true,
  );
  assert.equal(globalSlotRegistry.listEntries('app.background.surface').length, 0);
  assert.equal(globalSlotRegistry.listEntries('conversation.input.shell').length, 0);
  assert.equal(globalSlotRegistry.listEntries('settings.modal.shell').length, 0);
  assert.equal(globalThemeService.getSnapshot().overrides['surface-sidebar'], undefined);
  assert.equal(globalThemeService.getSnapshot().overrides['text-primary'], undefined);
  assert.equal(styleNodes.length, 1);

  const tabComp = host.settingsTabs[0]?.component as unknown as {
    setup?: () => () => { children?: unknown[] };
  };
  const renderTab = tabComp?.setup?.();
  assert.ok(renderTab);

  // 触发列表刷新：走批量扫描，不走 N+1 readText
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

  const refreshBtn = collectNodes(renderTab()).find(
    n => n.props?.type === 'button' && n.props?.onClick && (n as { children?: unknown }).children === '刷新',
  );
  assert.ok(refreshBtn);
  await (refreshBtn.props?.onClick as () => Promise<void>)();
  assert.equal(batchCalls, 1);
  assert.equal(readTextCalls, 0);

  // 点击工坊壁纸「应用」：走 grant 直读，不触发 importFile 整包复制
  const applyBtn = collectNodes(renderTab()).find(n => n.props?.['data-we-apply'] === '2001');
  assert.ok(applyBtn);
  (applyBtn.props?.onClick as () => void)();
  assert.equal(importCalls, 0);
  const savedCfg = JSON.parse(storageMap.get('lx_plugin_data:wallpaper-engine:config') ?? '{}') as {
    activeId?: string;
    activeMediaUrl?: string;
  };
  assert.equal(savedCfg.activeId, 'grant:2001');
  assert.equal(savedCfg.activeMediaUrl, 'lx-media://grant/wallpaper-engine/grant1/2001/city.mp4');

  // 点击 scene 壁纸「应用」：同样支持直读并记录 activeKind = 'scene'
  const applySceneBtn = collectNodes(renderTab()).find(n => n.props?.['data-we-apply'] === '2002');
  assert.ok(applySceneBtn);
  assert.equal(applySceneBtn.props?.disabled, false);
  (applySceneBtn.props?.onClick as () => void)();
  const savedSceneCfg = JSON.parse(storageMap.get('lx_plugin_data:wallpaper-engine:config') ?? '{}') as {
    activeId?: string;
    activeKind?: string;
    activeMediaUrl?: string;
  };
  assert.equal(savedSceneCfg.activeId, 'grant:2002');
  assert.equal(savedSceneCfg.activeKind, 'scene');
  assert.equal(savedSceneCfg.activeMediaUrl, 'lx-media://grant/wallpaper-engine/grant1/2002');

  // 停用插件后完整回收
  await togglePlugin('wallpaper-engine');
  assert.equal(host.settingsTabs.length, 0);
  assert.equal(globalSlotRegistry.listEntries('app.background.media').length, 0);
  assert.equal(styleNodes.length, 0);
});
