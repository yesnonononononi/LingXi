/**
 * 统一差异 ↔ 全文的行级合并（预览面板唯一实现）。
 *
 * <p>后端只下发 unified diff（带 3 行上下文），而面板要展示「完整文件 + 本次改动嵌入」。
 * 于是分工固定：diff 的 hunk 决定哪些行是增/删，文件全文提供其余上下文行与真实行号。
 * 两侧都不可省——只靠 diff 还原不出未变更行，只靠全文无法区分改动行。</p>
 *
 * <p>行号口径：新增/上下文行给新文件行号；删除行给它在旧文件里的行号（该行在新文件中已不存在）。</p>
 *
 * <p>全文一律是新文件，所以 hunk 在全文里的落点只能取 `+` 侧起始行（{@code newStart}）；
 * 取 {@code oldStart} 会忽略前面 hunk 造成的行数增减，从第二个 hunk 起整段偏移。</p>
 */

/** 合并后的一行。 */
export interface MergedDiffLine {
  kind: 'context' | 'add' | 'del';
  /** 行号；无法确定时为 null（解析失败或行数与全文不匹配）。 */
  lineNumber: number | null;
  text: string;
}

interface DiffHunkLine {
  type: ' ' | '+' | '-';
  text: string;
}

interface DiffHunk {
  oldStart: number;
  newStart: number;
  lines: DiffHunkLine[];
}

const HUNK_HEADER = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/;

/** 解析 unified diff 的 hunk；无法识别的行（如 `\ No newline at end of file`）直接忽略。 */
export function parseUnifiedDiff(unifiedDiff: string): DiffHunk[] {
  if (!unifiedDiff) return [];
  const hunks: DiffHunk[] = [];
  let current: DiffHunk | null = null;
  for (const line of unifiedDiff.split('\n')) {
    const header = HUNK_HEADER.exec(line);
    if (header) {
      current = { oldStart: Number(header[1]), newStart: Number(header[2]), lines: [] };
      hunks.push(current);
      continue;
    }
    if (!current) continue;
    if (line.startsWith('\\')) continue;
    const marker = line.charAt(0);
    if (marker === '+' || marker === '-' || marker === ' ') {
      current.lines.push({ type: marker, text: line.slice(1) });
    }
  }
  return hunks;
}

/**
 * 把 unified diff 合并进文件全文，得到可直接逐行渲染的结果。
 *
 * <p>全文未必就是这个差异的新侧（记录之后文件又被改过，`latest` 档尤其常见），所以每个 hunk
 * 合并前都跟全文同位置对一次新侧文本。对不上就只按差异自己的文本渲染、新侧行号留空，
 * 不假装知道那几行落在文件的哪一位。</p>
 */
export function mergeFullFileDiff(fullText: string, unifiedDiff: string): MergedDiffLine[] {
  const fullLines = splitPreviewLines(fullText);
  const merged: MergedDiffLine[] = [];
  let cursor = 0;

  for (const hunk of parseUnifiedDiff(unifiedDiff)) {
    const hunkStart = Math.max(hunk.newStart - 1, 0);
    // hunk 之前的行原样保留。
    while (cursor < hunkStart && cursor < fullLines.length) {
      merged.push({ kind: 'context', lineNumber: cursor + 1, text: fullLines[cursor]! });
      cursor++;
    }
    const hunkLines = dropEofSentinel(hunk.lines, hunkStart, fullLines.length);
    const aligned = cursor === hunkStart && matchesNewSide(fullLines, hunkStart, hunkLines);
    let oldLineNumber = hunk.oldStart;
    let position = cursor;
    for (const line of hunkLines) {
      if (line.type === '-') {
        merged.push({ kind: 'del', lineNumber: oldLineNumber, text: line.text });
        oldLineNumber++;
        continue;
      }
      const kind = line.type === '+' ? 'add' : 'context';
      // 旧行号只由上下文行推进：新增行在旧文件里没有对应行，跟着推进会把后续删除行推远。
      // 这一步必须在失配分支之外：失配的 hunk 里上下文行照样占旧文件的一行，
      // 漏推进会让本 hunk 之后所有删除行的旧行号整体前移。
      if (kind === 'context') oldLineNumber++;
      if (aligned) {
        // 新增与上下文行都真实存在于全文里，文本以全文为准，避免行尾差异造成重复标注。
        merged.push({ kind, lineNumber: position + 1, text: fullLines[position] ?? line.text });
      } else {
        merged.push({ kind, lineNumber: null, text: line.text });
      }
      position++;
    }
    cursor = position;
  }

  while (cursor < fullLines.length) {
    merged.push({ kind: 'context', lineNumber: cursor + 1, text: fullLines[cursor]! });
    cursor++;
  }
  return merged;
}

