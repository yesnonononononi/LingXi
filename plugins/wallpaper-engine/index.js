const PLUGIN_ID = 'wallpaper-engine';

const DEFAULT_CONFIG = {
  enabled: true,
  activeId: '',
  activeMediaUrl: '',
  activeKind: 'video',
  shade: 42,
  fit: 'cover',
  muted: true,
  glassEnabled: true,
  glassBlurPx: 18,
  glassOpacity: 56,
  glassSidebar: true,
  glassInput: true,
  glassSettings: true,
  glassSpecular: true,
  fontColorEnabled: false,
  fontPrimaryColor: '#ffffff',
  fontSecondaryColor: '#cbd5e1',
};

const FONT_COLOR_PRESETS = [
  { id: 'snow', label: '雪白高对比', primary: '#ffffff', secondary: '#e2e8f0' },
  { id: 'glacier', label: '冰川青', primary: '#e0f2fe', secondary: '#7dd3fc' },
  { id: 'amber', label: '暖琥珀', primary: '#fef3c7', secondary: '#fcd34d' },
  { id: 'sakura', label: '樱花粉', primary: '#fce7f3', secondary: '#f9a8d4' },
  { id: 'ink', label: '墨黑高对比', primary: '#0f172a', secondary: '#334155' },
];

const HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/;

function isLightHex(hex) {
  if (!HEX_COLOR_RE.test(hex)) return false;
  const r = Number.parseInt(hex.slice(1, 3), 16);
  const g = Number.parseInt(hex.slice(3, 5), 16);
  const b = Number.parseInt(hex.slice(5, 7), 16);
  return (0.299 * r + 0.587 * g + 0.114 * b) >= 150;
}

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
  next.glassEnabled = next.glassEnabled !== false;
  next.glassBlurPx = Math.min(36, Math.max(6, Math.round(Number(next.glassBlurPx) || DEFAULT_CONFIG.glassBlurPx)));
  next.glassOpacity = Math.min(90, Math.max(20, Math.round(Number(next.glassOpacity) || DEFAULT_CONFIG.glassOpacity)));
  next.glassSidebar = next.glassSidebar !== false;
  next.glassInput = next.glassInput !== false;
  next.glassSettings = next.glassSettings !== false;
  next.glassSpecular = next.glassSpecular !== false;
  next.fontColorEnabled = Boolean(next.fontColorEnabled);
  next.fontPrimaryColor = HEX_COLOR_RE.test(next.fontPrimaryColor) ? next.fontPrimaryColor : DEFAULT_CONFIG.fontPrimaryColor;
  next.fontSecondaryColor = HEX_COLOR_RE.test(next.fontSecondaryColor) ? next.fontSecondaryColor : DEFAULT_CONFIG.fontSecondaryColor;
  return next;
}

function resolveAlpha(percent, offset = 0, min = 0.14, max = 0.90) {
  return Math.min(max, Math.max(min, percent / 100 + offset)).toFixed(2);
}

function buildGlassTokenOverrides(cfg) {
  const blur = `${cfg.glassBlurPx}px`;
  const sidebarAlpha = resolveAlpha(cfg.glassOpacity, -0.34, 0.14, 0.56);
  const overrides = {
    'material-panel-backdrop': {
      dark: `blur(${blur}) saturate(155%)`,
      light: `blur(${blur}) saturate(155%)`,
    },
    'material-popover-backdrop': {
      dark: `blur(${blur}) saturate(165%)`,
      light: `blur(${blur}) saturate(165%)`,
    },
  };
  if (cfg.glassSidebar) {
    overrides['surface-sidebar'] = {
      dark: `rgba(12, 18, 34, ${sidebarAlpha})`,
      light: `rgba(248, 250, 255, ${sidebarAlpha})`,
    };
    overrides['material-chrome-backdrop'] = {
      dark: `blur(${blur}) saturate(165%)`,
      light: `blur(${blur}) saturate(165%)`,
    };
    if (cfg.glassSpecular) {
      overrides['material-chrome-elevation'] = {
        dark: 'inset -1px 0 0 rgba(255, 255, 255, 0.16)',
        light: 'inset -1px 0 0 rgba(255, 255, 255, 0.55)',
      };
    }
  }
  if (cfg.glassSpecular) {
    overrides['material-shell-elevation'] = {
      dark: '0 14px 36px -14px rgba(15, 23, 42, 0.34), inset 0 1px 0 rgba(255, 255, 255, 0.24)',
      light: '0 12px 32px -14px rgba(15, 23, 42, 0.16), inset 0 1px 0 rgba(255, 255, 255, 0.72)',
    };
  }
  return overrides;
}

