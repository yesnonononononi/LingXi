/**
 * Steam 壁纸工坊（构建版）。
 *
 * <p>三条硬约束：产物必须是单文件 ESM、只能从 `globalThis.LingXi.vue` 取 Vue、样式走
 * `manifest.frontend.styles`（宿主注入与回收）。WebWallGL 引擎脚本仍按需从
 * `ctx.resolveAsset` 取 data URL 注入 —— 那是**可执行脚本**，不是样式，不能被 CSS Modules 打包。</p>
 */
import styles from './wallpaper.module.css';

type Dict = Record<string, string>;

const PLUGIN_ID = 'wallpaper-engine';

interface WallpaperConfig {
  enabled: boolean;
  activeId: string;
  activeMediaUrl: string;
  activeKind: string;
  shade: number;
  fit: string;
  muted: boolean;
}

const DEFAULT_CONFIG: WallpaperConfig = {
  enabled: true,
  activeId: '',
  activeMediaUrl: '',
  activeKind: 'video',
  shade: 42,
  fit: 'cover',
  muted: true,
};

const MEDIA_EXT_KIND: Record<string, string> = {
  '.mp4': 'video',
  '.m4v': 'video',
  '.webm': 'video',
  '.gif': 'image',
  '.jpg': 'image',
  '.jpeg': 'image',
  '.png': 'image',
  '.webp': 'image',
};

const VALID_KINDS = new Set(['video', 'image', 'scene', 'web']);
const PREVIEW_EXTS = new Set(['.jpg', '.jpeg', '.png', '.webp', '.gif']);

const TAB_ICON_PATH =
  'M4 5a2 2 0 012-2h12a2 2 0 012 2v10a2 2 0 01-2 2H6a2 2 0 01-2-2V5zm4 14h8m-4-2v2';

interface WorkshopItem {
  id: string;
  title: string;
  type: string;
  file: string | null;
  kind: string | null;
  playable: boolean;
  canCollect: boolean;
  mediaUrl: string | null;
  previewUrl: string | null;
}

interface LibraryItem {
  id: string;
  name: string;
  kind: string;
  mediaUrl: string;
}

function extname(fileName: unknown): string {
  const text = String(fileName ?? '');
  const idx = text.lastIndexOf('.');
  return idx >= 0 ? text.slice(idx).toLowerCase() : '';
}

function normalizeConfig(raw: unknown): WallpaperConfig {
  const src = raw && typeof raw === 'object' ? (raw as Partial<WallpaperConfig>) : {};
  const next: WallpaperConfig = {...DEFAULT_CONFIG, ...src};
  next.enabled = Boolean(next.enabled);
  next.activeId = typeof next.activeId === 'string' ? next.activeId : '';
  next.activeMediaUrl = typeof next.activeMediaUrl === 'string' ? next.activeMediaUrl : '';
  next.activeKind = VALID_KINDS.has(next.activeKind) ? next.activeKind : 'video';
  next.shade = Math.min(85, Math.max(0, Number(next.shade) || 0));
  next.fit = next.fit === 'contain' ? 'contain' : 'cover';
  next.muted = next.muted !== false;
  return next;
}

/** 遮罩深度进不了 CSS Modules，折算成 root 上的 `--we-scrim-ink`。 */
function buildScrimVars(config: WallpaperConfig): Dict {
  return {'--we-scrim-ink': `rgba(0, 0, 0, ${(config.shade / 100).toFixed(2)})`};
}

function buildGrantMediaUrl(grantId: string, relPath: string): string {
  const encodedRel = String(relPath)
    .split('/')
    .filter(Boolean)
    .map(seg => encodeURIComponent(seg))
    .join('/');
  return `lx-media://grant/${encodeURIComponent(PLUGIN_ID)}/${encodeURIComponent(grantId)}/${encodedRel}`;
}