/**
 * 只有差异、没有当前全文时的逐行渲染。
 *
 * <p>文件已不在磁盘上（本轮删掉的、或事后被别处删掉的）时拿不到全文可对齐，但记录里的差异仍是
 * 这次改动的凭据：照差异本身渲染，别让「记录还在、文件没了」退化成空面板。</p>
 *
 * <p>行号口径与 {@link mergeFullFileDiff} 一致：删除行给它在旧文件里的行号，新增与上下文行给
 * 新文件行号，两侧游标各自独立推进。差异里没出现的行无从得知，所以只画 hunk 内的行。</p>
 */
export function mergeDiffOnly(unifiedDiff: string): MergedDiffLine[] {
  const merged: MergedDiffLine[] = [];
  for (const hunk of parseUnifiedDiff(unifiedDiff)) {
    let oldLineNumber = hunk.oldStart;
    let newLineNumber = hunk.newStart;
    for (const line of hunk.lines) {
      if (line.type === '-') {
        merged.push({ kind: 'del', lineNumber: oldLineNumber, text: line.text });
        oldLineNumber++;
        continue;
      }
      // 新增行只推进新侧，旧行号只有上下文行才动：让新增行也推进旧行号，交替增删块里
      // 后续删除行的行号会被越推越远。
      merged.push({ kind: line.type === '+' ? 'add' : 'context', lineNumber: newLineNumber, text: line.text });
      newLineNumber++;
      if (line.type === ' ') oldLineNumber++;
    }
  }
  return merged;
}

/** 该 hunk 的新侧（上下文行 + 新增行）是否与全文同位置逐行相同。 */
function matchesNewSide(fullLines: string[], hunkStart: number, hunkLines: DiffHunkLine[]): boolean {
  let position = hunkStart;
  for (const line of hunkLines) {
    if (line.type === '-') continue;
    if (fullLines[position] !== line.text) return false;
    position++;
  }
  return true;
}

/**
 * 去掉 hunk 末尾的「文件末换行哨兵行」。
 *
 * <p>旧口径的差异生成把文件末换行也算成一行，hunk 末尾会多一条内容为空的上下文行；
 * 全文按真实行切分，没有这一行。留着它逐行比对必然失配，整个 hunk 的行号会退化成空。
 * 只有它确实越过全文末行时才算哨兵 —— 全文里真有这一行时它就是普通空行，不能删。</p>
 */
function dropEofSentinel(hunkLines: DiffHunkLine[], hunkStart: number, fullLineCount: number): DiffHunkLine[] {
  const last = hunkLines[hunkLines.length - 1];
  if (!last || last.type !== ' ' || last.text !== '') return hunkLines;
  const newSideCount = hunkLines.filter(line => line.type !== '-').length;
  return hunkStart + newSideCount > fullLineCount ? hunkLines.slice(0, -1) : hunkLines;
}

/** 全文按行切分；末尾换行只表示文件结束，不多出一条空行。 */
function splitPreviewLines(text: string): string[] {
  const normalized = text.replace(/\r\n/g, '\n');
  const lines = normalized.split('\n');
  if (lines.length && lines[lines.length - 1] === '') lines.pop();
  return lines;
}

/** 未改动上下文超过该行数时，自动折叠（首部、相邻改动块之间、尾部均适用）。 */
export const DEFAULT_DIFF_FOLD_THRESHOLD = 35;

/** 折叠区间靠近改动块一侧保留的上下文行数（与 unified diff 默认 3 行一致）。 */
export const DEFAULT_DIFF_FOLD_CONTEXT = 3;

/** 折叠区间单次增量披露的默认行数。 */
export const DEFAULT_DIFF_FOLD_STEP = 10;

