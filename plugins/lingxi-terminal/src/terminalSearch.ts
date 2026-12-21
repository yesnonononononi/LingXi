/**
 * 终端缓冲区纯文本搜索（零外部依赖，直接扫描 xterm buffer.active）。
 */

export interface SearchBufferLine {
  translateToString: (trimRight?: boolean) => string;
}

export interface SearchableBuffer {
  readonly length: number;
  getLine: (row: number) => SearchBufferLine | undefined;
}

export interface TerminalSearchMatch {
  readonly row: number;
  readonly startCol: number;
  readonly length: number;
}

/** 在缓冲区内查找所有匹配项（按行列顺序返回），用于高亮与上下跳转。 */
export function findBufferMatches(
  buffer: SearchableBuffer,
  query: string,
  options: {readonly caseSensitive?: boolean; readonly maxMatches?: number} = {},
): TerminalSearchMatch[] {
  const rawQuery = query;
  if (!rawQuery) return [];
  const caseSensitive = Boolean(options.caseSensitive);
  const maxMatches = options.maxMatches ?? 500;
  const needle = caseSensitive ? rawQuery : rawQuery.toLowerCase();
  const matches: TerminalSearchMatch[] = [];

  for (let row = 0; row < buffer.length; row += 1) {
    const line = buffer.getLine(row);
    if (!line) continue;
    const text = line.translateToString(true);
    if (!text) continue;
    const haystack = caseSensitive ? text : text.toLowerCase();
    let offset = 0;
    while (offset <= haystack.length - needle.length) {
      const idx = haystack.indexOf(needle, offset);
      if (idx < 0) break;
      matches.push({row, startCol: idx, length: rawQuery.length});
      if (matches.length >= maxMatches) return matches;
      offset = idx + Math.max(1, needle.length);
    }
  }
  return matches;
}

/** 在当前命中索引的基础上按方向循环切换（+1 下一处，-1 上一处）。 */
export function stepSearchIndex(currentIndex: number, total: number, delta: 1 | -1): number {
  if (total <= 0) return -1;
  if (currentIndex < 0 || currentIndex >= total) {
    return delta > 0 ? 0 : total - 1;
  }
  return (currentIndex + delta + total) % total;
}
