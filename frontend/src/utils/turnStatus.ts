import type {ChatTurn} from '../types/chat';
import {t} from '../i18n';

/**
 * 轮次业务状态判定（唯一定义处）。
 *
 * <p>来源：后端 `TurnVO.status`（`types/chat.ts` 的 `ChatTurn['status']`）。此前同一组字面量
 * `'ACCEPTED' | 'RUNNING' | 'WAITING'` 与 `'FAILED'` 在 `ChatMessageItem.vue` 散落三处分别硬编码，
 * 改词表时必然漏改。这里收成一张表，判定语义与展示文案绑定，避免两处各自维护。</p>
 *
 * <p>为什么用 `as const` + 派生联合类型而不是 `enum`：项目 `tsconfig` 开了
 * `erasableSyntaxOnly`，`enum` 属于不可擦除语法，编译不通过。</p>
 */

/** 「进行中」三态：已受理未开始 / 执行中 / 挂起等审批。后端尚未下发终结事件。 */
export const ACTIVE_TURN_STATUSES = ['ACCEPTED', 'RUNNING', 'WAITING'] as const;

/** 已落定的轮次不再被迟到的工具状态重新打开。 */
export const TERMINAL_TURN_STATUSES = ['COMPLETED', 'FAILED', 'CANCELLED'] as const;

/** 全部轮次状态（写回消息前用来判「这是不是一个后端真给过的状态」）。 */
export const TURN_STATUSES: readonly string[] = [...ACTIVE_TURN_STATUSES, ...TERMINAL_TURN_STATUSES];

/** 轮次状态 → i18n key。`Record` 而非 Map：键集合由 `TurnVO['status']` 约束，漏词编译即报错。 */
const TURN_STATUS_KEYS: Record<ChatTurn['status'], string> = {
  ACCEPTED: 'turn.status.accepted',
  RUNNING: 'turn.status.running',
  WAITING: 'turn.status.waiting',
  COMPLETED: 'turn.status.completed',
  FAILED: 'turn.status.failed',
  CANCELLED: 'turn.status.cancelled'
};

/** 该轮次是否处于「后端尚未下发终结事件」的活跃期。 */
export const isActiveTurnStatus = (status: string): boolean =>
  (ACTIVE_TURN_STATUSES as readonly string[]).includes(status);

export const isTerminalTurnStatus = (status: string): boolean =>
  (TERMINAL_TURN_STATUSES as readonly string[]).includes(status);

/**
 * 该轮次是否「正常完成」（COMPLETED）。
 *
 * <p>与 {@link isTerminalTurnStatus} 的区别：失败/取消也是终态，但它们的下文不可信。
 * 需要「这一轮真正跑完、可以接着往下猜」的场景（如指令预测）必须用这个，不能用终态。</p>
 */
export const isCompletedTurnStatus = (status: string): boolean => status === 'COMPLETED';

/** 该轮次是否已失败（用于附上失败原因全文）。 */
export const isFailedTurnStatus = (status: string): boolean => status === 'FAILED';

/**
 * 这一轮能否作为分叉点：轮次身份到位，且该轮次已终结。
 *
 * <p><b>判据只看这一轮，不看会话</b>：分叉复制的是「分叉点及之前」的历史，会话里之后还在跑的
 * 轮次与它无关。早先这里读的是会话级「是否生成中」，于是同会话任意一轮在跑、或前端本地运行态
 * 与库不同步时，页面上所有历史轮次的按钮一起变灰 —— 早已完成的那一轮反而无从分叉。</p>
 *
 * <p>未终结的轮次不能分叉：消息与工具卡片还在流式写入，复制到的是半轮历史。后端
 * `SessionBranchValidator` 用同一判据拒绝，两侧不得各写一套。</p>
 */
export const isBranchableTurn = (turnId: string | null | undefined, status: string): boolean =>
  Boolean(turnId) && isTerminalTurnStatus(status);

/** 轮次状态文案；未收录的未知状态原样回显，不臆断。 */
export const turnStatusLabel = (status: ChatTurn['status']): string => {
  const key = TURN_STATUS_KEYS[status];
  return key ? t(key) : status;
};

/**
 * 字符串归一成已收录的轮次状态；未收录返回 null。
 *
 * <p>用于「拿事件/摘要上的状态串去查文案表」的场景：直接 `as` 断言等于把未收录的脏值
 * 塞进 `Record` 索引，查到 undefined 后再被 `turnStatusLabel` 原样回显成界面文案。</p>
 */
export const toTurnStatus = (status: string): ChatTurn['status'] | null =>
  (TURN_STATUSES as readonly string[]).includes(status) ? status as ChatTurn['status'] : null;
