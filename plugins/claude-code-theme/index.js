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

function buildTokenOverrides(config) {
  const theme = PALETTES[config.palette] || PALETTES.claude;
  const radius = `${config.radiusPx}px`;

  const overrides = {
    'canvas': { dark: theme.dark.canvas, light: theme.light.canvas },
    'canvas-subtle': { dark: theme.dark.canvasSubtle, light: theme.light.canvasSubtle },
    'canvas-glow-from': { dark: theme.dark.glow, light: theme.light.glow },
    'canvas-glow-via': { dark: 'transparent', light: 'transparent' },
    'canvas-scrim': { dark: 'rgba(18, 16, 14, 0.72)', light: 'rgba(250, 249, 245, 0.65)' },
    'surface': { dark: theme.dark.surface, light: theme.light.surface },
    'surface-elevated': { dark: theme.dark.surfaceElevated, light: theme.light.surfaceElevated },
    'surface-sunken': { dark: theme.dark.surfaceSunken, light: theme.light.surfaceSunken },
    'surface-hover': { dark: 'rgba(245, 239, 232, 0.055)', light: 'rgba(26, 24, 21, 0.045)' },
    'surface-active': { dark: 'rgba(245, 239, 232, 0.10)', light: 'rgba(26, 24, 21, 0.08)' },
    'surface-selected': {
      dark: `color-mix(in srgb, ${theme.dark.accent} 10%, ${theme.dark.surface})`,
      light: `color-mix(in srgb, ${theme.light.accent} 8%, ${theme.light.canvasSubtle})`,
    },
    'surface-sidebar': { dark: theme.dark.sidebar, light: theme.light.sidebar },
    'user-bubble-bg': { dark: theme.dark.userBubbleBg, light: theme.light.userBubbleBg },
    'user-bubble-ink': { dark: theme.dark.userBubbleInk, light: theme.light.userBubbleInk },

    'text-primary': { dark: '#f5efe8', light: '#1a1815' },
    'text-primary-soft': { dark: '#eae2d8', light: '#2b2722' },
    'text-secondary': { dark: '#d9d0c7', light: '#3d3832' },
    'text-tertiary': { dark: '#b8ada2', light: '#5c554c' },
    'text-muted': { dark: '#8e8378', light: '#7d756b' },
    'text-faint': { dark: '#695f56', light: '#a39a8e' },
    'text-inverse': { dark: '#161412', light: '#faf9f5' },
    'text-on-accent': { dark: '#ffffff', light: '#ffffff' },

    'border-subtle': { dark: 'rgba(245, 239, 232, 0.09)', light: 'rgba(26, 24, 21, 0.09)' },
    'border-default': { dark: 'rgba(245, 239, 232, 0.16)', light: 'rgba(26, 24, 21, 0.15)' },
    'border-strong': { dark: 'rgba(245, 239, 232, 0.28)', light: 'rgba(26, 24, 21, 0.26)' },
    'border-focus': { dark: theme.dark.accent, light: theme.light.accent },
    'border-faint': { dark: 'rgba(245, 239, 232, 0.08)', light: 'rgba(26, 24, 21, 0.06)' },

    'accent': { dark: theme.dark.accent, light: theme.light.accent },
    'accent-hover': { dark: theme.dark.hover, light: theme.light.hover },
    'accent-pressed': { dark: theme.dark.pressed, light: theme.light.pressed },
    'accent-soft': { dark: theme.dark.soft, light: theme.light.soft },
    'accent-spark': { dark: theme.dark.spark, light: theme.light.spark },

    'info': { dark: '#7aa2f7', light: '#3b5bdb' },
    'info-soft': { dark: 'rgba(122, 162, 247, 0.14)', light: 'rgba(59, 91, 219, 0.10)' },
    'success': { dark: '#6bbf8a', light: '#2f855a' },
    'success-soft': { dark: 'rgba(107, 191, 138, 0.14)', light: 'rgba(47, 133, 90, 0.10)' },
    'warning': { dark: '#e09f3e', light: '#b7791f' },
    'warning-soft': { dark: 'rgba(224, 159, 62, 0.14)', light: 'rgba(183, 121, 31, 0.10)' },
    'danger': { dark: '#e57373', light: '#c53030' },
    'danger-soft': { dark: 'rgba(229, 115, 115, 0.14)', light: 'rgba(197, 48, 48, 0.09)' },
    'danger-border': { dark: 'rgba(229, 115, 115, 0.36)', light: 'rgba(197, 48, 48, 0.28)' },

    'code-bg': { dark: theme.dark.surfaceSunken, light: '#f0eee6' },
    'code-text': { dark: '#ede5dc', light: '#2b2722' },
    'inline-code-bg': { dark: 'rgba(245, 239, 232, 0.085)', light: 'rgba(26, 24, 21, 0.06)' },
    'diff-add-bg': { dark: 'rgba(107, 191, 138, 0.18)', light: 'rgba(47, 133, 90, 0.16)' },
    'diff-del-bg': { dark: 'rgba(229, 115, 115, 0.18)', light: 'rgba(197, 48, 48, 0.14)' },

    'heat-empty': { dark: 'rgba(245, 239, 232, 0.06)', light: '#eae7dd' },
    'heat-low': {
      dark: `color-mix(in srgb, ${theme.dark.accent} 30%, ${theme.dark.surfaceSunken})`,
      light: `color-mix(in srgb, ${theme.light.accent} 25%, #faf9f5)`,
    },
    'heat-mid': {
      dark: `color-mix(in srgb, ${theme.dark.accent} 55%, ${theme.dark.surfaceSunken})`,
      light: `color-mix(in srgb, ${theme.light.accent} 50%, #faf9f5)`,
    },
    'heat-high': {
      dark: `color-mix(in srgb, ${theme.dark.accent} 80%, ${theme.dark.surfaceSunken})`,
      light: `color-mix(in srgb, ${theme.light.accent} 76%, #faf9f5)`,
    },
    'heat-max': { dark: theme.dark.spark, light: theme.light.accent },
    'heat-border': { dark: 'rgba(245, 239, 232, 0.08)', light: 'rgba(26, 24, 21, 0.07)' },
  };

  if (config.pureStrokeInput) {
    overrides['material-shell-radius'] = { dark: radius, light: radius };
    overrides['material-shell-elevation'] = {
      dark: '0 0 0 1px rgba(245, 239, 232, 0.16)',
      light: '0 0 0 1px rgba(26, 24, 21, 0.15)',
    };
  }

  if (config.terminalCards) {
    overrides['material-panel-elevation'] = { dark: 'none', light: 'none' };
  }

  return overrides;
}

