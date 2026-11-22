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
  next.activeKind = next.activeKind === 'image' ? 'image' : 'video';
  next.shade = Math.min(85, Math.max(0, Number(next.shade) || 0));
  next.fit = next.fit === 'contain' ? 'contain' : 'cover';
  next.muted = next.muted !== false;
  return next;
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
  background: var(--lx-canvas);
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
  const { defineComponent, h, onMounted, ref, watch } = globalThis.LingXi.vue;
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

  /** 扫描单个壁纸集合目录（如 431960 或 projects/defaultprojects）。 */
  const scanCollectionDir = async (hostFs, grantId, baseRelPath = '') => {
    const dirRes = await hostFs.readDir({
      pluginId: PLUGIN_ID,
      grantId,
      ...(baseRelPath ? { relPath: baseRelPath } : {}),
    });
    if (!dirRes.ok || !Array.isArray(dirRes.entries)) return [];
    const scanned = [];
    for (const entry of dirRes.entries) {
      if (!entry.isDirectory) continue;
      const itemRelPrefix = baseRelPath ? `${baseRelPath}/${entry.name}` : entry.name;
      try {
        const textRes = await hostFs.readText({
          pluginId: PLUGIN_ID,
          grantId,
          relPath: `${itemRelPrefix}/project.json`,
        });
        if (!textRes.ok || !textRes.content) continue;
        const project = JSON.parse(textRes.content);
        if (!project || typeof project !== 'object') continue;
        const rawFile = typeof project.file === 'string' ? project.file.replace(/\\/g, '/') : '';
        const kind = rawFile ? (MEDIA_EXT_KIND[extname(rawFile)] ?? null) : null;
        const rawPreview = typeof project.preview === 'string' ? project.preview.replace(/\\/g, '/') : '';
        const hasPreview = Boolean(rawPreview && PREVIEW_EXTS.has(extname(rawPreview)));
        scanned.push({
          id: `${baseRelPath ? `${baseRelPath.replace(/\//g, '_')}_` : ''}${entry.name}`,
          title: typeof project.title === 'string' && project.title.trim() ? project.title.trim() : entry.name,
          type: typeof project.type === 'string' ? project.type.toLowerCase() : 'unknown',
          file: kind ? `${itemRelPrefix}/${rawFile}` : null,
          kind,
          playable: kind !== null,
          previewUrl: hasPreview
            ? `lx-media://grant/${encodeURIComponent(PLUGIN_ID)}/${encodeURIComponent(grantId)}/${itemRelPrefix.split('/').map(encodeURIComponent).join('/')}/${rawPreview}`
            : null,
        });
      } catch {
        // 跳过缺少或损坏的 project.json
      }
    }
    return scanned;
  };

  /** 在插件侧解析工坊目录（431960）或 Wallpaper Engine 本体目录（projects/defaultprojects、myprojects）。 */
  const scanWorkshopViaHostFs = async (hostFs, grantId) => {
    const directItems = await scanCollectionDir(hostFs, grantId);
    if (directItems.length > 0) {
      directItems.sort((a, b) => Number(b.playable) - Number(a.playable) || a.title.localeCompare(b.title));
      return directItems;
    }
    const [defaultItems, myItems] = await Promise.all([
      scanCollectionDir(hostFs, grantId, 'projects/defaultprojects'),
      scanCollectionDir(hostFs, grantId, 'projects/myprojects'),
    ]);
    const combined = [...defaultItems, ...myItems];
    combined.sort((a, b) => Number(b.playable) - Number(a.playable) || a.title.localeCompare(b.title));
    return combined;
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
      if (grantsRes.ok && Array.isArray(grantsRes.items) && grantsRes.items.length > 0) {
        const latest = grantsRes.items[0];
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
        title: '选择 Steam Wallpaper Engine 工坊目录（431960）',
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

  const handleImportAndApply = async (item) => {
    const hostFs = getHostFs();
    if (!hostFs || !activeGrantId.value || !item.playable || !item.file) return;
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
        errorMsg.value = res.error || '导入壁纸失败';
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

  const WallpaperSurface = defineComponent({
    name: 'SteamWallpaperSurface',
    setup() {
      return () => {
        const cfg = config.value;
        if (!cfg.enabled || !cfg.activeMediaUrl) return null;
        const objectFit = cfg.fit === 'contain' ? 'contain' : 'cover';
        const mediaNode =
          cfg.activeKind === 'image'
            ? h('img', {
                class: 'lx-we-media',
                src: cfg.activeMediaUrl,
                alt: '',
                style: { objectFit },
              })
            : h('video', {
                class: 'lx-we-media',
                src: cfg.activeMediaUrl,
                autoplay: true,
                loop: true,
                muted: cfg.muted,
                playsinline: true,
                style: { objectFit },
              });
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
                    : '请选择工坊目录（...\\steamapps\\workshop\\content\\431960）或本体目录（...\\common\\wallpaper_engine）',
                ),
              ]),
              h('div', { style: 'display:flex;gap:8px' }, [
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
            }, cfg.muted ? '视频静音：开' : '视频静音：关'),
          ]),

          h('div', { class: 'lx-we-card' }, [
            h('div', { style: 'font-size:13px;font-weight:600;color:var(--lx-primary);margin-bottom:10px' }, `工坊壁纸 (${workshopItems.value.length})`),
            workshopItems.value.length === 0
              ? h('div', { style: 'font-size:12px;color:var(--lx-tertiary)' }, '未检测到工坊条目，请先点击右上角「选择工坊目录」定位到 431960 文件夹。')
              : h(
                  'div',
                  { class: 'lx-we-grid' },
                  workshopItems.value.map((item) =>
                    h('div', { class: 'lx-we-item', key: item.id }, [
                      item.previewUrl
                        ? h('img', { class: 'lx-we-thumb', src: item.previewUrl, alt: item.title })
                        : h('div', { class: 'lx-we-thumb' }),
                      h('div', { class: 'lx-we-title', title: item.title }, item.title),
                      h('div', { class: 'lx-we-meta' }, [
                        h('span', null, item.playable ? (item.kind === 'video' ? '视频' : '图片') : `${item.type} (暂不支持)`),
                        h(
                          'button',
                          {
                            type: 'button',
                            class: 'lx-we-btn lx-we-btn--primary',
                            disabled: !item.playable || busy.value,
                            onClick: () => void handleImportAndApply(item),
                          },
                          '导入并应用',
                        ),
                      ]),
                    ]),
                  ),
                ),
          ]),

          libraryItems.value.length > 0
            ? h('div', { class: 'lx-we-card' }, [
                h('div', { style: 'font-size:13px;font-weight:600;color:var(--lx-primary);margin-bottom:10px' }, `已导入壁纸库 (${libraryItems.value.length})`),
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
  let disposeSurface = null;

  const syncSurface = (next) => {
    const shouldMount = Boolean(next.enabled && next.activeMediaUrl);
    if (shouldMount && !disposeSurface) {
      disposeSurface = ctx.slots.contribute('app.background.surface', {
        key: 'steam-wallpaper-surface',
        component: WallpaperSurface,
      });
    } else if (!shouldMount && disposeSurface) {
      disposeSurface();
      disposeSurface = null;
    }
  };

  const stopWatch = watch(config, syncSurface, { immediate: true, flush: 'sync' });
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
    disposeSurface?.();
    disposeCss();
  };
}
