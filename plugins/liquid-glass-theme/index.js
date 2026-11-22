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

const DEFAULT_CONFIG = Object.freeze({
  palette: 'glacier',
  blurPx: 20,
  opacity: 72,
  specular: true,
  auroraBg: true,
  glassSidebar: true,
  glassInput: true,
  inputOrnament: true,
  glassBubbles: true,
  glassModal: true,
});

const TOGGLE_ITEMS = [
  { key: 'specular', label: '镜面高光折射', desc: '为玻璃边缘叠加顶部高光线与内折射光泽' },
  { key: 'auroraBg', label: '动态极光背景', desc: '替换主页背景表面为缓慢流动的多色极光光球' },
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
    blurPx: clampNumber(src.blurPx, 8, 36, DEFAULT_CONFIG.blurPx),
    opacity: clampNumber(src.opacity, 40, 92, DEFAULT_CONFIG.opacity),
    specular: typeof src.specular === 'boolean' ? src.specular : DEFAULT_CONFIG.specular,
    auroraBg: typeof src.auroraBg === 'boolean' ? src.auroraBg : DEFAULT_CONFIG.auroraBg,
    glassSidebar: typeof src.glassSidebar === 'boolean' ? src.glassSidebar : DEFAULT_CONFIG.glassSidebar,
    glassInput: typeof src.glassInput === 'boolean' ? src.glassInput : DEFAULT_CONFIG.glassInput,
    inputOrnament: typeof src.inputOrnament === 'boolean' ? src.inputOrnament : DEFAULT_CONFIG.inputOrnament,
    glassBubbles: typeof src.glassBubbles === 'boolean' ? src.glassBubbles : DEFAULT_CONFIG.glassBubbles,
    glassModal: typeof src.glassModal === 'boolean' ? src.glassModal : DEFAULT_CONFIG.glassModal,
  };
}

function resolveAlpha(percent, offset = 0, min = 0.22, max = 0.94) {
  const ratio = Math.min(max, Math.max(min, percent / 100 + offset));
  return ratio.toFixed(2);
}

