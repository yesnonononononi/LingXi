/**
 * L1 代码定义跳转纯逻辑：取词、识别导入路径、抽取多语言 import 提示、定位同文件定义。
 *
 * <p>保持无 DOM / 无框架依赖，供 `CodePreview.vue` 消费并可直接在单元测试中锁住解析行为。</p>
 */

/**
 * 光标处的跳转目标。
 *
 * <p>`from`/`to` 是**行内**列偏移，调用方加上行首偏移即文档绝对位置：解构只读光标所在行，
 * 悬停在每次鼠标移动时都要判定，不能为此把整篇文档拉平成字符串。 import 提示另由
 * {@link extractImportHints} 按需计算 —— 那是全文扫描，只能在真的要跳时做。</p>
 */
export type CodeJumpTarget =
  | {
      readonly kind: 'import';
      readonly rawPath: string;
      readonly from: number;
      readonly to: number;
    }
  | {
      readonly kind: 'symbol';
      readonly symbol: string;
      readonly from: number;
      readonly to: number;
      /** 成员调用左侧的接收者标识符（如 `scanner.scan()` 中的 `scanner`；不含 `this`/`self`/`super`）。 */
      readonly receiver?: string;
      /** 符号后是否紧跟调用括号（如 `scan()`、`foo<T>()`）。 */
      readonly isCall?: boolean;
    };

export interface LocalDefinitionHit {
  readonly line: number;
  readonly preview: string;
  readonly score: number;
}

const KEYWORDS = new Set([
  // JS / TS
  'break', 'case', 'catch', 'class', 'const', 'continue', 'debugger', 'default', 'delete',
  'do', 'else', 'enum', 'export', 'extends', 'false', 'finally', 'for', 'from', 'function',
  'if', 'implements', 'import', 'in', 'instanceof', 'interface', 'let', 'new', 'null',
  'of', 'package', 'private', 'protected', 'public', 'readonly', 'return', 'static',
  'super', 'switch', 'this', 'throw', 'true', 'try', 'type', 'typeof', 'undefined',
  'var', 'void', 'while', 'with', 'yield', 'async', 'await', 'as', 'is', 'keyof',
  'string', 'number', 'boolean', 'unknown', 'never', 'any', 'object',
  // Java / Kotlin / C# / C++
  'abstract', 'assert', 'byte', 'char', 'double', 'final', 'float', 'int', 'long',
  'native', 'short', 'strictfp', 'synchronized', 'throws', 'transient', 'volatile',
  'record', 'sealed', 'non', 'permits', 'val', 'fun', 'when', 'override', 'open',
  'struct', 'typedef', 'namespace', 'using', 'template', 'typename', 'virtual',
  'constexpr', 'inline', 'extern', 'sizeof', 'nullptr', 'auto', 'signed', 'unsigned',
  // Python / Rust / Go
  'def', 'elif', 'except', 'global', 'lambda', 'nonlocal', 'not', 'and', 'or', 'pass',
  'raise', 'None', 'True', 'False', 'self', 'cls',
  'fn', 'pub', 'crate', 'mod', 'mut', 'ref', 'match', 'loop', 'impl', 'trait', 'where',
  'move', 'dyn', 'unsafe', 'Self', 'bool', 'usize', 'isize', 'i32', 'u32', 'i64', 'u64', 'str',
  'func', 'go', 'chan', 'defer', 'fallthrough', 'map', 'range', 'select', 'nil',
]);

const isIdentChar = (ch: string): boolean => /[A-Za-z0-9_$]/.test(ch);

const escapeRegExp = (value: string): string => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * 若光标落在导入路径字符串中（如 `import ... from './foo'`、`require('./bar')`、
 * `#include "foo.h"`、`@import "./tokens.css"`），返回路径跳转目标。
 */
