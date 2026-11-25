import assert from 'node:assert/strict';
import {existsSync, readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import {afterEach, beforeEach, test} from 'node:test';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import {globalSlotRegistry, globalThemeService} from '../src/extensions';
import type {ElectronHostFsAPI, ElectronPluginsAPI, InstalledPluginManifest} from '../src/utils/platform';

const PLUGIN_DIR = resolve(process.cwd(), '../plugins/wallpaper-engine');

/** 第三方插件不入本仓：目录缺失时依赖插件本体的用例跳过，别人克隆下来不会因此变红。 */
const runWithPlugin = (name: string, fn: () => unknown) => {
  const runner = existsSync(PLUGIN_DIR) ? test : test.skip;
  runner(name, fn);
};

function loadWallpaperPlugin(): { manifest: InstalledPluginManifest; source: string; styles: string } {
  const raw = JSON.parse(readFileSync(resolve(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
    schemaVersion: number;
    id: string;
    name: string;
    version: string;
    description: string;
    author: string;
    frontend: { main: string; styles?: string };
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
    styles: raw.frontend.styles ? readFileSync(resolve(PLUGIN_DIR, raw.frontend.styles), 'utf8') : '',
  };
}

let restoreGlobals: (() => void) | null = null;
type SceneLike = {
  loadCount: number;
  destroyed: boolean;
  lastFit: string;
  lastVolume: number;
  failNext: boolean;
  load: () => Promise<void>;
  destroy: () => void;
  setFit: (fit: string) => void;
  setVolume: (volume: number) => void;
};

function createFakeEngine() {
  const instances: SceneLike[] = [];
  let failNextInstance = false;
  const engine = {
    createScene(_hostEl: unknown, options: { fit: string; volume: number }) {
      const inst: SceneLike = {
        loadCount: 0,
        destroyed: false,
        lastFit: options.fit,
        lastVolume: options.volume,
        failNext: failNextInstance,
        async load() {
          if (inst.destroyed) throw new Error('实例已销毁');
          inst.loadCount += 1;
          if (inst.failNext) throw new Error('着色器编译失败: null');
        },
        destroy() {
          inst.destroyed = true;
        },
        setFit(fit: string) {
          inst.lastFit = fit;
        },
        setVolume(volume: number) {
          inst.lastVolume = volume;
        },
      };
      failNextInstance = false;
      instances.push(inst);
      return inst;
    },
    httpSource(url: string) {
      return { key: url };
    },
  };
  return {
    engine,
    instances,
    failOnNextInstance() {
      failNextInstance = true;
    },
  };
}

const SCENE_CFG = {
  enabled: true,
  activeKind: 'scene',
  activeMediaUrl: 'lx-media://grant/wallpaper-engine/grant1/2002',
  fit: 'cover',
  muted: true,
};

runWithPlugin('场景壁纸换源必须重建引擎实例：同一实例不重复 load，失败后释放实例', async () => {
  const runtimeModule = (await import(pathToFileURL(resolve(PLUGIN_DIR, 'dist/index.js')).href)) as unknown as {
    createSceneRuntime: (options: {
      loadEngine: () => Promise<unknown>;
      getHostEl: () => unknown;
      onError: (message: string) => void;
      onLoaded: () => void;
    }) => {
      sync: (cfg: typeof SCENE_CFG) => Promise<void>;
      dispose: () => void;
      setFit: (fit: string) => void;
      setVolume: (volume: number) => void;
    };
  };
  const { engine, instances, failOnNextInstance } = createFakeEngine();
  const errors: string[] = [];
  let loaded = 0;
  const hostEl = { id: 'host' };
  const runtime = runtimeModule.createSceneRuntime({
    loadEngine: async () => engine,
    getHostEl: () => hostEl,
    onError: (message: string) => errors.push(message),
    onLoaded: () => {
      loaded += 1;
    },
  });

  await runtime.sync(SCENE_CFG);
  assert.equal(instances.length, 1);
  assert.equal(instances[0]?.loadCount, 1);
  assert.equal(loaded, 1);

  // 同一份源重复 sync（例如拖动遮罩滑杆触发的重算）不能再 load 一次
  await runtime.sync({ ...SCENE_CFG, fit: 'contain' });
  assert.equal(instances.length, 1);
  assert.equal(instances[0]?.loadCount, 1);
  assert.equal(instances[0]?.lastFit, 'contain');

  // 换壁纸：旧实例销毁，引擎重新建实例并只 load 一次
  await runtime.sync({ ...SCENE_CFG, activeMediaUrl: 'lx-media://grant/wallpaper-engine/grant1/2003' });
  assert.equal(instances.length, 2);
  assert.equal(instances[0]?.destroyed, true);
  assert.equal(instances[1]?.loadCount, 1);

  // 加载失败：报错留痕，且实例被释放，下一次应用能从干净画布重建
  failOnNextInstance();
  await runtime.sync({ ...SCENE_CFG, activeMediaUrl: 'lx-media://grant/wallpaper-engine/grant1/2004' });
  assert.equal(instances.length, 3);
  assert.equal(instances[1]?.destroyed, true);
  assert.equal(instances[2]?.destroyed, true);
  assert.match(errors[0] ?? '', /场景壁纸加载失败：着色器编译失败: null/);

  await runtime.sync({ ...SCENE_CFG, activeMediaUrl: 'lx-media://grant/wallpaper-engine/grant1/2004' });
  assert.equal(instances.length, 4);
  assert.equal(instances[3]?.loadCount, 1);
  assert.equal(instances[3]?.destroyed, false);

  // 关掉壁纸：释放实例
  runtime.dispose();
  assert.equal(instances[3]?.destroyed, true);
});

beforeEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
});

afterEach(() => {
  restoreGlobals?.();
  restoreGlobals = null;
});

runWithPlugin('Steam 壁纸工坊插件仅挂载 app.background.media、支持批量扫描与 grant 直读，停用后完整回收', async () => {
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
    // 宿主注册前会先体检（deps / node 运行时 / 权限声明）：这里是等价替身，清单本身可用就不用造故障
    async inspect() {
      return {
        ok: true,
        inspect: { ok: true, manifest: pkg.manifest, deps: {}, runtime: null, nativeBinary: false, warnings: [] },
      };
    },
    async readEntry() {
      return { ok: true, manifest: pkg.manifest, source: pkg.source, styles: pkg.styles };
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

  // 样式来自 manifest.frontend.styles：哈希类名、零 !important、零 --lx-* 声明，遮罩深度走 --we-scrim-ink
  const ownCss = (styleNodes[0] as unknown as {textContent: string}).textContent;
  assert.match(ownCss, /var\(--we-scrim-ink\)/);
  assert.doesNotMatch(ownCss, /!important/);
  assert.doesNotMatch(ownCss, /--lx-[a-z0-9-]+\s*:/);
  for (const className of ownCss.matchAll(/\.(-?[a-zA-Z_][\w-]*)/g)) {
    assert.match(className[1] ?? '', /^lx-[a-z0-9-]{6,}$/i, `裸类名 ${className[1]} 会污染宿主`);
  }

  // 背景层根元素：配置值折成变量，遮罩深度跟着 shade 变
  const mediaEntry = globalSlotRegistry
    .listEntries('app.background.media')
    .find(entry => entry.key === 'wallpaper-engine/steam-wallpaper-media');
  const mediaComp = mediaEntry?.component as unknown as { setup?: () => () => unknown };
  const renderMedia = mediaComp?.setup?.();
  assert.ok(renderMedia);
  const mediaRoot = renderMedia() as { props?: Record<string, unknown> };
  assert.match(String(mediaRoot.props?.class), /lx-wallpaper-module-root-/);
  const scrimVars = mediaRoot.props?.style as Record<string, string>;
  assert.equal(scrimVars['--we-scrim-ink'], 'rgba(0, 0, 0, 0.40)');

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

/**
 * 引擎资产不得在宿主 window/document 上挂右键拦截。
 *
 * <p>全站唯一的右键菜单挂在 document 冒泡阶段，且「已被 preventDefault 就让位」（留给 Monaco 这类
 * 自带菜单的区域）。引擎脚本一旦在捕获阶段拦掉 contextmenu，菜单全站消失、原生菜单也没有，
 * 排查时完全不指向壁纸 —— 所以单独钉一条。</p>
 */
runWithPlugin('引擎资产与插件源码都不得拦截宿主的右键事件', () => {
  const asset = readFileSync(resolve(PLUGIN_DIR, 'assets/webwallgl.global.min.js'), 'utf8');
  const {source} = loadWallpaperPlugin();
  const cases: Array<[string, string]> = [['引擎资产', asset], ['插件源码', source]];
  for (const [label, text] of cases) {
    assert.equal(
      /window\.addEventListener\(\s*["']contextmenu["']/.test(text),
      false,
      `${label}不得在 window 上挂 contextmenu 拦截`,
    );
    assert.equal(
      /document\.addEventListener\(\s*["']contextmenu["']/.test(text),
      false,
      `${label}不得在 document 上挂 contextmenu 拦截`,
    );
  }
});
