const PALETTES = {
  claude: {
    label: '珊瑚橙',
    swatch: '#d97757',
    dark: {
      canvas: '#161412',
      canvasSubtle: '#1c1916',
      surface: '#211d1a',
      surfaceElevated: '#28231f',
      surfaceSunken: '#12100e',
      sidebar: 'rgba(22, 20, 18, 0.92)',
      userBubbleBg: '#2b241f',
      userBubbleInk: '#f4efe9',
      accent: '#d97757',
      hover: '#e88c6d',
      pressed: '#c46243',
      soft: 'rgba(217, 119, 87, 0.16)',
      spark: '#f2a084',
      gridDot: 'rgba(245, 239, 232, 0.045)',
      glow: 'rgba(217, 119, 87, 0.055)',
    },
    light: {
      canvas: '#faf9f5',
      canvasSubtle: '#f3f1ea',
      surface: '#ffffff',
      surfaceElevated: '#ffffff',
      surfaceSunken: '#efede4',
      sidebar: 'rgba(243, 241, 234, 0.94)',
      userBubbleBg: '#f3ece4',
      userBubbleInk: '#1f1c18',
      accent: '#c96442',
      hover: '#d97757',
      pressed: '#a85134',
      soft: 'rgba(201, 100, 66, 0.12)',
      spark: '#c96442',
      gridDot: 'rgba(26, 24, 21, 0.055)',
      glow: 'rgba(201, 100, 66, 0.045)',
    },
  },
  amber: {
    label: '琥珀终端',
    swatch: '#e09f3e',
    dark: {
      canvas: '#15130f',
      canvasSubtle: '#1b1812',
      surface: '#201c15',
      surfaceElevated: '#272219',
      surfaceSunken: '#110f0b',
      sidebar: 'rgba(21, 19, 15, 0.92)',
      userBubbleBg: '#2a2419',
      userBubbleInk: '#f5efe2',
      accent: '#e09f3e',
      hover: '#edb458',
      pressed: '#c28427',
      soft: 'rgba(224, 159, 62, 0.16)',
      spark: '#f5c77e',
      gridDot: 'rgba(245, 239, 226, 0.045)',
      glow: 'rgba(224, 159, 62, 0.05)',
    },
    light: {
      canvas: '#fbf9f3',
      canvasSubtle: '#f4f0e4',
      surface: '#ffffff',
      surfaceElevated: '#ffffff',
      surfaceSunken: '#eee9d8',
      sidebar: 'rgba(244, 240, 228, 0.94)',
      userBubbleBg: '#f4eedc',
      userBubbleInk: '#1f1b14',
      accent: '#b7791f',
      hover: '#d69e2e',
      pressed: '#975a16',
      soft: 'rgba(183, 121, 31, 0.12)',
      spark: '#b7791f',
      gridDot: 'rgba(31, 27, 20, 0.055)',
      glow: 'rgba(183, 121, 31, 0.04)',
    },
  },
  sage: {
    label: '鼠尾草绿',
    swatch: '#6bbf8a',
    dark: {
      canvas: '#131614',
      canvasSubtle: '#181c19',
      surface: '#1d221f',
      surfaceElevated: '#232925',
      surfaceSunken: '#0f1210',
      sidebar: 'rgba(19, 22, 20, 0.92)',
      userBubbleBg: '#222a24',
      userBubbleInk: '#eef4ef',
      accent: '#6bbf8a',
      hover: '#86d1a2',
      pressed: '#4ea36d',
      soft: 'rgba(107, 191, 138, 0.16)',
      spark: '#9ee0b6',
      gridDot: 'rgba(238, 244, 239, 0.045)',
      glow: 'rgba(107, 191, 138, 0.05)',
    },
    light: {
      canvas: '#f7faf7',
      canvasSubtle: '#eef3ee',
      surface: '#ffffff',
      surfaceElevated: '#ffffff',
      surfaceSunken: '#e6ede6',
      sidebar: 'rgba(238, 243, 238, 0.94)',
      userBubbleBg: '#e8f1ea',
      userBubbleInk: '#172019',
      accent: '#2f855a',
      hover: '#38a169',
      pressed: '#276749',
      soft: 'rgba(47, 133, 90, 0.11)',
      spark: '#2f855a',
      gridDot: 'rgba(23, 32, 25, 0.055)',
      glow: 'rgba(47, 133, 90, 0.04)',
    },
  },
  slate: {
    label: '石板蓝',
    swatch: '#7aa2f7',
    dark: {
      canvas: '#131418',
      canvasSubtle: '#181a20',
      surface: '#1d2027',
      surfaceElevated: '#242830',
      surfaceSunken: '#0f1014',
      sidebar: 'rgba(19, 20, 24, 0.92)',
      userBubbleBg: '#232834',
      userBubbleInk: '#edf0f7',
      accent: '#7aa2f7',
      hover: '#96b7fa',
      pressed: '#5b85e0',
      soft: 'rgba(122, 162, 247, 0.16)',
      spark: '#b4cbff',
      gridDot: 'rgba(237, 240, 247, 0.045)',
      glow: 'rgba(122, 162, 247, 0.05)',
    },
    light: {
      canvas: '#f8f9fc',
      canvasSubtle: '#eff1f7',
      surface: '#ffffff',
      surfaceElevated: '#ffffff',
      surfaceSunken: '#e6e9f2',
      sidebar: 'rgba(239, 241, 247, 0.94)',
      userBubbleBg: '#eaeff8',
      userBubbleInk: '#171b26',
      accent: '#4c6ef5',
      hover: '#5c7cfa',
      pressed: '#3b5bdb',
      soft: 'rgba(76, 110, 245, 0.11)',
      spark: '#4c6ef5',
      gridDot: 'rgba(23, 27, 38, 0.055)',
      glow: 'rgba(76, 110, 245, 0.04)',
    },
  },
};

