import type {ChatSession} from '../types/chat';
import type {SubSessionItem} from '../components/chat/SubAgentSidePanel.vue';
import {resolveRootSessionId} from './session';
import {toSubItemStatus} from './subSessionStatus';
import {t} from '../i18n';

/**
 * 由会话的子会话树派生团队协作成员列表（唯一定义处）。
 *
 * <p><b>为什么抽成共用函数</b>：主会话（{@code useChatSubSession.availableSubSessionItems}）
 * 与侧栏对话的团队协作胶囊看的是同一份事实 —— 都是「这个根的团队委派子会话」。
 * 判据若各写一份，排除自身项、名称回落、状态映射三处早晚会一边改一边漏，
 * 于是同一个子代理在右侧面板显示「运行中」、在侧栏胶囊显示「空闲」。</p>
 *
 * <p>口径沿用原实现：根会话自身那一项（{@code id === 根会话 id}）不算成员；
 * 成员名优先后端名字，其次 {@code Agent #<agentId>}，最后回落到通用文案；
 * 展示态一律走 {@link toSubItemStatus}（后端 runStatus + lastOutcome 派生）。</p>
 *
 * @param session 成员所属的根会话（缺失时返回空列表：没有会话就没有团队上下文）
 * @returns 去重后的成员列表（按子会话树顺序，同 id 后者覆盖前者）
 */
export function toSubSessionItems(session: ChatSession | null | undefined): SubSessionItem[] {
  const rootId = resolveRootSessionId(session);
  if (!rootId) return [];

  const map = new Map<string, SubSessionItem>();
  for (const vo of session?.subSessions ?? []) {
    if (vo?.id == null) continue;
    const id = String(vo.id);
    if (id === rootId) continue;
    map.set(id, {
      id: vo.id,
      agentId: vo.agentId,
      agentName: vo.name || (vo.agentId ? `Agent #${vo.agentId}` : t('chat.subSessions.fallbackName')),
      task: vo.name || '',
      status: toSubItemStatus(vo.runStatus, vo.lastOutcome),
      subSession: vo,
      tc: undefined,
    });
  }
  return Array.from(map.values());
}
