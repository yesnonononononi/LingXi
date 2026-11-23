const PLUGIN_ID = 'wallpaper-engine';

const DEFAULT_CONFIG = {
  enabled: true,
  activeId: '',
  activeMediaUrl: '',
  activeKind: 'video',
  shade: 42,
  fit: 'cover',
  muted: true,
};

const MEDIA_EXT_KIND = {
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

function extname(fileName) {
  const idx = String(fileName ?? '').lastIndexOf('.');
  return idx >= 0 ? String(fileName).slice(idx).toLowerCase() : '';
}

function normalizeConfig(raw) {
  const next = { ...DEFAULT_CONFIG, ...(raw && typeof raw === 'object' ? raw : {}) };
  next.enabled = Boolean(next.enabled);
  next.activeId = typeof next.activeId === 'string' ? next.activeId : '';
  next.activeMediaUrl = typeof next.activeMediaUrl === 'string' ? next.activeMediaUrl : '';
  next.activeKind = VALID_KINDS.has(next.activeKind) ? next.activeKind : 'video';
  next.shade = Math.min(85, Math.max(0, Number(next.shade) || 0));
  next.fit = next.fit === 'contain' ? 'contain' : 'cover';
  next.muted = next.muted !== false;
  return next;
}

function buildGrantMediaUrl(grantId, relPath) {
  const encodedRel = String(relPath)
    .split('/')
    .filter(Boolean)
    .map(seg => encodeURIComponent(seg))
    .join('/');
  return `lx-media://grant/${encodeURIComponent(PLUGIN_ID)}/${encodeURIComponent(grantId)}/${encodedRel}`;
}

function resolveWorkshopKind(projectType, rawFile) {
  const ext = rawFile ? extname(rawFile) : '';
  if (ext && MEDIA_EXT_KIND[ext]) return MEDIA_EXT_KIND[ext];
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

function parseLibraryFoldersVdf(vdfText) {
  const libs = [];
  const pathRe = /"path"\s+"([^"]+)"/gi;
  let match;
  while ((match = pathRe.exec(vdfText)) !== null) {
    const raw = match[1].replace(/\\\\/g, '\\').trim();
    if (raw) libs.push(raw);
  }
  return libs;
}

function parseWorkshopEntry(dirName, jsonText, grantId, relPrefix = '') {
  const project = JSON.parse(jsonText);
  if (!project || typeof project !== 'object') return null;
  const projectType = typeof project.type === 'string' ? project.type.toLowerCase() : 'unknown';
  const rawFile = typeof project.file === 'string' ? project.file.replace(/\\/g, '/') : '';
  const kind = resolveWorkshopKind(projectType, rawFile);
  const rawPreview = typeof project.preview === 'string' ? project.preview.replace(/\\/g, '/') : '';
  const hasPreview = Boolean(rawPreview && PREVIEW_EXTS.has(extname(rawPreview)));
  const itemBase = relPrefix ? `${relPrefix}/${dirName}` : dirName;

  let relFile = null;
  let mediaUrl = null;
  if (kind === 'video' || kind === 'image') {
    relFile = `${itemBase}/${rawFile}`;
    mediaUrl = buildGrantMediaUrl(grantId, relFile);
  } else if (kind === 'scene') {
    mediaUrl = buildGrantMediaUrl(grantId, itemBase);
  } else if (kind === 'web' && rawFile) {
    relFile = `${itemBase}/${rawFile}`;
    mediaUrl = buildGrantMediaUrl(grantId, relFile);
  }

  const playable = Boolean(kind && mediaUrl);
  return {
    id: dirName,
    title: typeof project.title === 'string' && project.title.trim() ? project.title.trim() : dirName,
    type: projectType,
    file: relFile,
    kind,
    playable,
    canCollect: kind === 'video' || kind === 'image',
    mediaUrl,
    previewUrl: hasPreview ? buildGrantMediaUrl(grantId, `${itemBase}/${rawPreview}`) : null,
  };
}

let webWallGlPromise = null;