const matchImportStringAt = (
  lineText: string,
  col: number,
): Extract<CodeJumpTarget, { kind: 'import' }> | null => {
  const patterns = [
    /(?:from|import|export\s+[^'"]*from)\s*(['"])([^'"\r\n]+)\1/g,
    /(?:import|require)\s*\(\s*(['"])([^'"\r\n]+)\1\s*\)/g,
    /@(?:import|use|forward)\s+(['"])([^'"\r\n]+)\1/g,
    /#include\s+"([^"\r\n]+)"/g,
  ];
  for (const re of patterns) {
    for (const match of lineText.matchAll(re)) {
      const full = match[0];
      const rawPath = match[2] ?? match[1];
      if (!rawPath) continue;
      const startInMatch = full.lastIndexOf(rawPath);
      if (startInMatch < 0) continue;
      const relFrom = (match.index ?? 0) + startInMatch;
      const relTo = relFrom + rawPath.length;
      if (col >= relFrom && col <= relTo) {
        return {
          kind: 'import',
          rawPath: rawPath.trim(),
          from: relFrom,
          to: relTo,
        };
      }
    }
  }
  return null;
};

/**
 * 用 3 条跨语言通用声明形态反查接收者变量的显式类型名（首字母大写，无语言分支）：
 * 1. 前置类型：`TypeName receiver`（如 `private final LocalAcpAgentScanner scanner;`）
 * 2. 后置类型：`receiver: TypeName`（如 `scanner: LocalAcpAgentScanner` / `scanner: &LocalAcpAgentScanner`）
 * 3. 构造赋值：`receiver = new TypeName(` / `receiver = TypeName(`
 */
export function inferReceiverTypes(docText: string, receiver: string): string[] {
  if (!docText || !receiver || KEYWORDS.has(receiver)) return [];
  const escaped = escapeRegExp(receiver);
  const found: string[] = [];
  const seen = new Set<string>();
  const add = (name: string | undefined): void => {
    if (!name || KEYWORDS.has(name) || seen.has(name)) return;
    seen.add(name);
    found.push(name);
  };

  const leadingTypeRe = new RegExp(`(?:^|[\\s(,;])([A-Z][A-Za-z0-9_]*)(?:<[^>\\r\\n]+>)?\\s+${escaped}\\b`, 'gm');
  for (const match of docText.matchAll(leadingTypeRe)) add(match[1]);

  const trailingTypeRe = new RegExp(
    `\\b${escaped}\\s*:\\s*(?:(?:readonly|mut|ref|in|out)\\s+|&|\\*|\\?)*([A-Z][A-Za-z0-9_]*)`,
    'g',
  );
  for (const match of docText.matchAll(trailingTypeRe)) add(match[1]);

  const ctorAssignRe = new RegExp(
    `\\b${escaped}\\s*=\\s*(?:new\\s+)?([A-Z][A-Za-z0-9_]*)\\s*(?:<[^>\\r\\n]+>)?\\s*\\(`,
    'g',
  );
  for (const match of docText.matchAll(ctorAssignRe)) add(match[1]);

  return found;
}

const collectImportHintsForName = (docText: string, name: string, add: (value: string) => void): void => {
  const escaped = escapeRegExp(name);
  const wordRe = new RegExp(`\\b${escaped}\\b`);

  // 1. 模块路径带引号导入：`import ... from '...'` / `export ... from '...'` / `require('...')`
  // 子句不允许跨语句：否则 `export const X = 1;` 会拿后面 import 的模块当成 X 的提示
  const quotedImportRe = /(?:import|export)\s+(?:type\s+)?([^;]*?)\s+from\s+['"]([^'"\r\n]+)['"]/g;
  for (const match of docText.matchAll(quotedImportRe)) {
    if (wordRe.test(match[1] ?? '') && match[2]) add(match[2]);
  }
  const requireRe = new RegExp(`\\b${escaped}\\b[^\\n]*require\\s*\\(\\s*['"]([^'"\\r\\n]+)['"]\\s*\\)`, 'g');
  for (const match of docText.matchAll(requireRe)) {
    if (match[1]) add(match[1]);
  }

  // 2. 点分包路径导入：`import a.b.Name;` / `import static a.b.Type.Name;` / `import a.b.*;` + 同包
  // 同包与通配符只拼首字母大写的类型名，避免给小写变量/方法名（如 scanner/scan）生成伪包路径白跑后缀 walk
  const isTypeLikeName = /^[A-Z]/.test(name);
  const wildcards: string[] = [];
  for (const line of docText.split('\n')) {
    const trimmed = line.trim();
    const m = /^import\s+(?:static\s+)?([A-Za-z0-9_.*]+)\s*;?$/.exec(trimmed);
    if (!m) continue;
    const target = m[1];
    if (target.endsWith(`.${name}`)) {
      add(target);
      if (trimmed.startsWith('import static ')) {
        const parent = target.slice(0, target.lastIndexOf('.'));
        if (parent) add(parent);
      }
    } else if (isTypeLikeName && target.endsWith('.*')) {
      wildcards.push(`${target.slice(0, -1)}${name}`);
    }
  }
  if (isTypeLikeName) {
    const pkgMatch = /^\s*package\s+([A-Za-z0-9_.]+)\s*;?/m.exec(docText);
    if (pkgMatch?.[1]) add(`${pkgMatch[1]}.${name}`);
    for (const wc of wildcards) add(wc);
  }

  // 3. `from pkg.mod import Name` / `from .mod import Name`
  const fromImportRe = /^\s*from\s+(\.*[\w.]*)\s+import\s+([^\r\n#]+)/gm;
  for (const match of docText.matchAll(fromImportRe)) {
    const mod = match[1] ?? '';
    const imported = match[2] ?? '';
    if (!wordRe.test(imported)) continue;
    if (mod.startsWith('.')) {
      const dots = mod.match(/^\.+/)?.[0].length ?? 1;
      const rest = mod.slice(dots).replace(/\./g, '/');
      const prefix = dots === 1 ? './' : '../'.repeat(dots - 1);
      add(rest ? `${prefix}${rest}` : `${prefix}${name}`);
    } else if (mod) {
      add(mod.replace(/\./g, '/'));
    }
  }

  // 4. `use crate::foo::Name;` / `use crate::foo::{Name, ...};` / `mod Name;`
  const useRe = /^\s*(?:pub\s+)?use\s+((?:crate|super|self)::[^;\r\n]+);/gm;
  for (const match of docText.matchAll(useRe)) {
    const spec = match[1] ?? '';
    if (!wordRe.test(spec)) continue;
    const brace = spec.indexOf('{');
    add(brace >= 0 ? spec.slice(0, brace).replace(/::$/, '') : spec);
  }
  const modRe = new RegExp(`^\\s*(?:pub(?:\\([^)]*\\))?\\s+)?mod\\s+${escaped}\\s*;`, 'm');
  if (modRe.test(docText)) add(`./${name}`);

  // 5. `#include "local.h"`
  const incRe = /^\s*#include\s+"([^"\r\n]+)"/gm;
  for (const match of docText.matchAll(incRe)) {
    if (match[1]) add(match[1].startsWith('.') ? match[1] : `./${match[1]}`);
  }
};

/**
 * 从当前文件中抽取与目标符号（或其接收者类型）关联的导入路径提示。
 */
export function extractImportHints(
  docText: string,
  symbol: string,
  receiver?: string,
): string[] {
  if (!symbol || !docText) return [];
  const hints: string[] = [];
  const seen = new Set<string>();
  const add = (value: string): void => {
    const clean = value.trim();
    if (!clean || seen.has(clean)) return;
    seen.add(clean);
    hints.push(clean);
  };

  // 若存在成员调用接收者（如 `scanner.scan()`），优先把接收者类型的导入路径排在最前
  if (receiver) {
    for (const typeName of inferReceiverTypes(docText, receiver)) {
      collectImportHintsForName(docText, typeName, add);
    }
    collectImportHintsForName(docText, receiver, add);
  }
  collectImportHintsForName(docText, symbol, add);

  return hints;
}

/**
 * 提取光标所在行的跳转目标（导入路径优先，其次有效标识符）。
 */
export function extractCodeJumpTarget(
  lineText: string,
  col: number,
): CodeJumpTarget | null {
  if (!lineText || col < 0 || col > lineText.length) return null;

  const importHit = matchImportStringAt(lineText, col);
  if (importHit) return importHit;

  let start = col;
  let end = col;
  if (start > 0 && (start >= lineText.length || !isIdentChar(lineText[start]))) {
    if (isIdentChar(lineText[start - 1])) {
      start -= 1;
      end = start;
    }
  }
  if (start >= lineText.length || !isIdentChar(lineText[start])) return null;

  while (start > 0 && isIdentChar(lineText[start - 1])) start -= 1;
  while (end < lineText.length && isIdentChar(lineText[end])) end += 1;

  const symbol = lineText.slice(start, end);
  if (!symbol || /^\d/.test(symbol) || symbol.length < 2 || KEYWORDS.has(symbol)) {
    return null;
  }

  // 识别成员调用左侧接收者（`receiver.symbol` / `receiver::symbol` / `receiver->symbol`）
  // `this`/`super`/`self`/`Self`/`cls` 已在 KEYWORDS 表中，单一判据拦下避免双处重复
  let receiver: string | undefined;
  const beforeSym = lineText.slice(0, start).trimEnd();
  const memberMatch = /([A-Za-z_$][A-Za-z0-9_$]*)\s*(?:\.|::|->)$/.exec(beforeSym);
  if (memberMatch?.[1] && !KEYWORDS.has(memberMatch[1])) {
    receiver = memberMatch[1];
  }

  // 识别调用形态（`symbol(...)` / `symbol<T>(...)`）
  const afterSym = lineText.slice(end).trimStart();
  const isCall = afterSym.startsWith('(') || /^<[^>\r\n]+>\s*\(/.test(afterSym);

  return {
    kind: 'symbol',
    symbol,
    from: start,
    to: end,
    ...(receiver ? { receiver } : {}),
    ...(isCall ? { isCall: true } : {}),
  };
}

const isWordMatchAt = (line: string, index: number, len: number): boolean => {
  const leftOk = index === 0 || !isIdentChar(line[index - 1]);
  const rightIdx = index + len;
  const rightOk = rightIdx >= line.length || !isIdentChar(line[rightIdx]);
  return leftOk && rightOk;
};

/**
 * 判断单行是否为 `symbol` 的声明/定义行；返回权重 `0`（非定义）或 `1..3`。
 *
 * <p>与 Rust 侧 `code_navigation::definition_line_score` 逐行等价（两边共用同一组测试向量）：
 * 判据不带任何语言分支，否则两份实现一漂移，同一个符号在本地与工作区就会给出不同分数。</p>
 */
export function scoreDefinitionLine(line: string, symbol: string): number {
  const trimmed = line.trim();
  if (
    !trimmed
    || trimmed.startsWith('//')
    || trimmed.startsWith('/*')
    || trimmed.startsWith('*')
    || trimmed.startsWith('#')
    || trimmed.startsWith('import ')
    || trimmed.startsWith('from ')
    || trimmed.startsWith('use ')
    || trimmed.startsWith('package ')
  ) {
    return 0;
  }

  let searchFrom = 0;
  while (searchFrom <= trimmed.length - symbol.length) {
    const pos = trimmed.indexOf(symbol, searchFrom);
    if (pos < 0) break;
    searchFrom = pos + symbol.length;
    if (!isWordMatchAt(trimmed, pos, symbol.length)) continue;

    const before = trimmed.slice(0, pos).trimEnd();
    const after = trimmed.slice(pos + symbol.length).trimStart();
    const prevToken = before.split(/[^A-Za-z0-9_]+/).pop() ?? '';

    if (['new', 'return', 'throw', 'extends', 'implements', 'typeof', 'instanceof', 'as'].includes(prevToken)) {
      continue;
    }

    if (
      ['class', 'interface', 'type', 'enum', 'record', 'struct', 'trait', 'mod', 'object', 'protocol', 'namespace'].includes(prevToken)
      && !before.endsWith(':')
    ) {
      return 3;
    }

    if (!prevToken && before.startsWith('func ') && before.endsWith(')') && after.startsWith('(')) {
      return 3;
    }

    if (['function', 'fn', 'def', 'func', 'sub'].includes(prevToken)) {
      return 3;
    }

    if (
      ['const', 'let', 'var', 'val', 'static'].includes(prevToken)
      && (after.startsWith('=') || after.startsWith(':') || after.startsWith('<'))
    ) {
      return 2;
    }

    const isMethodLike = after.startsWith('(') || after.startsWith('<');
    if (isMethodLike && before) {
      const looksLikeCall =
        /[.(,=,&|?:]$/.test(before) || before.endsWith('::') || before.endsWith('->') || before.endsWith('!');
      if (!looksLikeCall) {
        const firstTok = before.split(/\s+/)[0] ?? '';
        if (
          !['if', 'for', 'while', 'switch', 'catch', 'await'].includes(firstTok)
          && (trimmed.endsWith('{') || trimmed.endsWith(';') || trimmed.endsWith(')') || trimmed.includes(') {') || trimmed.includes('):'))
        ) {
          return 2;
        }
      }
    }

    if (!before && after.startsWith('(') && (trimmed.endsWith('{') || trimmed.includes('):'))) {
      return 1;
    }
  }

  return 0;
}

/**
 * 在当前文件内定位 `symbol` 的定义行（排除光标当前所在行，避免原地空跳）。
 */
export function findLocalDefinitions(
  docText: string,
  symbol: string,
  excludeLine?: number,
): LocalDefinitionHit[] {
  if (!docText || !symbol) return [];
  const hits: LocalDefinitionHit[] = [];
  const lines = docText.split('\n');
  for (let i = 0; i < lines.length; i++) {
    const lineNo = i + 1;
    if (excludeLine && lineNo === excludeLine) continue;
    const score = scoreDefinitionLine(lines[i], symbol);
    if (score > 0) {
      const trimmed = lines[i].trim();
      hits.push({
        line: lineNo,
        preview: trimmed.length > 120 ? `${trimmed.slice(0, 120)}…` : trimmed,
        score,
      });
    }
  }
  hits.sort((a, b) => b.score - a.score || a.line - b.line);
  return hits;
}