/** 仅用于本插件自有 `.lx-cc-*` 组件的局部样式，零 `--lx-*` 声明、零 `!important`、零 `[data-slot]`。 */
function buildOwnComponentCss(config) {
  const theme = PALETTES[config.palette] || PALETTES.claude;
  const radius = `${config.radiusPx}px`;
  const smallRadius = `${Math.max(4, config.radiusPx - 2)}px`;
  return `
.lx-cc-terminal-bg {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  background-image:
    radial-gradient(ellipse 68% 42% at 50% 0%, ${theme.dark.glow}, transparent 72%),
    radial-gradient(${theme.dark.gridDot} 1px, transparent 1px);
  background-size: 100% 100%, 20px 20px;
}
.lx-cc-input-shell {
  width: 100%;
  background: var(--lx-surface);
  border-radius: ${radius};
  border: 1px solid var(--lx-border-default);
  box-shadow: var(--lx-material-shell-elevation);
  transition: border-color 160ms ease, box-shadow 160ms ease;
}
.lx-cc-input-shell:focus-within {
  border-color: var(--lx-accent);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lx-accent) 18%, transparent);
}
.lx-cc-badge-wrap { position: relative; display: inline-flex; align-items: center; }
.lx-cc-badge-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 22px;
  padding: 0 8px;
  border-radius: ${smallRadius};
  border: 1px solid var(--lx-border-default);
  background: var(--lx-surface-sunken);
  color: var(--lx-text-secondary);
  font-family: ${MONO_FONT};
  font-size: 11px;
  font-weight: 500;
  letter-spacing: -0.01em;
}
.lx-cc-badge-pill--empty { color: var(--lx-text-faint); border-color: var(--lx-border-subtle); }
.lx-cc-badge-dot { width: 6px; height: 6px; border-radius: 9999px; background: var(--lx-accent); flex-shrink: 0; }
.lx-cc-badge-pill--empty .lx-cc-badge-dot { background: var(--lx-text-faint); }
.lx-cc-badge-tip {
  pointer-events: none;
  position: absolute;
  bottom: 100%;
  left: 50%;
  transform: translateX(-50%);
  margin-bottom: 8px;
  padding: 5px 10px;
  border-radius: ${smallRadius};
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
  border-radius: ${radius};
  border: 1px solid var(--lx-border-default);
  background-color: var(--lx-canvas);
  background-image: radial-gradient(${theme.dark.gridDot} 1px, transparent 1px);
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
`;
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

function mountOwnStyles(cssText) {
  if (typeof document === 'undefined' || !document.head) return () => {};
  const attr = 'data-lx-plugin-own';
  for (const node of Array.from(document.head.querySelectorAll('style'))) {
    if (node.getAttribute(attr) === 'claude-code-theme') node.remove();
  }
  const el = document.createElement('style');
  el.setAttribute(attr, 'claude-code-theme');
  el.textContent = cssText;
  document.head.appendChild(el);
  return () => el.remove();
}

export function apply(ctx) {
  const { defineComponent, h, ref, watch } = globalThis.LingXi.vue;
  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const { ClaudeTerminalSurface, ClaudeContextBadge } = buildVueSlots();
  const ClaudeInputShell = defineComponent({
    name: 'ClaudeInputShell',
    setup(_, { slots }) {
      return () => h('div', { class: 'lx-cc-input-shell' }, slots.default?.());
    },
  });

  let disposeTokens = null;
  let disposeOwnCss = null;
  let disposeBgSlot = null;
  let disposeInputSlot = null;
  let disposeShellSlot = null;

  const syncContributions = (next) => {
    disposeTokens?.();
    disposeTokens = ctx.theme.overrideTokens(buildTokenOverrides(next), 'palette');

    disposeOwnCss?.();
    disposeOwnCss = mountOwnStyles(buildOwnComponentCss(next));

    if (next.terminalGrid && !disposeBgSlot) {
      disposeBgSlot = ctx.slots.contribute('app.background.surface', {
        key: 'terminal-surface',
        component: ClaudeTerminalSurface,
      });
    } else if (!next.terminalGrid && disposeBgSlot) {
      disposeBgSlot();
      disposeBgSlot = null;
    }

    if (next.monoAccents && !disposeInputSlot) {
      disposeInputSlot = ctx.slots.contribute('conversation.input.contextUsage', {
        key: 'context-badge',
        component: ClaudeContextBadge,
      });
    } else if (!next.monoAccents && disposeInputSlot) {
      disposeInputSlot();
      disposeInputSlot = null;
    }

    if (next.pureStrokeInput && !disposeShellSlot) {
      disposeShellSlot = ctx.slots.contribute('conversation.input.shell', {
        key: 'input-shell',
        component: ClaudeInputShell,
      });
    } else if (!next.pureStrokeInput && disposeShellSlot) {
      disposeShellSlot();
      disposeShellSlot = null;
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
    label: 'Claude Code',
    iconPath: TERMINAL_ICON_PATH,
    order: 10,
    component: buildSettingsPanel(config, updateConfig, resetConfig),
  });

  return () => {
    stopWatch();
    disposeTab();
    disposeShellSlot?.();
    disposeInputSlot?.();
    disposeBgSlot?.();
    disposeOwnCss?.();
    disposeTokens?.();
  };
}