const DEFAULT_CONFIG = Object.freeze({
  palette: 'claude',
  radiusPx: 10,
  leftIndicator: true,
  pureStrokeInput: true,
  monoAccents: true,
  terminalCards: true,
  terminalGrid: true,
});

const TOGGLE_ITEMS = [
  { key: 'leftIndicator', label: '选中项左侧竖条标记', desc: '为当前选中的工作区与会话高亮 3px 主题色竖条' },
  { key: 'pureStrokeInput', label: '输入舱纯描边轮廓', desc: '去除重阴影，改用利落的 1px 终端描边与聚焦边框' },
  { key: 'monoAccents', label: '等宽字体点缀与状态徽标', desc: '为工具调用、代码块与上下文用量启用等宽终端风格' },
  { key: 'terminalCards', label: '终端风格消息与过程卡片', desc: '用户气泡与过程面板采用暖炭/纸张扁平描边质感' },
  { key: 'terminalGrid', label: '极简点阵终端背景', desc: '在画布底层铺设低对比度点阵与顶部微弱暖光' },
];

const TERMINAL_ICON_PATH =
  'M4 6a2 2 0 012-2h12a2 2 0 012 2v12a2 2 0 01-2 2H6a2 2 0 01-2-2V6zm3.5 3.2L10.3 12l-2.8 2.8 1.1 1.1L12.5 12 8.6 8.1 7.5 9.2zm5 5.8h4v-1.5h-4V15z';

const MONO_FONT =
  "'JetBrains Mono', 'Fira Code', 'Cascadia Code', 'SF Mono', ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace";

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
    radiusPx: clampNumber(src.radiusPx, 4, 16, DEFAULT_CONFIG.radiusPx),
    leftIndicator: typeof src.leftIndicator === 'boolean' ? src.leftIndicator : DEFAULT_CONFIG.leftIndicator,
    pureStrokeInput: typeof src.pureStrokeInput === 'boolean' ? src.pureStrokeInput : DEFAULT_CONFIG.pureStrokeInput,
    monoAccents: typeof src.monoAccents === 'boolean' ? src.monoAccents : DEFAULT_CONFIG.monoAccents,
    terminalCards: typeof src.terminalCards === 'boolean' ? src.terminalCards : DEFAULT_CONFIG.terminalCards,
    terminalGrid: typeof src.terminalGrid === 'boolean' ? src.terminalGrid : DEFAULT_CONFIG.terminalGrid,
  };
}

