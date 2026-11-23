/**
 * Claude Code 主题包（构建版）。
 *
 * <p>三条硬约束：产物必须是单文件 ESM、只能从 `globalThis.LingXi.vue` 取 Vue、样式走
 * `manifest.frontend.styles`（宿主注入与回收，插件不再自己 append `<style>`）。</p>
 *
 * <p>样式拆成四个 CSS Modules：结构静态化，配置驱动的值（圆角、等宽字体、点阵/暖光配色）
 * 折成 `--cc-*` 变量挂在组件根元素上。前缀刻意不用 `--lx-`：那是宿主令牌命名空间，
 * 插件 CSS 只许消费不许声明（门禁 C-4）。</p>
 */
import badgeStyles from './badge.module.css';
import panelStyles from './panel.module.css';
import shellStyles from './shell.module.css';
import surfaceStyles from './surface.module.css';

type Dict = Record<string, string>;

interface PaletteState {
  readonly canvas: string;
  readonly canvasSubtle: string;
  readonly surface: string;
  readonly surfaceElevated: string;
  readonly surfaceSunken: string;
  readonly sidebar: string;
  readonly userBubbleBg: string;
  readonly userBubbleInk: string;
  readonly accent: string;
  readonly hover: string;
  readonly pressed: string;
  readonly soft: string;
  readonly spark: string;
  readonly gridDot: string;
  readonly glow: string;
}

interface Palette {
  readonly label: string;
  readonly swatch: string;
  readonly dark: PaletteState;
  readonly light: PaletteState;
}

interface ThemeValue {
  readonly dark: string;
  readonly light: string;
}

type ThemeTokens = Record<string, ThemeValue>;

