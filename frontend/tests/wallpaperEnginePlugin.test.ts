import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import {globalSlotRegistry} from '../src/extensions';
import type {ElectronPluginsAPI, ElectronWallpaperAPI, InstalledPluginManifest} from '../src/utils/platform';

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

test('Steam 壁纸工坊插件可注册独立设置 Tab、扫描导入并挂载 app.background.surface，停用后完整回收', async () => {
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

  const wallpaperApi: ElectronWallpaperAPI = {
    async pickWorkshop() {
      return { ok: true, workshopDir: 'D:\\Steam\\431960', items: [] };
    },
    async scanWorkshop() {
      return {
        ok: true,
        workshopDir: 'D:\\Steam\\431960',
        items: [
          {
            id: '2001',
            title: 'Neon City',
            type: 'video',
            file: 'city.mp4',
            kind: 'video',
            playable: true,
            previewUrl: 'lx-media://workshop-preview/2001/preview.jpg',
          },
        ],
      };
    },
    async importFromWorkshop() {
      return {
        ok: true,
        item: {
          id: '2001_city.mp4',
          name: '2001_city',
          ext: '.mp4',
          kind: 'video',
          size: 1024,
          mtime: 1,
          mediaUrl: 'lx-media://wallpapers/2001_city.mp4',
        },
      };
    },
    async list() {
      return { ok: true, items: [] };
    },
    async delete() {
      return { ok: true, deleted: true };
    },
  };

  const globals = globalThis as Record<string, unknown>;
  const prevWindow = globals.window;
  const prevStorage = globals.localStorage;
  const prevDocument = globals.document;

  globals.window = { electronAPI: { plugins: pluginsApi, wallpaper: wallpaperApi } };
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

  // 预设已选壁纸后激活插件，应立即向 app.background.surface 贡献背景组件
  storageMap.set(
    'lx_plugin_data:wallpaper-engine:config',
    JSON.stringify({
      enabled: true,
      activeId: '2001_city.mp4',
      activeMediaUrl: 'lx-media://wallpapers/2001_city.mp4',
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
  assert.equal(styleNodes.length, 1);

  await togglePlugin('wallpaper-engine');
  assert.equal(host.settingsTabs.length, 0);
  assert.equal(globalSlotRegistry.listEntries('app.background.surface').length, 0);
  assert.equal(styleNodes.length, 0);
});
