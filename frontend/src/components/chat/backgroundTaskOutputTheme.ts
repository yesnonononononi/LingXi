import type {ITerminalOptions, ITheme} from '@xterm/xterm';

/**
 * 后台命令输出终端的对比度下限。
 *
 * <p>调色板只覆盖 16 色；程序输出的 256 色 / 真彩色仍可能撞背景，xterm 会据此拉升可读性。</p>
 */
export const TASK_OUTPUT_MIN_CONTRAST_RATIO = 4.5;

const LIGHT_ANSI_PALETTE: Readonly<Record<string, string>> = {
  black: '#52525b',
  red: '#dc2626',
  green: '#15803d',
  yellow: '#a16207',
  blue: '#1d4ed8',
  magenta: '#9333ea',
  cyan: '#0e7490',
  white: '#3f3f46',
  brightBlack: '#71717a',
  brightRed: '#ef4444',
  brightGreen: '#16a34a',
  brightYellow: '#ca8a04',
  brightBlue: '#2563eb',
  brightMagenta: '#a855f7',
  brightCyan: '#0891b2',
  brightWhite: '#18181b',
};

const DARK_ANSI_PALETTE: Readonly<Record<string, string>> = {
  black: '#27272a',
  red: '#f87171',
  green: '#4ade80',
  yellow: '#facc15',
  blue: '#60a5fa',
  magenta: '#c084fc',
  cyan: '#22d3ee',
  white: '#e4e4e7',
  brightBlack: '#71717a',
  brightRed: '#fca5a5',
  brightGreen: '#86efac',
  brightYellow: '#fde047',
  brightBlue: '#93c5fd',
  brightMagenta: '#d8b4fe',
  brightCyan: '#67e8f9',
  brightWhite: '#f4f4f5',
};

function readFirstToken(styles: Pick<CSSStyleDeclaration, 'getPropertyValue'>, names: readonly string[], fallback: string): string {
  for (const name of names) {
    const value = styles.getPropertyValue(name).trim();
    if (value) return value;
  }
  return fallback;
}

/** 根据宿主文档标记判断当前是否处于亮色主题。 */
export function isLightThemeActive(root: Element = document.documentElement): boolean {
  return root.classList.contains('light') || root.getAttribute('data-theme') === 'light';
}

/**
 * 解析后台命令输出使用的 xterm 主题。
 *
 * <p>背景/前景/选区消费宿主预览面板与全局令牌；ANSI 16 色保留语义色相区分（亮/暗两套可读值），
 * 避免单色化吞掉 Maven / Node / Git 等命令的原生着色。</p>
 */
export function resolveTaskOutputTheme(
  styles: Pick<CSSStyleDeclaration, 'getPropertyValue'> = getComputedStyle(document.documentElement),
  isLight: boolean = isLightThemeActive(),
): ITheme {
  const palette = isLight ? LIGHT_ANSI_PALETTE : DARK_ANSI_PALETTE;
  const background = readFirstToken(styles, ['--file-bg', '--lx-surface'], isLight ? '#ffffff' : '#0b0b0f');
  const foreground = readFirstToken(styles, ['--file-ink-hover', '--lx-text-primary'], isLight ? '#18181b' : '#e4e4e7');
  const selectionBackground = readFirstToken(
    styles,
    ['--lx-accent-soft'],
    isLight ? 'rgba(37, 99, 235, 0.2)' : 'rgba(96, 165, 250, 0.3)',
  );
  return {
    background,
    foreground,
    cursor: 'transparent',
    cursorAccent: 'transparent',
    selectionBackground,
    ...palette,
  };
}

/** 构造只读流式输出用的 xterm 初始化选项。 */
export function resolveTaskOutputOptions(
  styles?: Pick<CSSStyleDeclaration, 'getPropertyValue'>,
  isLight?: boolean,
): ITerminalOptions {
  return {
    disableStdin: true,
    convertEol: true,
    cursorBlink: false,
    cursorInactiveStyle: 'none',
    scrollback: 10_000,
    fontFamily: '"Cascadia Mono", Consolas, "Microsoft YaHei Mono", monospace',
    fontSize: 12,
    lineHeight: 1.5,
    minimumContrastRatio: TASK_OUTPUT_MIN_CONTRAST_RATIO,
    theme: resolveTaskOutputTheme(styles, isLight),
  };
}