function buildClaudeCodeCss(config) {
  const theme = PALETTES[config.palette] || PALETTES.claude;
  const radius = `${config.radiusPx}px`;
  const smallRadius = `${Math.max(4, config.radiusPx - 2)}px`;

  const blocks = [
    `
:root {
  --lx-canvas: ${theme.dark.canvas};
  --lx-canvas-subtle: ${theme.dark.canvasSubtle};
  --lx-canvas-glow-from: ${theme.dark.glow};
  --lx-canvas-glow-via: transparent;
  --lx-canvas-scrim: rgba(18, 16, 14, 0.72);
  --lx-surface: ${theme.dark.surface};
  --lx-surface-elevated: ${theme.dark.surfaceElevated};
  --lx-surface-sunken: ${theme.dark.surfaceSunken};
  --lx-surface-hover: rgba(245, 239, 232, 0.055);
  --lx-surface-active: rgba(245, 239, 232, 0.10);
  --lx-surface-selected: color-mix(in srgb, ${theme.dark.accent} 10%, ${theme.dark.surface});
  --lx-surface-sidebar: ${theme.dark.sidebar};
  --lx-user-bubble-bg: ${theme.dark.userBubbleBg};
  --lx-user-bubble-ink: ${theme.dark.userBubbleInk};

  --lx-text-primary: #f5efe8;
  --lx-text-primary-soft: #eae2d8;
  --lx-text-secondary: #d9d0c7;
  --lx-text-tertiary: #b8ada2;
  --lx-text-muted: #8e8378;
  --lx-text-faint: #695f56;
  --lx-text-inverse: #161412;
  --lx-text-on-accent: #ffffff;

  --lx-border-subtle: rgba(245, 239, 232, 0.09);
  --lx-border-default: rgba(245, 239, 232, 0.16);
  --lx-border-strong: rgba(245, 239, 232, 0.28);
  --lx-border-focus: ${theme.dark.accent};
  --lx-border-faint: rgba(245, 239, 232, 0.08);

  --lx-accent: ${theme.dark.accent};
  --lx-accent-hover: ${theme.dark.hover};
  --lx-accent-pressed: ${theme.dark.pressed};
  --lx-accent-soft: ${theme.dark.soft};
  --lx-accent-spark: ${theme.dark.spark};

  --lx-info: #7aa2f7;
  --lx-info-soft: rgba(122, 162, 247, 0.14);
  --lx-success: #6bbf8a;
  --lx-success-soft: rgba(107, 191, 138, 0.14);
  --lx-warning: #e09f3e;
  --lx-warning-soft: rgba(224, 159, 62, 0.14);
  --lx-danger: #e57373;
  --lx-danger-soft: rgba(229, 115, 115, 0.14);
  --lx-danger-border: rgba(229, 115, 115, 0.36);

  --lx-code-bg: ${theme.dark.surfaceSunken};
  --lx-code-text: #ede5dc;
  --lx-inline-code-bg: rgba(245, 239, 232, 0.085);
  --lx-diff-add-bg: rgba(107, 191, 138, 0.18);
  --lx-diff-del-bg: rgba(229, 115, 115, 0.18);

  --lx-heat-empty: rgba(245, 239, 232, 0.06);
  --lx-heat-low: color-mix(in srgb, ${theme.dark.accent} 30%, ${theme.dark.surfaceSunken});
  --lx-heat-mid: color-mix(in srgb, ${theme.dark.accent} 55%, ${theme.dark.surfaceSunken});
  --lx-heat-high: color-mix(in srgb, ${theme.dark.accent} 80%, ${theme.dark.surfaceSunken});
  --lx-heat-max: ${theme.dark.spark};
  --lx-heat-border: rgba(245, 239, 232, 0.08);

  --lx-cc-radius: ${radius};
  --lx-cc-radius-sm: ${smallRadius};
  --lx-cc-grid-dot: ${theme.dark.gridDot};
  --lx-cc-glow: ${theme.dark.glow};
}

html.light,
html[data-theme="light"] {
  --lx-canvas: ${theme.light.canvas};
  --lx-canvas-subtle: ${theme.light.canvasSubtle};
  --lx-canvas-glow-from: ${theme.light.glow};
  --lx-canvas-glow-via: transparent;
  --lx-canvas-scrim: rgba(250, 249, 245, 0.65);
  --lx-surface: ${theme.light.surface};
  --lx-surface-elevated: ${theme.light.surfaceElevated};
  --lx-surface-sunken: ${theme.light.surfaceSunken};
  --lx-surface-hover: rgba(26, 24, 21, 0.045);
  --lx-surface-active: rgba(26, 24, 21, 0.08);
  --lx-surface-selected: color-mix(in srgb, ${theme.light.accent} 8%, ${theme.light.canvasSubtle});
  --lx-surface-sidebar: ${theme.light.sidebar};
  --lx-user-bubble-bg: ${theme.light.userBubbleBg};
  --lx-user-bubble-ink: ${theme.light.userBubbleInk};

  --lx-text-primary: #1a1815;
  --lx-text-primary-soft: #2b2722;
  --lx-text-secondary: #3d3832;
  --lx-text-tertiary: #5c554c;
  --lx-text-muted: #7d756b;
  --lx-text-faint: #a39a8e;
  --lx-text-inverse: #faf9f5;
  --lx-text-on-accent: #ffffff;

  --lx-border-subtle: rgba(26, 24, 21, 0.09);
  --lx-border-default: rgba(26, 24, 21, 0.15);
  --lx-border-strong: rgba(26, 24, 21, 0.26);
  --lx-border-focus: ${theme.light.accent};
  --lx-border-faint: rgba(26, 24, 21, 0.06);

  --lx-accent: ${theme.light.accent};
  --lx-accent-hover: ${theme.light.hover};
  --lx-accent-pressed: ${theme.light.pressed};
  --lx-accent-soft: ${theme.light.soft};
  --lx-accent-spark: ${theme.light.spark};

  --lx-info: #3b5bdb;
  --lx-info-soft: rgba(59, 91, 219, 0.10);
  --lx-success: #2f855a;
  --lx-success-soft: rgba(47, 133, 90, 0.10);
  --lx-warning: #b7791f;
  --lx-warning-soft: rgba(183, 121, 31, 0.10);
  --lx-danger: #c53030;
  --lx-danger-soft: rgba(197, 48, 48, 0.09);
  --lx-danger-border: rgba(197, 48, 48, 0.28);

  --lx-code-bg: #f0eee6;
  --lx-code-text: #2b2722;
  --lx-inline-code-bg: rgba(26, 24, 21, 0.06);
  --lx-diff-add-bg: rgba(47, 133, 90, 0.16);
  --lx-diff-del-bg: rgba(197, 48, 48, 0.14);

  --lx-heat-empty: #eae7dd;
  --lx-heat-low: color-mix(in srgb, ${theme.light.accent} 25%, #faf9f5);
  --lx-heat-mid: color-mix(in srgb, ${theme.light.accent} 50%, #faf9f5);
  --lx-heat-high: color-mix(in srgb, ${theme.light.accent} 76%, #faf9f5);
  --lx-heat-max: ${theme.light.accent};
  --lx-heat-border: rgba(26, 24, 21, 0.07);

  --lx-cc-radius: ${radius};
  --lx-cc-radius-sm: ${smallRadius};
  --lx-cc-grid-dot: ${theme.light.gridDot};
  --lx-cc-glow: ${theme.light.glow};
}

aside[data-slot="sidebar"] {
  background-color: var(--lx-surface-sidebar) !important;
  border-right: 1px solid var(--lx-border-subtle) !important;
}

[data-slot="desktop-titlebar"] {
  background: var(--lx-canvas-subtle) !important;
  border-bottom-color: var(--lx-border-subtle) !important;
}

[data-slot="sidebar-new-session"],
[data-slot="sidebar-filter-input"] {
  border-radius: var(--lx-cc-radius-sm) !important;
  border-color: var(--lx-border-default) !important;
  background: var(--lx-surface) !important;
}

[data-slot="sidebar-new-session"]:hover {
  border-color: var(--lx-accent) !important;
  color: var(--lx-accent) !important;
}
`,
  ];

  if (config.leftIndicator) {
    blocks.push(`
[data-slot="workspace-row"][data-active],
[data-slot="session-row"][data-active] {
  background: var(--lx-surface-selected) !important;
  color: var(--lx-text-primary) !important;
  box-shadow: inset 3px 0 0 var(--lx-accent) !important;
  border-radius: var(--lx-cc-radius-sm) !important;
}

[data-slot="workspace-row"]:not([data-active]):hover,
[data-slot="session-row"]:not([data-active]):hover {
  background: var(--lx-surface-hover) !important;
  border-radius: var(--lx-cc-radius-sm) !important;
}
`);
  }

  if (config.pureStrokeInput) {
    blocks.push(`
:root,
html.light,
html[data-theme="light"] {
  --lx-input-surface: transparent;
}

[data-slot="chat-input-shell"] {
  background: var(--lx-surface) !important;
  border-radius: var(--lx-cc-radius) !important;
  border: 1px solid var(--lx-border-default) !important;
  box-shadow: none !important;
  transition: border-color 160ms ease, box-shadow 160ms ease;
}

[data-slot="chat-input-shell"]:focus-within {
  border-color: var(--lx-accent) !important;
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lx-accent) 18%, transparent) !important;
}

[data-slot="chat-input-card"] {
  --pb-bg: transparent !important;
  --pb-radius: var(--lx-cc-radius) !important;
  background: transparent !important;
  border: 0 !important;
  box-shadow: none !important;
}

[data-slot="project-selector-trigger"] {
  border-radius: var(--lx-cc-radius-sm) !important;
  border: 1px solid var(--lx-border-default) !important;
  background: var(--lx-surface) !important;
  box-shadow: none !important;
}

[data-slot="project-selector-trigger"]:hover {
  border-color: var(--lx-accent) !important;
}

[data-slot="project-selector-menu"] {
  border-radius: var(--lx-cc-radius) !important;
  border: 1px solid var(--lx-border-default) !important;
  background: var(--lx-surface-elevated) !important;
}
`);
  }

  if (config.terminalCards) {
    blocks.push(`
[data-slot="user-message-bubble"] {
  background: var(--lx-user-bubble-bg) !important;
  color: var(--lx-user-bubble-ink) !important;
  border: 1px solid var(--lx-border-default) !important;
  border-radius: var(--lx-cc-radius) !important;
  box-shadow: inset 3px 0 0 var(--lx-accent);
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
  border-radius: var(--lx-cc-radius-sm) !important;
  box-shadow: none !important;
}

[data-slot="process-panel"] [data-slot="process-thought"],
[data-slot="process-panel"] [data-slot="process-tool"] {
  background: transparent !important;
  border: 0 !important;
  box-shadow: none !important;
}
`);
  }

  if (config.monoAccents) {
    blocks.push(`
[data-slot="process-tool"],
[data-slot="sidebar-filter-input"],
.task-pill,
code,
pre,
kbd {
  font-family: ${MONO_FONT};
}
`);
  }

  blocks.push(`
.lx-cc-terminal-bg {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  background-image:
    radial-gradient(ellipse 68% 42% at 50% 0%, var(--lx-cc-glow), transparent 72%),
    radial-gradient(var(--lx-cc-grid-dot) 1px, transparent 1px);
  background-size: 100% 100%, 20px 20px;
}

.lx-cc-badge-wrap { position: relative; display: inline-flex; align-items: center; }
.lx-cc-badge-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 22px;
  padding: 0 8px;
  border-radius: var(--lx-cc-radius-sm);
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-sunken);
  color: var(--lx-text-secondary);
  font-family: ${MONO_FONT};
  font-size: 11px;
  font-weight: 500;
  letter-spacing: -0.01em;
}
.lx-cc-badge-pill--empty { color: var(--lx-text-faint); border-color: var(--lx-border-subtle); }
.lx-cc-badge-dot {
  width: 6px;
  height: 6px;
  border-radius: 9999px;
  background: var(--lx-accent);
  flex-shrink: 0;
}
.lx-cc-badge-pill--empty .lx-cc-badge-dot {
  background: var(--lx-text-faint);
}
.lx-cc-badge-tip {
  pointer-events: none;
  position: absolute;
  bottom: 100%;
  left: 50%;
  transform: translateX(-50%);
  margin-bottom: 8px;
  padding: 5px 10px;
  border-radius: var(--lx-cc-radius-sm);
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-elevated);
  color: var(--lx-text-primary);
  font-family: ${MONO_FONT};
  font-size: 11px;
  white-space: nowrap;
  box-shadow: var(--lx-shadow-2);
  z-index: 50;
}

.lx-cc-panel { display: flex; flex-direction: column; gap: 16px; }
.lx-cc-preview {
  position: relative;
  overflow: hidden;
  padding: 16px;
  border-radius: var(--lx-cc-radius);
  border: 1px solid var(--lx-border-default);
  background-color: var(--lx-canvas);
  background-image: radial-gradient(var(--lx-cc-grid-dot) 1px, transparent 1px);
  background-size: 16px 16px;
}
.lx-cc-preview-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border-radius: var(--lx-cc-radius-sm);
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface);
  box-shadow: inset 3px 0 0 var(--lx-accent);
}
.lx-cc-preview-prompt {
  font-family: ${MONO_FONT};
  font-size: 12px;
  font-weight: 600;
  color: var(--lx-text-primary);
}
.lx-cc-preview-caret {
  color: var(--lx-accent);
  margin-right: 6px;
}
.lx-cc-swatches { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.lx-cc-swatch {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--lx-cc-radius-sm);
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface-sunken);
  color: var(--lx-text-primary);
  font-size: 12px;
  cursor: pointer;
}
.lx-cc-swatch--active {
  border-color: var(--lx-accent);
  background: var(--lx-accent-soft);
  box-shadow: inset 2px 0 0 var(--lx-accent);
  font-weight: 600;
}
.lx-cc-swatch-dot { width: 10px; height: 10px; border-radius: 9999px; flex-shrink: 0; }
.lx-cc-card {
  padding: 14px 16px;
  border-radius: var(--lx-cc-radius);
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.lx-cc-slider-row { display: flex; flex-direction: column; gap: 6px; }
.lx-cc-slider-head { display: flex; justify-content: space-between; font-size: 12px; color: var(--lx-text-primary); }
.lx-cc-toggle-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 0;
}
.lx-cc-switch {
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
.lx-cc-switch--on { border-color: var(--lx-accent); background: var(--lx-accent); justify-content: flex-end; }
.lx-cc-switch-knob { width: 16px; height: 16px; border-radius: 9999px; background: #fff; }
.lx-cc-btn {
  padding: 6px 12px;
  border-radius: var(--lx-cc-radius-sm);
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-elevated);
  color: var(--lx-text-primary);
  font-size: 12px;
  cursor: pointer;
}
.lx-cc-btn:hover { border-color: var(--lx-accent); color: var(--lx-accent); }
`);

  return blocks.join('\n');
}

