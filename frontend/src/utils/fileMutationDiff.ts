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
    const type = typeof args.type === 'string' ? args.type : '';
    return wholeFileDiff(args, type, input.newStartLine);
  }

  const hunks = collectEditHunks(args, input);
  if (!hunks.length) return null;

  let totalLines = 0;
  for (const hunk of hunks) {
    totalLines += splitLines(hunk.oldText).length + splitLines(hunk.newText).length;
    if (totalLines > MAX_RENDERED_DIFF_LINES) {
      return {lines: [], note: 'oversize'};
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
  return lines.length ? {lines, note: null} : null;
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
      const item = rawItem as Record<string, any>;
      const type = typeof item.type === 'string' ? item.type : '';
      const sides = editSides(item, type);
      if (!sides) continue;
      const range = input.editRanges?.[index];
      const fallbackSingle = args.edits.length === 1 && !range;
      hunks.push({
        oldText: sides.oldText,
        newText: sides.newText,
        oldStartLine: range ? range.oldStartLine : (fallbackSingle ? input.oldStartLine : undefined),
        newStartLine: range ? range.newStartLine : (fallbackSingle ? input.newStartLine : undefined),
      });
    }
    return hunks;
  }

  const type = typeof args.type === 'string' ? args.type : '';
  const sides = editSides(args, type);
  if (!sides) return [];
  return [{
    oldText: sides.oldText,
    newText: sides.newText,
    oldStartLine: input.oldStartLine,
    newStartLine: input.newStartLine,
  }];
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
 * `edit_file` 的两侧文本，按 `type` 裁掉「这个类型根本不该出现」的一侧。
 *
 * <p>与后端执行语义同口径（`DELETE` 忽略 `newText`、`INSERT_*` 不需要 `oldText`）。
 * 不裁的后果是模型多传一个 `newText`，界面上就凭空长出一段绿色新增行。</p>
 *
 * @return `null` 表示两侧都没有内容，不该渲染 diff 区
 */
function editSides(args: Record<string, any>, type: string): {oldText: string; newText: string} | null {
  const text = (value: unknown): string => (typeof value === 'string' ? value : '');
  const oldText = text(args.oldText ?? args.old_text);
  const newText = text(args.newText ?? args.new_text);
  const sides = type === 'DELETE'
    ? {oldText, newText: ''}
    : type === 'INSERT_BEFORE' || type === 'INSERT_AFTER'
      ? {oldText: '', newText}
      : {oldText, newText};
  return sides.oldText || sides.newText ? sides : null;
}

/**
 * `write_file` 只有一份 `content`，没有「改动前」的文本可比对，因此按单侧新增渲染。
 *
 * <p>`OVERRIDE` 是整份覆盖、旧内容没随参数下发，正文只能表示「写入后的全文」，
 * 必须带 {@code full-rewrite} 说明 —— 否则与头部 `+N −M` 的口径差会被当成统计错误。</p>
 */
function wholeFileDiff(args: Record<string, any>, type: string, newStartLine?: number): MutationDiff | null {
  const content = typeof args.content === 'string' ? args.content : '';
  if (!content) return null;
  const note: MutationDiffNote | null = type === 'OVERRIDE' ? 'full-rewrite' : null;
  const allLines = splitLines(content);
  if (allLines.length > MAX_RENDERED_DIFF_LINES) return {lines: [], note};
  const start = positiveLine(newStartLine);
  const lines = allLines.map((text, index) => ({
    kind: 'add' as const,
    lineNumber: start === null ? null : start + index,
    text,
  }));
  return {lines, note};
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