function loadWebWallGL(ctx) {
  if (globalThis.WebWallGL) return Promise.resolve(globalThis.WebWallGL);
  if (webWallGlPromise) return webWallGlPromise;
  webWallGlPromise = (async () => {
    if (typeof ctx.resolveAsset !== 'function' || typeof document === 'undefined') {
      throw new Error('当前环境不支持加载 WebWallGL 引擎');
    }
    const dataUrl = await ctx.resolveAsset('assets/webwallgl.global.min.js');
    if (!dataUrl) throw new Error('未找到 WebWallGL 引擎资产');
    await new Promise((resolve, reject) => {
      const script = document.createElement('script');
      script.src = dataUrl;
      script.async = true;
      script.onload = () => resolve();
      script.onerror = () => reject(new Error('WebWallGL 引擎脚本加载失败'));
      (document.head || document.documentElement).appendChild(script);
    });
    if (!globalThis.WebWallGL) throw new Error('WebWallGL 全局对象未就绪');
    return globalThis.WebWallGL;
  })().catch((err) => {
    webWallGlPromise = null;
    throw err;
  });
  return webWallGlPromise;
}

function createWebWallpaperSource(entryUrl) {
  const dir = entryUrl.replace(/[?#].*$/, '').replace(/\/[^/]*$/, '');
  let projectPromise = null;
  return {
    key: dir,
    project() {
      projectPromise ??= fetch(`${dir}/project.json`)
        .then(r => (r.ok ? r.json() : null))
        .catch(() => null)
        .then(p => ({ ...(p && typeof p === 'object' ? p : {}), type: 'web' }));
      return projectPromise;
    },
    async webEntry() {
      return { url: entryUrl };
    },
    scenePkg() {
      return Promise.reject(new Error('网页壁纸不包含 scene.pkg'));
    },
  };
}

/**
 * 场景/网页壁纸的引擎实例生命周期。
 *
 * <p>引擎的 `load()` 只能配一次 WebGL 上下文：对同一实例再 load 会拿到上一轮已交还的
 * 上下文，内置着色器编译直接失败（只有一条「着色器编译失败: null」），而且之后每次重试
 * 都卡在同一状态。所以换源一律销毁旧实例、由引擎在宿主容器里重新建画布。</p>
 */
export function createSceneRuntime(options) {
  const { loadEngine, getHostEl, onError, onLoaded } = options;
  let inst = null;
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
      else current.release();
    } catch {
      // 已销毁的 WebGL 上下文错误，忽略
    }
  };

  const setFit = (fit) => {
    if (inst) inst.setFit(fit);
  };

  const setVolume = (volume) => {
    if (inst) inst.setVolume(volume);
  };

  const sync = async (cfg) => {
    const engineKind = cfg.activeKind === 'scene' || cfg.activeKind === 'web';
    if (!cfg.enabled || !cfg.activeMediaUrl || !engineKind) {
      dispose();
      return;
    }
    const hostEl = getHostEl();
    if (!hostEl) return;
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
      const engine = await loadEngine();
      if (token !== gen || !getHostEl()) return;
      const created = engine.createScene(hostEl, { fit, fps: 60, volume });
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
      onError(`场景壁纸加载失败：${err instanceof Error ? err.message : String(err)}`);
      // 失败后清掉半死不活的实例，下一次应用才能从干净画布重建。
      dispose();
    }
  };

  return { sync, dispose, setFit, setVolume };
}

function mountOwnStyles(cssText) {
  if (typeof document === 'undefined' || !document.head) return () => {};
  const style = document.createElement('style');
  style.setAttribute('data-lx-plugin-own', PLUGIN_ID);
  style.textContent = cssText;
  document.head.appendChild(style);
  return () => style.remove();
}

