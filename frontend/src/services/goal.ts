import http from './interceptor';
import type {Result} from './types';

/**
 * 会话目标（`/goal`）的接口封装。
 *
 * <p>目标是会话级事实，只有这三个入口：读快照、设定、撤销。达成/卡住由后端判定器推进，
 * 前端**不得**自行把目标改成已完成 —— 那是判定器的结论，不是界面的猜测。</p>
 */
export interface SessionGoalVO {
  goalId: number | string;
  sessionId: number | string;
  goalText: string;
  /** COMMAND = 由验收命令判定；REVIEW = 由只读审查判定；MANUAL = 人工验收 */
  acceptKind: string;
  acceptCommand: string | null;
  /** ACTIVE / ACHIEVED / BLOCKED / ABANDONED */
  status: string;
  goalRounds: number;
  lastGap: string | null;
  updateAt: string | null;
}

export const GoalAPI = {
  /** 读会话目标本体（含已结束状态）；没有目标时 data 为 null。 */
  current(sessionId: string | number, signal?: AbortSignal): Promise<Result<SessionGoalVO | null>> {
    return http.get('/session/goal/current', {params: {sessionId}, signal});
  },

  /**
   * 设定或重设目标：重设即覆盖，后端按新目标清零轮次。
   *
   * @param sessionId 目标归属会话
   * @param goalText 目标正文
   * @param acceptReview 未给验收命令时是否由只读审查自动判定；false = 人工验收
   */
  set(sessionId: string | number, goalText: string, acceptReview = false): Promise<Result<SessionGoalVO>> {
    return http.post('/session/goal/set', {sessionId, goalText, acceptReview});
  },

  /** 撤销目标；重复撤销不改变任何事实。 */
  abandon(sessionId: string | number): Promise<Result<void>> {
    return http.delete('/session/goal/abandon', {params: {sessionId}});
  },
};
