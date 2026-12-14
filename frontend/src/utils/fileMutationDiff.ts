/**
 * 文件编辑工具（`edit_file` / `write_file`）的**逐行差异**渲染。
 *
 * <p>只有一份实现：卡片正文的 diff 行全部由这里产出。此前的做法是「`oldText` 逐行标删除、
 * `newText` 逐行标新增」，即两条文本块原样堆叠、从不比较 —— 模型习惯带几行上下文调用，
 * 于是用户看到的永远是「整块红 + 整块绿」，被改的那一行淹没其中，且与同一张卡片头部
 * 由后端整文件 Myers 算出的 `+N −M` 自相矛盾（块内 3 删 3 增 vs 头部 `+1 −1`）。</p>
 *
 * <p>行号口径与 {@code EditLineRange} 一致：行号从 1 起，该侧不存在时后端给 0。
 * 差异行的行号由比较结果的**位置推进**得出，不是「起始行 + 下标」硬推 —— 后者在增删不均匀时必然错位。</p>
 *
 * <p>规模上限：行级 diff 的耗时由编辑距离主导（本机实测 1900 行整块重写 ≈ 610 ms，
 * 局部改一行仍 ≈ 0.4 ms）。渲染是展开时的一次性动作，但不能让一次展开卡住主线程，
 * 因此超过 {@link MAX_RENDERED_DIFF_LINES} 时不再逐行渲染，只给规模说明并指向文件预览。</p>
 */
import {diffLines} from 'diff';
import {parseUnifiedDiff} from './fileDiff';
import {toObject} from './json';
import {normalizeToolName} from './toolMeta';
import {AgentToolName} from './toolNames';

/** 逐行差异的一行；`context` 是未变动的上下文行（真实行号照给，不丢定位），`separator` 为多块编辑之间的断行分隔。 */
export interface MutationDiffLine {
  kind: 'context' | 'add' | 'del' | 'separator';
  lineNumber: number | null;
  text: string;
}

/** 正文不能按逐行差异渲染时，界面必须说明原因，不能静默画一份假的。 */
export type MutationDiffNote = 'oversize' | 'full-rewrite';

/** 一次改动的正文渲染结果。`lines` 为空且 `note` 非空表示「只有说明，没有正文」。 */
export interface MutationDiff {
  lines: MutationDiffLine[];
  note: MutationDiffNote | null;
  /** 需要按 `{executionId}/{recordId}` 现取差异；非空表示正文还没就绪（整份覆盖的旧内容不在入参里）。 */
  patchTarget: {executionId: string; recordId: string} | null;
}

/** 逐行渲染的行数上限；超过即放弃逐行差异（实测 800 行整块重写 ≈ 95 ms）。 */
export const MAX_RENDERED_DIFF_LINES = 600;

/** 差异渲染入参：工具名决定读哪几个参数，行号区间决定正文怎么标号。 */
export interface MutationDiffInput {
  toolName?: string;
  /** 工具入参，JSON 字符串或已解析对象。 */
  query?: unknown;
  oldStartLine?: number;
  newStartLine?: number;
  /** 多处编辑时每处的行号区间，与 `args.edits` 按下标对应。 */
  editRanges?: Array<{oldStartLine?: number; oldEndLine?: number; newStartLine?: number; newEndLine?: number}>;
  /** 编辑记录定位：整份覆盖的旧内容不在入参里，只能按它现取那一次的真实差异。 */
  executionId?: string;
  recordId?: string;
}

/**
 * 把一次工具调用的入参渲染成逐行差异。
 *
 * @return `null` 表示这次调用没有可渲染的文本（历史消息只有行数、失败态、参数非法）
 */