function buildVueSlots() {
  const { defineComponent, h, computed } = globalThis.LingXi.vue;

  /** 极简点阵终端背景表面：随宿主 --lx-cc-* 令牌自动适配明暗。 */
  const ClaudeTerminalSurface = defineComponent({
    name: 'ClaudeTerminalSurface',
    render() {
      return h('div', { class: 'lx-cc-terminal-bg', 'aria-hidden': 'true' });
    },
  });

  /** 输入栏等宽终端上下文用量徽标。 */
  const ClaudeContextBadge = defineComponent({
    name: 'ClaudeContextBadge',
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
        if (!props.hasUsage || !props.contextUsageText) return 'ctx: --';
        const match = props.contextUsageText.match(/^(\d+(?:\.\d+)?%)/);
        return match ? `ctx: ${match[1]}` : 'ctx: --';
      });
      return () => h('div', { class: 'lx-cc-badge-wrap' }, [
        h('span', { class: ['lx-cc-badge-pill', props.hasUsage ? '' : 'lx-cc-badge-pill--empty'] }, [
          h('span', { class: 'lx-cc-badge-dot', 'aria-hidden': 'true' }),
          h('span', null, shortLabel.value),
        ]),
        props.tooltipVisible
          ? h('div', { role: 'tooltip', class: 'lx-cc-badge-tip' }, props.contextUsageTip)
          : null,
      ]);
    },
  });

  return { ClaudeTerminalSurface, ClaudeContextBadge };
}

