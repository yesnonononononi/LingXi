/**
 * 运行中终端命令的输出增量。
 *
 * <p>与 {@code BACKGROUND_TASK_OUTPUT} 的区别在身份：后台任务用 {@code Task} 主键，
 * 前台命令是某次工具调用的一部分，身份是模型下发的 {@code toolCallId}。两者不复用事件名，
 * 因为后台的增量可以按 id 回查快照，而前台命令终态后没有独立快照可查。</p>
 */
export const TERMINAL_OUTPUT = 'TERMINAL_OUTPUT';

export interface TerminalOutput {
  rootSessionId: string;
  toolCallId: string;
  /** {@code chunk} 首字符在整条输出中的下标，界面据此与已渲染文本对齐。 */
  offset: number;
  chunk: string;
}

const isId = (value: unknown): value is string => typeof value === 'string' && /^[1-9]\d*$/.test(value);

const toCount = (value: unknown): number | null => {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value >= 0 ? value : null;
  if (typeof value === 'string' && /^\d+$/.test(value)) return Number(value);
  return null;
};

/**
 * 校验并归一一条前台命令输出增量。
 *
 * @return 归一后的增量（{@code offset} 已是数字），形状不合法时返回 {@code null}
 */
export function readTerminalOutput(value: unknown): TerminalOutput | null {
  if (!value || typeof value !== 'object') return null;
  const event = value as Record<string, unknown>;
  const offset = toCount(event.offset);
  if (!isId(event.rootSessionId)) return null;
  if (typeof event.toolCallId !== 'string' || event.toolCallId.length === 0) return null;
  if (typeof event.chunk !== 'string' || event.chunk.length === 0 || offset === null) return null;
  return {rootSessionId: event.rootSessionId, toolCallId: event.toolCallId, offset, chunk: event.chunk};
}
