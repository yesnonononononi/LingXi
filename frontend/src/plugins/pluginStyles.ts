import type {Disposable, PluginStyleOptions} from './types';

/**
 * 插件样式注入：每个节点都带 pluginId + key 归属。
 *
 * <p>归属是清理的唯一依据：插件停用、重装、卸载都按 pluginId 全量摘节点，不依赖插件自己记得删。
 * 节点追加到 `head` 末尾，宿主 style.css 在它前面，所以同等特异性下插件样式能覆盖宿主。</p>
 *
 * <p>同 key 重复注入先摘旧节点的原因是热重载：`registerPlugin` 重新激活时旧 disposables 已被回收，
 * 但插件自己在激活期重复调用 add 时不该叠出两层样式。</p>
 */

/** 同一个插件内未指定 key 时的默认节点 key。 */
const DEFAULT_KEY = 'default';

/** `[data-lx-region]` / `[data-slot]` 锚点：严格模式的要求。 */
const SCOPED_ANCHOR = /\[(?:data-lx-region|data-slot)\b/;

/** 块级 at-rule 里没有选择器，不能当规则前缀校验。 */
const SELECTORLESS_AT_RULE = /^@(-webkit-)?keyframes\b|^@(font-face|property|counter-style|page|font-feature-values)\b/;

const styleNodes = new Map<string, HTMLStyleElement>();

function anchorKey(pluginId: string, key: string): string {
  return `${pluginId}\u0000${key}`;
}

function stripComments(css: string): string {
  return css.replace(/\/\*[\s\S]*?\*\//g, '');
}

/** 从 `{` 开始找到配对的 `}`；找不到说明样式文本残缺。 */
function findBlockEnd(css: string, openIndex: number): number {
  let depth = 0;
  for (let i = openIndex; i < css.length; i++) {
    const ch = css[i];
    if (ch === '{') depth += 1;
    else if (ch === '}') {
      depth -= 1;
      if (depth === 0) return i;
    }
  }
  return -1;
}

/** 递归收集所有携带选择器的规则前导（@media 等条件块内的规则同样受约束）。 */
function collectRulePreludes(css: string, out: string[]): void {
  let cursor = 0;
  while (cursor < css.length) {
    const open = css.indexOf('{', cursor);
    if (open < 0) break;
    const close = findBlockEnd(css, open);
    if (close < 0) break;
    const prelude = css.slice(cursor, open).trim();
    const body = css.slice(open + 1, close);
    if (prelude.startsWith('@')) {
      if (!SELECTORLESS_AT_RULE.test(prelude)) collectRulePreludes(body, out);
    } else if (prelude) {
      out.push(prelude);
    }
    cursor = close + 1;
  }
}

/** 按顶层逗号切选择器列表：括号与方括号内的逗号属于选择器本体。 */
function splitSelectors(prelude: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let start = 0;
  for (let i = 0; i < prelude.length; i++) {
    const ch = prelude[i];
    if (ch === '(' || ch === '[') depth += 1;
    else if (ch === ')' || ch === ']') depth = Math.max(0, depth - 1);
    else if (ch === ',' && depth === 0) {
      parts.push(prelude.slice(start, i));
      start = i + 1;
    }
  }
  parts.push(prelude.slice(start));
  return parts.map(item => item.trim()).filter(item => item.length > 0);
}

/** 严格模式校验：每条规则都必须落在 `[data-lx-region]` 或 `[data-slot]` 锚点内。 */
function assertScopedSelectors(pluginId: string, css: string): void {
  const preludes: string[] = [];
  collectRulePreludes(stripComments(css), preludes);
  for (const prelude of preludes) {
    for (const selector of splitSelectors(prelude)) {
      if (!SCOPED_ANCHOR.test(selector)) {
        throw new Error(
          `插件 ${pluginId} 的样式规则缺少 [data-lx-region] 或 [data-slot] 锚点，会污染全局：${selector}`,
        );
      }
    }
  }
}

function removeNode(pluginId: string, key: string): void {
  const id = anchorKey(pluginId, key);
  const node = styleNodes.get(id);
  if (!node) return;
  styleNodes.delete(id);
  node.remove();
}

/** 注入插件样式节点；返回的 dispose 只摘这一个节点，重复调用无副作用。 */
export function addPluginStyle(pluginId: string, css: string, options: PluginStyleOptions = {}): Disposable {
  const key = options.key?.trim() ? options.key.trim() : DEFAULT_KEY;
  if (options.scoped) assertScopedSelectors(pluginId, css);
  removeNode(pluginId, key);
  if (typeof document === 'undefined') return () => undefined;
  const node = document.createElement('style');
  node.setAttribute('data-lx-plugin', pluginId);
  node.setAttribute('data-lx-key', key);
  node.textContent = css;
  document.head.appendChild(node);
  const id = anchorKey(pluginId, key);
  styleNodes.set(id, node);
  // 被更新的一份顶掉之后，旧句柄再 dispose 不得把新节点一起摘掉
  return () => {
    if (styleNodes.get(id) !== node) return;
    styleNodes.delete(id);
    node.remove();
  };
}

/** 摘掉某个插件注入的全部样式节点（停用/卸载兜底，不依赖插件自觉清理）。 */
export function clearPluginStyles(pluginId: string): void {
  const prefix = `${pluginId}\u0000`;
  for (const key of Array.from(styleNodes.keys())) {
    if (!key.startsWith(prefix)) continue;
    const node = styleNodes.get(key);
    styleNodes.delete(key);
    node?.remove();
  }
}

/** 当前存活节点数：插件管理页按它显示真实注入量，而不是调用次数。 */
export function countPluginStyles(pluginId: string): number {
  const prefix = `${pluginId}\u0000`;
  let total = 0;
  for (const key of styleNodes.keys()) {
    if (key.startsWith(prefix)) total += 1;
  }
  return total;
}

/** 仅用于测试隔离，清空全部节点与登记表。 */
export function resetPluginStyles(): void {
  for (const node of styleNodes.values()) node.remove();
  styleNodes.clear();
}