export function buildMutationDiff(input: MutationDiffInput): MutationDiff | null {
  const args = toObject(input.query, {});
  const wholeFile = normalizeToolName(input.toolName) === AgentToolName.WriteFile;
  if (wholeFile) {
    // write_file 的 Schema 字段就叫 type；后端解析不区分大小写。
    return wholeFileDiff(args, asText(args.type).trim().toUpperCase(), input);
  }

  const hunks = collectEditHunks(args, input);
  if (!hunks.length) return null;

  let totalLines = 0;
  for (const hunk of hunks) {
    totalLines += splitLines(hunk.oldText).length + splitLines(hunk.newText).length;
    if (totalLines > MAX_RENDERED_DIFF_LINES) {
      return {lines: [], note: 'oversize', patchTarget: null};
    }
  }

  const lines: MutationDiffLine[] = [];
  for (const [index, hunk] of hunks.entries()) {
    const hunkLines = buildHunkLines(hunk.oldText, hunk.newText, hunk.oldStartLine, hunk.newStartLine);
    if (!hunkLines.length) continue;
    if (lines.length > 0 && index > 0) {
      lines.push({kind: 'separator', lineNumber: null, text: '···'});
    }
    lines.push(...hunkLines);
  }
  return lines.length ? {lines, note: null, patchTarget: null} : null;
}

/**
 * 把一条编辑记录自身的 unified diff 转成行级渲染结果（多 hunk 用分隔行）。
 *
 * <p>行号口径同 {@code mergeFullFileDiff}：删除行给它在旧文件里的行号（新文件已无此行），
 * 新增与上下文行给新文件行号；两侧行号各自独立推进，只有上下文行同时属于两侧。</p>
 *
 * @return `null` 表示差异文本里没有任何 hunk：原样写回时本来就没有改动（头部也是 `+0 −0`），
 *         此时不画一块空正文
 */
export function buildPatchDiff(unifiedDiff: string): MutationDiff | null {
  const hunks = parseUnifiedDiff(unifiedDiff);
  let total = 0;
  for (const hunk of hunks) {
    total += hunk.lines.length;
  }
  if (!total) return null;
  if (total > MAX_RENDERED_DIFF_LINES) return {lines: [], note: 'oversize', patchTarget: null};

  const lines: MutationDiffLine[] = [];
  for (const [index, hunk] of hunks.entries()) {
    if (index > 0) lines.push({kind: 'separator', lineNumber: null, text: '···'});
    let oldLine = hunk.oldStart;
    let newLine = hunk.newStart;
    for (const hunkLine of hunk.lines) {
      if (hunkLine.type === '-') {
        // 删除行只存在于旧文件。
        lines.push({kind: 'del', lineNumber: oldLine++, text: hunkLine.text});
        continue;
      }
      // 新增行与上下文行都在新文件里；旧行号只有上下文行才推进 —— 新增行在旧文件里没有对应行，
      // 跟着推进会让交替出现的增删块把后续删除行的行号越推越远。
      lines.push({kind: hunkLine.type === '+' ? 'add' : 'context', lineNumber: newLine++, text: hunkLine.text});
      if (hunkLine.type === ' ') oldLine++;
    }
  }
  return {lines, note: null, patchTarget: null};
}

interface EditHunk {
  oldText: string;
  newText: string;
  oldStartLine?: number;
  newStartLine?: number;
}

/** 从入参抽取待比较的编辑块；支持 `edits[]` 数组，同时保留顶层单点字段以兼容历史消息。 */
function collectEditHunks(args: Record<string, any>, input: MutationDiffInput): EditHunk[] {
  if (Array.isArray(args.edits)) {
    const hunks: EditHunk[] = [];
    for (const [index, rawItem] of args.edits.entries()) {
      if (!rawItem || typeof rawItem !== 'object') continue;
      const range = input.editRanges?.[index];
      const fallbackSingle = args.edits.length === 1 && !range;
      const hunk = toHunk(rawItem as Record<string, any>,
        range ? range.oldStartLine : (fallbackSingle ? input.oldStartLine : undefined),
        range ? range.newStartLine : (fallbackSingle ? input.newStartLine : undefined));
      if (hunk) hunks.push(hunk);
    }
    return hunks;
  }

  const hunk = toHunk(args, input.oldStartLine, input.newStartLine);
  return hunk ? [hunk] : [];
}

