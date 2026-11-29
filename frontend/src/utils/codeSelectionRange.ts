import type {LineCommentRange} from '../types/lineReview';

/**
 * 从当前浏览器文本选区中解析被划选的代码行区间。
 *
 * <p>只在选区完全落在代码预览容器内、非折叠且覆盖 {@code anchorLine} 时返回检测区间；
 * 其余情况一律回落为 {@code { start: anchorLine, end: anchorLine }}，避免旧选区误伤其他行。</p>
 */
export function resolveSelectedLineRange(
  container: HTMLElement,
  selection: Selection | null,
  anchorLine: number,
): LineCommentRange {
  const fallback: LineCommentRange = {start: anchorLine, end: anchorLine};
  if (!selection || selection.isCollapsed || selection.rangeCount === 0) return fallback;

  const range = selection.getRangeAt(0);
  if (!container.contains(range.startContainer) || !container.contains(range.endContainer)) {
    return fallback;
  }

  const startRow = findBoundaryCodeLine(container, range.startContainer, range.startOffset, 'start');
  const endRow = findBoundaryCodeLine(container, range.endContainer, range.endOffset, 'end');
  if (!startRow || !endRow) return fallback;

  let startLine = parseLineNumber(startRow);
  let endLine = parseLineNumber(endRow);
  if (startLine <= 0 || endLine <= 0) return fallback;

  // Chromium 拖选到第 N 行行尾时，常把 endContainer 落到第 N+1 行开头（该行实际选中 0 个字符）
  if (startLine < endLine && range.endContainer !== container) {
    if (isEndBoundaryEmpty(endRow, range.endContainer, range.endOffset)) {
      endLine -= 1;
    }
  }

  // 同理处理首行末尾 0 字符边界：若起点落在首行正文末尾之后，则从下一行起算
  if (startLine < endLine && range.startContainer !== container) {
    if (isStartBoundaryEmpty(startRow, range.startContainer, range.startOffset)) {
      startLine += 1;
    }
  }

  if (startLine > endLine || anchorLine < startLine || anchorLine > endLine) {
    return fallback;
  }
  return {start: startLine, end: endLine};
}

function parseLineNumber(row: HTMLElement): number {
  const raw = Number(row.dataset.line);
  return Number.isInteger(raw) && raw > 0 ? raw : 0;
}

function findBoundaryCodeLine(
  container: HTMLElement,
  node: Node,
  offset: number,
  edge: 'start' | 'end',
): HTMLElement | null {
  if (node === container) {
    const children = container.children;
    if (edge === 'start') {
      for (let index = Math.max(0, offset); index < children.length; index++) {
        const candidate = children[index];
        if (candidate instanceof HTMLElement && candidate.classList.contains('code-line')) return candidate;
      }
      return null;
    }
    for (let index = Math.min(offset - 1, children.length - 1); index >= 0; index--) {
      const candidate = children[index];
      if (candidate instanceof HTMLElement && candidate.classList.contains('code-line')) return candidate;
    }
    return null;
  }

  let current: Element | null = node instanceof Element ? node : node.parentElement;
  while (current && current !== container) {
    if (current instanceof HTMLElement && current.classList.contains('code-line')) return current;
    current = current.parentElement;
  }
  return null;
}

function isEndBoundaryEmpty(endRow: HTMLElement, endContainer: Node, endOffset: number): boolean {
  const endCell = endRow.querySelector('.code-cell');
  if (!endCell) return false;
  if (endCell.contains(endContainer)) {
    const probe = document.createRange();
    probe.setStart(endCell, 0);
    probe.setEnd(endContainer, endOffset);
    return probe.toString().length === 0;
  }
  if (!endRow.contains(endContainer)) return false;
  if (endContainer === endRow) {
    const cellIndex = Array.prototype.indexOf.call(endRow.childNodes, endCell);
    return cellIndex >= 0 && endOffset <= cellIndex;
  }
  // 落在 .code-no / .code-mark 等位于 .code-cell 之前的装饰列中
  return true;
}

function isStartBoundaryEmpty(startRow: HTMLElement, startContainer: Node, startOffset: number): boolean {
  const startCell = startRow.querySelector('.code-cell');
  if (!startCell || (startCell.textContent ?? '').length === 0) return false;
  if (!startCell.contains(startContainer)) return false;
  const probe = document.createRange();
  probe.setStart(startContainer, startOffset);
  probe.setEnd(startCell, startCell.childNodes.length);
  return probe.toString().length === 0;
}