const OWN_CSS = `
.lx-we-root {
  position: absolute;
  inset: 0;
  z-index: 0;
  overflow: hidden;
  pointer-events: none;
}
.lx-we-media {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
}
.lx-we-scrim {
  position: absolute;
  inset: 0;
  pointer-events: none;
}
.lx-we-panel { display: flex; flex-direction: column; gap: 16px; }
.lx-we-card {
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface);
  padding: 14px 16px;
}
.lx-we-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.lx-we-btn {
  padding: 6px 12px;
  border-radius: var(--lx-radius-sm);
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface-elevated);
  color: var(--lx-primary);
  font-size: 12px;
  cursor: pointer;
}
.lx-we-btn--primary {
  border-color: var(--lx-accent);
  background: var(--lx-accent);
  color: var(--lx-on-accent);
}
.lx-we-btn:disabled { opacity: 0.45; cursor: not-allowed; }
.lx-we-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(175px, 1fr));
  gap: 12px;
}
.lx-we-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface-elevated);
  padding: 10px;
}
.lx-we-thumb {
  width: 100%;
  aspect-ratio: 16 / 9;
  border-radius: var(--lx-radius-sm);
  object-fit: cover;
  background: var(--lx-surface-sunken);
}
.lx-we-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--lx-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lx-we-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  font-size: 11px;
  color: var(--lx-tertiary);
}
`;