/** 单个折叠区间在上下边缘已增量披露的行数（top 向下披露，bottom 向上披露）。 */
export interface DiffFoldReveal {
  top?: number;
  bottom?: number;
}

export type DiffFoldZone = 'head' | 'mid' | 'tail';

export type DiffDisplayItem =
  | { kind: 'line'; index: number; line: MergedDiffLine }
  | {
    kind: 'fold';
    id: string;
    zone: DiffFoldZone;
    startIndex: number;
    endIndex: number;
    lineCount: number;
    startLineNumber: number | null;
    endLineNumber: number | null;
  };

export interface BuildDiffDisplayOptions {
  /** 触发折叠的间隔阈值（严格大于该值才折叠，默认 35）。 */
  threshold?: number;
  /** 靠近改动块一侧保留的上下文行数（默认 3）。 */
  context?: number;
  /** 各折叠区间已增量披露的行数（按稳定折叠 ID 索引）。 */
  partialReveals?: ReadonlyMap<string, DiffFoldReveal>;
}

/**
 * 将合并后的差异行转为可渲染序列：首部（首个改动块前）、相邻两个改动块之间、
 * 尾部（末个改动块后）的未改动上下文严格超过阈值时，保留靠近改动块的若干上下文行，
 * 其余部分收起为可展开占位条目。
 *
 * <p>整份文件没有任何改动行时不折叠；每条普通行保留原始下标 {@code index}，
 * 直接对齐整份高亮后的 {@code diffLineHtml}。折叠 ID 仅由初始折叠边界决定，
 * 增量向上/向下披露后仍保持稳定。</p>
 */
export function buildDiffDisplayItems(
  lines: readonly MergedDiffLine[],
  expandedFoldIds?: ReadonlySet<string>,
  options?: BuildDiffDisplayOptions,
): DiffDisplayItem[] {
  const threshold = options?.threshold ?? DEFAULT_DIFF_FOLD_THRESHOLD;
  const context = Math.max(0, options?.context ?? DEFAULT_DIFF_FOLD_CONTEXT);
  const partialReveals = options?.partialReveals;
  const items: DiffDisplayItem[] = [];

  let i = 0;
  while (i < lines.length) {
    const current = lines[i]!;
    if (current.kind !== 'context') {
      items.push({ kind: 'line', index: i, line: current });
      i++;
      continue;
    }

    const runStart = i;
    while (i < lines.length && lines[i]!.kind === 'context') i++;
    const runEnd = i;
    const isAllContext = runStart === 0 && runEnd === lines.length;
    const gapLength = runEnd - runStart;

    if (!isAllContext && gapLength > threshold) {
      const zone: DiffFoldZone = runStart === 0 ? 'head' : runEnd === lines.length ? 'tail' : 'mid';
      const baseFoldStart = zone === 'head' ? runStart : runStart + context;
      const baseFoldEnd = zone === 'tail' ? runEnd : runEnd - context;
      const id = `${zone}-${baseFoldStart}-${baseFoldEnd}`;
      if (baseFoldEnd > baseFoldStart && !expandedFoldIds?.has(id)) {
        const reveal = partialReveals?.get(id);
        const topReveal = Math.max(0, reveal?.top ?? 0);
        const bottomReveal = Math.max(0, reveal?.bottom ?? 0);
        const foldStart = Math.min(baseFoldEnd, baseFoldStart + topReveal);
        const foldEnd = Math.max(foldStart, baseFoldEnd - bottomReveal);
        if (foldEnd > foldStart) {
          for (let k = runStart; k < foldStart; k++) {
            items.push({ kind: 'line', index: k, line: lines[k]! });
          }
          items.push({
            kind: 'fold',
            id,
            zone,
            startIndex: foldStart,
            endIndex: foldEnd,
            lineCount: foldEnd - foldStart,
            startLineNumber: lines[foldStart]!.lineNumber,
            endLineNumber: lines[foldEnd - 1]!.lineNumber,
          });
          for (let k = foldEnd; k < runEnd; k++) {
            items.push({ kind: 'line', index: k, line: lines[k]! });
          }
          continue;
        }
      }
    }

    for (let k = runStart; k < runEnd; k++) {
      items.push({ kind: 'line', index: k, line: lines[k]! });
    }
  }

  return items;
}