function resolveWorkshopKind(projectType: string, rawFile: string): string | null {
  const ext = rawFile ? extname(rawFile) : '';
  if (ext && MEDIA_EXT_KIND[ext]) return MEDIA_EXT_KIND[ext] ?? null;
  if (projectType === 'scene' || ext === '.json' || ext === '.pkg') return 'scene';
  if (projectType === 'web' || ext === '.html' || ext === '.htm') return 'web';
  return null;
}

const WORKSHOP_CANDIDATE_SUBPATHS = [
  '',
  '431960',
  'content/431960',
  'workshop/content/431960',
  'steamapps/workshop/content/431960',
  'steam/steamapps/workshop/content/431960',
];

function parseLibraryFoldersVdf(vdfText: string): string[] {
  const libs: string[] = [];
  const pathRe = /"path"\s+"([^"]+)"/gi;
  let match: RegExpExecArray | null;
  while ((match = pathRe.exec(vdfText)) !== null) {
    const raw = String(match[1]).replace(/\\\\/g, '\\').trim();
    if (raw) libs.push(raw);
  }
  return libs;
}

function parseWorkshopEntry(
  dirName: string,
  jsonText: string,
  grantId: string,
  relPrefix = '',
): WorkshopItem | null {
  const project = JSON.parse(jsonText) as Record<string, unknown>;
  if (!project || typeof project !== 'object') return null;
  const projectType = typeof project.type === 'string' ? project.type.toLowerCase() : 'unknown';
  const rawFile = typeof project.file === 'string' ? project.file.replace(/\\/g, '/') : '';
  const kind = resolveWorkshopKind(projectType, rawFile);
  const rawPreview = typeof project.preview === 'string' ? project.preview.replace(/\\/g, '/') : '';
  const hasPreview = Boolean(rawPreview && PREVIEW_EXTS.has(extname(rawPreview)));
  const itemBase = relPrefix ? `${relPrefix}/${dirName}` : dirName;

  let relFile: string | null = null;
  let mediaUrl: string | null = null;
  if (kind === 'video' || kind === 'image') {
    relFile = `${itemBase}/${rawFile}`;
    mediaUrl = buildGrantMediaUrl(grantId, relFile);
  } else if (kind === 'scene') {
    mediaUrl = buildGrantMediaUrl(grantId, itemBase);
  } else if (kind === 'web' && rawFile) {
    relFile = `${itemBase}/${rawFile}`;
    mediaUrl = buildGrantMediaUrl(grantId, relFile);
  }

  const title = typeof project.title === 'string' && project.title.trim() ? project.title.trim() : dirName;
  return {
    id: dirName,
    title,
    type: projectType,
    file: relFile,
    kind,
    playable: Boolean(kind && mediaUrl),
    canCollect: kind === 'video' || kind === 'image',
    mediaUrl,
    previewUrl: hasPreview ? buildGrantMediaUrl(grantId, `${itemBase}/${rawPreview}`) : null,
  };
}

interface HostVue {
  defineComponent(options: Record<string, unknown>): unknown;
  h(tag: unknown, props?: Record<string, unknown> | null, children?: unknown): unknown;
  ref<T>(value: T): {value: T};
  watch(source: unknown, handler: (value: never) => void, options?: Record<string, unknown>): () => void;
  onMounted(fn: () => void): void;
  onBeforeUnmount(fn: () => void): void;
}

interface RuntimeOptions {
  loadEngine: () => Promise<unknown>;
  getHostEl: () => unknown;
  onError?: (message: string) => void;
  onLoaded?: () => void;
}

interface SceneInstance {
  load(source: unknown): Promise<void>;
  destroy?: () => void;
  release?: () => void;
  setFit(fit: string): void;
  setVolume(volume: number): void;
}

interface Engine {
  createScene(hostEl: unknown, options: {fit: string; fps: number; volume: number}): SceneInstance;
  httpSource(url: string): unknown;
}

interface SlotContribution {
  readonly key: string;
  readonly label?: string;
  readonly iconPath?: string;
  readonly order?: number;
  readonly component: unknown;
}

interface PluginContext {
  readonly storage: {
    get<T>(key: string, fallback: T): T;
    set(key: string, value: unknown): void;
  };
  resolveAsset?(rel: string): Promise<string | null>;
  readonly slots: {
    contribute(name: string, item: SlotContribution): () => void;
  };
}

