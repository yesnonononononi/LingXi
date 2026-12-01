import type {LineCommentRange} from '../types/lineReview';

/** 被解释的那几行加前缀，模型据此知道「问的是这里」，其余行是语境。 */
const SELECTED_PREFIX = '> ';
/** 省略处只留一个记号：上下都在用时，两端都可能被砍。 */
const GAP_MARK = '…';

/** 邻近语境的取法。 */
export interface NearbyContextOptions {
  /** 选区区间（1 起，两端含） */
  readonly range: LineCommentRange;
  /** 选区前后各取多少行 */
  readonly radius: number;
  /** 字符上限；超了先丢远处的行 */
  readonly limit: number;
}

/** 一行语境：行号 + 原文。 */
interface ContextLine {
  readonly no: number;
  readonly text: string;
}

/**
 * 把选区前后的行拼成带行号的语境文本。
 *
 * <p>三个约定，都是为了「模型看到的东西和用户看到的对齐」：</p>
 * <ul>
 *   <li>每行带行号：选区原文里没有行号，模型无从说「第 15 行的 Bean 注解」。</li>
 *   <li>被解释的行前缀 {@code >}：同一段代码在【选中文本】里已经出现过一次，
 *       不标出来模型会把它当两处代码。</li>
 *   <li>超长时先丢远处、保近处，且**优先保选区下方**：代码的解释常靠后面收尾的那几行，
 *       从头砍会先砍掉最要紧的一半；被丢掉的行用 {@code …} 占位，不留空洞。</li>
 * </ul>
 *
 * @param lines 整个文件的各行原文
 * @param options 区间、半径与字符上限
 * @returns 供模型消费的语境文本；区间越界或无可用行时为空串
 */
export function buildNearbyContext(lines: readonly string[], options: NearbyContextOptions): string {
  const {range, radius, limit} = options;
  const selectedStart = Math.max(1, Math.min(range.start, range.end));
  const selectedEnd = Math.min(lines.length, Math.max(range.start, range.end));
  if (limit <= 0 || lines.length === 0 || selectedStart > selectedEnd) {
    return '';
  }
  const from = Math.max(1, selectedStart - radius);
  const to = Math.min(lines.length, selectedEnd + radius);

  const window: ContextLine[] = [];
  for (let no = from; no <= to; no += 1) {
    window.push({no, text: lines[no - 1] ?? ''});
  }
  const isSelected = (line: ContextLine): boolean => line.no >= selectedStart && line.no <= selectedEnd;
  const render = (line: ContextLine): string => `${isSelected(line) ? SELECTED_PREFIX : ''}${line.no} | ${line.text}`;

  // 优先级：选区本身 → 选区下方（近的优先）→ 选区上方（近的优先）
  const ordered = [
    ...window.filter(isSelected),
    ...window.filter(line => line.no > selectedEnd),
    ...window.filter(line => line.no < selectedStart).reverse(),
  ];
  const kept = new Set<number>();
  let used = 0;
  for (const line of ordered) {
    // 行号与分隔符也要占字符，按渲染后的长度记账才不会超出上限
    const cost = render(line).length + 1;
    if (used + cost > limit) break;
    kept.add(line.no);
    used += cost;
  }

  const output: string[] = [];
  let gap = false;
  for (const line of window) {
    if (!kept.has(line.no)) {
      gap = true;
      continue;
    }
    if (gap) {
      output.push(GAP_MARK);
      gap = false;
    }
    output.push(render(line));
  }
  // 尾部被砍同样要留记号，否则看起来像文件就在那里结束
  if (gap) {
    output.push(GAP_MARK);
  }
  return output.join('\n');
}