export function activate(ctx) {
  const { defineComponent, h, onBeforeUnmount, onMounted, ref, watch } = globalThis.LingXi.vue;
  const getHostFs = () => globalThis.LingXi?.hostFs ?? null;

  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const activeGrantId = ref('');
  const workshopDir = ref('');
  const workshopItems = ref([]);
  const libraryItems = ref([]);
  const busy = ref(false);
  const errorMsg = ref('');

  const updateConfig = (patch) => {
    const next = normalizeConfig({ ...config.value, ...patch });
    config.value = next;
    ctx.storage.set('config', next);
  };

  const discoveredLibHint = ref('');

  const scanSubpathViaHostFs = async (hostFs, grantId, relPrefix) => {
    const scanned = [];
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
              const parsed = parseWorkshopEntry(row.dirName, row.content, grantId, relPrefix);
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

    const dirRes = await hostFs.readDir({ pluginId: PLUGIN_ID, grantId, relPath: relPrefix });
    if (!dirRes.ok || !Array.isArray(dirRes.entries)) return [];
    for (const entry of dirRes.entries) {
      if (!entry.isDirectory) continue;
      try {
        const relPath = relPrefix ? `${relPrefix}/${entry.name}/project.json` : `${entry.name}/project.json`;
        const textRes = await hostFs.readText({ pluginId: PLUGIN_ID, grantId, relPath });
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
  const scanWorkshopViaHostFs = async (hostFs, grantId) => {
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
        const res = await hostFs.readText({ pluginId: PLUGIN_ID, grantId, relPath: vdfRel });
        if (res.ok && res.content) {
          const libs = parseLibraryFoldersVdf(res.content);
          if (libs.length > 0) {
            discoveredLibHint.value = `${libs[0].replace(/[\\/]+$/, '')}\\steamapps\\workshop\\content\\431960`;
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
    const hostFs = getHostFs();
    if (!hostFs) {
      errorMsg.value = '受控本地文件能力仅在桌面端可用';
      return;
    }
    busy.value = true;
    errorMsg.value = '';
    try {
      const [grantsRes, libRes] = await Promise.all([
        hostFs.listGrants({ pluginId: PLUGIN_ID }),
        hostFs.listDataFiles({ pluginId: PLUGIN_ID }),
      ]);
      const grants = grantsRes.ok && Array.isArray(grantsRes.items) ? grantsRes.items : [];
      if (grants.length > 0) {
        const latest = grants[0];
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
          .filter(item => Boolean(MEDIA_EXT_KIND[item.ext]))
          .map(item => ({
            id: item.fileName,
            name: item.fileName.slice(0, item.fileName.length - item.ext.length),
            kind: MEDIA_EXT_KIND[item.ext],
            mediaUrl: item.mediaUrl,
          }));
      }
    } catch (err) {
      errorMsg.value = err instanceof Error ? err.message : String(err);
    } finally {
      busy.value = false;
    }
  };

  const handlePickWorkshop = async () => {
    const hostFs = getHostFs();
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
  const handleApplyWorkshopDirect = (item) => {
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
  const handleCollectWorkshopItem = async (item) => {
    const hostFs = getHostFs();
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
      updateConfig({
        enabled: true,
        activeId: res.item.fileName,
        activeMediaUrl: res.item.mediaUrl,
        activeKind: MEDIA_EXT_KIND[res.item.ext] ?? 'video',
      });
      await refreshLists();
    } catch (err) {
      errorMsg.value = err instanceof Error ? err.message : String(err);
    } finally {
      busy.value = false;
    }
  };

  const handleApplyLibraryItem = (item) => {
    errorMsg.value = '';
    updateConfig({
      enabled: true,
      activeId: item.id,
      activeMediaUrl: item.mediaUrl,
      activeKind: item.kind,
    });
  };

  const handleDeleteLibraryItem = async (item) => {
    const hostFs = getHostFs();
    if (!hostFs) return;
    await hostFs.deleteDataFile({ pluginId: PLUGIN_ID, fileName: item.id });
    if (config.value.activeId === item.id) {
      updateConfig({ activeId: '', activeMediaUrl: '' });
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

      watch(
        () => [config.value.enabled, config.value.activeMediaUrl, config.value.activeKind],
        () => {
          void scene.sync(config.value);
        },
      );

      watch(
        () => config.value.fit,
        (fit) => {
          scene.setFit(fit === 'contain' ? 'contain' : 'cover');
        },
      );

      watch(
        () => config.value.muted,
        (muted) => {
          scene.setVolume(muted ? 0 : 1);
        },
      );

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
        let mediaNode;
        if (cfg.activeKind === 'scene' || cfg.activeKind === 'web') {
          mediaNode = h('div', {
            ref: sceneHostRef,
            class: 'lx-we-media',
            'data-we-engine': cfg.activeKind,
          });
        } else if (cfg.activeKind === 'image') {
          mediaNode = h('img', {
            class: 'lx-we-media',
            src: cfg.activeMediaUrl,
            alt: '',
            style: { objectFit },
            onError: onMediaError,
          });
        } else {
          mediaNode = h('video', {
            class: 'lx-we-media',
            src: cfg.activeMediaUrl,
            autoplay: true,
            loop: true,
            muted: cfg.muted,
            playsinline: true,
            style: { objectFit },
            onError: onMediaError,
          });
        }
        return h('div', { class: 'lx-we-root', 'data-wallpaper-id': cfg.activeId }, [
          mediaNode,
          h('div', {
            class: 'lx-we-scrim',
            style: { background: `rgba(0, 0, 0, ${(cfg.shade / 100).toFixed(2)})` },
          }),
        ]);
      };
    },
  });

  const kindLabel = (item) => {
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
        return h('div', { class: 'lx-we-panel' }, [
          h('div', { class: 'lx-we-card' }, [
            h('div', { class: 'lx-we-toolbar' }, [
              h('div', null, [
                h('div', { style: 'font-size:14px;font-weight:700;color:var(--lx-primary)' }, 'Steam Wallpaper Engine 壁纸'),
                h(
                  'div',
                  { style: 'font-size:12px;color:var(--lx-tertiary);margin-top:2px' },
                  workshopDir.value
                    ? `已授权目录：${workshopDir.value}`
                    : '请选择 Steam 根目录、SteamLibrary 或 steamapps/workshop/content/431960 目录（插件自动向下定位）',
                ),
              ]),
              h('div', { style: 'display:flex;flex-wrap:wrap;gap:8px' }, [
                h('button', { type: 'button', class: 'lx-we-btn', disabled: busy.value, onClick: handlePickWorkshop }, '选择工坊目录'),
                h('button', { type: 'button', class: 'lx-we-btn', disabled: busy.value, onClick: refreshLists }, '刷新'),
                h(
                  'button',
                  {
                    type: 'button',
                    class: cfg.enabled ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                    onClick: () => updateConfig({ enabled: !cfg.enabled }),
                  },
                  cfg.enabled ? '已开启壁纸' : '已暂停壁纸',
                ),
              ]),
            ]),
            errorMsg.value
              ? h('div', { style: 'margin-top:10px;font-size:12px;color:var(--lx-danger)' }, errorMsg.value)
              : null,
          ]),

          h('div', { class: 'lx-we-card', style: 'display:flex;flex-wrap:wrap;gap:16px;align-items:center' }, [
            h('label', { style: 'display:flex;align-items:center;gap:8px;font-size:12px;color:var(--lx-secondary)' }, [
              h('span', null, `遮罩暗度 ${cfg.shade}%`),
              h('input', {
                type: 'range',
                min: 0,
                max: 85,
                value: cfg.shade,
                onInput: (e) => updateConfig({ shade: Number(e.target.value) }),
              }),
            ]),
            h('button', {
              type: 'button',
              class: 'lx-we-btn',
              onClick: () => updateConfig({ fit: cfg.fit === 'cover' ? 'contain' : 'cover' }),
            }, `填充：${cfg.fit === 'cover' ? '铺满' : '适应'}`),
            h('button', {
              type: 'button',
              class: 'lx-we-btn',
              onClick: () => updateConfig({ muted: !cfg.muted }),
            }, cfg.muted ? '静音：开' : '静音：关'),
          ]),

          h('div', { class: 'lx-we-card' }, [
            h('div', { style: 'font-size:13px;font-weight:600;color:var(--lx-primary);margin-bottom:10px' }, `工坊壁纸 (${workshopItems.value.length})`),
            workshopItems.value.length === 0
              ? h('div', { style: 'font-size:12px;color:var(--lx-tertiary)' }, '未检测到工坊条目，请点击右上角「自动发现」或「选择工坊目录」定位到 431960 文件夹。')
              : h(
                  'div',
                  { class: 'lx-we-grid' },
                  workshopItems.value.map((item) => {
                    const isActive = cfg.activeId === `grant:${item.id}`;
                    return h('div', { class: 'lx-we-item', key: item.id }, [
                      item.previewUrl
                        ? h('img', { class: 'lx-we-thumb', src: item.previewUrl, alt: item.title })
                        : h('div', { class: 'lx-we-thumb' }),
                      h('div', { class: 'lx-we-title', title: item.title }, item.title),
                      h('div', { class: 'lx-we-meta' }, [
                        h('span', null, kindLabel(item)),
                        h('div', { style: 'display:flex;gap:6px' }, [
                          h(
                            'button',
                            {
                              type: 'button',
                              'data-we-apply': item.id,
                              class: isActive ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                              disabled: !item.playable || busy.value,
                              onClick: () => handleApplyWorkshopDirect(item),
                            },
                            isActive ? '使用中' : '应用',
                          ),
                          item.canCollect
                            ? h(
                                'button',
                                {
                                  type: 'button',
                                  'data-we-collect': item.id,
                                  class: 'lx-we-btn',
                                  disabled: busy.value,
                                  onClick: () => void handleCollectWorkshopItem(item),
                                },
                                '收藏',
                              )
                            : null,
                        ]),
                      ]),
                    ]);
                  }),
                ),
          ]),

          libraryItems.value.length > 0
            ? h('div', { class: 'lx-we-card' }, [
                h('div', { style: 'font-size:13px;font-weight:600;color:var(--lx-primary);margin-bottom:10px' }, `已收藏本地壁纸 (${libraryItems.value.length})`),
                h(
                  'div',
                  { class: 'lx-we-grid' },
                  libraryItems.value.map((item) =>
                    h('div', { class: 'lx-we-item', key: item.id }, [
                      h('div', { class: 'lx-we-title', title: item.id }, item.name),
                      h('div', { class: 'lx-we-meta' }, [
                        h('span', null, item.kind === 'video' ? '视频' : '图片'),
                        h('div', { style: 'display:flex;gap:6px' }, [
                          h(
                            'button',
                            {
                              type: 'button',
                              class: cfg.activeId === item.id ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                              onClick: () => handleApplyLibraryItem(item),
                            },
                            cfg.activeId === item.id ? '使用中' : '应用',
                          ),
                          h(
                            'button',
                            { type: 'button', class: 'lx-we-btn', onClick: () => void handleDeleteLibraryItem(item) },
                            '删除',
                          ),
                        ]),
                      ]),
                    ]),
                  ),
                ),
              ])
            : null,
        ]);
      };
    },
  });

  const disposeCss = mountOwnStyles(OWN_CSS);
  let disposeMedia = null;

  const syncContributions = (next) => {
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

  const stopWatch = watch(config, syncContributions, { immediate: true, flush: 'sync' });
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
    disposeCss();
  };
}
