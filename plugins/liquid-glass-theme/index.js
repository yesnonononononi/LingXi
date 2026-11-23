const PALETTES = {
  glacier: {
    label: '冰川青',
    swatch: '#38bdf8',
    dark: {
      canvas: '#070b14',
      accent: '#38bdf8',
      hover: '#7dd3fc',
      pressed: '#0284c7',
      soft: 'rgba(56, 189, 248, 0.16)',
      orbA: 'rgba(56, 189, 248, 0.30)',
      orbB: 'rgba(99, 102, 241, 0.22)',
      orbC: 'rgba(34, 211, 238, 0.16)',
    },
    light: {
      canvas: '#eef4ff',
      accent: '#0284c7',
      hover: '#0ea5e9',
      pressed: '#0369a1',
      soft: 'rgba(14, 165, 233, 0.12)',
      orbA: 'rgba(14, 165, 233, 0.22)',
      orbB: 'rgba(99, 102, 241, 0.16)',
      orbC: 'rgba(20, 184, 166, 0.14)',
    },
  },
  aurora: {
    label: '极光紫',
    swatch: '#a78bfa',
    dark: {
      canvas: '#0a0816',
      accent: '#a78bfa',
      hover: '#c4b5fd',
      pressed: '#7c3aed',
      soft: 'rgba(167, 139, 250, 0.18)',
      orbA: 'rgba(167, 139, 250, 0.30)',
      orbB: 'rgba(236, 72, 153, 0.20)',
      orbC: 'rgba(56, 189, 248, 0.16)',
    },
    light: {
      canvas: '#f4f0ff',
      accent: '#7c3aed',
      hover: '#8b5cf6',
      pressed: '#6d28d9',
      soft: 'rgba(124, 58, 237, 0.12)',
      orbA: 'rgba(139, 92, 246, 0.22)',
      orbB: 'rgba(236, 72, 153, 0.15)',
      orbC: 'rgba(56, 189, 248, 0.14)',
    },
  },
  emerald: {
    label: '翡翠绿',
    swatch: '#34d399',
    dark: {
      canvas: '#06120f',
      accent: '#34d399',
      hover: '#6ee7b7',
      pressed: '#059669',
      soft: 'rgba(52, 211, 153, 0.16)',
      orbA: 'rgba(52, 211, 153, 0.28)',
      orbB: 'rgba(45, 212, 191, 0.20)',
      orbC: 'rgba(56, 189, 248, 0.15)',
    },
    light: {
      canvas: '#ecfdf5',
      accent: '#059669',
      hover: '#10b981',
      pressed: '#047857',
      soft: 'rgba(5, 150, 105, 0.12)',
      orbA: 'rgba(16, 185, 129, 0.20)',
      orbB: 'rgba(20, 184, 166, 0.16)',
      orbC: 'rgba(56, 189, 248, 0.12)',
    },
  },
  amber: {
    label: '琥珀金',
    swatch: '#fbbf24',
    dark: {
      canvas: '#130e07',
      accent: '#fbbf24',
      hover: '#fcd34d',
      pressed: '#d97706',
      soft: 'rgba(251, 191, 36, 0.16)',
      orbA: 'rgba(251, 191, 36, 0.26)',
      orbB: 'rgba(249, 115, 22, 0.20)',
      orbC: 'rgba(244, 63, 94, 0.14)',
    },
    light: {
      canvas: '#fffbeb',
      accent: '#d97706',
      hover: '#f59e0b',
      pressed: '#b45309',
      soft: 'rgba(217, 119, 6, 0.12)',
      orbA: 'rgba(245, 158, 11, 0.22)',
      orbB: 'rgba(249, 115, 22, 0.15)',
      orbC: 'rgba(244, 63, 94, 0.10)',
    },
  },
  rose: {
    label: '玫瑰晶',
    swatch: '#fb7185',
    dark: {
      canvas: '#14080e',
      accent: '#fb7185',
      hover: '#fda4af',
      pressed: '#e11d48',
      soft: 'rgba(251, 113, 133, 0.16)',
      orbA: 'rgba(251, 113, 133, 0.28)',
      orbB: 'rgba(217, 70, 239, 0.18)',
      orbC: 'rgba(249, 115, 22, 0.14)',
    },
    light: {
      canvas: '#fff1f5',
      accent: '#e11d48',
      hover: '#f43f5e',
      pressed: '#be123c',
      soft: 'rgba(225, 29, 72, 0.11)',
      orbA: 'rgba(244, 63, 94, 0.20)',
      orbB: 'rgba(217, 70, 239, 0.14)',
      orbC: 'rgba(251, 146, 60, 0.12)',
    },
  },
};

const HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/;

function isLightHex(hex) {
  if (!HEX_COLOR_RE.test(hex)) return false;
  const r = Number.parseInt(hex.slice(1, 3), 16);
  const g = Number.parseInt(hex.slice(3, 5), 16);
  const b = Number.parseInt(hex.slice(5, 7), 16);
  return (0.299 * r + 0.587 * g + 0.114 * b) >= 150;
}

const FONT_COLOR_PRESETS = [
  { id: 'snow', label: '雪白高对比', primary: '#ffffff', secondary: '#e2e8f0' },
  { id: 'glacier', label: '冰川青', primary: '#e0f2fe', secondary: '#7dd3fc' },
  { id: 'amber', label: '暖琥珀', primary: '#fef3c7', secondary: '#fcd34d' },
  { id: 'sakura', label: '樱花粉', primary: '#fce7f3', secondary: '#f9a8d4' },
  { id: 'ink', label: '墨黑高对比', primary: '#0f172a', secondary: '#334155' },
];

const DEFAULT_CONFIG = Object.freeze({
  palette: 'glacier',
  blurPx: 20,
  opacity: 72,
  popoverBlurPx: 16,
  popoverOpacity: 90,
  popoverTintDark: '#0c1222',
  popoverTintLight: '#ffffff',
  specular: true,
  auroraBg: true,
  glassSidebar: true,
  glassInput: true,
  inputOrnament: true,
  glassBubbles: true,
  glassModal: true,
  translucentSurfaces: false,
  fontColorEnabled: false,
  fontPrimaryColor: '#ffffff',
  fontSecondaryColor: '#cbd5e1',
});

