import type {ITheme} from '@xterm/xterm';

/**
 * 终端配色直接吃宿主令牌。
 *
 * <p>插件自己写两套色（明/暗）迟早和主题包对不上，而终端是全屏着色的组件，
 * 一眼就能看出违和。这里在挂载与主题切换时重读令牌：主题包改色，终端跟着变。</p>
 *
 * <p><b>ANSI 16 色必须自己填。</b>xterm 的内置调色板是按「深色背景」设计的：`7`/`15`
 * （white / brightWhite）几乎就是纯白。宿主亮色主题的预览面板底也是纯白，而 PowerShell
 * 的输入行写的是 `ESC[97m`（brightWhite）——白色字落在白底上，用户看到的就是「打进去的
 * 字没了」。所以这里把 16 个槽位都映射到宿主令牌：亮色主题下 `white`/`brightWhite` 是
 * 近黑的正文色，暗色主题下是近白，两边都读得清。</p>
 */
function readToken(styles: CSSStyleDeclaration, name: string, fallback: string): string {
  const value = styles.getPropertyValue(`--lx-${name}`).trim();
  return value || fallback;
}

/**
 * ANSI 槽位 → 宿主令牌。
 *
 * <p>本主题是黑白单色，色相只够 danger/success/warning/info 四支，蓝/青/品红没有对应语义：
 * 宁可重复用现成色，也不给一个在某个主题里看不见的颜色。`black` 取弱化墨色而不是纯黑——它
 * 主要当背景用（`ESC[40m`），纯黑底配深色字一样是糊的。</p>
 */
const ANSI_SLOTS: ReadonlyArray<readonly [keyof ITheme, string, string]> = [
  ['black', 'text-muted', '#71717a'],
  ['red', 'danger', '#e7000b'],
  ['green', 'success', '#16a34a'],
  ['yellow', 'warning', '#d97706'],
  ['blue', 'info', '#525252'],
  ['magenta', 'accent', '#0a0a0a'],
  ['cyan', 'info', '#525252'],
  ['white', 'text-secondary', '#3f3f46'],
  ['brightBlack', 'text-faint', '#a1a1aa'],
  ['brightRed', 'danger', '#e7000b'],
  ['brightGreen', 'success', '#16a34a'],
  ['brightYellow', 'warning', '#d97706'],
  ['brightBlue', 'info', '#525252'],
  ['brightMagenta', 'accent', '#0a0a0a'],
  ['brightCyan', 'info', '#525252'],
  ['brightWhite', 'text-primary', '#0a0a0a'],
];

/**
 * 把令牌解析成 xterm 主题。
 *
 * @param styles 取令牌的样式来源，默认读文档根；用例传假对象即可脱离浏览器验证
 * @returns 含 16 色 ANSI 调色板的 xterm 主题
 */
export function resolveTerminalTheme(
  styles: Pick<CSSStyleDeclaration, 'getPropertyValue'> = getComputedStyle(document.documentElement),
): ITheme {
  const token = (name: string, fallback: string): string =>
    readToken(styles as CSSStyleDeclaration, name, fallback);
  const palette: Record<string, string> = {};
  for (const [slot, tokenName, fallback] of ANSI_SLOTS) {
    palette[slot] = token(tokenName, fallback);
  }
  return {
    background: token('preview-surface', '#0b0b0f'),
    foreground: token('text-primary', '#e4e4e7'),
    cursor: token('accent', '#60a5fa'),
    cursorAccent: token('canvas', '#000000'),
    selectionBackground: token('accent-soft', 'rgba(96, 165, 250, 0.3)'),
    ...palette,
  };
}

/**
 * 终端文字的对比度下限。
 *
 * <p>调色板只能管住 16 色，程序自己写的 256 色/真彩色仍然可能挑一个和背景撞色的值
 * （`ESC[38;2;250;250;250m` 之类）。xterm 会按这个比例把不够看的颜色往可读方向拉，
 * 是这一层最后的兜底，别关。</p>
 */
export const TERMINAL_MIN_CONTRAST_RATIO = 4.5;
