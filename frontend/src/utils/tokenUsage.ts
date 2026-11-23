import type {TokenInfo} from '../types/Event';
import type {ChatMessage, ChatTurn} from '../types/chat';

/** 轮次存在时以其为准，避免把另一份气泡统计混进权威摘要。 */
export function resolveTokenUsage(turn: ChatTurn | null | undefined, message: ChatMessage): TokenInfo | null {
  if (turn) {
    return {
      inputTokenCount: turn.inputTokens,
      outputTokenCount: turn.outputTokens,
      totalTokenCount: turn.totalTokens,
      cacheTokens: turn.cacheTokens,
      reasoningTokens: turn.reasoningTokens,
    };
  }
  return message.tokenInfo ?? (message.tokens != null ? { totalTokenCount: message.tokens } : null);
}

/** 缓存与推理已包含在输入、输出内，不能再次计入总量。 */
export function resolveTotalTokens(usage: TokenInfo | null): number | null {
  if (usage?.totalTokenCount != null) return usage.totalTokenCount;
  if (usage?.inputTokenCount != null && usage.outputTokenCount != null) {
    return usage.inputTokenCount + usage.outputTokenCount;
  }
  return null;
}

/** 分母必须是输入量；输入为 0 时命中率没有定义。 */
export function resolveCacheHitRate(usage: TokenInfo | null): number | null {
  if (usage?.cacheTokens == null || usage.inputTokenCount == null || usage.inputTokenCount <= 0) return null;
  return usage.cacheTokens / usage.inputTokenCount;
}

export function resolveUncachedInputTokens(usage: TokenInfo | null): number | null {
  if (usage?.inputTokenCount == null || usage.cacheTokens == null) return null;
  return usage.inputTokenCount - usage.cacheTokens;
}

/** 消息气泡上展示的时序三项；未知项为 null（不渲染该行）。 */
export interface MessageTiming {
  /** 模型用时（毫秒）。 */
  modelMillis: number | null;
  /** 首 token 延迟（毫秒）；非流式没有这项。 */
  firstTokenMillis: number | null;
  /** 输出速度（tokens/秒）。 */
  tokensPerSecond: number | null;
}

/**
 * 消息级时序：**轮次优先**，未终结前回退到该条 AI 消息携带的单轮时序。
 *
 * <p>轮次是终态聚合（含一轮里所有模型调用的累加），快照一到就以它为准；轮次还没终结时
 * `modelMillis` 为空，此时用 AI_MESSAGE 的 {@code metrics} 先显示单轮数据，避免整行空白。
 * 两者都取不到就是 null，展示层隐藏该行。</p>
 *
 * <p>速度只取轮次上的字段（后端算好的加权值）：单轮回退时**不现场做除法**，否则会与
 * token 审计面板的口径分叉。</p>
 *
 * @param turn 该消息所属轮次；可能为 null（历史数据未关联）
 * @param message 消息本身
 */
export function resolveMessageTiming(
  turn: ChatTurn | null | undefined,
  message: ChatMessage,
): MessageTiming | null {
  const turnModel = turn?.modelMillis ?? null;
  const turnFirstToken = turn?.firstTokenMillis ?? null;
  const turnRate = turn?.tokensPerSecond ?? null;
  const live = message.roundMetrics;
  const modelMillis = turnModel ?? (typeof live?.outputMillis === 'number' ? live.outputMillis : null);
  const firstTokenMillis = turnFirstToken
    ?? (typeof live?.firstTokenMillis === 'number' ? live.firstTokenMillis : null);
  if (modelMillis == null && firstTokenMillis == null && turnRate == null) return null;
  return { modelMillis, firstTokenMillis, tokensPerSecond: turnRate };
}
