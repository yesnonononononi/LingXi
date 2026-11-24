/**
 * 把令牌真源渲染成 CSS 文本。
 *
 * <p>两个消费方必须逐字节一致：`scripts/gen-theme-tokens.mjs` 写盘用的 `src/theme/tokens.css`，
 * 和运行期给插件的 `ctx.theme.getTokensCss()`（设计画布要把项目令牌注入自己的产物）。
 * 所以算法只留这一份，谁都不许再手写一遍格式。</p>
 */
import type {ThemeTokenSourceEntry} from './tokens.source';

/** 亮色覆盖块的两种选择器：`html.light` 由 useTheme 写 class，`data-theme` 给预置首帧。 */
export const TOKENS_LIGHT_SELECTORS = 'html.light,\nhtml[data-theme="light"]';

export function renderTokensCss(entries: readonly ThemeTokenSourceEntry[]): string {
  const lines = [
    '/**',
    ' * LingXi 主题令牌层 · 定义文件（由 scripts/gen-theme-tokens.mjs 自动生成，勿手改）',
    ' *',
    ' * 真源：src/extensions/theme/tokens.source.ts',
    ' * 主题切换选择器：:root 即暗色默认；html.light 与 html[data-theme="light"] 覆盖为亮色。',
    ' */',
    '',
    '/* ========== 1) 暗色（默认） ========== */',
    ':root {',
  ];
  for (const item of entries) {
    lines.push(`  --lx-${item.name}: ${item.dark};`);
  }
  lines.push('}', '', '/* ========== 2) 亮色覆盖 ========== */', `${TOKENS_LIGHT_SELECTORS} {`);
  for (const item of entries) {
    if (item.light !== null && item.light !== undefined) {
      lines.push(`  --lx-${item.name}: ${item.light};`);
    }
  }
  lines.push('}');
  return lines.join('\n') + '\n';
}