function buildLiquidGlassCss(config, ornamentUrl = '') {
  const theme = PALETTES[config.palette] || PALETTES.glacier;
  const blur = `${config.blurPx}px`;
  const elevatedAlpha = resolveAlpha(config.opacity);
  const surfaceAlpha = resolveAlpha(config.opacity, -0.10);
  const subtleAlpha = resolveAlpha(config.opacity, -0.20);
  const sunkenAlpha = resolveAlpha(config.opacity, -0.24);
  const sidebarAlpha = resolveAlpha(config.opacity, -0.40, 0.16, 0.56);
  const inputAlpha = resolveAlpha(config.opacity, -0.26, 0.24, 0.72);
  const controlAlpha = resolveAlpha(config.opacity, -0.32, 0.20, 0.64);
  const controlHoverDark = resolveAlpha(config.opacity, -0.18, 0.30, 0.78);
  const controlHoverLight = resolveAlpha(config.opacity, -0.14, 0.36, 0.84);
  const specularShadow = config.specular
    ? '0 14px 36px -14px rgba(15, 23, 42, 0.34), inset 0 1px 0 rgba(255, 255, 255, 0.28)'
    : '0 10px 26px -12px rgba(15, 23, 42, 0.26)';
  const sidebarRim = config.specular
    ? 'box-shadow: inset -1px 0 0 rgba(255, 255, 255, 0.18);'
    : '';

  const blocks = [
    `
:root {
  --lx-canvas: ${theme.dark.canvas};
  --lx-canvas-subtle: rgba(12, 18, 34, ${subtleAlpha});
  --lx-surface: rgba(16, 24, 44, ${surfaceAlpha});
  --lx-surface-elevated: rgba(22, 32, 56, ${elevatedAlpha});
  --lx-surface-sunken: rgba(10, 16, 30, ${sunkenAlpha});
  --lx-surface-sidebar: rgba(12, 18, 34, ${sidebarAlpha});
  --lx-lg-input-surface: rgba(18, 28, 52, ${inputAlpha});
  --lx-lg-overlay-surface: rgba(11, 17, 31, 0.94);
  --lx-lg-control-surface: rgba(22, 34, 62, ${controlAlpha});
  --lx-lg-control-hover: rgba(30, 44, 78, ${controlHoverDark});
  --lx-user-bubble-bg: color-mix(in srgb, ${theme.dark.accent} 20%, rgba(22, 32, 56, ${elevatedAlpha}));
  --lx-border-subtle: rgba(226, 232, 240, 0.14);
  --lx-border-default: rgba(226, 232, 240, 0.24);
  --lx-border-strong: rgba(226, 232, 240, 0.36);
  --lx-border-focus: ${theme.dark.accent};
  --lx-accent: ${theme.dark.accent};
  --lx-accent-hover: ${theme.dark.hover};
  --lx-accent-pressed: ${theme.dark.pressed};
  --lx-accent-soft: ${theme.dark.soft};
  --lx-info-soft: ${theme.dark.soft};
  --lx-blur-panel: ${blur};
  --lx-lg-orb-a: ${theme.dark.orbA};
  --lx-lg-orb-b: ${theme.dark.orbB};
  --lx-lg-orb-c: ${theme.dark.orbC};
}

html.light,
html[data-theme="light"] {
  --lx-canvas: ${theme.light.canvas};
  --lx-canvas-subtle: rgba(244, 248, 255, ${subtleAlpha});
  --lx-surface: rgba(255, 255, 255, ${surfaceAlpha});
  --lx-surface-elevated: rgba(255, 255, 255, ${elevatedAlpha});
  --lx-surface-sunken: rgba(241, 245, 252, ${sunkenAlpha});
  --lx-surface-sidebar: rgba(248, 250, 255, ${sidebarAlpha});
  --lx-lg-input-surface: rgba(255, 255, 255, ${inputAlpha});
  --lx-lg-overlay-surface: rgba(250, 252, 255, 0.96);
  --lx-lg-control-surface: rgba(255, 255, 255, ${controlAlpha});
  --lx-lg-control-hover: rgba(255, 255, 255, ${controlHoverLight});
  --lx-user-bubble-bg: color-mix(in srgb, ${theme.light.accent} 12%, rgba(255, 255, 255, ${elevatedAlpha}));
  --lx-border-subtle: rgba(148, 163, 184, 0.24);
  --lx-border-default: rgba(148, 163, 184, 0.36);
  --lx-border-strong: color-mix(in srgb, ${theme.light.accent} 38%, rgba(148, 163, 184, 0.4));
  --lx-border-focus: ${theme.light.accent};
  --lx-accent: ${theme.light.accent};
  --lx-accent-hover: ${theme.light.hover};
  --lx-accent-pressed: ${theme.light.pressed};
  --lx-accent-soft: ${theme.light.soft};
  --lx-info-soft: ${theme.light.soft};
  --lx-blur-panel: ${blur};
  --lx-lg-orb-a: ${theme.light.orbA};
  --lx-lg-orb-b: ${theme.light.orbB};
  --lx-lg-orb-c: ${theme.light.orbC};
}
`,
  ];

  if (config.glassSidebar) {
    blocks.push(`
aside[data-slot="sidebar"] {
  background-color: var(--lx-surface-sidebar) !important;
  backdrop-filter: blur(${blur}) saturate(165%) !important;
  -webkit-backdrop-filter: blur(${blur}) saturate(165%) !important;
  ${sidebarRim}
}

[data-slot="desktop-titlebar"] {
  background: var(--lx-surface-sidebar) !important;
  backdrop-filter: blur(${blur}) saturate(165%) !important;
  -webkit-backdrop-filter: blur(${blur}) saturate(165%) !important;
  border-bottom-color: var(--lx-border-subtle) !important;
}

[data-slot="sidebar-new-session"],
[data-slot="sidebar-filter-input"] {
  background: var(--lx-lg-control-surface) !important;
  border-color: var(--lx-border-default) !important;
  color: var(--lx-text-primary) !important;
  backdrop-filter: blur(14px) saturate(160%);
  -webkit-backdrop-filter: blur(14px) saturate(160%);
  box-shadow: ${specularShadow};
}

[data-slot="sidebar-new-session"]:hover {
  background: var(--lx-lg-control-hover) !important;
  border-color: var(--lx-border-strong) !important;
}

[data-slot="workspace-row"][data-active],
[data-slot="session-row"][data-active] {
  background: color-mix(in srgb, var(--lx-accent) 16%, var(--lx-lg-control-surface)) !important;
  color: var(--lx-accent) !important;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.18);
  backdrop-filter: blur(12px) saturate(150%);
  -webkit-backdrop-filter: blur(12px) saturate(150%);
}

[data-slot="workspace-row"]:not([data-active]):hover,
[data-slot="session-row"]:not([data-active]):hover {
  background: color-mix(in srgb, var(--lx-accent) 8%, transparent) !important;
}
`);
  }

  if (config.glassInput) {
    blocks.push(`
:root,
html.light,
html[data-theme="light"] {
  --lx-input-surface: transparent;
}

[data-slot="chat-input-shell"] {
  background: var(--lx-lg-input-surface) !important;
  backdrop-filter: blur(${blur}) saturate(175%) !important;
  -webkit-backdrop-filter: blur(${blur}) saturate(175%) !important;
  border-radius: 22px !important;
  border: 1px solid var(--lx-border-default) !important;
  box-shadow: ${specularShadow} !important;
  transition: border-color 200ms ease, box-shadow 220ms ease, background-color 200ms ease;
}

[data-slot="chat-input-shell"]:focus-within {
  border-color: color-mix(in srgb, var(--lx-accent) 52%, var(--lx-border-default)) !important;
  box-shadow: ${specularShadow} !important;
}

[data-slot="chat-input-card"] {
  --pb-bg: transparent !important;
  --pb-radius: 22px !important;
  background: transparent !important;
  border: 0 !important;
  box-shadow: none !important;
}

[data-slot="project-selector-trigger"] {
  background: var(--lx-lg-control-surface) !important;
  border-color: var(--lx-border-default) !important;
  color: var(--lx-text-primary) !important;
  backdrop-filter: blur(14px) saturate(160%);
  -webkit-backdrop-filter: blur(14px) saturate(160%);
  box-shadow: ${specularShadow};
}

[data-slot="project-selector-trigger"]:hover {
  background: var(--lx-lg-control-hover) !important;
  border-color: var(--lx-border-strong) !important;
}

[data-slot="project-selector-menu"] {
  background: var(--lx-surface-elevated) !important;
  border-color: var(--lx-border-default) !important;
  backdrop-filter: blur(${blur}) saturate(165%) !important;
  -webkit-backdrop-filter: blur(${blur}) saturate(165%) !important;
  box-shadow: ${specularShadow};
}
`);
  }

  if (config.glassInput && config.inputOrnament) {
    const bubbleAsset = ornamentUrl ? `url("${ornamentUrl}"), ` : '';
    blocks.push(`
/* 右上角气泡头像框：原先的聚焦光环已移除，聚焦反馈改由这枚气泡承担。
   角标骑在外壳的圆角上、一半探出卡片外 —— 探出量（14px）小于宿主输入区容器的
   px-4，因此不碰任何内容，也就不需要给卡片加内缩留白。 */
[data-slot="chat-input-shell"]::before {
  content: '';
  position: absolute;
  top: -14px;
  right: -14px;
  z-index: 3;
  width: 34px;
  height: 34px;
  padding: 1px;
  border-radius: 9999px;
  pointer-events: none;
  background: conic-gradient(
    from 200deg,
    color-mix(in srgb, var(--lx-accent) 92%, transparent),
    color-mix(in srgb, var(--lx-accent) 22%, transparent),
    color-mix(in srgb, var(--lx-accent-hover) 88%, transparent),
    color-mix(in srgb, var(--lx-accent) 60%, transparent),
    color-mix(in srgb, var(--lx-accent) 92%, transparent)
  );
  -webkit-mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
  mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
  -webkit-mask-composite: xor;
  mask-composite: exclude;
  opacity: 0.55;
  animation: lx-lg-ornament-spin 18s linear infinite;
}

[data-slot="chat-input-shell"]::after {
  content: '';
  position: absolute;
  top: -9px;
  right: -9px;
  z-index: 4;
  width: 24px;
  height: 24px;
  border-radius: 9999px;
  pointer-events: none;
  background-image: ${bubbleAsset}conic-gradient(
    from 155deg,
    color-mix(in srgb, var(--lx-accent) 46%, transparent),
    color-mix(in srgb, var(--lx-accent) 10%, transparent) 48%,
    color-mix(in srgb, var(--lx-accent-hover) 38%, transparent),
    color-mix(in srgb, var(--lx-accent) 46%, transparent)
  );
  background-size: cover;
  background-position: center;
  backdrop-filter: blur(6px) saturate(180%);
  -webkit-backdrop-filter: blur(6px) saturate(180%);
  box-shadow:
    inset 0 1px 1px rgba(255, 255, 255, 0.82),
    inset 0 -3px 6px rgba(2, 6, 23, 0.22),
    0 2px 9px -2px rgba(2, 6, 23, 0.42),
    0 0 12px -3px color-mix(in srgb, var(--lx-accent) 50%, transparent);
  transition: transform 240ms cubic-bezier(0.23, 1, 0.32, 1), filter 240ms ease;
  animation: lx-lg-ornament-float 7s ease-in-out infinite;
}

[data-slot="chat-input-shell"]:focus-within::before {
  opacity: 1;
  animation-duration: 6s;
}

[data-slot="chat-input-shell"]:focus-within::after {
  transform: scale(1.12);
  filter: brightness(1.16) saturate(1.2);
}

@keyframes lx-lg-ornament-spin {
  to { rotate: 360deg; }
}

@keyframes lx-lg-ornament-float {
  0%, 100% { translate: 0 0; }
  50% { translate: 0 -3px; }
}

@media (prefers-reduced-motion: reduce) {
  [data-slot="chat-input-shell"]::before,
  [data-slot="chat-input-shell"]::after { animation: none; }
}
`);
  }

  if (config.glassBubbles) {
    blocks.push(`
[data-slot="user-message-bubble"] {
  background: var(--lx-user-bubble-bg) !important;
  border: 1px solid color-mix(in srgb, var(--lx-accent) 30%, var(--lx-border-default)) !important;
  border-radius: 18px !important;
  backdrop-filter: blur(${blur}) saturate(160%);
  -webkit-backdrop-filter: blur(${blur}) saturate(160%);
  box-shadow: ${specularShadow};
}

[data-slot="process-sub-agent"],
[data-slot="process-tool-detail"],
[data-slot="turn-file-change-card"],
.task-pill,
.task-panel,
[data-testid="pending-chat-queue"],
[data-testid="command-approval-group"],
[data-testid="choice-question-group"],
[data-testid="plan-card"],
[data-testid="approval-card"],
[data-testid="choice-card"] {
  background: var(--lx-surface) !important;
  border: 1px solid var(--lx-border-subtle) !important;
  backdrop-filter: blur(${blur}) saturate(155%);
  -webkit-backdrop-filter: blur(${blur}) saturate(155%);
  box-shadow: ${specularShadow};
}

[data-slot="process-panel"] [data-slot="process-thought"],
[data-slot="process-panel"] [data-slot="process-tool"] {
  background: transparent !important;
  border: 0 !important;
  backdrop-filter: none !important;
  -webkit-backdrop-filter: none !important;
  box-shadow: none !important;
}
`);
  }

  if (config.glassModal) {
    blocks.push(`
[role="dialog"] {
  background: var(--lx-surface-elevated) !important;
  border-color: var(--lx-border-default) !important;
  backdrop-filter: blur(calc(${blur} + 4px)) saturate(170%) !important;
  -webkit-backdrop-filter: blur(calc(${blur} + 4px)) saturate(170%) !important;
  box-shadow: ${specularShadow};
}

.settings-navigation-indicator {
  background: var(--lx-accent-soft) !important;
  border-color: color-mix(in srgb, var(--lx-accent) 34%, var(--lx-border-subtle)) !important;
  backdrop-filter: blur(12px) saturate(150%);
}
`);
  }

  blocks.push(`
/* 浮层压底：玻璃可以透光，但浮层底下的正文必须看不见。
   宿主浮层写的是 bg-lx-surface/95，而 --lx-surface 本身已带 alpha（0.6 上下），
   两份半透明相乘就漏字；这里统一换成与不透明度滑块无关的高不透明度专用令牌。
   新增浮层锚点时把它加进这份清单，不要在组件里各调各的 alpha。 */
[data-slot="chat-input-command-menu"],
[data-slot="chat-input-agent-menu"],
[data-slot="chat-input-effort-menu"],
[data-slot="chat-input-access-menu"],
[data-slot="chat-input-plus-menu"],
[data-slot="chat-input-plus-submenu"],
[data-slot="chat-input-usage-tip"],
[data-slot="project-selector-menu"],
[data-slot="context-menu"],
[data-slot="tree-menu"],
[data-slot="select-menu"],
[data-testid="pending-interaction-dock"],
[data-testid="pending-interaction-dock-content"],
[data-testid="pending-chat-queue"],
[data-testid="command-approval-group"],
[data-testid="choice-question-group"],
[data-testid="plan-card"],
[data-testid="approval-card"],
[data-testid="choice-card"] {
  background: var(--lx-lg-overlay-surface) !important;
  backdrop-filter: blur(28px) saturate(150%) !important;
  -webkit-backdrop-filter: blur(28px) saturate(150%) !important;
}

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
  background: linear-gradient(
    118deg,
    transparent 12%,
    var(--lx-lg-orb-a) 38%,
    var(--lx-lg-orb-b) 64%,
    transparent 88%
  );
  filter: blur(66px);
  opacity: 0.85;
  transform: rotate(-6deg);
}

.lx-lg-aurora-orb {
  position: absolute;
  border-radius: 9999px;
  filter: blur(74px);
}

.lx-lg-aurora-orb-1 {
  width: 50vw;
  height: 44vh;
  top: -10vh;
  left: -6vw;
  background: radial-gradient(circle, var(--lx-lg-orb-a) 0%, transparent 70%);
  animation: lx-lg-drift 16s ease-in-out infinite alternate;
}

.lx-lg-aurora-orb-2 {
  width: 42vw;
  height: 38vh;
  top: 10vh;
  right: 4vw;
  background: radial-gradient(circle, var(--lx-lg-orb-b) 0%, transparent 70%);
  animation: lx-lg-drift 20s ease-in-out infinite alternate-reverse;
}

.lx-lg-aurora-orb-3 {
  width: 38vw;
  height: 32vh;
  bottom: -8vh;
  left: 28vw;
  background: radial-gradient(circle, var(--lx-lg-orb-c) 0%, transparent 72%);
}

@keyframes lx-lg-drift {
  0% { transform: translate3d(0, 0, 0) scale(1); }
  100% { transform: translate3d(26px, 16px, 0) scale(1.06); }
}

@media (prefers-reduced-motion: reduce) {
  .lx-lg-aurora-orb-1,
  .lx-lg-aurora-orb-2 { animation: none; }
}

.lx-lg-badge-wrap { position: relative; display: inline-flex; align-items: center; }
.lx-lg-badge-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 24px;
  padding: 0 9px;
  border-radius: 9999px;
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface);
  color: var(--lx-text-primary);
  font-size: 11px;
  font-weight: 500;
  backdrop-filter: blur(12px) saturate(150%);
}
.lx-lg-badge-pill--empty { color: var(--lx-text-faint); border-color: var(--lx-border-faint); }
.lx-lg-badge-tip {
  pointer-events: none;
  position: absolute;
  bottom: 100%;
  left: 50%;
  transform: translateX(-50%);
  margin-bottom: 8px;
  padding: 5px 10px;
  border-radius: 10px;
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-elevated);
  color: var(--lx-text-primary);
  font-size: 11px;
  white-space: nowrap;
  box-shadow: var(--lx-shadow-2);
  z-index: 50;
}

.lx-lg-panel { display: flex; flex-direction: column; gap: 18px; }
.lx-lg-preview {
  position: relative;
  overflow: hidden;
  padding: 18px;
  border-radius: 18px;
  border: 1px solid var(--lx-border-default);
  background: radial-gradient(circle at 18% 20%, var(--lx-lg-orb-a), transparent 55%),
    radial-gradient(circle at 82% 80%, var(--lx-lg-orb-b), transparent 55%),
    var(--lx-canvas);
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
  box-shadow: ${specularShadow};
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
`);

  return blocks.join('\n');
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

function buildSettingsPanel(configRef, updateConfig, resetConfig) {
  const { defineComponent, h } = globalThis.LingXi.vue;

  return defineComponent({
    name: 'LiquidGlassSettingsPanel',
    render() {
      const cfg = configRef.value;
      const paletteMeta = PALETTES[cfg.palette] || PALETTES.glacier;

      return h('div', { class: 'lx-lg-panel' }, [
        h('div', { style: 'display:flex;align-items:flex-start;justify-content:space-between;gap:16px;' }, [
          h('div', null, [
            h('h2', { style: 'font-size:16px;font-weight:600;color:var(--lx-text-primary);margin:0;' }, '液态玻璃'),
            h('p', { style: 'font-size:12px;color:var(--lx-text-secondary);margin:4px 0 0;' },
              '由「液态玻璃主题包」插件注入的专属调节页，所有改动实时生效并自动保存。'),
          ]),
          h('button', { type: 'button', class: 'lx-lg-btn', onClick: resetConfig }, '恢复默认'),
        ]),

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
              min: 8,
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
              min: 40,
              max: 92,
              value: cfg.opacity,
              onInput: (e) => updateConfig({ opacity: Number(e.target.value) }),
            }),
          ]),
        ]),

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
      ]);
    },
  });
}