function buildFontTokenOverrides(cfg) {
  const primary = cfg.fontPrimaryColor;
  const secondary = cfg.fontSecondaryColor;
  const soft = `color-mix(in srgb, ${primary} 88%, ${secondary})`;
  const tertiary = `color-mix(in srgb, ${secondary} 86%, transparent)`;
  const muted = `color-mix(in srgb, ${secondary} 72%, transparent)`;
  const faint = `color-mix(in srgb, ${secondary} 56%, transparent)`;
  const overrides = {
    'text-primary': { dark: primary, light: primary },
    'text-primary-soft': { dark: soft, light: soft },
    'text-secondary': { dark: secondary, light: secondary },
    'text-tertiary': { dark: tertiary, light: tertiary },
    'text-muted': { dark: muted, light: muted },
    'text-faint': { dark: faint, light: faint },
    'field-placeholder': { dark: muted, light: muted },
  };
  // 浅色文字必须配深色半透明承载面（否则亮色模式下白色卡片/浮层/按钮会白字撞白底）
  if (isLightHex(primary)) {
    const surfaceGlass = { dark: 'rgba(15, 23, 42, 0.56)', light: 'rgba(15, 23, 42, 0.56)' };
    const elevatedGlass = { dark: 'rgba(15, 23, 42, 0.86)', light: 'rgba(15, 23, 42, 0.86)' };
    const sunkenGlass = { dark: 'rgba(15, 23, 42, 0.42)', light: 'rgba(15, 23, 42, 0.42)' };
    const hoverGlass = { dark: 'rgba(255, 255, 255, 0.08)', light: 'rgba(255, 255, 255, 0.08)' };
    const activeGlass = { dark: 'rgba(255, 255, 255, 0.14)', light: 'rgba(255, 255, 255, 0.14)' };
    overrides['canvas'] = { dark: '#0b1220', light: '#0b1220' };
    overrides['canvas-subtle'] = { dark: 'rgba(15, 23, 42, 0.72)', light: 'rgba(15, 23, 42, 0.72)' };
    overrides['surface'] = surfaceGlass;
    overrides['surface-elevated'] = elevatedGlass;
    overrides['surface-sunken'] = sunkenGlass;
    overrides['surface-hover'] = hoverGlass;
    overrides['surface-active'] = activeGlass;
    overrides['surface-selected'] = activeGlass;
    overrides['panel-surface'] = elevatedGlass;
    overrides['panel-surface-strong'] = { dark: 'rgba(10, 15, 28, 0.92)', light: 'rgba(10, 15, 28, 0.92)' };
    overrides['panel-hover'] = hoverGlass;
    overrides['field-bg'] = { dark: 'rgba(15, 23, 42, 0.72)', light: 'rgba(15, 23, 42, 0.72)' };
    overrides['border-faint'] = { dark: 'rgba(255, 255, 255, 0.10)', light: 'rgba(255, 255, 255, 0.10)' };
    overrides['border-subtle'] = { dark: 'rgba(255, 255, 255, 0.16)', light: 'rgba(255, 255, 255, 0.16)' };
    overrides['border-default'] = { dark: 'rgba(255, 255, 255, 0.24)', light: 'rgba(255, 255, 255, 0.24)' };
    overrides['border-strong'] = { dark: 'rgba(255, 255, 255, 0.34)', light: 'rgba(255, 255, 255, 0.34)' };
    overrides['panel-border'] = { dark: 'rgba(255, 255, 255, 0.18)', light: 'rgba(255, 255, 255, 0.18)' };
  }
  return overrides;
}

function mountOwnStyles(cssText) {
  if (typeof document === 'undefined' || !document.head) return () => {};
  const style = document.createElement('style');
  style.setAttribute('data-lx-plugin-own', PLUGIN_ID);
  style.textContent = cssText;
  document.head.appendChild(style);
  return () => style.remove();
}

