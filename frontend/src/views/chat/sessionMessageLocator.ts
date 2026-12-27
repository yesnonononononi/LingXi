import {nextTick, type ComputedRef, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import type {ChatMessage, ChatSession} from '../../types/chat';
import {mergeTurns, mergeTurnViews, synthesizeFailedTurnBubbles} from '../../utils/session';
import {upsertTurnViewIntoMessages} from './blockProjection';
import {attachPromptCards} from '../../utils/toolCallCard';

/** 跨历史分页自动补拉页数上限（单页 100 轮，上限 20 页 = 2000 轮），避免异常游标死循环。 */
const MAX_LOCATE_HISTORY_PAGES = 20;
const LOCATE_HISTORY_PAGE_SIZE = 100;

export const hasMessageById = (messages: readonly ChatMessage[] | undefined, targetId: string): boolean =>
  Boolean(messages?.some(m => String(m.serverMessageId ?? '') === targetId || String(m.id) === targetId));

export interface LocateSessionMessageParams {
  sessionId: string;
  targetMessageId: string;
  localSessions: Ref<ChatSession[]>;
  localActiveId: Ref<string | null>;
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
  messagesContainerRef: Ref<any>;
  disableAutoScroll: () => void;
  /** 返回 false 表示本次定位已被更新的跳转或切会话作废，应立即中断。 */
  isCurrent: () => boolean;
  /** 跨分页补拉开始/结束回调（可选）。 */
  onLocatingChange?: (locating: boolean) => void;
}

/**
 * 在指定会话内精准定位并滚动到目标用户消息：
 * 若目标消息尚未加载到当前消息数组中，按既有轮次游标自动补拉历史页直至命中或到底，
 * 随后关闭自动吸底并调用虚拟滚动器的两拍精准定位。
 *
 * @returns 是否成功滚动定位到目标消息（中途作废返回 null）
 */
export async function locateSessionMessage(params: LocateSessionMessageParams): Promise<boolean | null> {
  const {
    sessionId,
    targetMessageId,
    localSessions,
    localActiveId,
    currentActiveSession,
    messagesContainerRef,
    disableAutoScroll,
    isCurrent,
    onLocatingChange,
  } = params;

  disableAutoScroll();

  const findSession = (): ChatSession | undefined =>
    localSessions.value.find(s => String(s.id) === sessionId);

  let session = findSession();
  if (!session) return false;

  if (!hasMessageById(session.messages, targetMessageId) && session.hasMoreMessages && session.nextMessageCursor) {
    onLocatingChange?.(true);
    try {
      for (let page = 0; page < MAX_LOCATE_HISTORY_PAGES; page++) {
        if (!isCurrent() || String(localActiveId.value ?? '') !== sessionId) return null;
        session = findSession();
        if (!session || hasMessageById(session.messages, targetMessageId)) break;
        if (!session.hasMoreMessages || !session.nextMessageCursor) break;

        const historyRevision = session.historyRevision;
        const res = await chatApi.fetchSessionMessages(
          session.id,
          session.nextMessageCursor,
          LOCATE_HISTORY_PAGE_SIZE,
        );
        if (!isCurrent() || String(localActiveId.value ?? '') !== sessionId) return null;
        session = findSession();
        if (!session || historyRevision !== session.historyRevision || !res.ok) break;

        session.turns = mergeTurns(session.turns, res.data.turns);
        session.turnViews = mergeTurnViews(session.turnViews, res.data.turnViews);
        for (const view of Object.values(res.data.turnViews ?? {})) {
          if (view) upsertTurnViewIntoMessages(session.messages, view);
        }
        attachPromptCards(session.messages, res.data.promptCards ?? []);
        session.messages = synthesizeFailedTurnBubbles(session.messages, session.turns);
        session.hasMoreMessages = res.data.hasMore;
        session.nextMessageCursor = res.data.nextCursor;
      }
    } finally {
      if (isCurrent()) {
        onLocatingChange?.(false);
      }
    }
  }

  if (!isCurrent() || String(localActiveId.value ?? '') !== sessionId) return null;
  disableAutoScroll();
  await nextTick();
  if (!isCurrent() || String(localActiveId.value ?? '') !== sessionId) return null;

  const current = currentActiveSession.value;
  if (!current || String(current.id) !== sessionId) return null;
  return Boolean(messagesContainerRef.value?.scrollToMessage?.(targetMessageId));
}