/** 入参里的一项 → 待比较的编辑块；两侧都没有内容时不成立。 */
function toHunk(item: Record<string, any>, oldStartLine?: number, newStartLine?: number): EditHunk | null {
  const type = editTypeOf(item);
  const sides = editSides(item, type);
  if (!sides) return null;
  /*
   * 锚点不以换行结尾时，插入文本的第一段接在锚点行尾、属于锚点那一行，不是新的一行。
   * 模型按工具说明把整行写进 newText（anchor: "a"、newText: "\n新行"）是常见写法，
   * 开头那一段为空就表示「锚点行到此结束」：照原样渲染会在锚点行号上画一条空的绿色新增行，
   * 且比后端算出的 +N 多一行。
   */
  const mergesAnchorLine = type === 'INSERT_AFTER'
    && /^\r?\n/.test(sides.newText) && !endsWithLineBreak(item.anchor);
  const newText = mergesAnchorLine ? sides.newText.replace(/^\r?\n/, '') : sides.newText;
  const start = mergesAnchorLine && typeof newStartLine === 'number' && newStartLine > 0
    ? newStartLine + 1 : newStartLine;
  return {oldText: sides.oldText, newText, oldStartLine, newStartLine: start};
}

/**
 * 一处编辑的类型。
 *
 * <p>Schema 的主字段是 `op`，`type` 只是历史别名；后端 {@code EditType.fromString} 同样不区分大小写。
 * 只认 `type` 的后果是模型按 Schema 传 `op` 时这里读不到类型：`DELETE` 会多画一条新增行、
 * `INSERT_*` 会多画一条删除行，流式阶段连增删行数都不显示。</p>
 */
function editTypeOf(source: Record<string, any>): string {
  const raw = typeof source.op === 'string' ? source.op : asText(source.type);
  return raw.trim().toUpperCase();
}

/** 锚点是否以换行结尾：是的话插入点落在行首，插入文本的第一段就是完整的独立一行。 */
function endsWithLineBreak(value: unknown): boolean {
  return typeof value === 'string' && /[\r\n]$/.test(value);
}

function buildHunkLines(
  oldText: string,
  newText: string,
  oldStartLine?: number,
  newStartLine?: number,
): MutationDiffLine[] {
  const oldStart = positiveLine(oldStartLine);
  const newStart = positiveLine(newStartLine);
  const lines: MutationDiffLine[] = [];
  let oldCursor = oldStart;
  let newCursor = newStart;

  /**
   * 一个差异片段 → 若干行，行号按片段内下标的偏移顺序推进。
   *
   * <p>片段内每行都必须自带自己的偏移：整段共用一个游标值会让同一个片段里的行号全相同。</p>
   */
  const emit = (kind: 'context' | 'add' | 'del', partLines: string[], cursor: number | null): number | null => {
    for (const [offset, text] of partLines.entries()) {
      lines.push({kind, lineNumber: cursor === null ? null : cursor + offset, text});
    }
    return cursor === null ? null : cursor + partLines.length;
  };

  // 末尾换行不是内容差异（不补的话 diffLines 会把它当成末行内容），统一补齐后再比较。
  for (const part of diffLines(withTrailingNewline(oldText), withTrailingNewline(newText))) {
    const partLines = splitLines(part.value);
    if (part.removed) {
      oldCursor = emit('del', partLines, oldCursor);
      continue;
    }
    if (part.added) {
      newCursor = emit('add', partLines, newCursor);
      continue;
    }
    // 未变动：该行两侧都存在，正文按新文件行号标，旧侧游标同步推进。
    newCursor = emit('context', partLines, newCursor);
    oldCursor = oldCursor === null ? null : oldCursor + partLines.length;
  }
  return lines;
}

/**
 * `edit_file` 的两侧文本，按类型裁掉「这个类型根本不该出现」的一侧。
 *
 * <p>与后端执行语义同口径（`DELETE` 忽略 `newText`、`INSERT_*` 不需要 `oldText`）。
 * 不裁的后果是模型多传一个 `newText`，界面上就凭空长出一段绿色新增行。</p>
 *
 * @return `null` 表示两侧都没有内容，不该渲染 diff 区
 */