const TOGGLE_ITEMS = [
  { key: 'translucentSurfaces', label: '全界面透视玻璃（壁纸推荐）', desc: '将所有卡片、面板、列表与输入框内部转为半透明磨砂，透出底层壁纸' },
  { key: 'specular', label: '镜面高光折射', desc: '为玻璃边缘叠加顶部高光线与内折射光泽' },
  { key: 'auroraBg', label: '动态极光背景', desc: '替换主页背景表面为缓慢流动的多色极光光球（纯享壁纸时可关）' },
  { key: 'glassSidebar', label: '侧栏毛玻璃', desc: '让左侧导航栏呈现半透明冰透折射效果' },
  { key: 'glassInput', label: '输入舱毛玻璃与胶囊徽标', desc: '美化输入舱并替换上下文用量徽标' },
  { key: 'inputOrnament', label: '输入舱气泡装饰', desc: '在输入框右上角挂一枚液态玻璃气泡头像框，取代原来的聚焦光环，聚焦时点亮' },
  { key: 'glassBubbles', label: '消息与卡片玻璃化', desc: '覆盖用户气泡、过程流、任务进度与互动卡片' },
  { key: 'glassModal', label: '弹窗玻璃拟态', desc: '为设置等对话框容器与导航滑块启用液态玻璃材质' },
];

const GLASS_ICON_PATH =
  'M12 3l1.8 5.2a2 2 0 001.2 1.2L20.2 11.2 15 13a2 2 0 00-1.2 1.2L12 19.4l-1.8-5.2A2 2 0 009 13l-5.2-1.8L9 9.4a2 2 0 001.2-1.2L12 3z';

function clampNumber(value, min, max, fallback) {
  const num = Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.min(max, Math.max(min, Math.round(num)));
}

function normalizeConfig(raw) {
  const src = raw && typeof raw === 'object' ? raw : {};
  const palette = typeof src.palette === 'string' && Object.hasOwn(PALETTES, src.palette)
    ? src.palette
    : DEFAULT_CONFIG.palette;
  return {
    palette,
    blurPx: clampNumber(src.blurPx, 0, 36, DEFAULT_CONFIG.blurPx),
    opacity: clampNumber(src.opacity, 0, 92, DEFAULT_CONFIG.opacity),
    popoverBlurPx: clampNumber(src.popoverBlurPx, 0, 36, DEFAULT_CONFIG.popoverBlurPx),
    popoverOpacity: clampNumber(src.popoverOpacity, 0, 100, DEFAULT_CONFIG.popoverOpacity),
    popoverTintDark: HEX_COLOR_RE.test(src.popoverTintDark)
      ? src.popoverTintDark
      : DEFAULT_CONFIG.popoverTintDark,
    popoverTintLight: HEX_COLOR_RE.test(src.popoverTintLight)
      ? src.popoverTintLight
      : DEFAULT_CONFIG.popoverTintLight,
    specular: typeof src.specular === 'boolean' ? src.specular : DEFAULT_CONFIG.specular,
    auroraBg: typeof src.auroraBg === 'boolean' ? src.auroraBg : DEFAULT_CONFIG.auroraBg,
    glassSidebar: typeof src.glassSidebar === 'boolean' ? src.glassSidebar : DEFAULT_CONFIG.glassSidebar,
    glassInput: typeof src.glassInput === 'boolean' ? src.glassInput : DEFAULT_CONFIG.glassInput,
    inputOrnament: typeof src.inputOrnament === 'boolean' ? src.inputOrnament : DEFAULT_CONFIG.inputOrnament,
    glassBubbles: typeof src.glassBubbles === 'boolean' ? src.glassBubbles : DEFAULT_CONFIG.glassBubbles,
    glassModal: typeof src.glassModal === 'boolean' ? src.glassModal : DEFAULT_CONFIG.glassModal,
    translucentSurfaces: typeof src.translucentSurfaces === 'boolean'
      ? src.translucentSurfaces
      : DEFAULT_CONFIG.translucentSurfaces,
    fontColorEnabled: typeof src.fontColorEnabled === 'boolean'
      ? src.fontColorEnabled
      : DEFAULT_CONFIG.fontColorEnabled,
    fontPrimaryColor: HEX_COLOR_RE.test(src.fontPrimaryColor)
      ? src.fontPrimaryColor
      : DEFAULT_CONFIG.fontPrimaryColor,
    fontSecondaryColor: HEX_COLOR_RE.test(src.fontSecondaryColor)
      ? src.fontSecondaryColor
      : DEFAULT_CONFIG.fontSecondaryColor,
  };
}

function resolveAlpha(percent, offset = 0, min = 0, max = 0.94) {
  const ratio = Math.min(max, Math.max(min, percent / 100 + offset));
  return ratio.toFixed(2);
}

/**
 * 十六进制色 + alpha 折成 rgba。
 *
 * <p>浮层底色要按明暗主题分别可调，不能在样式里写死 `rgba(...)`；统一走这里拼装，
 * 保证 `popover-surface` 的输出格式恒定（颜色选择器只会给出 `#rrggbb`）。</p>
 */