function buildOwnCss(cfg) {
  const blur = `${cfg.glassBlurPx}px`;
  const inputPercent = Math.round(Number(resolveAlpha(cfg.glassOpacity, -0.32, 0.14, 0.72)) * 100);
  const modalPercent = Math.round(Number(resolveAlpha(cfg.glassOpacity, -0.06, 0.18, 0.90)) * 100);
  const darkModalShadow = cfg.glassSpecular
    ? '0 24px 64px -18px rgba(0, 0, 0, 0.65), inset 0 1px 0 rgba(255, 255, 255, 0.18)'
    : '0 20px 52px -18px rgba(0, 0, 0, 0.55)';
  const useDarkSurfaceInLight = Boolean(cfg.fontColorEnabled && isLightHex(cfg.fontPrimaryColor));
  const lightBaseTint = useDarkSurfaceInLight ? '#0b1220' : '#f8fafc';
  const lightBorder = useDarkSurfaceInLight ? 'rgba(226, 232, 240, 0.18)' : 'rgba(255, 255, 255, 0.62)';
  const lightModalShadow = cfg.glassSpecular
    ? useDarkSurfaceInLight
      ? '0 24px 64px -18px rgba(0, 0, 0, 0.65), inset 0 1px 0 rgba(255, 255, 255, 0.18)'
      : '0 24px 64px -18px rgba(15, 23, 42, 0.18), inset 0 1px 0 rgba(255, 255, 255, 0.72)'
    : '0 20px 52px -18px rgba(15, 23, 42, 0.14)';

  return `${OWN_CSS}
.lx-we-input-shell {
  width: 100%;
  --border-glow-bg: transparent;
  backdrop-filter: blur(${blur}) saturate(175%);
  -webkit-backdrop-filter: blur(${blur}) saturate(175%);
  border-radius: var(--lx-material-shell-radius);
  border: 1px solid var(--lx-border-default);
  box-shadow: var(--lx-material-shell-elevation);
}
.lx-we-input-shell > div {
  border-color: transparent;
  box-shadow: none;
}
html.dark .lx-we-input-shell {
  background: color-mix(in srgb, #0b1220 ${inputPercent}%, transparent);
}
html:not(.dark) .lx-we-input-shell {
  background: color-mix(in srgb, ${lightBaseTint} ${inputPercent}%, transparent);
}
.lx-we-settings-shell {
  display: contents;
}
html.dark .lx-we-settings-shell > [role="dialog"] {
  background: color-mix(in srgb, #0b1220 ${modalPercent}%, transparent);
  backdrop-filter: blur(${blur}) saturate(175%);
  -webkit-backdrop-filter: blur(${blur}) saturate(175%);
  border-color: rgba(226, 232, 240, 0.18);
  box-shadow: ${darkModalShadow};
}
html:not(.dark) .lx-we-settings-shell > [role="dialog"] {
  background: color-mix(in srgb, ${lightBaseTint} ${modalPercent}%, transparent);
  backdrop-filter: blur(${blur}) saturate(175%);
  -webkit-backdrop-filter: blur(${blur}) saturate(175%);
  border-color: ${lightBorder};
  box-shadow: ${lightModalShadow};
}
`;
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
  const activeSubTab = ref('wallpapers');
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

  /** 在插件侧解析 Wallpaper Engine 431960 工坊目录结构（不污染宿主）。 */
  const scanWorkshopViaHostFs = async (hostFs, grantId) => {
    const dirRes = await hostFs.readDir({ pluginId: PLUGIN_ID, grantId });
    if (!dirRes.ok || !Array.isArray(dirRes.entries)) return [];
    const scanned = [];
    for (const entry of dirRes.entries) {
      if (!entry.isDirectory) continue;
      try {
        const textRes = await hostFs.readText({
          pluginId: PLUGIN_ID,
          grantId,
          relPath: `${entry.name}/project.json`,
        });
        if (!textRes.ok || !textRes.content) continue;
        const project = JSON.parse(textRes.content);
        if (!project || typeof project !== 'object') continue;
        const rawFile = typeof project.file === 'string' ? project.file.replace(/\\/g, '/') : '';
        const kind = rawFile ? (MEDIA_EXT_KIND[extname(rawFile)] ?? null) : null;
        const rawPreview = typeof project.preview === 'string' ? project.preview.replace(/\\/g, '/') : '';
        const hasPreview = Boolean(rawPreview && PREVIEW_EXTS.has(extname(rawPreview)));
        scanned.push({
          id: entry.name,
          title: typeof project.title === 'string' && project.title.trim() ? project.title.trim() : entry.name,
          type: typeof project.type === 'string' ? project.type.toLowerCase() : 'unknown',
          file: kind ? `${entry.name}/${rawFile}` : null,
          kind,
          playable: kind !== null,
          previewUrl: hasPreview
            ? `lx-media://grant/${encodeURIComponent(PLUGIN_ID)}/${encodeURIComponent(grantId)}/${encodeURIComponent(entry.name)}/${rawPreview}`
            : null,
        });
      } catch {
        // 跳过缺少或损坏的 project.json
      }
    }
    scanned.sort((a, b) => Number(b.playable) - Number(a.playable) || a.title.localeCompare(b.title));
    return scanned;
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
        const tabBar = h('div', { style: 'display:flex;gap:8px;border-bottom:1px solid var(--lx-border-subtle);padding-bottom:10px' }, [
          h(
            'button',
            {
              type: 'button',
              'data-we-subtab': 'wallpapers',
              class: activeSubTab.value === 'wallpapers' ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
              onClick: () => { activeSubTab.value = 'wallpapers'; },
            },
            '壁纸库',
          ),
          h(
            'button',
            {
              type: 'button',
              'data-we-subtab': 'glass',
              class: activeSubTab.value === 'glass' ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
              onClick: () => { activeSubTab.value = 'glass'; },
            },
            '液态玻璃',
          ),
          h(
            'button',
            {
              type: 'button',
              'data-we-subtab': 'font',
              class: activeSubTab.value === 'font' ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
              onClick: () => { activeSubTab.value = 'font'; },
            },
            '字体颜色',
          ),
        ]);

        if (activeSubTab.value === 'glass') {
          return h('div', { class: 'lx-we-panel' }, [
            tabBar,
            h('div', { class: 'lx-we-card' }, [
              h('div', { class: 'lx-we-toolbar' }, [
                h('div', null, [
                  h('div', { style: 'font-size:14px;font-weight:700;color:var(--lx-primary)' }, '内置液态玻璃材质'),
                  h('div', { style: 'font-size:12px;color:var(--lx-tertiary);margin-top:2px' }, '让侧栏、聊天输入框与设置弹窗透出动态壁纸（无需额外安装主题插件）。'),
                ]),
                h(
                  'button',
                  {
                    type: 'button',
                    'data-we-glass-toggle': '1',
                    class: cfg.glassEnabled ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                    onClick: () => updateConfig({ glassEnabled: !cfg.glassEnabled }),
                  },
                  cfg.glassEnabled ? '已开启液态玻璃' : '已关闭液态玻璃',
                ),
              ]),
            ]),
            h('div', { class: 'lx-we-card', style: 'display:flex;flex-direction:column;gap:14px' }, [
              h('label', { style: 'display:flex;flex-direction:column;gap:6px;font-size:12px;color:var(--lx-secondary)' }, [
                h('span', null, `磨砂模糊半径：${cfg.glassBlurPx} px`),
                h('input', {
                  type: 'range',
                  'data-we-glass-range': 'blur',
                  min: 6,
                  max: 36,
                  value: cfg.glassBlurPx,
                  onInput: (e) => updateConfig({ glassEnabled: true, glassBlurPx: Number(e.target.value) }),
                }),
              ]),
              h('label', { style: 'display:flex;flex-direction:column;gap:6px;font-size:12px;color:var(--lx-secondary)' }, [
                h('span', null, `玻璃不透明度：${cfg.glassOpacity}%`),
                h('input', {
                  type: 'range',
                  'data-we-glass-range': 'opacity',
                  min: 20,
                  max: 90,
                  value: cfg.glassOpacity,
                  onInput: (e) => updateConfig({ glassEnabled: true, glassOpacity: Number(e.target.value) }),
                }),
              ]),
              h('div', { style: 'display:flex;flex-wrap:wrap;gap:8px' }, [
                h('button', {
                  type: 'button',
                  class: cfg.glassSidebar ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                  onClick: () => updateConfig({ glassSidebar: !cfg.glassSidebar }),
                }, `侧栏毛玻璃：${cfg.glassSidebar ? '开' : '关'}`),
                h('button', {
                  type: 'button',
                  class: cfg.glassInput ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                  onClick: () => updateConfig({ glassInput: !cfg.glassInput }),
                }, `输入框毛玻璃：${cfg.glassInput ? '开' : '关'}`),
                h('button', {
                  type: 'button',
                  class: cfg.glassSettings ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                  onClick: () => updateConfig({ glassSettings: !cfg.glassSettings }),
                }, `设置弹窗毛玻璃：${cfg.glassSettings ? '开' : '关'}`),
                h('button', {
                  type: 'button',
                  class: cfg.glassSpecular ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                  onClick: () => updateConfig({ glassSpecular: !cfg.glassSpecular }),
                }, `镜面高光：${cfg.glassSpecular ? '开' : '关'}`),
              ]),
            ]),
          ]);
        }

        if (activeSubTab.value === 'font') {
          return h('div', { class: 'lx-we-panel' }, [
            tabBar,
            h('div', { class: 'lx-we-card' }, [
              h('div', { class: 'lx-we-toolbar' }, [
                h('div', null, [
                  h('div', { style: 'font-size:14px;font-weight:700;color:var(--lx-primary)' }, '全局字体颜色覆盖'),
                  h('div', { style: 'font-size:12px;color:var(--lx-tertiary);margin-top:2px' }, '搭配深浅壁纸自定义正文与辅助文字颜色，停用插件即自动还原。'),
                ]),
                h('div', { style: 'display:flex;gap:8px' }, [
                  h(
                    'button',
                    {
                      type: 'button',
                      'data-we-font-toggle': '1',
                      class: cfg.fontColorEnabled ? 'lx-we-btn lx-we-btn--primary' : 'lx-we-btn',
                      onClick: () => updateConfig({ fontColorEnabled: !cfg.fontColorEnabled }),
                    },
                    cfg.fontColorEnabled ? '已启用覆盖' : '未启用',
                  ),
                  h(
                    'button',
                    {
                      type: 'button',
                      class: 'lx-we-btn',
                      onClick: () => updateConfig({
                        fontColorEnabled: false,
                        fontPrimaryColor: DEFAULT_CONFIG.fontPrimaryColor,
                        fontSecondaryColor: DEFAULT_CONFIG.fontSecondaryColor,
                      }),
                    },
                    '恢复默认',
                  ),
                ]),
              ]),
            ]),
            h('div', { class: 'lx-we-card', style: 'display:flex;flex-direction:column;gap:12px' }, [
              h('div', { style: 'font-size:13px;font-weight:600;color:var(--lx-primary)' }, '快捷预设'),
              h(
                'div',
                { style: 'display:flex;flex-wrap:wrap;gap:8px' },
                FONT_COLOR_PRESETS.map((preset) =>
                  h(
                    'button',
                    {
                      key: preset.id,
                      type: 'button',
                      'data-we-font-preset': preset.id,
                      class:
                        cfg.fontColorEnabled &&
                        cfg.fontPrimaryColor.toLowerCase() === preset.primary &&
                        cfg.fontSecondaryColor.toLowerCase() === preset.secondary
                          ? 'lx-we-btn lx-we-btn--primary'
                          : 'lx-we-btn',
                      style: 'display:inline-flex;align-items:center;gap:6px',
                      onClick: () => updateConfig({
                        fontColorEnabled: true,
                        fontPrimaryColor: preset.primary,
                        fontSecondaryColor: preset.secondary,
                      }),
                    },
                    [
                      h('span', {
                        style: `width:10px;height:10px;border-radius:9999px;background:${preset.primary};border:1px solid var(--lx-border-strong)`,
                      }),
                      preset.label,
                    ],
                  ),
                ),
              ),
              h('div', { style: 'display:flex;flex-wrap:wrap;gap:20px;align-items:center;margin-top:4px' }, [
                h('label', { style: 'display:inline-flex;align-items:center;gap:8px;font-size:12px;color:var(--lx-secondary)' }, [
                  h('span', null, '主文字颜色'),
                  h('input', {
                    type: 'color',
                    'data-we-color': 'primary',
                    value: cfg.fontPrimaryColor,
                    onInput: (e) => updateConfig({ fontColorEnabled: true, fontPrimaryColor: e.target.value }),
                  }),
                  h('span', { style: 'font-family:monospace' }, cfg.fontPrimaryColor),
                ]),
                h('label', { style: 'display:inline-flex;align-items:center;gap:8px;font-size:12px;color:var(--lx-secondary)' }, [
                  h('span', null, '次级/占位文字'),
                  h('input', {
                    type: 'color',
                    'data-we-color': 'secondary',
                    value: cfg.fontSecondaryColor,
                    onInput: (e) => updateConfig({ fontColorEnabled: true, fontSecondaryColor: e.target.value }),
                  }),
                  h('span', { style: 'font-family:monospace' }, cfg.fontSecondaryColor),
                ]),
              ]),
            ]),
          ]);
        }

        return h('div', { class: 'lx-we-panel' }, [
          tabBar,
          h('div', { class: 'lx-we-card' }, [
            h('div', { class: 'lx-we-toolbar' }, [
              h('div', null, [
                h('div', { style: 'font-size:14px;font-weight:700;color:var(--lx-primary)' }, 'Steam Wallpaper Engine 壁纸'),
                h(
                  'div',
                  { style: 'font-size:12px;color:var(--lx-tertiary);margin-top:2px' },
                  workshopDir.value
                    ? `已授权目录：${workshopDir.value}`
                    : '请选择 Steam 库下的 steamapps/workshop/content/431960 目录',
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

  const WallpaperInputShell = defineComponent({
    name: 'WallpaperGlassInputShell',
    setup(_, { slots }) {
      return () => h('div', { class: 'lx-we-input-shell' }, slots.default?.());
    },
  });

  const WallpaperSettingsShell = defineComponent({
    name: 'WallpaperGlassSettingsShell',
    setup(_, { slots }) {
      return () => h('div', { class: 'lx-we-settings-shell' }, slots.default?.());
    },
  });

  let disposeCss = null;
  let disposeSurface = null;
  let disposeInputShell = null;
  let disposeSettingsShell = null;
  let disposeGlassTokens = null;
  let disposeFontTokens = null;

  const syncContributions = (next) => {
    disposeCss?.();
    disposeCss = mountOwnStyles(buildOwnCss(next));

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

    disposeGlassTokens?.();
    disposeGlassTokens = next.glassEnabled
      ? ctx.theme.overrideTokens(buildGlassTokenOverrides(next), 'wallpaper-glass')
      : null;

    const wantInput = Boolean(next.glassEnabled && next.glassInput);
    if (wantInput && !disposeInputShell) {
      disposeInputShell = ctx.slots.contribute('conversation.input.shell', {
        key: 'wallpaper-glass-input-shell',
        component: WallpaperInputShell,
      });
    } else if (!wantInput && disposeInputShell) {
      disposeInputShell();
      disposeInputShell = null;
    }

    const wantSettings = Boolean(next.glassEnabled && next.glassSettings);
    if (wantSettings && !disposeSettingsShell) {
      disposeSettingsShell = ctx.slots.contribute('settings.modal.shell', {
        key: 'wallpaper-glass-settings-shell',
        component: WallpaperSettingsShell,
      });
    } else if (!wantSettings && disposeSettingsShell) {
      disposeSettingsShell();
      disposeSettingsShell = null;
    }

    disposeFontTokens?.();
    disposeFontTokens = next.fontColorEnabled
      ? ctx.theme.overrideTokens(buildFontTokenOverrides(next), 'font-colors')
      : null;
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
    disposeFontTokens?.();
    disposeGlassTokens?.();
    disposeSettingsShell?.();
    disposeInputShell?.();
    disposeSurface?.();
    disposeCss?.();
  };
}