function resolveHostVue(): HostVue {
  const host = (globalThis as unknown as {LingXi?: {vue?: HostVue}}).LingXi;
  if (!host?.vue) throw new Error('Steam 壁纸工坊: 宿主没有暴露 globalThis.LingXi.vue');
  return host.vue;
}

let webWallGlPromise: Promise<unknown> | null = null;

function loadWebWallGL(ctx: PluginContext): Promise<unknown> {
  const globals = globalThis as unknown as {WebWallGL?: unknown};
  if (globals.WebWallGL) return Promise.resolve(globals.WebWallGL);
  if (webWallGlPromise) return webWallGlPromise;
  webWallGlPromise = (async () => {
    if (typeof ctx.resolveAsset !== 'function' || typeof document === 'undefined') {
      throw new Error('当前环境不支持加载 WebWallGL 引擎');
    }
    const dataUrl = await ctx.resolveAsset('assets/webwallgl.global.min.js');
    if (!dataUrl) throw new Error('未找到 WebWallGL 引擎资产');
    await new Promise<void>((resolve, reject) => {
      const script = document.createElement('script') as HTMLScriptElement;
      script.src = dataUrl;
      script.async = true;
      script.onload = () => resolve();
      script.onerror = () => reject(new Error('WebWallGL 引擎脚本加载失败'));
      (document.head || document.documentElement).appendChild(script);
    });
    if (!globals.WebWallGL) throw new Error('WebWallGL 全局对象未就绪');
    return globals.WebWallGL;
  })().catch((err: unknown) => {
    webWallGlPromise = null;
    throw err;
  });
  return webWallGlPromise;
}