export async function apply(ctx) {
  const { ref, watch } = globalThis.LingXi.vue;
  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const { LiquidAuroraSurface, LiquidContextBadge } = buildVueSlots();

  // 气泡高光层走插件资源：拿不到就退化成纯渐变气泡，不阻断主题包其余部分。
  let ornamentUrl = '';
  try {
    ornamentUrl = await ctx.resolveAsset('assets/bubble.svg');
  } catch {
    ornamentUrl = '';
  }

  let disposeStyle = null;
  let disposeBgSlot = null;
  let disposeInputSlot = null;

  const syncContributions = (next) => {
    disposeStyle?.();
    disposeStyle = ctx.registerStyle('theme', buildLiquidGlassCss(next, ornamentUrl));

    if (next.auroraBg && !disposeBgSlot) {
      disposeBgSlot = ctx.registerSlot('background', { surface: LiquidAuroraSurface }, 50);
    } else if (!next.auroraBg && disposeBgSlot) {
      disposeBgSlot();
      disposeBgSlot = null;
    }

    if (next.glassInput && !disposeInputSlot) {
      disposeInputSlot = ctx.registerSlot('chatInput', { contextUsage: LiquidContextBadge }, 50);
    } else if (!next.glassInput && disposeInputSlot) {
      disposeInputSlot();
      disposeInputSlot = null;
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
  const disposeTab = ctx.registerSettingsTab({
    id: 'appearance',
    title: '液态玻璃',
    iconPath: GLASS_ICON_PATH,
    order: 10,
    component: buildSettingsPanel(config, updateConfig, resetConfig),
  });

  return () => {
    stopWatch();
    disposeTab();
    disposeInputSlot?.();
    disposeBgSlot?.();
    disposeStyle?.();
  };
}