const PALETTES: Record<string, Palette> = {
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

interface ClaudeConfig {
  palette: string;
  radiusPx: number;
  leftIndicator: boolean;
  pureStrokeInput: boolean;
  monoAccents: boolean;
  terminalCards: boolean;
  terminalGrid: boolean;
}

const DEFAULT_CONFIG: Readonly<ClaudeConfig> = Object.freeze({
  palette: 'claude',
  radiusPx: 10,
  leftIndicator: true,
  pureStrokeInput: true,
  monoAccents: true,
  terminalCards: true,
  terminalGrid: true,
});

type ToggleKey = 'leftIndicator' | 'pureStrokeInput' | 'monoAccents' | 'terminalCards' | 'terminalGrid';

interface ToggleItem {
  readonly key: ToggleKey;
  readonly label: string;
  readonly desc: string;
}

const TOGGLE_ITEMS: readonly ToggleItem[] = [
  {key: 'leftIndicator', label: '选中项左侧竖条标记', desc: '为当前选中的工作区与会话高亮 3px 主题色竖条'},
  {key: 'pureStrokeInput', label: '输入舱纯描边轮廓', desc: '去除重阴影，改用利落的 1px 终端描边与聚焦边框'},
  {key: 'monoAccents', label: '等宽字体点缀与状态徽标', desc: '为工具调用、代码块与上下文用量启用等宽终端风格'},
  {key: 'terminalCards', label: '终端风格消息与过程卡片', desc: '用户气泡与过程面板采用暖炭/纸张扁平描边质感'},
  {key: 'terminalGrid', label: '极简点阵终端背景', desc: '在画布底层铺设低对比度点阵与顶部微弱暖光'},
];

const TERMINAL_ICON_PATH =
  'M4 6a2 2 0 012-2h12a2 2 0 012 2v12a2 2 0 01-2 2H6a2 2 0 01-2-2V6zm3.5 3.2L10.3 12l-2.8 2.8 1.1 1.1L12.5 12 8.6 8.1 7.5 9.2zm5 5.8h4v-1.5h-4V15z';

/** 等宽字体栈走 `--cc-mono`，模态 CSS 里统一 `font-family: var(--cc-mono)`。 */
const MONO_FONT =
  "'JetBrains Mono', 'Fira Code', 'Cascadia Code', 'SF Mono', ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace";

function clampNumber(value: unknown, min: number, max: number, fallback: number): number {
  const num = Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.min(max, Math.max(min, Math.round(num)));
}

function normalizeConfig(raw: unknown): ClaudeConfig {
  const src = raw && typeof raw === 'object' ? (raw as Partial<ClaudeConfig>) : {};
  const palette = typeof src.palette === 'string' && Object.hasOwn(PALETTES, src.palette)
    ? src.palette
    : DEFAULT_CONFIG.palette;
  const pick = (key: ToggleKey): boolean =>
    typeof src[key] === 'boolean' ? (src[key] as boolean) : DEFAULT_CONFIG[key];
  return {
    palette,
    radiusPx: clampNumber(src.radiusPx, 4, 16, DEFAULT_CONFIG.radiusPx),
    leftIndicator: pick('leftIndicator'),
    pureStrokeInput: pick('pureStrokeInput'),
    monoAccents: pick('monoAccents'),
    terminalCards: pick('terminalCards'),
    terminalGrid: pick('terminalGrid'),
  };
}

function buildTokenOverrides(config: ClaudeConfig): ThemeTokens {
  const theme = PALETTES[config.palette] || PALETTES.claude;
  const radius = `${config.radiusPx}px`;

  const overrides: ThemeTokens = {
    canvas: {dark: theme.dark.canvas, light: theme.light.canvas},
    'canvas-subtle': {dark: theme.dark.canvasSubtle, light: theme.light.canvasSubtle},
    'canvas-glow-from': {dark: theme.dark.glow, light: theme.light.glow},
    'canvas-glow-via': {dark: 'transparent', light: 'transparent'},
    'canvas-scrim': {dark: 'rgba(18, 16, 14, 0.72)', light: 'rgba(250, 249, 245, 0.65)'},
    surface: {dark: theme.dark.surface, light: theme.light.surface},
    'surface-elevated': {dark: theme.dark.surfaceElevated, light: theme.light.surfaceElevated},
    'surface-sunken': {dark: theme.dark.surfaceSunken, light: theme.light.surfaceSunken},
    'surface-hover': {dark: 'rgba(245, 239, 232, 0.055)', light: 'rgba(26, 24, 21, 0.045)'},
    'surface-active': {dark: 'rgba(245, 239, 232, 0.10)', light: 'rgba(26, 24, 21, 0.08)'},
    'surface-selected': {
      dark: `color-mix(in srgb, ${theme.dark.accent} 10%, ${theme.dark.surface})`,
      light: `color-mix(in srgb, ${theme.light.accent} 8%, ${theme.light.canvasSubtle})`,
    },
    'surface-sidebar': {dark: theme.dark.sidebar, light: theme.light.sidebar},
    'user-bubble-bg': {dark: theme.dark.userBubbleBg, light: theme.light.userBubbleBg},
    'user-bubble-ink': {dark: theme.dark.userBubbleInk, light: theme.light.userBubbleInk},

    'text-primary': {dark: '#f5efe8', light: '#1a1815'},
    'text-primary-soft': {dark: '#eae2d8', light: '#2b2722'},
    'text-secondary': {dark: '#d9d0c7', light: '#3d3832'},
    'text-tertiary': {dark: '#b8ada2', light: '#5c554c'},
    'text-muted': {dark: '#8e8378', light: '#7d756b'},
    'text-faint': {dark: '#695f56', light: '#a39a8e'},
    'text-inverse': {dark: '#161412', light: '#faf9f5'},
    'text-on-accent': {dark: '#ffffff', light: '#ffffff'},

    'border-subtle': {dark: 'rgba(245, 239, 232, 0.09)', light: 'rgba(26, 24, 21, 0.09)'},
    'border-default': {dark: 'rgba(245, 239, 232, 0.16)', light: 'rgba(26, 24, 21, 0.15)'},
    'border-strong': {dark: 'rgba(245, 239, 232, 0.28)', light: 'rgba(26, 24, 21, 0.26)'},
    'border-focus': {dark: theme.dark.accent, light: theme.light.accent},
    'border-faint': {dark: 'rgba(245, 239, 232, 0.08)', light: 'rgba(26, 24, 21, 0.06)'},

    accent: {dark: theme.dark.accent, light: theme.light.accent},
    'accent-hover': {dark: theme.dark.hover, light: theme.light.hover},
    'accent-pressed': {dark: theme.dark.pressed, light: theme.light.pressed},
    'accent-soft': {dark: theme.dark.soft, light: theme.light.soft},
    'accent-spark': {dark: theme.dark.spark, light: theme.light.spark},

    info: {dark: '#7aa2f7', light: '#3b5bdb'},
    'info-soft': {dark: 'rgba(122, 162, 247, 0.14)', light: 'rgba(59, 91, 219, 0.10)'},
    success: {dark: '#6bbf8a', light: '#2f855a'},
    'success-soft': {dark: 'rgba(107, 191, 138, 0.14)', light: 'rgba(47, 133, 90, 0.10)'},
    warning: {dark: '#e09f3e', light: '#b7791f'},
    'warning-soft': {dark: 'rgba(224, 159, 62, 0.14)', light: 'rgba(183, 121, 31, 0.10)'},
    danger: {dark: '#e57373', light: '#c53030'},
    'danger-soft': {dark: 'rgba(229, 115, 115, 0.14)', light: 'rgba(197, 48, 48, 0.09)'},
    'danger-border': {dark: 'rgba(229, 115, 115, 0.36)', light: 'rgba(197, 48, 48, 0.28)'},

    'code-bg': {dark: theme.dark.surfaceSunken, light: '#f0eee6'},
    'code-text': {dark: '#ede5dc', light: '#2b2722'},
    'inline-code-bg': {dark: 'rgba(245, 239, 232, 0.085)', light: 'rgba(26, 24, 21, 0.06)'},
    'diff-add-bg': {dark: 'rgba(107, 191, 138, 0.18)', light: 'rgba(47, 133, 90, 0.16)'},
    'diff-del-bg': {dark: 'rgba(229, 115, 115, 0.18)', light: 'rgba(197, 48, 48, 0.14)'},

    'heat-empty': {dark: 'rgba(245, 239, 232, 0.06)', light: '#eae7dd'},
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
    'heat-max': {dark: theme.dark.spark, light: theme.light.accent},
    'heat-border': {dark: 'rgba(245, 239, 232, 0.08)', light: 'rgba(26, 24, 21, 0.07)'},
  };

  if (config.pureStrokeInput) {
    overrides['material-shell-radius'] = {dark: radius, light: radius};
    overrides['material-shell-elevation'] = {
      dark: '0 0 0 1px rgba(245, 239, 232, 0.16)',
      light: '0 0 0 1px rgba(26, 24, 21, 0.15)',
    };
  }

  if (config.terminalCards) {
    overrides['material-panel-elevation'] = {dark: 'none', light: 'none'};
  }

  return overrides;
}

/**
 * 自有组件的动态变量。
 *
 * <p>圆角与字体栈进不了 CSS Modules，折成 `--cc-*` 变量挂根元素；点阵与暖光配色随
 * 「调色板 × 明暗态」变化，所以这里要 `isDark`：老版本写死暗色那一套，在亮色画布上
 * 等于没有点阵。</p>
 */
function buildStyleVars(config: ClaudeConfig, isDark: boolean): Dict {
  const theme = PALETTES[config.palette] || PALETTES.claude;
  const tone = isDark ? theme.dark : theme.light;
  return {
    '--cc-radius': `${config.radiusPx}px`,
    '--cc-radius-sm': `${Math.max(4, config.radiusPx - 2)}px`,
    '--cc-mono': MONO_FONT,
    '--cc-glow': tone.glow,
    '--cc-grid-dot': tone.gridDot,
  };
}

interface HostVue {
  defineComponent(options: Record<string, unknown>): unknown;
  h(tag: unknown, props?: Record<string, unknown> | null, children?: unknown): unknown;
  ref<T>(value: T): {value: T};
  computed<T>(getter: () => T): {readonly value: T};
  watch(source: unknown, handler: (value: never) => void, options?: Record<string, unknown>): () => void;
}

interface HostSnapshot {
  readonly scheme: string;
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
  readonly theme: {
    getSnapshot(): HostSnapshot;
    overrideTokens(tokens: ThemeTokens, layerKey?: string): () => void;
    subscribe(listener: (snapshot: HostSnapshot) => void): () => void;
  };
  readonly slots: {
    contribute(name: string, item: SlotContribution): () => void;
  };
}

function resolveHostVue(): HostVue {
  const host = (globalThis as unknown as {LingXi?: {vue?: HostVue}}).LingXi;
  if (!host?.vue) throw new Error('Claude Code 主题包: 宿主没有暴露 globalThis.LingXi.vue');
  return host.vue;
}

function buildVueSlots(varsRef: {readonly value: Dict}) {
  const {defineComponent, h, computed} = resolveHostVue();

  /** 极简点阵终端背景表面：点阵与暖光配色走 `--cc-grid-dot` / `--cc-glow`。 */
  const ClaudeTerminalSurface = defineComponent({
    name: 'ClaudeTerminalSurface',
    render() {
      return h('div', {class: surfaceStyles.terminalBg, style: varsRef.value, 'aria-hidden': 'true'});
    },
  });

  /** 输入栏等宽终端上下文用量徽标。 */
  const ClaudeContextBadge = defineComponent({
    name: 'ClaudeContextBadge',
    props: {
      isDark: Boolean,
      contextUsageText: {type: String, default: ''},
      contextUsageTip: {type: String, default: ''},
      hasUsage: Boolean,
      contextRingDash: {type: String, default: '0 38'},
      tooltipVisible: Boolean,
    },
    setup(props: Record<string, unknown>) {
      const shortLabel = computed(() => {
        const usage = String(props.contextUsageText ?? '');
        if (!props.hasUsage || !usage) return 'ctx: --';
        const match = usage.match(/^(\d+(?:\.\d+)?%)/);
        return match ? `ctx: ${match[1]}` : 'ctx: --';
      });
      return () => h('div', {class: badgeStyles.wrap, style: varsRef.value}, [
        h('span', {class: props.hasUsage ? badgeStyles.pill : [badgeStyles.pill, badgeStyles.pillEmpty]}, [
          h('span', {class: badgeStyles.dot, 'aria-hidden': 'true'}),
          h('span', null, shortLabel.value),
        ]),
        props.tooltipVisible
          ? h('div', {role: 'tooltip', class: badgeStyles.tip}, String(props.contextUsageTip ?? ''))
          : null,
      ]);
    },
  });

  /** 输入舱纯描边外壳：包住宿主默认输入区，不改其结构。 */
  const ClaudeInputShell = defineComponent({
    name: 'ClaudeInputShell',
    setup(_: unknown, {slots}: {slots: {default?: () => unknown}}) {
      return () => h('div', {class: shellStyles.inputShell, style: varsRef.value}, slots.default?.());
    },
  });

  return {ClaudeTerminalSurface, ClaudeContextBadge, ClaudeInputShell};
}

function buildSettingsPanel(
  configRef: {readonly value: ClaudeConfig},
  varsRef: {readonly value: Dict},
  updateConfig: (patch: Partial<ClaudeConfig>) => void,
  resetConfig: () => void,
) {
  const {defineComponent, h} = resolveHostVue();

  return defineComponent({
    name: 'ClaudeCodeSettingsPanel',
    render() {
      const cfg = configRef.value;
      const paletteMeta = PALETTES[cfg.palette] || PALETTES.claude;

      return h('div', {class: panelStyles.panel, style: varsRef.value}, [
        h('div', {class: panelStyles.header}, [
          h('div', null, [
            h('h2', {class: panelStyles.title}, 'Claude Code'),
            h('p', {class: panelStyles.subtitle},
              '暖炭黑终端与米白纸张双态配色、珊瑚橙强调与等宽点缀，所有改动实时生效并自动保存。'),
          ]),
          h('button', {type: 'button', class: panelStyles.btn, onClick: resetConfig}, '恢复默认'),
        ]),

        h('div', {class: panelStyles.preview}, [
          h('div', {class: panelStyles.previewCard}, [
            h('div', null, [
              h('div', {class: panelStyles.previewPrompt}, [
                h('span', {class: panelStyles.caret}, '>'),
                `claude --theme ${paletteMeta.label}`,
              ]),
              h('div', {class: panelStyles.metaLine},
                `radius: ${cfg.radiusPx}px · indicator: ${cfg.leftIndicator ? 'on' : 'off'} · stroke: ${cfg.pureStrokeInput ? 'on' : 'off'}`),
            ]),
            h('span', {class: panelStyles.activeBadge}, 'ACTIVE'),
          ]),
        ]),

        h('div', {class: panelStyles.card}, [
          h('div', {class: panelStyles.cardTitle}, '终端强调色'),
          h('div', {class: panelStyles.swatches}, Object.entries(PALETTES).map(([key, item]) =>
            h('button', {
              key,
              type: 'button',
              class: cfg.palette === key ? [panelStyles.swatch, panelStyles.swatchActive] : panelStyles.swatch,
              'data-cc-palette': key,
              onClick: () => updateConfig({palette: key}),
            }, [
              h('span', {class: panelStyles.swatchDot, style: `background:${item.swatch};`}),
              h('span', null, item.label),
            ]),
          )),
        ]),

        h('div', {class: panelStyles.card}, [
          h('div', {class: panelStyles.sliderRow}, [
            h('div', {class: panelStyles.sliderHead}, [
              h('span', null, '控件圆角半径'),
              h('span', {class: panelStyles.sliderValue}, `${cfg.radiusPx} px`),
            ]),
            h('input', {
              type: 'range',
              min: 4,
              max: 16,
              value: cfg.radiusPx,
              onInput: (event: {target: {value: string}}) => updateConfig({radiusPx: Number(event.target.value)}),
            }),
          ]),
        ]),

        h('div', {class: panelStyles.card}, TOGGLE_ITEMS.map(item => {
          const enabled = Boolean(cfg[item.key]);
          return h('div', {key: item.key, class: panelStyles.toggleRow}, [
            h('div', null, [
              h('div', {class: panelStyles.toggleTitle}, item.label),
              h('div', {class: panelStyles.toggleDesc}, item.desc),
            ]),
            h('button', {
              type: 'button',
              role: 'switch',
              'aria-checked': enabled,
              'data-cc-toggle': item.key,
              class: enabled ? [panelStyles.switch, panelStyles.switchOn] : panelStyles.switch,
              onClick: () => updateConfig({[item.key]: !enabled} as Partial<ClaudeConfig>),
            }, [h('span', {class: panelStyles.knob})]),
          ]);
        })),
      ]);
    },
  });
}

export function apply(ctx: PluginContext): () => void {
  const {ref, computed, watch} = resolveHostVue();

  const config = ref(normalizeConfig(ctx.storage.get('config', DEFAULT_CONFIG)));
  const isDarkRef = ref(ctx.theme.getSnapshot().scheme !== 'light');
  const varsRef = computed(() => buildStyleVars(config.value, isDarkRef.value));

  const {ClaudeTerminalSurface, ClaudeContextBadge, ClaudeInputShell} = buildVueSlots(varsRef);

  let disposeTokens: (() => void) | null = null;
  let disposeBgSlot: (() => void) | null = null;
  let disposeInputSlot: (() => void) | null = null;
  let disposeShellSlot: (() => void) | null = null;

  const syncContributions = (next: ClaudeConfig) => {
    disposeTokens?.();
    disposeTokens = ctx.theme.overrideTokens(buildTokenOverrides(next), 'palette');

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

  const updateConfig = (patch: Partial<ClaudeConfig>) => {
    const next = normalizeConfig({...config.value, ...patch});
    config.value = next;
    ctx.storage.set('config', next);
  };

  const resetConfig = () => {
    config.value = {...DEFAULT_CONFIG};
    ctx.storage.set('config', config.value);
  };

  const stopWatch = watch(config, syncContributions, {immediate: true, flush: 'sync'});
  const stopTheme = ctx.theme.subscribe((snapshot) => {
    isDarkRef.value = snapshot.scheme !== 'light';
  });
  const disposeTab = ctx.slots.contribute('settings.section', {
    key: 'appearance',
    label: 'Claude Code',
    iconPath: TERMINAL_ICON_PATH,
    order: 10,
    component: buildSettingsPanel(config, varsRef, updateConfig, resetConfig),
  });

  return () => {
    stopTheme();
    stopWatch();
    disposeTab();
    disposeShellSlot?.();
    disposeInputSlot?.();
    disposeBgSlot?.();
    disposeTokens?.();
  };
}

export default apply;
