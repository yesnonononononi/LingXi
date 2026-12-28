/**
 * 终态执行说明（「工作了 12s >」正下方那一行）：取消说明 / 失败原因。
 *
 * <p><b>为什么单独成模块</b>：它与底栏的 `execStatusMeta` 不是同一件事 —— 底栏读轮次摘要
 * （摘要没到就整条不渲染），而这一行只认气泡上的终态标记与轮次状态，历史行 / 实时兜底
 * 都必须出得来。判定是纯函数，组件只负责喂既有派生值，回归用例也有落点。</p>
 */
import {t} from '../i18n';

export interface ExecutionNoticeState {
  /** 权威轮次状态（大写归一）；'' = 未知（历史行缺轮次摘要）。 */
  status: string;
  /** 气泡上的取消标记：停止发生在首个 token 之前时轮次摘要可能还没到。 */
  cancelled?: boolean;
  /** 气泡上的失败标记。 */
  failed?: boolean;
  /** 失败原因全文（轮次提示已单列于 {@code turn.notice}，这里只承载失败原因）；非失败态恒为 ''。 */
  errorReason: string;
}

export interface ExecutionNotice {
  /** 展示文案：取消 = 「执行已取消」；失败 = 原因全文，缺原因时回落「执行失败」。 */
  readonly text: string;
  /** 失败用危险色，其余用次要色。 */
  readonly failed: boolean;
}

/**
 * 这一轮是否需要展示终态说明行，以及说明什么。
 *
 * @param state 全部来自组件既有派生值，函数本身不感知 Vue
 * @returns null = 不是取消 / 失败，不展示
 */
export function resolveExecutionNotice(state: ExecutionNoticeState): ExecutionNotice | null {
  // 失败优先：同时带两个标记只可能是脏数据，原因比「已取消」更值得说。
  if (state.failed === true || state.status === 'FAILED') {
    return {text: state.errorReason.trim() || t('chat.message.executionFailed'), failed: true};
  }
  if (state.cancelled === true || state.status === 'CANCELLED') {
    return {text: t('chat.message.executionCancelled'), failed: false};
  }
  return null;
}