function toRgba(hex, alpha) {
  const safe = HEX_COLOR_RE.test(hex) ? hex : DEFAULT_CONFIG.popoverTintDark;
  const r = Number.parseInt(safe.slice(1, 3), 16);
  const g = Number.parseInt(safe.slice(3, 5), 16);
  const b = Number.parseInt(safe.slice(5, 7), 16);
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

/**
 * 把「带 alpha 的色 + 画布色」折算成等效的**不透明**色。
 *
 * <p>表面令牌（surface / elevated / sunken / canvas-subtle）是宿主所有卡片、面板、浮层的底色。
 * 直接把它们改成 rgba 等于对宿主每个背景都施加一次透明度：底下的正文会从标题、菜单、弹窗里透上来。
 * 玻璃只应该出现在**点名锚点**上（侧栏、输入外壳、气泡），表面层必须不透明 —— 折算后色相仍随调色板走。</p>
 */
function mixOnCanvas(color, alpha, canvas) {
  return `color-mix(in srgb, ${color} ${Math.round(Number(alpha) * 100)}%, ${canvas})`;
}

function buildTokenOverrides(config) {
  const theme = PALETTES[config.palette] || PALETTES.glacier;
  const blur = `${config.blurPx}px`;
  const elevatedAlpha = resolveAlpha(config.opacity);
  const surfaceAlpha = resolveAlpha(config.opacity, -0.10);
  const subtleAlpha = resolveAlpha(config.opacity, -0.20);
  const sunkenAlpha = resolveAlpha(config.opacity, -0.24);
  const sidebarAlpha = resolveAlpha(config.opacity, -0.20, 0, 0.85);
  const specularShadow = config.specular
    ? '0 14px 36px -14px rgba(15, 23, 42, 0.34), inset 0 1px 0 rgba(255, 255, 255, 0.28)'
    : '0 10px 26px -12px rgba(15, 23, 42, 0.26)';

  const darkElevated = mixOnCanvas('rgb(22, 32, 56)', elevatedAlpha, theme.dark.canvas);
  const lightElevated = mixOnCanvas('rgb(255, 255, 255)', elevatedAlpha, theme.light.canvas);

  const overrides = {
    'canvas': { dark: theme.dark.canvas, light: theme.light.canvas },
    'canvas-subtle': {
      dark: mixOnCanvas('rgb(12, 18, 34)', subtleAlpha, theme.dark.canvas),
      light: mixOnCanvas('rgb(244, 248, 255)', subtleAlpha, theme.light.canvas),
    },
    'surface': {
      dark: mixOnCanvas('rgb(16, 24, 44)', surfaceAlpha, theme.dark.canvas),
      light: mixOnCanvas('rgb(255, 255, 255)', surfaceAlpha, theme.light.canvas),
    },
    'surface-elevated': { dark: darkElevated, light: lightElevated },
    'surface-sunken': {
      dark: mixOnCanvas('rgb(10, 16, 30)', sunkenAlpha, theme.dark.canvas),
      light: mixOnCanvas('rgb(241, 245, 252)', sunkenAlpha, theme.light.canvas),
    },
    'surface-sidebar': {
      dark: `rgba(12, 18, 34, ${sidebarAlpha})`,
      light: `rgba(248, 250, 255, ${sidebarAlpha})`,
    },
    'user-bubble-bg': {
      dark: `color-mix(in srgb, ${theme.dark.accent} 20%, ${darkElevated})`,
      light: `color-mix(in srgb, ${theme.light.accent} 12%, ${lightElevated})`,
    },
    'border-faint': { dark: 'rgba(226, 232, 240, 0.08)', light: 'rgba(15, 23, 42, 0.08)' },
    'border-subtle': { dark: 'rgba(226, 232, 240, 0.14)', light: 'rgba(148, 163, 184, 0.24)' },
    'border-default': { dark: 'rgba(226, 232, 240, 0.24)', light: 'rgba(148, 163, 184, 0.36)' },
    'border-strong': {
      dark: 'rgba(226, 232, 240, 0.36)',
      light: `color-mix(in srgb, ${theme.light.accent} 38%, rgba(148, 163, 184, 0.4))`,
    },
    'border-focus': { dark: theme.dark.accent, light: theme.light.accent },
    'accent': { dark: theme.dark.accent, light: theme.light.accent },
    'accent-hover': { dark: theme.dark.hover, light: theme.light.hover },
    'accent-pressed': { dark: theme.dark.pressed, light: theme.light.pressed },
    'accent-soft': { dark: theme.dark.soft, light: theme.light.soft },
    'info-soft': { dark: theme.dark.soft, light: theme.light.soft },
  };

  if (config.glassSidebar) {
    overrides['material-chrome-backdrop'] = {
      dark: `blur(${blur}) saturate(165%)`,
      light: `blur(${blur}) saturate(165%)`,
    };
    if (config.specular) {
      overrides['material-chrome-elevation'] = {
        dark: 'inset -1px 0 0 rgba(255, 255, 255, 0.18)',
        light: 'inset -1px 0 0 rgba(255, 255, 255, 0.18)',
      };
    }
  }

  if (config.glassInput) {
    overrides['material-shell-backdrop'] = {
      dark: `blur(${blur}) saturate(175%)`,
      light: `blur(${blur}) saturate(175%)`,
    };
    overrides['material-shell-elevation'] = { dark: specularShadow, light: specularShadow };
    overrides['material-shell-radius'] = { dark: '22px', light: '22px' };
  }

  if (config.glassBubbles) {
    overrides['material-panel-backdrop'] = {
      dark: `blur(${blur}) saturate(155%)`,
      light: `blur(${blur}) saturate(155%)`,
    };
    overrides['material-panel-elevation'] = {
      dark: '0 10px 26px -12px rgba(15, 23, 42, 0.26)',
      light: '0 10px 26px -12px rgba(15, 23, 42, 0.26)',
    };
  }

  // 全界面透视玻璃：将所有卡片/面板/表单承载面改为半透明磨砂，使底层壁纸全面透出（无下限兜底，0% 可全透明）
  if (config.translucentSurfaces) {
    const panelAlpha = resolveAlpha(config.opacity, -0.08, 0, 0.90);
    const cardAlpha = resolveAlpha(config.opacity, -0.16, 0, 0.84);
    const sunkenAlphaGlass = resolveAlpha(config.opacity, -0.24, 0, 0.78);
    overrides['canvas-subtle'] = {
      dark: `rgba(12, 18, 34, ${sunkenAlphaGlass})`,
      light: `rgba(244, 248, 255, ${sunkenAlphaGlass})`,
    };
    overrides['surface'] = {
      dark: `rgba(16, 24, 44, ${cardAlpha})`,
      light: `rgba(255, 255, 255, ${cardAlpha})`,
    };
    overrides['surface-elevated'] = {
      dark: `rgba(22, 32, 56, ${panelAlpha})`,
      light: `rgba(255, 255, 255, ${panelAlpha})`,
    };
    overrides['surface-sunken'] = {
      dark: `rgba(10, 16, 30, ${sunkenAlphaGlass})`,
      light: `rgba(241, 245, 252, ${sunkenAlphaGlass})`,
    };
    overrides['panel-surface'] = {
      dark: `rgba(15, 23, 42, ${panelAlpha})`,
      light: `rgba(255, 255, 255, ${panelAlpha})`,
    };
    overrides['panel-surface-strong'] = {
      dark: `rgba(10, 15, 28, ${resolveAlpha(config.opacity, 0, 0, 0.92)})`,
      light: `rgba(248, 250, 255, ${resolveAlpha(config.opacity, 0, 0, 0.92)})`,
    };
    overrides['field-bg'] = {
      dark: `rgba(15, 23, 42, ${cardAlpha})`,
      light: `rgba(255, 255, 255, ${cardAlpha})`,
    };
    overrides['surface-hover'] = {
      dark: 'rgba(255, 255, 255, 0.08)',
      light: 'rgba(15, 23, 42, 0.06)',
    };
    overrides['surface-active'] = {
      dark: 'rgba(255, 255, 255, 0.14)',
      light: 'rgba(15, 23, 42, 0.10)',
    };
    overrides['surface-selected'] = overrides['surface-active'];
    overrides['panel-border'] = {
      dark: 'rgba(226, 232, 240, 0.14)',
      light: 'rgba(15, 23, 42, 0.12)',
    };
  }

  // 壁纸文字配色覆盖：适配深/浅壁纸下的高对比可读性
  if (config.fontColorEnabled) {
    const primary = config.fontPrimaryColor;
    const secondary = config.fontSecondaryColor;
    const soft = `color-mix(in srgb, ${primary} 88%, ${secondary})`;
    const tertiary = `color-mix(in srgb, ${secondary} 86%, transparent)`;
    const muted = `color-mix(in srgb, ${secondary} 72%, transparent)`;
    const faint = `color-mix(in srgb, ${secondary} 56%, transparent)`;
    overrides['text-primary'] = { dark: primary, light: primary };
    overrides['text-primary-soft'] = { dark: soft, light: soft };
    overrides['text-secondary'] = { dark: secondary, light: secondary };
    overrides['text-tertiary'] = { dark: tertiary, light: tertiary };
    overrides['text-muted'] = { dark: muted, light: muted };
    overrides['text-faint'] = { dark: faint, light: faint };
    overrides['field-placeholder'] = { dark: muted, light: muted };

    if (isLightHex(primary)) {
      const darkCardAlpha = resolveAlpha(config.opacity, -0.16, 0, 0.84);
      const darkPanelAlpha = resolveAlpha(config.opacity, -0.08, 0, 0.90);
      const darkSunkenAlpha = resolveAlpha(config.opacity, -0.24, 0, 0.78);
      const surfaceGlass = { dark: `rgba(15, 23, 42, ${darkCardAlpha})`, light: `rgba(15, 23, 42, ${darkCardAlpha})` };
      const elevatedGlass = { dark: `rgba(15, 23, 42, ${darkPanelAlpha})`, light: `rgba(15, 23, 42, ${darkPanelAlpha})` };
      const sunkenGlass = { dark: `rgba(15, 23, 42, ${darkSunkenAlpha})`, light: `rgba(15, 23, 42, ${darkSunkenAlpha})` };
      const hoverGlass = { dark: 'rgba(255, 255, 255, 0.08)', light: 'rgba(255, 255, 255, 0.08)' };
      const activeGlass = { dark: 'rgba(255, 255, 255, 0.14)', light: 'rgba(255, 255, 255, 0.14)' };
      overrides['canvas-subtle'] = sunkenGlass;
      overrides['surface'] = surfaceGlass;
      overrides['surface-elevated'] = elevatedGlass;
      overrides['surface-sunken'] = sunkenGlass;
      overrides['surface-hover'] = hoverGlass;
      overrides['surface-active'] = activeGlass;
      overrides['surface-selected'] = activeGlass;
      overrides['panel-surface'] = elevatedGlass;
      overrides['panel-surface-strong'] = {
        dark: `rgba(10, 15, 28, ${resolveAlpha(config.opacity, 0, 0, 0.92)})`,
        light: `rgba(10, 15, 28, ${resolveAlpha(config.opacity, 0, 0, 0.92)})`,
      };
      overrides['panel-hover'] = hoverGlass;
      overrides['field-bg'] = sunkenGlass;
      overrides['border-faint'] = { dark: 'rgba(255, 255, 255, 0.10)', light: 'rgba(255, 255, 255, 0.10)' };
      overrides['border-subtle'] = { dark: 'rgba(255, 255, 255, 0.16)', light: 'rgba(255, 255, 255, 0.16)' };
      overrides['border-default'] = { dark: 'rgba(255, 255, 255, 0.24)', light: 'rgba(255, 255, 255, 0.24)' };
      overrides['border-strong'] = { dark: 'rgba(255, 255, 255, 0.34)', light: 'rgba(255, 255, 255, 0.34)' };
      overrides['panel-border'] = { dark: 'rgba(255, 255, 255, 0.18)', light: 'rgba(255, 255, 255, 0.18)' };
    }
  }

  // 浮层与弹出菜单独立底色与模糊：不跟全局透明走，防止与下层正文混叠
  const popoverAlpha = (config.popoverOpacity / 100).toFixed(2);
  const popoverBlur = `${config.popoverBlurPx}px`;
  overrides['popover-surface'] = {
    dark: toRgba(config.popoverTintDark, popoverAlpha),
    light: toRgba(config.popoverTintLight, popoverAlpha),
  };
  overrides['material-popover-backdrop'] = {
    dark: `blur(${popoverBlur}) saturate(165%)`,
    light: `blur(${popoverBlur}) saturate(165%)`,
  };
  // 宿主的输入区浮层（快捷指令除外，贴住输入舱不挂阴影）真的消费这个令牌，浮层玻璃才有边缘高光与层次
  overrides['material-popover-elevation'] = config.specular
    ? {
        dark: '0 24px 56px -20px rgba(2, 6, 23, 0.75), inset 0 1px 0 rgba(255, 255, 255, 0.22)',
        light: '0 24px 56px -22px rgba(15, 23, 42, 0.22), inset 0 1px 0 rgba(255, 255, 255, 0.85)',
      }
    : {
        dark: '0 18px 44px -20px rgba(2, 6, 23, 0.62)',
        light: '0 18px 44px -22px rgba(15, 23, 42, 0.16)',
      };

  if (config.inputOrnament) {
    overrides['material-ornament-backdrop'] = {
      dark: 'blur(6px) saturate(180%)',
      light: 'blur(6px) saturate(180%)',
    };
  }

  return overrides;
}

/** 仅用于本插件自有 .lx-lg-* 组件的局部样式，零 --lx-* 声明、零 !important、零 [data-slot]。 */
function buildOwnComponentCss(config, ornamentUrl = '') {
  const theme = PALETTES[config.palette] || PALETTES.glacier;
  const inputPercent = Math.round(Number(resolveAlpha(config.opacity, -0.25, 0, 0.72)) * 100);
  const modalPercent = Math.round(Number(resolveAlpha(config.opacity, -0.05, 0, 0.94)) * 100);
  const darkModalShadow = config.specular
    ? '0 24px 64px -18px rgba(0, 0, 0, 0.65), inset 0 1px 0 rgba(255, 255, 255, 0.18)'
    : '0 20px 52px -18px rgba(0, 0, 0, 0.55)';
  const lightModalShadow = config.specular
    ? '0 24px 64px -18px rgba(15, 23, 42, 0.18), inset 0 1px 0 rgba(255, 255, 255, 0.72)'
    : '0 20px 52px -18px rgba(15, 23, 42, 0.14)';
  const blur = `${config.blurPx}px`;
  const ornamentRule = ornamentUrl
    ? `
.lx-lg-ornament-wrap { position: relative; width: 100%; }
.lx-lg-ornament-bubble {
  position: absolute;
  top: -14px;
  right: -14px;
  width: 42px;
  height: 42px;
  border-radius: 9999px;
  pointer-events: none;
  z-index: 30;
  background-image: url("${ornamentUrl}");
  background-size: 100% 100%;
  background-repeat: no-repeat;
  backdrop-filter: var(--lx-material-ornament-backdrop);
}
`
    : '';
  return `
.lx-lg-input-shell {
  width: 100%;
  --border-glow-bg: transparent;
  backdrop-filter: blur(${blur}) saturate(175%);
  -webkit-backdrop-filter: blur(${blur}) saturate(175%);
  border-radius: var(--lx-material-shell-radius);
  border: 1px solid var(--lx-border-default);
  box-shadow: var(--lx-material-shell-elevation);
}
.lx-lg-input-shell > div {
  border-color: transparent;
  box-shadow: none;
}
html.dark .lx-lg-input-shell {
  background: color-mix(in srgb, ${theme.dark.canvas} ${inputPercent}%, transparent);
}
html:not(.dark) .lx-lg-input-shell {
  background: color-mix(in srgb, ${theme.light.canvas} ${inputPercent}%, transparent);
}
.lx-lg-settings-shell {
  display: contents;
}
html.dark .lx-lg-settings-shell > [role="dialog"] {
  background: color-mix(in srgb, ${theme.dark.canvas} ${modalPercent}%, transparent);
  backdrop-filter: blur(${blur}) saturate(175%);
  -webkit-backdrop-filter: blur(${blur}) saturate(175%);
  border-color: rgba(226, 232, 240, 0.18);
  box-shadow: ${darkModalShadow};
}
html:not(.dark) .lx-lg-settings-shell > [role="dialog"] {
  background: color-mix(in srgb, ${theme.light.canvas} ${modalPercent}%, transparent);
  backdrop-filter: blur(${blur}) saturate(175%);
  -webkit-backdrop-filter: blur(${blur}) saturate(175%);
  border-color: rgba(255, 255, 255, 0.62);
  box-shadow: ${lightModalShadow};
}
${ornamentRule}
.lx-lg-aurora {
  position: absolute;
  inset: 0;
  z-index: 0;
  overflow: hidden;
  pointer-events: none;
}
.lx-lg-aurora-ribbon {
  position: absolute;
  inset: -18% -10% auto -10%;
  height: 60%;
  background: linear-gradient(118deg, transparent 12%, ${theme.dark.orbA} 38%, ${theme.dark.orbB} 64%, transparent 88%);
  filter: blur(66px);
  opacity: 0.85;
  transform: rotate(-6deg);
}
.lx-lg-aurora-orb { position: absolute; border-radius: 9999px; filter: blur(74px); }
.lx-lg-aurora-orb-1 {
  width: 50vw; height: 44vh; top: -10vh; left: -6vw;
  background: radial-gradient(circle, ${theme.dark.orbA} 0%, transparent 70%);
  animation: lx-lg-drift 16s ease-in-out infinite alternate;
}
.lx-lg-aurora-orb-2 {
  width: 42vw; height: 38vh; top: 10vh; right: 4vw;
  background: radial-gradient(circle, ${theme.dark.orbB} 0%, transparent 70%);
  animation: lx-lg-drift 20s ease-in-out infinite alternate-reverse;
}
.lx-lg-aurora-orb-3 {
  width: 38vw; height: 32vh; bottom: -8vh; left: 28vw;
  background: radial-gradient(circle, ${theme.dark.orbC} 0%, transparent 72%);
}
@keyframes lx-lg-drift {
  0% { transform: translate3d(0, 0, 0) scale(1); }
  100% { transform: translate3d(26px, 16px, 0) scale(1.06); }
}
@media (prefers-reduced-motion: reduce) {
  .lx-lg-aurora-orb-1, .lx-lg-aurora-orb-2 { animation: none; }
}
.lx-lg-badge-wrap { position: relative; display: inline-flex; align-items: center; }
.lx-lg-badge-pill {
  display: inline-flex; align-items: center; gap: 6px; height: 24px; padding: 0 9px;
  border-radius: 9999px; border: 1px solid var(--lx-border-default);
  background: var(--lx-surface); color: var(--lx-text-primary);
  font-size: 11px; font-weight: 500; backdrop-filter: blur(12px) saturate(150%);
}
.lx-lg-badge-pill--empty { color: var(--lx-text-faint); border-color: var(--lx-border-faint); }
.lx-lg-badge-tip {
  pointer-events: none; position: absolute; bottom: 100%; left: 50%; transform: translateX(-50%);
  margin-bottom: 8px; padding: 5px 10px; border-radius: 10px;
  border: 1px solid var(--lx-border-default); background: var(--lx-surface-elevated);
  color: var(--lx-text-primary); font-size: 11px; white-space: nowrap;
  box-shadow: var(--lx-shadow-2); z-index: 50;
}
.lx-lg-panel { display: flex; flex-direction: column; gap: 16px; }
.lx-lg-tabs {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border-radius: 12px;
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface-sunken);
  align-self: flex-start;
}
.lx-lg-tab {
  padding: 5px 12px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--lx-text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: background-color 150ms ease, color 150ms ease;
}
.lx-lg-tab:hover { background: var(--lx-surface-hover); }
.lx-lg-tab--active { background: var(--lx-accent-soft); color: var(--lx-accent); font-weight: 600; }
.lx-lg-preview {
  position: relative; overflow: hidden; padding: 18px; border-radius: 18px;
  border: 1px solid var(--lx-border-default);
  background: radial-gradient(circle at 16% 18%, ${theme.dark.orbA}, transparent 54%),
    radial-gradient(circle at 86% 24%, ${theme.dark.orbB}, transparent 52%), var(--lx-canvas);
}
.lx-lg-preview-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 14px;
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-elevated);
  backdrop-filter: blur(${blur}) saturate(165%);
  box-shadow: var(--lx-material-shell-elevation);
}
.lx-lg-swatches { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8px; }
.lx-lg-swatch {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 12px;
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface);
  color: var(--lx-text-primary);
  font-size: 12px;
  cursor: pointer;
}
.lx-lg-swatch--active {
  border-color: var(--lx-accent);
  background: var(--lx-accent-soft);
  font-weight: 600;
}
.lx-lg-swatch-dot { width: 12px; height: 12px; border-radius: 9999px; flex-shrink: 0; }
.lx-lg-card {
  padding: 14px 16px;
  border-radius: 14px;
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.lx-lg-slider-row { display: flex; flex-direction: column; gap: 6px; }
.lx-lg-slider-head { display: flex; justify-content: space-between; font-size: 12px; color: var(--lx-text-primary); }
.lx-lg-toggle-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0;
}
.lx-lg-switch {
  width: 38px;
  height: 22px;
  padding: 2px;
  border-radius: 9999px;
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-sunken);
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  transition: background-color 150ms ease, border-color 150ms ease;
}
.lx-lg-switch--on { border-color: var(--lx-accent); background: var(--lx-accent); justify-content: flex-end; }
.lx-lg-switch-knob { width: 16px; height: 16px; border-radius: 9999px; background: #fff; }
.lx-lg-btn {
  padding: 6px 12px;
  border-radius: 10px;
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-elevated);
  color: var(--lx-text-primary);
  font-size: 12px;
  cursor: pointer;
}
.lx-lg-btn:hover { background: var(--lx-surface-hover); }
.lx-lg-tint-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  font-size: 12px;
  color: var(--lx-text-secondary);
}
.lx-lg-tint-field { display: inline-flex; align-items: center; gap: 8px; }
.lx-lg-tint-value { font-family: monospace; font-size: 11px; color: var(--lx-text-tertiary); }
.lx-lg-popover-preview {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px 12px;
  border-radius: 12px;
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-popover-surface);
  backdrop-filter: var(--lx-material-popover-backdrop);
  -webkit-backdrop-filter: var(--lx-material-popover-backdrop);
}
.lx-lg-popover-preview-title { font-size: 12px; font-weight: 600; color: var(--lx-text-primary); }
.lx-lg-popover-preview-meta { font-size: 11px; color: var(--lx-text-tertiary); }
`;
}

function buildVueSlots() {
  const { defineComponent, h, computed } = globalThis.LingXi.vue;

  /** 极光背景装饰表面：无 props、无 isDark 分支，随宿主 CSS 令牌自动切换明暗。 */
  const LiquidAuroraSurface = defineComponent({
    name: 'LiquidAuroraSurface',
    render() {
      return h('div', { class: 'lx-lg-aurora', 'aria-hidden': 'true' }, [
        h('div', { class: 'lx-lg-aurora-ribbon' }),
        h('div', { class: 'lx-lg-aurora-orb lx-lg-aurora-orb-1' }),
        h('div', { class: 'lx-lg-aurora-orb lx-lg-aurora-orb-2' }),
        h('div', { class: 'lx-lg-aurora-orb lx-lg-aurora-orb-3' }),
      ]);
    },
  });

  /** 输入栏毛玻璃胶囊上下文用量徽标。 */
  const LiquidContextBadge = defineComponent({
    name: 'LiquidContextBadge',
    props: {
      isDark: Boolean,
      contextUsageText: { type: String, default: '' },
      contextUsageTip: { type: String, default: '' },
      hasUsage: Boolean,
      contextRingDash: { type: String, default: '0 38' },
      tooltipVisible: Boolean,
    },
    setup(props) {
      const shortLabel = computed(() => {
        if (!props.hasUsage || !props.contextUsageText) return 'CTX';
        const match = props.contextUsageText.match(/^(\d+(?:\.\d+)?%)/);
        return match ? match[1] : 'CTX';
      });
      return () => h('div', { class: 'lx-lg-badge-wrap' }, [
        h('span', { class: ['lx-lg-badge-pill', props.hasUsage ? '' : 'lx-lg-badge-pill--empty'] }, [
          h('svg', {
            width: 14,
            height: 14,
            viewBox: '0 0 16 16',
            style: 'transform: rotate(-90deg); flex-shrink: 0;',
            'aria-hidden': 'true',
          }, [
            h('circle', { cx: 8, cy: 8, r: 6, fill: 'none', stroke: 'var(--lx-border-subtle)', 'stroke-width': 1.8 }),
            h('circle', {
              cx: 8,
              cy: 8,
              r: 6,
              fill: 'none',
              stroke: 'var(--lx-accent)',
              'stroke-width': 1.8,
              'stroke-linecap': 'round',
              'stroke-dasharray': props.contextRingDash,
            }),
          ]),
          h('span', null, shortLabel.value),
        ]),
        props.tooltipVisible
          ? h('div', { role: 'tooltip', class: 'lx-lg-badge-tip' }, props.contextUsageTip)
          : null,
      ]);
    },
  });

  return { LiquidAuroraSurface, LiquidContextBadge };
}

const SETTINGS_TABS = [
  { id: 'appearance', label: '外观' },
  { id: 'popover', label: '浮层' },
  { id: 'modules', label: '模块开关' },
  { id: 'font', label: '字体' },
];

function buildSettingsPanel(configRef, updateConfig, resetConfig) {
  const { defineComponent, h, ref } = globalThis.LingXi.vue;
  const activeTab = ref(SETTINGS_TABS[0].id);

  return defineComponent({
    name: 'LiquidGlassSettingsPanel',
    render() {
      const cfg = configRef.value;
      const paletteMeta = PALETTES[cfg.palette] || PALETTES.glacier;
      const currentTab = SETTINGS_TABS.some(tab => tab.id === activeTab.value)
        ? activeTab.value
        : SETTINGS_TABS[0].id;
      // 没选中的 tab 直接不渲染，页面不再是一条几百像素的长卷轴
      const group = (tab, nodes) => (currentTab === tab ? nodes : []);

      return h('div', { class: 'lx-lg-panel' }, [
        h('div', { style: 'display:flex;align-items:flex-start;justify-content:space-between;gap:16px;' }, [
          h('div', null, [
            h('h2', { style: 'font-size:16px;font-weight:600;color:var(--lx-text-primary);margin:0;' }, '液态玻璃'),
            h('p', { style: 'font-size:12px;color:var(--lx-text-secondary);margin:4px 0 0;' },
              '由「液态玻璃主题包」插件注入的专属调节页，所有改动实时生效并自动保存。'),
          ]),
          h('button', { type: 'button', class: 'lx-lg-btn', onClick: resetConfig }, '恢复默认'),
        ]),

        h('div', { class: 'lx-lg-tabs', role: 'tablist' }, SETTINGS_TABS.map(tab =>
          h('button', {
            key: tab.id,
            type: 'button',
            role: 'tab',
            'aria-selected': currentTab === tab.id,
            'data-lg-tab': tab.id,
            class: ['lx-lg-tab', currentTab === tab.id ? 'lx-lg-tab--active' : ''],
            onClick: () => { activeTab.value = tab.id; },
          }, tab.label),
        )),

        ...group('appearance', [
          h('div', { class: 'lx-lg-preview' }, [
            h('div', { class: 'lx-lg-preview-card' }, [
              h('div', null, [
                h('div', { style: 'font-size:13px;font-weight:600;color:var(--lx-text-primary);' },
                  `Liquid Glass · ${paletteMeta.label}`),
                h('div', { style: 'font-size:11px;color:var(--lx-text-secondary);margin-top:2px;' },
                  `模糊 ${cfg.blurPx}px · 不透明度 ${cfg.opacity}% · ${cfg.specular ? '镜面高光开' : '镜面高光关'}`),
              ]),
              h('span', {
                style: 'padding:3px 10px;border-radius:999px;font-size:11px;background:var(--lx-accent-soft);color:var(--lx-accent);',
              }, '实时生效'),
            ]),
          ]),

          h('div', { class: 'lx-lg-card' }, [
            h('div', { style: 'font-size:12px;font-weight:600;color:var(--lx-text-secondary);' }, '光影色调'),
            h('div', { class: 'lx-lg-swatches' }, Object.entries(PALETTES).map(([key, item]) =>
              h('button', {
                key,
                type: 'button',
                class: ['lx-lg-swatch', cfg.palette === key ? 'lx-lg-swatch--active' : ''],
                'data-lg-palette': key,
                onClick: () => updateConfig({ palette: key }),
              }, [
                h('span', { class: 'lx-lg-swatch-dot', style: `background:${item.swatch};` }),
                h('span', null, item.label),
              ]),
            )),
          ]),

          h('div', { class: 'lx-lg-card' }, [
            h('div', { class: 'lx-lg-slider-row' }, [
              h('div', { class: 'lx-lg-slider-head' }, [
                h('span', null, '磨砂模糊半径'),
                h('span', { style: 'color:var(--lx-text-secondary);' }, `${cfg.blurPx} px`),
              ]),
              h('input', {
                type: 'range',
                min: 0,
                max: 36,
                value: cfg.blurPx,
                onInput: (e) => updateConfig({ blurPx: Number(e.target.value) }),
              }),
            ]),
            h('div', { class: 'lx-lg-slider-row' }, [
              h('div', { class: 'lx-lg-slider-head' }, [
                h('span', null, '玻璃表面不透明度'),
                h('span', { style: 'color:var(--lx-text-secondary);' }, `${cfg.opacity}%`),
              ]),
              h('input', {
                type: 'range',
                min: 0,
                max: 92,
                value: cfg.opacity,
                onInput: (e) => updateConfig({ opacity: Number(e.target.value) }),
              }),
            ]),
          ]),
        ]),
        ...group('popover', [
          h('div', { class: 'lx-lg-card' }, [
            h('div', null, [
              h('div', { style: 'font-size:12px;font-weight:600;color:var(--lx-text-primary);' }, '浮层与弹出菜单独立材质'),
              h('div', { style: 'font-size:11px;color:var(--lx-text-tertiary);margin-top:2px;' }, '单独控制快捷指令、权限档位、加号菜单与用量提示（不随全局表面全透明，防止与下层文字混叠）；底色可按明暗主题分别指定'),
            ]),
            h('div', { class: 'lx-lg-slider-row' }, [
              h('div', { class: 'lx-lg-slider-head' }, [
                h('span', null, '浮层不透明度'),
                h('span', { style: 'color:var(--lx-text-secondary);' }, `${cfg.popoverOpacity}%`),
              ]),
              h('input', {
                type: 'range',
                min: 0,
                max: 100,
                'data-lg-popover-range': 'opacity',
                value: cfg.popoverOpacity,
                onInput: (e) => updateConfig({ popoverOpacity: Number(e.target.value) }),
              }),
            ]),
            h('div', { class: 'lx-lg-slider-row' }, [
              h('div', { class: 'lx-lg-slider-head' }, [
                h('span', null, '浮层模糊半径'),
                h('span', { style: 'color:var(--lx-text-secondary);' }, `${cfg.popoverBlurPx} px`),
              ]),
              h('input', {
                type: 'range',
                min: 0,
                max: 36,
                'data-lg-popover-range': 'blur',
                value: cfg.popoverBlurPx,
                onInput: (e) => updateConfig({ popoverBlurPx: Number(e.target.value) }),
              }),
            ]),
            h('div', { class: 'lx-lg-tint-row' }, [
              h('label', { class: 'lx-lg-tint-field' }, [
                h('span', null, '深色主题浮层底色'),
                h('input', {
                  type: 'color',
                  'data-lg-popover-tint': 'dark',
                  value: cfg.popoverTintDark,
                  onInput: (e) => updateConfig({ popoverTintDark: e.target.value }),
                }),
                h('span', { class: 'lx-lg-tint-value' }, cfg.popoverTintDark),
              ]),
              h('label', { class: 'lx-lg-tint-field' }, [
                h('span', null, '浅色主题浮层底色'),
                h('input', {
                  type: 'color',
                  'data-lg-popover-tint': 'light',
                  value: cfg.popoverTintLight,
                  onInput: (e) => updateConfig({ popoverTintLight: e.target.value }),
                }),
                h('span', { class: 'lx-lg-tint-value' }, cfg.popoverTintLight),
              ]),
              h('button', {
                type: 'button',
                class: 'lx-lg-btn',
                'data-lg-popover-tint': 'reset',
                onClick: () => updateConfig({
                  popoverTintDark: DEFAULT_CONFIG.popoverTintDark,
                  popoverTintLight: DEFAULT_CONFIG.popoverTintLight,
                }),
              }, '恢复默认底色'),
            ]),
            h('div', { class: 'lx-lg-popover-preview' }, [
              h('span', { class: 'lx-lg-popover-preview-title' }, '浮层预览'),
              h('span', { class: 'lx-lg-popover-preview-meta' },
                `底色随主题 · 不透明度 ${cfg.popoverOpacity}% · 模糊 ${cfg.popoverBlurPx}px`),
            ]),
          ]),
        ]),
        ...group('modules', [
          h('div', { class: 'lx-lg-card' }, TOGGLE_ITEMS.map(item => {
            const enabled = Boolean(cfg[item.key]);
            return h('div', { key: item.key, class: 'lx-lg-toggle-row' }, [
              h('div', null, [
                h('div', { style: 'font-size:12px;font-weight:500;color:var(--lx-text-primary);' }, item.label),
                h('div', { style: 'font-size:11px;color:var(--lx-text-tertiary);' }, item.desc),
              ]),
              h('button', {
                type: 'button',
                role: 'switch',
                'aria-checked': enabled,
                'data-lg-toggle': item.key,
                class: ['lx-lg-switch', enabled ? 'lx-lg-switch--on' : ''],
                onClick: () => updateConfig({ [item.key]: !enabled }),
              }, [h('span', { class: 'lx-lg-switch-knob' })]),
            ]);
          })),
        ]),
        ...group('font', [
          h('div', { class: 'lx-lg-card' }, [
            h('div', { style: 'display:flex;align-items:center;justify-content:space-between;gap:12px;' }, [
              h('div', null, [
                h('div', { style: 'font-size:12px;font-weight:600;color:var(--lx-text-primary);' }, '全局字体颜色覆盖'),
                h('div', { style: 'font-size:11px;color:var(--lx-text-tertiary);margin-top:2px;' }, '搭配深浅动态壁纸自定义文字颜色（浅色字会自动将承载面转为深色半透明玻璃）'),
              ]),
              h('button', {
                type: 'button',
                role: 'switch',
                'aria-checked': cfg.fontColorEnabled,
                'data-lg-toggle': 'fontColorEnabled',
                class: ['lx-lg-switch', cfg.fontColorEnabled ? 'lx-lg-switch--on' : ''],
                onClick: () => updateConfig({ fontColorEnabled: !cfg.fontColorEnabled }),
              }, [h('span', { class: 'lx-lg-switch-knob' })]),
            ]),
            h('div', { class: 'lx-lg-swatches' }, FONT_COLOR_PRESETS.map(preset =>
              h('button', {
                key: preset.id,
                type: 'button',
                'data-lg-font-preset': preset.id,
                class: [
                  'lx-lg-swatch',
                  cfg.fontColorEnabled &&
                  cfg.fontPrimaryColor.toLowerCase() === preset.primary &&
                  cfg.fontSecondaryColor.toLowerCase() === preset.secondary
                    ? 'lx-lg-swatch--active'
                    : '',
                ],
                onClick: () => updateConfig({
                  fontColorEnabled: true,
                  fontPrimaryColor: preset.primary,
                  fontSecondaryColor: preset.secondary,
                }),
              }, [
                h('span', { class: 'lx-lg-swatch-dot', style: `background:${preset.primary};` }),
                h('span', null, preset.label),
              ]),
            )),
            h('div', { style: 'display:flex;flex-wrap:wrap;gap:16px;align-items:center;font-size:12px;color:var(--lx-text-secondary);' }, [
              h('label', { style: 'display:inline-flex;align-items:center;gap:8px;' }, [
                h('span', null, '正文与标题颜色'),
                h('input', {
                  type: 'color',
                  'data-lg-color': 'primary',
                  value: cfg.fontPrimaryColor,
                  onInput: (e) => updateConfig({ fontColorEnabled: true, fontPrimaryColor: e.target.value }),
                }),
                h('span', { style: 'font-family:monospace;' }, cfg.fontPrimaryColor),
              ]),
              h('label', { style: 'display:inline-flex;align-items:center;gap:8px;' }, [
                h('span', null, '说明与辅助文字颜色'),
                h('input', {
                  type: 'color',
                  'data-lg-color': 'secondary',
                  value: cfg.fontSecondaryColor,
                  onInput: (e) => updateConfig({ fontColorEnabled: true, fontSecondaryColor: e.target.value }),
                }),
                h('span', { style: 'font-family:monospace;' }, cfg.fontSecondaryColor),
              ]),
            ]),
          ]),
        ]),
      ]);
    },
  });
}

function mountOwnStyles(cssText) {
  if (typeof document === 'undefined' || !document.head) return () => {};
  const attr = 'data-lx-plugin-own';
  for (const node of Array.from(document.head.querySelectorAll('style'))) {
    if (node.getAttribute(attr) === 'liquid-glass-theme') node.remove();
  }
  const el = document.createElement('style');
  el.setAttribute(attr, 'liquid-glass-theme');
  el.textContent = cssText;
  document.head.appendChild(el);
  return () => el.remove();
}

export async function apply(ctx) {
  const { defineComponent, h, ref, watch } = globalThis.LingXi.vue;
  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const { LiquidAuroraSurface, LiquidContextBadge } = buildVueSlots();

  const LiquidInputShell = defineComponent({
    name: 'LiquidInputShell',
    setup(_, { slots }) {
      return () => h('div', { class: 'lx-lg-input-shell' }, slots.default?.());
    },
  });

  const LiquidSettingsModalShell = defineComponent({
    name: 'LiquidSettingsModalShell',
    setup(_, { slots }) {
      return () => h('div', { class: 'lx-lg-settings-shell' }, slots.default?.());
    },
  });

  const LiquidInputOrnament = defineComponent({
    name: 'LiquidInputOrnament',
    setup(_, { slots }) {
      return () =>
        h('div', { class: 'lx-lg-ornament-wrap' }, [
          slots.default?.(),
          h('div', { class: 'lx-lg-ornament-bubble', 'aria-hidden': 'true' }),
        ]);
    },
  });

  // 气泡高光层走插件资源：拿不到就退化成纯渐变气泡，不阻断主题包其余部分。
  let ornamentUrl = '';
  try {
    ornamentUrl = await ctx.resolveAsset('assets/bubble.svg');
  } catch {
    ornamentUrl = '';
  }

  let disposeTokens = null;
  let disposeOwnCss = null;
  let disposeBgSlot = null;
  let disposeInputSlot = null;
  let disposeShellSlot = null;
  let disposeSettingsShellSlot = null;
  let disposeOrnamentSlot = null;

  const syncContributions = (next) => {
    disposeTokens?.();
    disposeTokens = ctx.theme.overrideTokens(buildTokenOverrides(next), 'glass');

    disposeOwnCss?.();
    disposeOwnCss = mountOwnStyles(buildOwnComponentCss(next, ornamentUrl));

    if (next.auroraBg && !disposeBgSlot) {
      disposeBgSlot = ctx.slots.contribute('app.background.surface', {
        key: 'aurora-surface',
        component: LiquidAuroraSurface,
      });
    } else if (!next.auroraBg && disposeBgSlot) {
      disposeBgSlot();
      disposeBgSlot = null;
    }

    if (next.glassInput && !disposeInputSlot) {
      disposeInputSlot = ctx.slots.contribute('conversation.input.contextUsage', {
        key: 'context-badge',
        component: LiquidContextBadge,
      });
    } else if (!next.glassInput && disposeInputSlot) {
      disposeInputSlot();
      disposeInputSlot = null;
    }

    if (next.glassInput && !disposeShellSlot) {
      disposeShellSlot = ctx.slots.contribute('conversation.input.shell', {
        key: 'glass-shell',
        component: LiquidInputShell,
      });
    } else if (!next.glassInput && disposeShellSlot) {
      disposeShellSlot();
      disposeShellSlot = null;
    }

    if (next.glassInput && next.inputOrnament && !disposeOrnamentSlot) {
      disposeOrnamentSlot = ctx.slots.contribute('conversation.input.ornament', {
        key: 'bubble-ornament',
        component: LiquidInputOrnament,
      });
    } else if ((!next.glassInput || !next.inputOrnament) && disposeOrnamentSlot) {
      disposeOrnamentSlot();
      disposeOrnamentSlot = null;
    }

    if (!disposeSettingsShellSlot) {
      disposeSettingsShellSlot = ctx.slots.contribute('settings.modal.shell', {
        key: 'settings-glass-shell',
        component: LiquidSettingsModalShell,
      });
    }
  };

  const updateConfig = (patch) => {
    const next = normalizeConfig({ ...config.value, ...patch });
    config.value = next;
    ctx.storage.set('config', next);
  };

  const resetConfig = () => {
    config.value = { ...DEFAULT_CONFIG };
    ctx.storage.set('config', config.value);
  };

  const stopWatch = watch(config, syncContributions, { immediate: true, flush: 'sync' });
  const disposeTab = ctx.slots.contribute('settings.section', {
    key: 'appearance',
    label: '液态玻璃',
    iconPath: GLASS_ICON_PATH,
    order: 10,
    component: buildSettingsPanel(config, updateConfig, resetConfig),
  });

  return () => {
    stopWatch();
    disposeTab();
    disposeOrnamentSlot?.();
    disposeSettingsShellSlot?.();
    disposeShellSlot?.();
    disposeInputSlot?.();
    disposeBgSlot?.();
    disposeOwnCss?.();
    disposeTokens?.();
  };
}
