#!/usr/bin/env node
/**
 * 样式规范静态检查脚本（R-1 ~ R-5），基于 postcss AST 解析，禁用手写正则解析 CSS。
 *
 * 用法：
 *   node scripts/check-style-rules.mjs --selftest     # 运行正对照（5 条违规必命中 + 5 条合规必通过）
 *   node scripts/check-style-rules.mjs --css <file>   # 校验单个插件 CSS 文件（R-3/R-4/R-5）
 */
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import postcss from 'postcss';

const COLOR_LITERAL_RE = /(#[0-9a-fA-F]{3,8}\b|\b(?:rgba?|hsla?|oklch|oklab|lch|lab)\s*\(|\bwhite\b|\bblack\b)/i;
const THEME_SELECTOR_RE = /(\[data-theme|(?<![a-z0-9_-])\.dark(?![a-z0-9_-]))/i;
const PSEUDO_RIGHTMOST_RE = /:(?:not|empty|has|where|is)\([^)]*\)\s*$/i;

/** 提取选择器最右复合段（按空格、>、+、~ 分割，忽略括号内空格）。 */
function extractRightmostCompound(selector) {
  const trimmed = selector.trim();
  let depth = 0;
  let lastSplit = -1;
  for (let i = 0; i < trimmed.length; i += 1) {
    const ch = trimmed[i];
    if (ch === '(' || ch === '[') depth += 1;
    else if (ch === ')' || ch === ']') depth = Math.max(0, depth - 1);
    else if (depth === 0 && (ch === ' ' || ch === '>' || ch === '+' || ch === '~')) {
      lastSplit = i;
    }
  }
  return trimmed.slice(lastSplit + 1).trim();
}

/** 校验一段 feature 组件样式（R-1, R-2, R-5）。 */
export function checkFeatureCss(cssText, fileLabel = 'feature.css') {
  const violations = [];
  const root = postcss.parse(cssText);
  root.walkRules((rule) => {
    for (const sel of rule.selectors ?? [rule.selector]) {
      if (THEME_SELECTOR_RE.test(sel)) {
        violations.push({rule: 'R-1', file: fileLabel, detail: `禁止主题选择器: ${sel}`});
      }
      const rightmost = extractRightmostCompound(sel);
      if (PSEUDO_RIGHTMOST_RE.test(rightmost) && !/^[a-z0-9_.*#-]+/i.test(rightmost.replace(PSEUDO_RIGHTMOST_RE, ''))) {
        violations.push({rule: 'R-5', file: fileLabel, detail: `选择器最右键不得仅为伪类穿透: ${sel}`});
      }
    }
    rule.walkDecls((decl) => {
      if (decl.prop === 'box-shadow' || decl.prop.startsWith('--')) return;
      if (COLOR_LITERAL_RE.test(decl.value)) {
        violations.push({rule: 'R-2', file: fileLabel, detail: `禁止颜色字面量: ${decl.prop}: ${decl.value}`});
      }
    });
  });
  return violations;
}

/** 校验一段插件/主题样式（R-3, R-4, R-5）。 */
export function checkPluginCss(cssText, fileLabel = 'plugin.css') {
  const violations = [];
  const root = postcss.parse(cssText);
  root.walkRules((rule) => {
    for (const sel of rule.selectors ?? [rule.selector]) {
      const rightmost = extractRightmostCompound(sel);
      if (PSEUDO_RIGHTMOST_RE.test(rightmost) && !/^[a-z0-9_.*#-]+/i.test(rightmost.replace(PSEUDO_RIGHTMOST_RE, ''))) {
        violations.push({rule: 'R-5', file: fileLabel, detail: `选择器最右键不得仅为伪类穿透: ${sel}`});
      }
    }
    rule.walkDecls((decl) => {
      if (decl.prop.startsWith('--lx-')) {
        violations.push({rule: 'R-3', file: fileLabel, detail: `插件 CSS 不得声明令牌: ${decl.prop}`});
      }
      if (decl.important) {
        violations.push({rule: 'R-4', file: fileLabel, detail: `禁止 !important: ${decl.prop}`});
      }
    });
  });
  return violations;
}

/** 校验 feature 脚本中的 R-1 `isDark` 主题分支。 */
export function checkFeatureScript(scriptText, fileLabel = 'feature.ts') {
  const violations = [];
  if (/\bisDark\b/.test(scriptText)) {
    violations.push({rule: 'R-1', file: fileLabel, detail: 'feature 组件禁止引用 isDark'});
  }
  return violations;
}

function runSelftest() {
  // R-1: 违规 vs 合规
  assert.ok(checkFeatureCss('html[data-theme="light"] .card { opacity: 1; }').some(v => v.rule === 'R-1'));
  assert.ok(checkFeatureScript('const c = isDark ? "a" : "b";').some(v => v.rule === 'R-1'));
  assert.equal(checkFeatureCss('.card { opacity: 1; }').length, 0);
  assert.equal(checkFeatureScript('const c = "var(--lx-surface)";').length, 0);

  // R-2: 违规 vs 合规
  assert.ok(checkFeatureCss('.card { color: #ff0000; }').some(v => v.rule === 'R-2'));
  assert.equal(checkFeatureCss('.card { color: var(--lx-text-primary); }').length, 0);

  // R-3: 违规 vs 合规
  assert.ok(checkPluginCss('.card { --lx-accent: #123456; }').some(v => v.rule === 'R-3'));
  assert.equal(checkPluginCss('.my-widget { --my-local: 12px; color: var(--lx-text-primary); }').length, 0);

  // R-4: 违规 vs 合规
  assert.ok(checkPluginCss('.card { color: var(--lx-accent) !important; }').some(v => v.rule === 'R-4'));
  assert.equal(checkPluginCss('.card { color: var(--lx-accent); }').length, 0);

  // R-5: 违规 vs 合规
  assert.ok(checkPluginCss('.parent > :not(.foo) { color: inherit; }').some(v => v.rule === 'R-5'));
  assert.equal(checkPluginCss('.parent > .item:not(.disabled) { color: inherit; }').length, 0);

  console.log('[check-style-rules] selftest passed (5/5 rules verified with positive & negative fixtures)');
}

const args = process.argv.slice(2);
if (args.includes('--selftest')) {
  runSelftest();
} else if (args.includes('--css')) {
  const idx = args.indexOf('--css');
  const target = args[idx + 1];
  if (!target) {
    console.error('缺少 --css 文件路径');
    process.exit(2);
  }
  const css = readFileSync(resolve(target), 'utf8');
  const violations = checkPluginCss(css, target);
  if (violations.length > 0) {
    for (const v of violations) console.error(`[${v.rule}] ${v.file}: ${v.detail}`);
    process.exit(1);
  }
  console.log(`[check-style-rules] ${target} passed`);
}
