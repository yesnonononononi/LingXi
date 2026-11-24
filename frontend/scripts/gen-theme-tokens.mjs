#!/usr/bin/env node
/**
 * 从单一真源 `src/extensions/theme/tokens.source.ts` 生成：
 * 1. `src/theme/tokens.css`（暗/亮两套 CSS 变量定义）
 * 2. `src/theme/tokens.ts`（元数据、白名单与工具类映射表）
 * 3. `src/theme/theme.generated.css`（Tailwind v4 `@theme inline` 映射块）
 */
import {readFileSync, writeFileSync} from 'node:fs';
import {dirname, resolve} from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import ts from 'typescript';

const frontendRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const sourcePath = resolve(frontendRoot, 'src/extensions/theme/tokens.source.ts');
const cssRendererPath = resolve(frontendRoot, 'src/extensions/theme/tokensCss.ts');

async function loadTokenSource() {
  const raw = readFileSync(sourcePath, 'utf8');
  const compiled = ts.transpileModule(raw, {
    compilerOptions: {
      module: ts.ModuleKind.ESNext,
      target: ts.ScriptTarget.ES2022,
    },
  });
  const dataUrl = `data:text/javascript;base64,${Buffer.from(compiled.outputText, 'utf8').toString('base64')}`;
  const mod = await import(dataUrl);
  return mod.THEME_TOKEN_SOURCE;
}

/**
 * 令牌 CSS 的渲染算法只有一份：`src/extensions/theme/tokensCss.ts`。
 *
 * <p>运行期 `ctx.theme.getTokensCss()` 给插件的文本必须和这里写盘的文件逐字节一致，
 * 各写一遍格式迟早跑偏，而跑偏只会表现为「插件注入的令牌和界面不一致」这种没人报的 bug。</p>
 */
async function loadCssRenderer() {
  const raw = readFileSync(cssRendererPath, 'utf8');
  const compiled = ts.transpileModule(raw, {
    compilerOptions: {
      module: ts.ModuleKind.ESNext,
      target: ts.ScriptTarget.ES2022,
    },
  });
  // 该模块只做纯字符串拼接（类型 import 会被擦除），转译后的产物没有运行时依赖
  const dataUrl = `data:text/javascript;base64,${Buffer.from(compiled.outputText, 'utf8').toString('base64')}`;
  const mod = await import(dataUrl);
  return mod.renderTokensCss;
}

const esc = (str) => String(str).replace(/\\/g, '\\\\').replace(/'/g, "\\'");

function renderTokensTs(entries) {
  const lines = [
    '/**',
    ' * 主题令牌元数据（由 scripts/gen-theme-tokens.mjs 自动生成，勿手改）。',
    ' * 真源：src/extensions/theme/tokens.source.ts',
    ' */',
    "import type {ThemeTokenGroup, ThemeTokenValueKind} from '../extensions/theme/tokens.source';",
    '',
    'export type {ThemeTokenGroup, ThemeTokenValueKind};',
    '',
    'export interface ThemeTokenMeta {',
    '  readonly name: string;',
    '  readonly cssVar: string;',
    '  readonly group: ThemeTokenGroup;',
    '  readonly valueKind: ThemeTokenValueKind;',
    '  readonly overridable: boolean;',
    '  readonly comment: string;',
    '}',
    '',
    'const def = (',
    '  name: string,',
    '  group: ThemeTokenGroup,',
    '  valueKind: ThemeTokenValueKind,',
    '  overridable: boolean,',
    '  comment: string,',
    '): ThemeTokenMeta => Object.freeze({name, cssVar: `--lx-${name}`, group, valueKind, overridable, comment});',
    '',
    'export const THEME_TOKEN_META: readonly ThemeTokenMeta[] = Object.freeze([',
  ];
  for (const item of entries) {
    lines.push(
      `  def('${esc(item.name)}', '${item.group}', '${item.valueKind}', ${item.overridable}, '${esc(item.comment)}'),`,
    );
  }
  lines.push(
    ']);',
    '',
    'export const THEME_TOKEN_NAMES: readonly string[] = Object.freeze(',
    '  THEME_TOKEN_META.map(token => token.name),',
    ');',
    '',
    'export const OVERRIDABLE_TOKEN_NAMES: readonly string[] = Object.freeze(',
    '  THEME_TOKEN_META.filter(token => token.overridable).map(token => token.name),',
    ');',
    '',
    'export const THEME_TOKEN_BY_NAME: Readonly<Record<string, ThemeTokenMeta>> = Object.freeze(',
    '  Object.fromEntries(THEME_TOKEN_META.map(token => [token.name, token])),',
    ');',
    '',
    'export const THEME_KEY_OF_TOKEN: Readonly<Record<string, string | null>> = Object.freeze({',
  );
  for (const item of entries) {
    const val = item.tailwindVar === null ? 'null' : `'${esc(item.tailwindVar)}'`;
    lines.push(`  '${esc(item.name)}': ${val},`);
  }
  lines.push('});', '');

  const sameByDesign = entries
    .filter(item => item.sameByDesign || item.group === 'shape' || item.group === 'typography' || item.group === 'material')
    .map(item => item.name);
  lines.push('export const SAME_BY_DESIGN_TOKEN_NAMES: readonly string[] = Object.freeze([');
  for (const name of sameByDesign) {
    lines.push(`  '${esc(name)}',`);
  }
  lines.push(
    ']);',
    '',
    'export const tokensByGroup = (group: ThemeTokenGroup): ThemeTokenMeta[] =>',
    '  THEME_TOKEN_META.filter(token => token.group === group);',
  );
  return lines.join('\n') + '\n';
}

function renderStyleCssBlock(entries) {
  const lines = ['  /* @generated:theme-tokens:start */'];
  for (const item of entries) {
    if (typeof item.tailwindVar === 'string') {
      lines.push(`  ${item.tailwindVar}: var(--lx-${item.name});`);
    }
  }
  lines.push('  /* @generated:theme-tokens:end */');
  return lines.join('\n');
}

function injectStyleCss(entries) {
  const stylePath = resolve(frontendRoot, 'src/style.css');
  const raw = readFileSync(stylePath, 'utf8');
  const startMarker = '  /* @generated:theme-tokens:start */';
  const endMarker = '  /* @generated:theme-tokens:end */';
  const startIdx = raw.indexOf(startMarker);
  const endIdx = raw.indexOf(endMarker);
  if (startIdx === -1 || endIdx === -1 || endIdx < startIdx) {
    throw new Error('src/style.css 缺少 @generated:theme-tokens:start/end 标记');
  }
  const block = renderStyleCssBlock(entries);
  const next = raw.slice(0, startIdx) + block + raw.slice(endIdx + endMarker.length);
  writeFileSync(stylePath, next, 'utf8');
}

async function main() {
  const entries = await loadTokenSource();
  const renderTokensCss = await loadCssRenderer();
  writeFileSync(resolve(frontendRoot, 'src/theme/tokens.css'), renderTokensCss(entries), 'utf8');
  writeFileSync(resolve(frontendRoot, 'src/theme/tokens.ts'), renderTokensTs(entries), 'utf8');
  injectStyleCss(entries);
  console.log(`[gen-theme-tokens] updated tokens.css, tokens.ts, style.css (${entries.length} tokens)`);
}

if (process.argv[1] && pathToFileURL(resolve(process.argv[1])).href === import.meta.url) {
  main().catch(err => {
    console.error(err);
    process.exit(1);
  });
}