function editSides(args: Record<string, any>, type: string): {oldText: string; newText: string} | null {
  const oldText = asText(args.oldText ?? args.old_text);
  const newText = asText(args.newText ?? args.new_text);
  const sides = type === 'DELETE'
    ? {oldText, newText: ''}
    : type === 'INSERT_BEFORE' || type === 'INSERT_AFTER'
      ? {oldText: '', newText}
      : {oldText, newText};
  return sides.oldText || sides.newText ? sides : null;
}

/** 字符串入参统一取法：`null` / 数字一律当空串，避免拼出 "undefined" 这种正文。 */
function asText(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

/**
 * `write_file` 的正文。
 *
 * <p>`CREATE` 新建文件、旧侧本来就不存在，「整份入参即新增」与头部 `+N −0` 天然同口径，
 * 直接在本地渲染，一次请求都不发。</p>
 *
 * <p>`OVERRIDE` / `PREPEND` / `APPEND` 都不是「从空文件开始写」，旧内容没随参数下发，
 * 本地随意抹一整块绿就是在编数据（改一行、甚至内容原样写回，都会铺满整份文件）。
 * 这三种按记录标识现取那一次改动的真实差异；取不到时只给说明，绝不画假的正文。</p>
 */
function wholeFileDiff(args: Record<string, any>, type: string, input: MutationDiffInput): MutationDiff | null {
  const content = typeof args.content === 'string' ? args.content : '';
  const locator = patchLocator(input);
  if (type === 'CREATE') {
    if (!content) return null;
    const allLines = splitLines(content);
    if (allLines.length > MAX_RENDERED_DIFF_LINES) {
      return {lines: [], note: 'oversize', patchTarget: null};
    }
    const start = positiveLine(input.newStartLine);
    const lines = allLines.map((text, index) => ({
      kind: 'add' as const,
      lineNumber: start === null ? null : start + index,
      text,
    }));
    return {lines, note: null, patchTarget: null};
  }
  // 待取：正文空着但 `patchTarget` 非空，由组件取完再渲染。
  if (locator) return {lines: [], note: null, patchTarget: locator};
  return {lines: [], note: 'full-rewrite', patchTarget: null};
}

/**
 * 这次调用是否需要按记录现取正文（`write_file` 的非新建类型）。
 *
 * <p>供组件区分两件事：正文还在路上（流式阶段 `recordId` 未下发），与确实没有正文。
 * 两者都表现为 `lines` 为空，但先说一句「取不到」就是误报。</p>
 */
export function needsPatchFetch(toolName?: string, query?: unknown): boolean {
  if (normalizeToolName(toolName) !== AgentToolName.WriteFile) return false;
  const type = asText(toObject(query, {}).type).trim().toUpperCase();
  return type !== '' && type !== 'CREATE';
}

/** 取完整的记录定位；只给一半时拼不出请求地址，当作没给。 */
function patchLocator(input: MutationDiffInput): {executionId: string; recordId: string} | null {
  const executionId = input.executionId;
  const recordId = input.recordId;
  if (!executionId || !recordId) return null;
  return {executionId: String(executionId), recordId: String(recordId)};
}

/** 后端行号：从 1 起，0 表示该侧不存在（此时行号留空，绝不编造）。 */
function positiveLine(line?: number): number | null {
  return typeof line === 'number' && line > 0 ? line : null;
}

/** 按行切分；空文本 0 行，末尾换行只表示该行结束，不多出一条空行。 */
function splitLines(text: string): string[] {
  if (!text) return [];
  const lines = text.replace(/\r\n/g, '\n').split('\n');
  if (lines.length && lines[lines.length - 1] === '') lines.pop();
  return lines;
}

/** 补齐末尾换行：不补的话 `"a\nb"` 与 `"a\nb\n"` 会被判成「1 删 + 1 增」，而它们是同一份内容。 */
function withTrailingNewline(text: string): string {
  if (!text) return '';
  const normalized = text.replace(/\r\n/g, '\n');
  return normalized.endsWith('\n') ? normalized : normalized + '\n';
}
