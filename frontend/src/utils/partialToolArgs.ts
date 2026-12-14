/**
 * 流式工具参数的累积、抽取与行级统计。
 *
 * <p>为什么在前端算：`edit_file` 的增删行数在参数还在生成时只有前端拿得到（后端要等文件落盘后
 * 才做整文件 diff）。分片由框架按 `partialArgsOffset` 逐帧下发，本模块负责把分片拼回参数文本、
 * 从中抽出 `edits` 数组里每一项的 `oldText` / `newText`，再逐项算「块内差异」的行数并求和。</p>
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

/**
 * `edits` 数组中一项的扫描结果。
 *
 * <p>`Seen` 与 `Closed` 是流式口径的判据，缺了它们就没法区分「这一侧真的是空的」和
 * 「这一侧还没开始吐」：前者该算数字，后者算出来是假的整段删除。</p>
 */
export interface EditItemScan {
  oldText: string;
  newText: string;
  /** 该侧是否已经出现过（出现 ≠ 有内容：`""` 也是出现过） */
  oldTextSeen: boolean;
  newTextSeen: boolean;
  /** 该侧字符串字面量是否已闭合；未闭合时末行随时会被续写 */
  oldTextClosed: boolean;
  newTextClosed: boolean;
  /** 本项类型（`op`，老消息里可能是 `type`）；未到达或不完整时为 null（此时按 REPLACE 两侧都需要的严格口径处理） */
  editType: string | null;
}

/** 参数扫描结果：`edits` 里已经出现的各项，按顺序。 */
export interface EditArgScan {
  items: EditItemScan[];
}

/** 超过该行数不再做真实 diff：逐帧重算会把主线程拖住。 */
export const MAX_DIFF_LINES = 2000;

/** JSON 字符串里需要还原的简单转义；其余（含 `\uXXXX`）单独处理。 */
const SIMPLE_ESCAPES: Record<string, string> = {
  n: '\n', t: '\t', r: '\r', b: '\b', f: '\f', '"': '"', '\\': '\\', '/': '/'
};

/** 每一项里感兴趣的字面量键：两个文本块 + 决定「哪一侧本来就该有内容」的编辑类型 + 插入锚点。 */
const SCANNED_KEYS = ['oldText', 'newText', 'op', 'type', 'anchor'];

/** 编辑列表所在的顶层键。 */
const EDITS_KEY = 'edits';

const INSERT_TYPES = ['INSERT_BEFORE', 'INSERT_AFTER'];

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
 * 从**可能不完整**的工具参数里抽出 `edits` 各项的 `oldText` / `newText` 与流式口径需要的状态。
 *
 * <p>流式参数随时可能停在任意位置（字符串未闭合、转义符被劈成两半、`\uXXXX` 只到了一半），
 * 所以不能交给严格 JSON 解析，这里按字符扫描：只认顶层 `edits` 数组里每个对象的直接键，
 * 未闭合的字符串按「当前已到达的部分」算。</p>
 *
 * <p>另一侧「本来就该有」由本项类型（Schema 主字段 `op`，历史别名 `type`）决定，与后端执行语义一致：
 * `DELETE` 忽略 `newText`，`INSERT_*` 不需要 `oldText`。</p>
 */
export function scanEditArgs(rawArgs: string): EditArgScan {
  const source = rawArgs ?? '';
  const items: Array<Record<string, {value: string; closed: boolean}>> = [];
  let depth = 0;
  let editsDepth: number | null = null;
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
      // 编辑项对象在数组内再深一层：只收它的直接键。
      if (editsDepth !== null && depth === editsDepth + 1 && pendingKey !== null
        && SCANNED_KEYS.includes(pendingKey) && items.length) {
        items[items.length - 1]![pendingKey] = literal;
      }
      pendingKey = null;
      continue;
    }
    if (char === '[' && depth === 1 && pendingKey === EDITS_KEY) {
      depth++;
      editsDepth = depth;
      pendingKey = null;
      index++;
      continue;
    }
    if (char === '{' || char === '[') {
      depth++;
      if (char === '{' && editsDepth !== null && depth === editsDepth + 1) items.push({});
      pendingKey = null;
      index++;
      continue;
    }
    if (char === '}' || char === ']') {
      if (depth === editsDepth) editsDepth = null;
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
  return {items: items.map(toItemScan)};
}