function buildSettingsPanel(configRef, updateConfig, resetConfig) {
  const { defineComponent, h } = globalThis.LingXi.vue;

  return defineComponent({
    name: 'ClaudeCodeSettingsPanel',
    render() {
      const cfg = configRef.value;
      const paletteMeta = PALETTES[cfg.palette] || PALETTES.claude;

      return h('div', { class: 'lx-cc-panel' }, [
        h('div', { style: 'display:flex;align-items:flex-start;justify-content:space-between;gap:16px;' }, [
          h('div', null, [
            h('h2', { style: 'font-size:16px;font-weight:600;color:var(--lx-text-primary);margin:0;' }, 'Claude Code'),
            h('p', { style: 'font-size:12px;color:var(--lx-text-secondary);margin:4px 0 0;' },
              '暖炭黑终端与米白纸张双态配色、珊瑚橙强调与等宽点缀，所有改动实时生效并自动保存。'),
          ]),
          h('button', { type: 'button', class: 'lx-cc-btn', onClick: resetConfig }, '恢复默认'),
        ]),

        h('div', { class: 'lx-cc-preview' }, [
          h('div', { class: 'lx-cc-preview-card' }, [
            h('div', null, [
              h('div', { class: 'lx-cc-preview-prompt' }, [
                h('span', { class: 'lx-cc-preview-caret' }, '>'),
                `claude --theme ${paletteMeta.label}`,
              ]),
              h('div', {
                style: `font-family:${MONO_FONT};font-size:11px;color:var(--lx-text-secondary);margin-top:3px;`,
              }, `radius: ${cfg.radiusPx}px · indicator: ${cfg.leftIndicator ? 'on' : 'off'} · stroke: ${cfg.pureStrokeInput ? 'on' : 'off'}`),
            ]),
            h('span', {
              style: `padding:3px 9px;border-radius:${cfg.radiusPx}px;font-family:${MONO_FONT};font-size:11px;background:var(--lx-accent-soft);color:var(--lx-accent);`,
            }, 'ACTIVE'),
          ]),
        ]),

        h('div', { class: 'lx-cc-card' }, [
          h('div', { style: 'font-size:12px;font-weight:600;color:var(--lx-text-secondary);' }, '终端强调色'),
          h('div', { class: 'lx-cc-swatches' }, Object.entries(PALETTES).map(([key, item]) =>
            h('button', {
              key,
              type: 'button',
              class: ['lx-cc-swatch', cfg.palette === key ? 'lx-cc-swatch--active' : ''],
              'data-cc-palette': key,
              onClick: () => updateConfig({ palette: key }),
            }, [
              h('span', { class: 'lx-cc-swatch-dot', style: `background:${item.swatch};` }),
              h('span', null, item.label),
            ]),
          )),
        ]),

        h('div', { class: 'lx-cc-card' }, [
          h('div', { class: 'lx-cc-slider-row' }, [
            h('div', { class: 'lx-cc-slider-head' }, [
              h('span', null, '控件圆角半径'),
              h('span', { style: `font-family:${MONO_FONT};color:var(--lx-text-secondary);` }, `${cfg.radiusPx} px`),
            ]),
            h('input', {
              type: 'range',
              min: 4,
              max: 16,
              value: cfg.radiusPx,
              onInput: (e) => updateConfig({ radiusPx: Number(e.target.value) }),
            }),
          ]),
        ]),

        h('div', { class: 'lx-cc-card' }, TOGGLE_ITEMS.map(item => {
          const enabled = Boolean(cfg[item.key]);
          return h('div', { key: item.key, class: 'lx-cc-toggle-row' }, [
            h('div', null, [
              h('div', { style: 'font-size:12px;font-weight:500;color:var(--lx-text-primary);' }, item.label),
              h('div', { style: 'font-size:11px;color:var(--lx-text-tertiary);' }, item.desc),
            ]),
            h('button', {
              type: 'button',
              role: 'switch',
              'aria-checked': enabled,
              'data-cc-toggle': item.key,
              class: ['lx-cc-switch', enabled ? 'lx-cc-switch--on' : ''],
              onClick: () => updateConfig({ [item.key]: !enabled }),
            }, [h('span', { class: 'lx-cc-switch-knob' })]),
          ]);
        })),
      ]);
    },
  });
}

export function apply(ctx) {
  const { ref, watch } = globalThis.LingXi.vue;
  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const { ClaudeTerminalSurface, ClaudeContextBadge } = buildVueSlots();

  let disposeStyle = null;
  let disposeBgSlot = null;
  let disposeInputSlot = null;

  const syncContributions = (next) => {
    disposeStyle?.();
    disposeStyle = ctx.registerStyle('theme', buildClaudeCodeCss(next));

    if (next.terminalGrid && !disposeBgSlot) {
      disposeBgSlot = ctx.registerSlot('background', { surface: ClaudeTerminalSurface }, 50);
    } else if (!next.terminalGrid && disposeBgSlot) {
      disposeBgSlot();
      disposeBgSlot = null;
    }

    if (next.monoAccents && !disposeInputSlot) {
      disposeInputSlot = ctx.registerSlot('chatInput', { contextUsage: ClaudeContextBadge }, 50);
    } else if (!next.monoAccents && disposeInputSlot) {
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
    title: 'Claude Code',
    iconPath: TERMINAL_ICON_PATH,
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
