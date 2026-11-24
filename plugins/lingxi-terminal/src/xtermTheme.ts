import type {ITheme} from '@xterm/xterm';

/**
 * 终端配色直接吃宿主令牌。
 *
 * <p>插件自己写两套色（明/暗）迟早和主题包对不上，而终端是全屏着色的组件，
 * 一眼就能看出违和。这里在挂载与主题切换时重读令牌：主题包改色，终端跟着变。</p>
 */
function readToken(styles: CSSStyleDeclaration, name: string, fallback: string): string {
  const value = styles.getPropertyValue(`--lx-${name}`).trim();
  return value || fallback;
}

export function resolveTerminalTheme(): ITheme {
  const styles = getComputedStyle(document.documentElement);
  return {
    background: readToken(styles, 'preview-surface', '#0b0b0f'),
    foreground: readToken(styles, 'text-primary', '#e4e4e7'),
    cursor: readToken(styles, 'accent', '#60a5fa'),
    cursorAccent: readToken(styles, 'canvas', '#000000'),
    selectionBackground: readToken(styles, 'accent-soft', 'rgba(96, 165, 250, 0.3)'),
  };
}