function toItemScan(found: Record<string, {value: string; closed: boolean}>): EditItemScan {
  // 类型本身没闭合时不敢断言运行语义（"DEL" 可能是 DELETE，也可能是别的前缀），退回严格口径。
  // 主字段是 `op`，`type` 只是历史别名；后端解析不区分大小写，这里也统一成大写再比对。
  const rawType = found.op?.closed ? found.op.value : found.type?.closed ? found.type.value : null;
  const editType = rawType === null ? null : rawType.trim().toUpperCase();
  const oldTextExpected = !INSERT_TYPES.includes(editType ?? '');
  const newTextExpected = editType !== 'DELETE';
  const oldLiteral = found.oldText;
  const newLiteral = found.newText;
  const rawNewText = newTextExpected ? newLiteral?.value ?? '' : '';
  // 与 fileMutationDiff 同口径：INSERT_AFTER 的锚点不以换行结尾时，newText 开头的换行是替锚点收尾，不算独立新增行。
  const mergesAnchorLine = editType === 'INSERT_AFTER'
    && Boolean(found.anchor?.closed)
    && !/[\r\n]$/.test(found.anchor!.value)
    && /^\r?\n/.test(rawNewText);
  const newText = mergesAnchorLine ? rawNewText.replace(/^\r?\n/, '') : rawNewText;

  return {
    oldText: oldTextExpected ? oldLiteral?.value ?? '' : '',
    newText,
    oldTextSeen: !oldTextExpected || oldLiteral !== undefined,
    newTextSeen: !newTextExpected || newLiteral !== undefined,
    oldTextClosed: !oldTextExpected || Boolean(oldLiteral?.closed),
    newTextClosed: !newTextExpected || Boolean(newLiteral?.closed),
    editType,
  };
}

/**
 * 流式口径的增删行数：各项可信数字之和。
 *
 * <p>参数还在生成时有两件事不能当真：该有内容的那一侧可能还没开始吐（此刻算出来是「整段删除」，
 * 下一帧又一路回退），以及两侧文本都还没收尾。所以每一项只在「该出现的一侧已经出现且确实有内容」
 * 时才计入；前面已吐完的项不会因为最后一项还在生成而消失。</p>
 *
 * <p><b>为什么不去掉未闭合的末行</b>：把最后半行截掉看似能消掉「半行先算 +1/−1、吐完又消失」的抖动，
 * 但它会让旧侧那一整段变成「删除」——错得更离谱。半行抖动是流式 diff 的固有收敛过程，
 * 由生产端节流弱化，不在统计口径上做手脚。</p>
 *
 * @return null 表示此刻还没有可信数字；调用方应当什么都不写，而不是写 0
 */
export function streamEditLineStat(scan: EditArgScan): EditLineStat | null {
  return sumStats(scan.items.map(itemStreamStat));
}

/** 完整入参的精确口径；两侧都没有内容的项不计，全都没有时返回 null。 */
export function editsDiffStat(items: EditItemScan[]): EditLineStat | null {
  return sumStats(items.map(item => (item.oldText || item.newText ? blockDiffStat(item.oldText, item.newText) : null)));
}

function itemStreamStat(scan: EditItemScan): EditLineStat | null {
  if (!scan.oldTextSeen || !scan.newTextSeen) return null;
  // 该侧出现过但一个字都还没到（未闭合的空串）：差异是「参数没写完」造成的，不是编辑的形状。
  if (!scan.oldTextClosed && !scan.oldText) return null;
  if (!scan.newTextClosed && !scan.newText) return null;
  if (!scan.oldText && !scan.newText) return null;
  return blockDiffStat(scan.oldText, scan.newText);
}

function sumStats(stats: Array<EditLineStat | null>): EditLineStat | null {
  let total: EditLineStat | null = null;
  for (const stat of stats) {
    if (!stat) continue;
    total = total
      ? {plus: total.plus + stat.plus, minus: total.minus + stat.minus, degraded: total.degraded || stat.degraded}
      : stat;
  }
  return total;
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

/** 从 `start` 处的引号读一个字符串字面量；未闭合时读到结尾并标记 `closed: false`。 */
function readStringLiteral(source: string, start: number): {value: string; end: number; closed: boolean} {
  let value = '';
  let index = start + 1;
  while (index < source.length) {
    const char = source[index]!;
    if (char === '"') return {value, end: index + 1, closed: true};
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
  return {value, end: source.length, closed: false};
}

function nextMeaningfulChar(source: string, start: number): string | undefined {
  for (let index = start; index < source.length; index++) {
    const char = source[index]!;
    if (char === ' ' || char === '\t' || char === '\n' || char === '\r') continue;
    return char;
  }
  return undefined;
}
