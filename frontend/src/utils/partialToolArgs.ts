/**
 * 流式工具参数的累积、抽取与行级统计。
 *
 * <p>为什么在前端算：`edit_file` 的增删行数在参数还在生成时只有前端拿得到（后端要等文件落盘后
 * 才做整文件 diff）。分片由框架按 `partialArgsOffset` 逐帧下发，本模块负责把分片拼回参数文本、
 * 从中抽出 `oldText` / `newText`，再算「块内差异」的行数。</p>
 *
 * <p>口径：块内差异 = 只对这两个文本块做行级 diff（jsdiff 的 {@code diffLines}，Myers），
 * **不是**整文件 diff，也不需要文件全文。典型编辑下与后端落盘后的数字一致；两者在
 * 「新内容与文件其它行重合」时可能差 1~2 行，收尾以后端为准。</p>
 */
import {diffLines} from 'diff';

/** 单次编辑的增删行数；`degraded` 表示规模超限、已退化为「块行数」口径。 */
export interface EditLineStat {
  plus: number;
  minus: number;
  degraded: boolean;
}

/** 超过该行数不再做真实 diff：逐帧重算会把主线程拖住。 */
export const MAX_DIFF_LINES = 2000;

/** JSON 字符串里需要还原的简单转义；其余（含 `\uXXXX`）单独处理。 */
const SIMPLE_ESCAPES: Record<string, string> = {
  n: '\n', t: '\t', r: '\r', b: '\b', f: '\f', '"': '"', '\\': '\\', '/': '/'
};

const EDIT_TEXT_KEYS = ['oldText', 'newText'];

/**
 * 把一帧参数分片拼到已收到的内容上。
 *
 * <p>偏移对不上（重复帧或断层）时**不猜**：保留已收到部分，等完整的工具入参到达后再收尾。
 * 拼接错误比少几帧难查得多 —— 前者会让后续所有数字都错，后者只影响一瞬。</p>
 *
 * @param previous 已累积的参数原文
 * @param offset   本帧在整体参数中的起始偏移；缺省（老生产者）按到达顺序拼接
 * @param chunk    本帧内容
 */
export function applyArgChunk(previous: string, offset: number | undefined, chunk: string | undefined): string {
  if (!chunk) return previous;
  if (typeof offset !== 'number') return previous + chunk;
  return offset === previous.length ? previous + chunk : previous;
}

/**
 * 从**可能不完整**的工具参数里抽出 `oldText` / `newText`。
 *
 * <p>流式参数随时可能停在任意位置（字符串未闭合、转义符被劈成两半、`\uXXXX` 只到了一半），
 * 所以不能交给严格 JSON 解析，这里按字符扫描：只认顶层键，未闭合的字符串按「当前已到达的部分」算。</p>
 */
export function extractEditTexts(rawArgs: string): {oldText: string; newText: string} {
  const source = rawArgs ?? '';
  const found: Record<string, string> = {};
  let depth = 0;
  let pendingKey: string | null = null;
  let index = 0;

  while (index < source.length) {
    const char = source[index]!;
    if (char === '"') {
      const literal = readStringLiteral(source, index);
      const isKey = nextMeaningfulChar(source, literal.end) === ':';
      index = literal.end;
      if (isKey) {
        pendingKey = literal.value;
        continue;
      }
      if (depth === 1 && pendingKey !== null && EDIT_TEXT_KEYS.includes(pendingKey)) {
        found[pendingKey] = literal.value;
      }
      pendingKey = null;
      continue;
    }
    if (char === '{' || char === '[') {
      depth++;
      pendingKey = null;
      index++;
      continue;
    }
    if (char === '}' || char === ']') {
      depth--;
      pendingKey = null;
      index++;
      continue;
    }
    // 值不是字符串（数字、布尔、null）时丢掉待定键，避免把它错记到下一条字符串上。
    if (char !== ':' && char !== ' ' && char !== '\t' && char !== '\n' && char !== '\r') {
      pendingKey = null;
    }
    index++;
  }

  return {oldText: found.oldText ?? '', newText: found.newText ?? ''};
}

/**
 * 两个文本块的行级差异统计。
 *
 * <p>行切分与后端同口径：换行统一成 `\n`，末尾换行只表示该行结束、不多算一行。</p>
 */
export function blockDiffStat(oldText: string, newText: string): EditLineStat {
  const oldLines = countLines(oldText);
  const newLines = countLines(newText);
  if (oldLines > MAX_DIFF_LINES || newLines > MAX_DIFF_LINES) {
    // 显式降级：大块逐帧做 diff 得不偿失，退化为块行数并让调用方知道口径变了。
    return {plus: newLines, minus: oldLines, degraded: true};
  }
  if (oldLines === 0 && newLines === 0) {
    return {plus: 0, minus: 0, degraded: false};
  }
  const parts = diffLines(withTrailingNewline(normalizeNewlines(oldText)),
    withTrailingNewline(normalizeNewlines(newText)));
  let plus = 0;
  let minus = 0;
  for (const part of parts) {
    if (part.added) plus += part.count ?? 0;
    else if (part.removed) minus += part.count ?? 0;
  }
  return {plus, minus, degraded: false};
}

/** 文本行数；空文本是 0 行，不是 1 行。 */
export function countLines(text: string): number {
  if (!text) return 0;
  const lines = normalizeNewlines(text).split('\n');
  if (lines.length && lines[lines.length - 1] === '') lines.pop();
  return lines.length;
}

function normalizeNewlines(text: string): string {
  return text.replace(/\r\n/g, '\n');
}

/**
 * 补齐末尾换行再交给 diffLines。
 *
 * <p>不补齐的话 `"a\nb"` 与 `"a\nb\n"` 会被判成「1 行删除 + 1 行新增」（jsdiff 把末行的换行当行内容），
 * 而后端口径里这两者是同一个文件。</p>
 */
function withTrailingNewline(text: string): string {
  return text && !text.endsWith('\n') ? text + '\n' : text;
}

/** 从 `start` 处的引号读一个字符串字面量；未闭合时读到结尾。 */
function readStringLiteral(source: string, start: number): {value: string; end: number} {
  let value = '';
  let index = start + 1;
  while (index < source.length) {
    const char = source[index]!;
    if (char === '"') return {value, end: index + 1};
    if (char !== '\\') {
      value += char;
      index++;
      continue;
    }
    const escape = source[index + 1];
    if (escape === undefined) break;
    if (escape === 'u') {
      const hex = source.slice(index + 2, index + 6);
      if (hex.length < 4) break;
      value += String.fromCharCode(parseInt(hex, 16));
      index += 6;
      continue;
    }
    value += SIMPLE_ESCAPES[escape] ?? escape;
    index += 2;
  }
  return {value, end: source.length};
}

function nextMeaningfulChar(source: string, start: number): string | undefined {
  for (let index = start; index < source.length; index++) {
    const char = source[index]!;
    if (char === ' ' || char === '\t' || char === '\n' || char === '\r') continue;
    return char;
  }
  return undefined;
}