function createWebWallpaperSource(entryUrl: string) {
  const dir = entryUrl.replace(/[?#].*$/, '').replace(/\/[^/]*$/, '');
  let projectPromise: Promise<Record<string, unknown>> | null = null;
  return {
    key: dir,
    project() {
      projectPromise ??= fetch(`${dir}/project.json`)
        .then(r => (r.ok ? r.json() : null))
        .catch(() => null)
        .then((p: unknown) => ({...(p && typeof p === 'object' ? p : {}), type: 'web'}));
      return projectPromise;
    },
    async webEntry() {
      return {url: entryUrl};
    },
    scenePkg() {
      return Promise.reject(new Error('网页壁纸不包含 scene.pkg'));
    },
  };
}

interface SceneRuntime {
  sync(cfg: WallpaperConfig): Promise<void>;
  dispose(): void;
  setFit(fit: string): void;
  setVolume(volume: number): void;
}

/**
 * 场景/网页壁纸的引擎实例生命周期。
 *
 * <p>引擎的 `load()` 只能配一次 WebGL 上下文：对同一实例再 load 会拿到上一轮已交还的
 * 上下文，内置着色器编译直接失败（只有一条「着色器编译失败: null」），而且之后每次重试
 * 都卡在同一状态。所以换源一律销毁旧实例、由引擎在宿主容器里重新建画布。</p>
 */
export function createSceneRuntime(options: RuntimeOptions): SceneRuntime {
  const {loadEngine, getHostEl, onError, onLoaded} = options;
  let inst: SceneInstance | null = null;
  let loadedKey = '';
  let gen = 0;

  const dispose = () => {
    gen += 1;
    loadedKey = '';
    const current = inst;
    inst = null;
    if (!current) return;
    try {
      if (typeof current.destroy === 'function') current.destroy();
      else current.release?.();
    } catch {
      // 已销毁的 WebGL 上下文错误，忽略
    }
  };

  const setFit = (fit: string) => {
    inst?.setFit(fit);
  };

  const setVolume = (volume: number) => {
    inst?.setVolume(volume);
  };

  const sync = async (cfg: WallpaperConfig) => {
    const engineKind = cfg.activeKind === 'scene' || cfg.activeKind === 'web';
    if (!cfg.enabled || !cfg.activeMediaUrl || !engineKind) {
      dispose();
      return;
    }
    if (!getHostEl()) return;
    const nextKey = `${cfg.activeKind}|${cfg.activeMediaUrl}`;
    const fit = cfg.fit === 'contain' ? 'contain' : 'cover';
    const volume = cfg.muted ? 0 : 1;
    // 同源重入（例如拖动遮罩滑杆引发重算）只更新参数：同一实例的 load() 只能调用一次，
    // 二次 load 会复用上一轮已交还的 WebGL 上下文，着色器编译必然失败。
    if (inst && loadedKey === nextKey) {
      inst.setFit(fit);
      inst.setVolume(volume);
      return;
    }
    // 换壁纸（或上一轮失败留下的残骸）一律先销毁，让引擎在宿主容器里重新建画布。
    dispose();
    const token = ++gen;
    try {
      const engine = (await loadEngine()) as Engine;
      if (token !== gen || !getHostEl()) return;
      const created = engine.createScene(getHostEl(), {fit, fps: 60, volume});
      inst = created;
      loadedKey = nextKey;
      await created.load(
        cfg.activeKind === 'web'
          ? createWebWallpaperSource(cfg.activeMediaUrl)
          : engine.httpSource(cfg.activeMediaUrl),
      );
      if (token === gen) onLoaded?.();
    } catch (err) {
      if (token !== gen) return;
      onError?.(`场景壁纸加载失败：${err instanceof Error ? err.message : String(err)}`);
      // 失败后清掉半死不活的实例，下一次应用才能从干净画布重建。
      dispose();
    }
  };

  return {sync, dispose, setFit, setVolume};
}

interface HostFsResult {
  ok?: boolean;
  error?: string;
  canceled?: boolean;
  grantId?: string;
  dir?: string;
  entries?: Array<{name: string; isDirectory: boolean; size: number; mtime: number}>;
  items?: Array<Record<string, unknown>>;
  content?: string;
  item?: {fileName: string; ext: string; mediaUrl: string};
  deleted?: boolean;
}

interface HostFs {
  pickDirectory(req: Record<string, unknown>): Promise<HostFsResult>;
  listGrants(req: Record<string, unknown>): Promise<HostFsResult>;
  readDir(req: Record<string, unknown>): Promise<HostFsResult>;
  readText(req: Record<string, unknown>): Promise<HostFsResult>;
  readSubdirTextBatch?(req: Record<string, unknown>): Promise<HostFsResult>;
  importFile(req: Record<string, unknown>): Promise<HostFsResult>;
  listDataFiles(req: Record<string, unknown>): Promise<HostFsResult>;
  deleteDataFile(req: Record<string, unknown>): Promise<HostFsResult>;
}

function resolveHostFs(): HostFs | null {
  const globals = globalThis as unknown as {LingXi?: {hostFs?: HostFs}};
  return globals.LingXi?.hostFs ?? null;
}

export function activate(ctx: PluginContext): () => void {
  const {defineComponent, h, onBeforeUnmount, onMounted, ref, watch} = resolveHostVue();

  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const activeGrantId = ref('');
  const workshopDir = ref('');
  const workshopItems = ref<WorkshopItem[]>([]);
  const libraryItems = ref<LibraryItem[]>([]);
  const busy = ref(false);
  const errorMsg = ref('');
  const discoveredLibHint = ref('');

  const updateConfig = (patch: Partial<WallpaperConfig>) => {
    const next = normalizeConfig({...config.value, ...patch});
    config.value = next;
    ctx.storage.set('config', next);
  };

  const scanSubpathViaHostFs = async (hostFs: HostFs, grantId: string, relPrefix: string): Promise<WorkshopItem[]> => {
    const scanned: WorkshopItem[] = [];
    if (typeof hostFs.readSubdirTextBatch === 'function') {
      try {
        const batchRes = await hostFs.readSubdirTextBatch({
          pluginId: PLUGIN_ID,
          grantId,
          relPath: relPrefix,
          targetFile: 'project.json',
        });
        if (batchRes.ok && Array.isArray(batchRes.items)) {
          for (const row of batchRes.items) {
            try {
              const parsed = parseWorkshopEntry(
                String(row.dirName),
                String(row.content),
                grantId,
                relPrefix,
              );
              if (parsed) scanned.push(parsed);
            } catch {
              // 跳过损坏的 project.json
            }
          }
          return scanned;
        }
      } catch {
        // 主进程未重启时新 IPC 尚未注册，自动回退到 readDir + readText
      }
    }

    const dirRes = await hostFs.readDir({pluginId: PLUGIN_ID, grantId, relPath: relPrefix});
    if (!dirRes.ok || !Array.isArray(dirRes.entries)) return [];
    for (const entry of dirRes.entries) {
      if (!entry.isDirectory) continue;
      try {
        const relPath = relPrefix ? `${relPrefix}/${entry.name}/project.json` : `${entry.name}/project.json`;
        const textRes = await hostFs.readText({pluginId: PLUGIN_ID, grantId, relPath});
        if (!textRes.ok || !textRes.content) continue;
        const parsed = parseWorkshopEntry(entry.name, textRes.content, grantId, relPrefix);
        if (parsed) scanned.push(parsed);
      } catch {
        // 跳过缺少或损坏的 project.json
      }
    }
    return scanned;
  };

  /** 在插件包内自包含工坊目录探测：无论用户选了 Steam 根、SteamLibrary 还是 431960 目录都能自动定位。 */
  const scanWorkshopViaHostFs = async (hostFs: HostFs, grantId: string): Promise<WorkshopItem[]> => {
    discoveredLibHint.value = '';
    for (const relPrefix of WORKSHOP_CANDIDATE_SUBPATHS) {
      const scanned = await scanSubpathViaHostFs(hostFs, grantId, relPrefix);
      if (scanned.length > 0) {
        scanned.sort((a, b) => Number(b.playable) - Number(a.playable) || a.title.localeCompare(b.title));
        return scanned;
      }
    }
    // 未在当前目录下找到壁纸时，尝试读取 libraryfolders.vdf 给用户提示其他 Steam 库路径
    for (const vdfRel of ['steamapps/libraryfolders.vdf', 'libraryfolders.vdf']) {
      try {
        const res = await hostFs.readText({pluginId: PLUGIN_ID, grantId, relPath: vdfRel});
        if (res.ok && res.content) {
          const libs = parseLibraryFoldersVdf(res.content);
          if (libs.length > 0) {
            discoveredLibHint.value = `${(libs[0] ?? '').replace(/[\\/]+$/, '')}\\steamapps\\workshop\\content\\431960`;
            break;
          }
        }
      } catch {
        // 忽略不存在的 libraryfolders.vdf
      }
    }
    return [];
  };

  const refreshLists = async () => {
    const hostFs = resolveHostFs();
    if (!hostFs) {
      errorMsg.value = '受控本地文件能力仅在桌面端可用';
      return;
    }
    busy.value = true;
    errorMsg.value = '';
    try {
      const [grantsRes, libRes] = await Promise.all([
        hostFs.listGrants({pluginId: PLUGIN_ID}),
        hostFs.listDataFiles({pluginId: PLUGIN_ID}),
      ]);
      const grants = grantsRes.ok && Array.isArray(grantsRes.items) ? grantsRes.items : [];
      if (grants.length > 0) {
        const latest = grants[0] as {grantId: string; dir: string};
        activeGrantId.value = latest.grantId;
        workshopDir.value = latest.dir;
        workshopItems.value = await scanWorkshopViaHostFs(hostFs, latest.grantId);
      } else {
        activeGrantId.value = '';
        workshopDir.value = '';
        workshopItems.value = [];
      }
      if (libRes.ok && Array.isArray(libRes.items)) {
        libraryItems.value = libRes.items
          .filter(item => Boolean(MEDIA_EXT_KIND[String(item.ext)]))
          .map(item => {
            const fileName = String(item.fileName);
            const ext = String(item.ext);
            return {
              id: fileName,
              name: fileName.slice(0, fileName.length - ext.length),
              kind: MEDIA_EXT_KIND[ext] ?? 'video',
              mediaUrl: String(item.mediaUrl),
            };
          });
      }
    } catch (err) {
      errorMsg.value = err instanceof Error ? err.message : String(err);
    } finally {
      busy.value = false;
    }
  };

  const handlePickWorkshop = async () => {
    const hostFs = resolveHostFs();
    if (!hostFs) return;
    busy.value = true;
    errorMsg.value = '';
    try {
      const res = await hostFs.pickDirectory({
        pluginId: PLUGIN_ID,
        title: '选择 Steam 根目录或 Wallpaper Engine 工坊目录（431960）',
        defaultPath: discoveredLibHint.value || workshopDir.value || undefined,
      });
      if (res.ok && res.grantId) {
        activeGrantId.value = res.grantId;
        workshopDir.value = res.dir || '';
        workshopItems.value = await scanWorkshopViaHostFs(hostFs, res.grantId);
      } else if (!res.canceled && res.error) {
        errorMsg.value = res.error;
      }
    } catch (err) {
      errorMsg.value = err instanceof Error ? err.message : String(err);
    } finally {
      busy.value = false;
    }
  };

  /** 通过 lx-media://grant 流式直读应用壁纸，不复制整包文件。 */
  const handleApplyWorkshopDirect = (item: WorkshopItem) => {
    if (!item.playable || !item.mediaUrl) return;
    errorMsg.value = '';
    updateConfig({
      enabled: true,
      activeId: `grant:${item.id}`,
      activeMediaUrl: item.mediaUrl,
      activeKind: item.kind ?? 'video',
    });
  };

  /** 按需把单文件壁纸复制到插件私有目录，避免原工坊取消订阅后失效。 */
  const handleCollectWorkshopItem = async (item: WorkshopItem) => {
    const hostFs = resolveHostFs();
    if (!hostFs || !activeGrantId.value || !item.canCollect || !item.file) return;
    busy.value = true;
    errorMsg.value = '';
    try {
      const res = await hostFs.importFile({
        pluginId: PLUGIN_ID,
        grantId: activeGrantId.value,
        relPath: item.file,
        targetName: `${item.id}_${item.file.split('/').pop()}`,
      });
      if (!res.ok || !res.item) {
        errorMsg.value = res.error || '收藏壁纸失败';
        return;
      }
      const imported = res.item;
      updateConfig({
        enabled: true,
        activeId: imported.fileName,
        activeMediaUrl: imported.mediaUrl,
        activeKind: MEDIA_EXT_KIND[imported.ext] ?? 'video',
      });
      await refreshLists();
    } catch (err) {
      errorMsg.value = err instanceof Error ? err.message : String(err);
    } finally {
      busy.value = false;
    }
  };

  const handleApplyLibraryItem = (item: LibraryItem) => {
    errorMsg.value = '';
    updateConfig({
      enabled: true,
      activeId: item.id,
      activeMediaUrl: item.mediaUrl,
      activeKind: item.kind,
    });
  };

  const handleDeleteLibraryItem = async (item: LibraryItem) => {
    const hostFs = resolveHostFs();
    if (!hostFs) return;
    await hostFs.deleteDataFile({pluginId: PLUGIN_ID, fileName: item.id});
    if (config.value.activeId === item.id) {
      updateConfig({activeId: '', activeMediaUrl: ''});
    }
    await refreshLists();
  };

  const WallpaperMediaLayer = defineComponent({
    name: 'SteamWallpaperMediaLayer',
    setup() {
      const sceneHostRef = ref(null);
      const scene = createSceneRuntime({
        loadEngine: () => loadWebWallGL(ctx),
        getHostEl: () => sceneHostRef.value,
        onError: (message) => {
          errorMsg.value = message;
        },
        onLoaded: () => {
          errorMsg.value = '';
        },
      });

      onMounted(() => {
        void scene.sync(config.value);
      });

      watch(() => [config.value.enabled, config.value.activeMediaUrl, config.value.activeKind], () => {
        void scene.sync(config.value);
      });

      watch(() => config.value.fit, (fit) => {
        scene.setFit(fit === 'contain' ? 'contain' : 'cover');
      });

      watch(() => config.value.muted, (muted) => {
        scene.setVolume(muted ? 0 : 1);
      });

      onBeforeUnmount(() => {
        scene.dispose();
      });

      const onMediaError = () => {
        errorMsg.value = '当前壁纸源文件加载失败（可能已取消订阅或移除了目录授权），请重新选择。';
      };

      return () => {
        const cfg = config.value;
        if (!cfg.enabled || !cfg.activeMediaUrl) return null;
        const objectFit = cfg.fit === 'contain' ? 'contain' : 'cover';
        let mediaNode: unknown;
        if (cfg.activeKind === 'scene' || cfg.activeKind === 'web') {
          mediaNode = h('div', {ref: sceneHostRef, class: styles.media, 'data-we-engine': cfg.activeKind});
        } else if (cfg.activeKind === 'image') {
          mediaNode = h('img', {
            class: styles.media,
            src: cfg.activeMediaUrl,
            alt: '',
            style: {objectFit},
            onError: onMediaError,
          });
        } else {
          mediaNode = h('video', {
            class: styles.media,
            src: cfg.activeMediaUrl,
            autoplay: true,
            loop: true,
            muted: cfg.muted,
            playsinline: true,
            style: {objectFit},
            onError: onMediaError,
          });
        }
        return h('div', {class: styles.root, style: buildScrimVars(cfg), 'data-wallpaper-id': cfg.activeId}, [
          mediaNode,
          h('div', {class: styles.scrim}),
        ]);
      };
    },
  });

  const kindLabel = (item: WorkshopItem): string => {
    if (!item.playable) return `${item.type} (暂不支持)`;
    if (item.kind === 'video') return '视频';
    if (item.kind === 'image') return '图片';
    if (item.kind === 'scene') return '动态场景';
    if (item.kind === 'web') return '网页壁纸';
    return item.type;
  };

  const WallpaperSettingsTab = defineComponent({
    name: 'SteamWallpaperSettingsTab',
    setup() {
      onMounted(() => {
        void refreshLists();
      });

      return () => {
        const cfg = config.value;
        return h('div', {class: styles.panel}, [
          h('div', {class: styles.card}, [
            h('div', {class: styles.toolbar}, [
              h('div', null, [
                h('div', {class: styles.headTitle}, 'Steam Wallpaper Engine 壁纸'),
                h('div', {class: styles.headHint},
                  workshopDir.value
                    ? `已授权目录：${workshopDir.value}`
                    : '请选择 Steam 根目录、SteamLibrary 或 steamapps/workshop/content/431960 目录（插件自动向下定位）'),
              ]),
              h('div', {class: styles.btnRow}, [
                h('button', {type: 'button', class: styles.btn, disabled: busy.value, onClick: handlePickWorkshop}, '选择工坊目录'),
                h('button', {type: 'button', class: styles.btn, disabled: busy.value, onClick: refreshLists}, '刷新'),
                h('button', {
                  type: 'button',
                  class: cfg.enabled ? [styles.btn, styles.btnPrimary] : styles.btn,
                  onClick: () => updateConfig({enabled: !cfg.enabled}),
                }, cfg.enabled ? '已开启壁纸' : '已暂停壁纸'),
              ]),
            ]),
            errorMsg.value ? h('div', {class: styles.errorLine}, errorMsg.value) : null,
          ]),

          h('div', {class: [styles.card, styles.controls]}, [
            h('label', {class: styles.controlLabel}, [
              h('span', null, `遮罩暗度 ${cfg.shade}%`),
              h('input', {
                type: 'range',
                min: 0,
                max: 85,
                value: cfg.shade,
                onInput: (event: {target: {value: string}}) => updateConfig({shade: Number(event.target.value)}),
              }),
            ]),
            h('button', {
              type: 'button',
              class: styles.btn,
              onClick: () => updateConfig({fit: cfg.fit === 'cover' ? 'contain' : 'cover'}),
            }, `填充：${cfg.fit === 'cover' ? '铺满' : '适应'}`),
            h('button', {
              type: 'button',
              class: styles.btn,
              onClick: () => updateConfig({muted: !cfg.muted}),
            }, cfg.muted ? '静音：开' : '静音：关'),
          ]),

          h('div', {class: styles.card}, [
            h('div', {class: styles.sectionTitle}, `工坊壁纸 (${workshopItems.value.length})`),
            workshopItems.value.length === 0
              ? h('div', {class: styles.emptyHint}, '未检测到工坊条目，请点击右上角「自动发现」或「选择工坊目录」定位到 431960 文件夹。')
              : h('div', {class: styles.grid}, workshopItems.value.map((item) => {
                const isActive = cfg.activeId === `grant:${item.id}`;
                return h('div', {class: styles.item, key: item.id}, [
                  item.previewUrl
                    ? h('img', {class: styles.thumb, src: item.previewUrl, alt: item.title})
                    : h('div', {class: styles.thumb}),
                  h('div', {class: styles.title, title: item.title}, item.title),
                  h('div', {class: styles.meta}, [
                    h('span', null, kindLabel(item)),
                    h('div', {class: styles.actionRow}, [
                      h('button', {
                        type: 'button',
                        'data-we-apply': item.id,
                        class: isActive ? [styles.btn, styles.btnPrimary] : styles.btn,
                        disabled: !item.playable || busy.value,
                        onClick: () => handleApplyWorkshopDirect(item),
                      }, isActive ? '使用中' : '应用'),
                      item.canCollect
                        ? h('button', {
                            type: 'button',
                            'data-we-collect': item.id,
                            class: styles.btn,
                            disabled: busy.value,
                            onClick: () => void handleCollectWorkshopItem(item),
                          }, '收藏')
                        : null,
                    ]),
                  ]),
                ]);
              })),
          ]),

          libraryItems.value.length > 0
            ? h('div', {class: styles.card}, [
                h('div', {class: styles.sectionTitle}, `已收藏本地壁纸 (${libraryItems.value.length})`),
                h('div', {class: styles.grid}, libraryItems.value.map((item) =>
                  h('div', {class: styles.item, key: item.id}, [
                    h('div', {class: styles.title, title: item.id}, item.name),
                    h('div', {class: styles.meta}, [
                      h('span', null, item.kind === 'video' ? '视频' : '图片'),
                      h('div', {class: styles.actionRow}, [
                        h('button', {
                          type: 'button',
                          class: cfg.activeId === item.id ? [styles.btn, styles.btnPrimary] : styles.btn,
                          onClick: () => handleApplyLibraryItem(item),
                        }, cfg.activeId === item.id ? '使用中' : '应用'),
                        h('button', {
                          type: 'button',
                          class: styles.btn,
                          onClick: () => void handleDeleteLibraryItem(item),
                        }, '删除'),
                      ]),
                    ]),
                  ]),
                )),
              ])
            : null,
        ]);
      };
    },
  });

  let disposeMedia: (() => void) | null = null;

  const syncContributions = (next: WallpaperConfig) => {
    const shouldMount = Boolean(next.enabled && next.activeMediaUrl);
    if (shouldMount && !disposeMedia) {
      disposeMedia = ctx.slots.contribute('app.background.media', {
        key: 'steam-wallpaper-media',
        component: WallpaperMediaLayer,
      });
    } else if (!shouldMount && disposeMedia) {
      disposeMedia();
      disposeMedia = null;
    }
  };

  const stopWatch = watch(config, syncContributions, {immediate: true, flush: 'sync'});
  const disposeTab = ctx.slots.contribute('settings.section', {
    key: 'steam-wallpaper',
    label: 'Steam 壁纸',
    iconPath: TAB_ICON_PATH,
    order: 20,
    component: WallpaperSettingsTab,
  });

  return () => {
    stopWatch();
    disposeTab();
    disposeMedia?.();
  };
}

export default activate;
