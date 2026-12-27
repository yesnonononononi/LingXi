import {computed, ref, type ComputedRef, type Ref} from 'vue';
import type {ChatSession, SessionSearchHit} from '../../types/chat';
import {locateSessionMessage} from './sessionMessageLocator';

/**
 * 当前会话内的搜索命中定位导航态。
 *
 * <p>状态生命周期约定：
 * <ul>
 *   <li>谁置位：{@link useSessionSearchNav#openSearchResult} 点击携带 {@code matchedMessageIds} 的搜索结果时置位；</li>
 *   <li>谁清除：点导航条关闭、切换至其它会话、新建会话、清空或关闭侧栏搜索栏时由 {@code clearSearchNav} 清除；</li>
 *   <li>清不掉会怎样：仅保留顶栏计数条与消息高亮框，不阻断任何聊天或发送操作，随时可手动关闭或切会话清除。</li>
 * </ul></p>
 */
export interface SessionSearchNavState {
  sessionId: string;
  query: string;
  /** 按时间升序排列（旧 → 新），与聊天流自上而下一致；末位即最新一处命中。 */
  matchedMessageIds: string[];
  /** 当前指向的命中下标（0-based）。 */
  currentIndex: number;
  /** 正在跨分页补拉历史页以定位较早命中的消息。 */
  locating: boolean;
  /** 目标消息超出历史加载上限或无法在当前列表中定位时为 true，用于界面给出明确反馈而非静默无反应。 */
  notFound: boolean;
}

export interface SessionSearchNavOptions {
  localSessions: Ref<ChatSession[]>;
  localActiveId: Ref<string | null>;
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
  messagesContainerRef: Ref<any>;
  selectSession: (id: string, options?: { skipInitialScroll?: boolean }) => Promise<void>;
  closeSubPanel: () => void;
  selectSubSession: (id: string | number | null) => Promise<void>;
  disableAutoScroll: () => void;
}

/**
 * 侧栏搜索结果跳转与会话内「上一处 / 下一处」定位状态机。
 */
export function useSessionSearchNav(options: SessionSearchNavOptions) {
  const {
    localSessions,
    localActiveId,
    currentActiveSession,
    messagesContainerRef,
    selectSession,
    closeSubPanel,
    selectSubSession,
    disableAutoScroll,
  } = options;

  const searchNav = ref<SessionSearchNavState | null>(null);
  let locateVersion = 0;

  /** 当前应当高亮的用户消息 ID（仅在查看对应会话时生效）。 */
  const highlightedMessageId = computed<string | null>(() => {
    const nav = searchNav.value;
    if (!nav || String(localActiveId.value ?? '') !== nav.sessionId) return null;
    return nav.matchedMessageIds[nav.currentIndex] ?? null;
  });

  /** 清除定位导航态并作废在途翻页定位。 */
  const clearSearchNav = (): void => {
    locateVersion++;
    searchNav.value = null;
  };

  /**
   * 定位到当前 {@link searchNav} 指向的用户消息：
   * 若消息不在首屏已加载历史内，按既有轮次游标自动补拉直至命中或历史到底。
   */
  const locateCurrentMatch = async (): Promise<void> => {
    const nav = searchNav.value;
    if (!nav) return;
    const targetId = nav.matchedMessageIds[nav.currentIndex];
    if (!targetId) return;

    const version = ++locateVersion;
    const targetSessionId = nav.sessionId;
    const scrolled = await locateSessionMessage({
      sessionId: targetSessionId,
      targetMessageId: targetId,
      localSessions,
      localActiveId,
      currentActiveSession,
      messagesContainerRef,
      disableAutoScroll,
      isCurrent: () => version === locateVersion,
      onLocatingChange: (locating) => {
        if (searchNav.value && searchNav.value.sessionId === targetSessionId) {
          searchNav.value = {...searchNav.value, locating};
        }
      },
    });
    if (scrolled === null || version !== locateVersion) return;
    if (searchNav.value && searchNav.value.sessionId === targetSessionId) {
      searchNav.value = {...searchNav.value, notFound: !scrolled};
    }
  };

  /**
   * 点击侧栏搜索结果项：
   * - 将未在首屏 100 条内的历史会话先并入本地列表，避免切入后丢失元数据；
   * - 有消息命中时按时间升序排列（旧 → 新）并默认定位到最新一处（末位）；
   * - 仅标题命中（无消息命中）时清空导航条并按正常方式打开会话。
   */
  const openSearchResult = async (hit: SessionSearchHit, query: string): Promise<void> => {
    const sessionId = String(hit.session.id);
    if (!localSessions.value.some(s => String(s.id) === sessionId)) {
      localSessions.value.push(hit.session);
    }

    // 后端按最新在前下发；翻转为旧 → 新，使「上一处(↑)」向上滚、「下一处(↓)」向下滚，初态落最新一处。
    const chronologicalIds: string[] = [];
    const seen = new Set<string>();
    for (let i = hit.matchedMessageIds.length - 1; i >= 0; i--) {
      const id = String(hit.matchedMessageIds[i]);
      if (!id || seen.has(id)) continue;
      seen.add(id);
      chronologicalIds.push(id);
    }

    closeSubPanel();
    await selectSubSession(null);

    if (chronologicalIds.length === 0) {
      clearSearchNav();
      await selectSession(sessionId);
      return;
    }

    const version = ++locateVersion;
    searchNav.value = {
      sessionId,
      query,
      matchedMessageIds: chronologicalIds,
      currentIndex: chronologicalIds.length - 1,
      locating: false,
      notFound: false,
    };

    disableAutoScroll();
    const alreadyActiveWithMessages = String(localActiveId.value ?? '') === sessionId
      && (currentActiveSession.value?.messages?.length ?? 0) > 0;
    if (!alreadyActiveWithMessages) {
      await selectSession(sessionId, {skipInitialScroll: true});
    }
    if (version !== locateVersion) return;
    await locateCurrentMatch();
  };

  /** 上一处（向上滚至更早一条命中，多于 1 处时首尾循环；仅 1 处时无动作）。 */
  const navigatePrev = (): void => {
    const nav = searchNav.value;
    if (!nav || nav.matchedMessageIds.length <= 1) return;
    const total = nav.matchedMessageIds.length;
    const nextIndex = (nav.currentIndex - 1 + total) % total;
    searchNav.value = {...nav, currentIndex: nextIndex, notFound: false};
    void locateCurrentMatch();
  };

  /** 下一处（向下滚至更新一条命中，多于 1 处时首尾循环；仅 1 处时无动作）。 */
  const navigateNext = (): void => {
    const nav = searchNav.value;
    if (!nav || nav.matchedMessageIds.length <= 1) return;
    const total = nav.matchedMessageIds.length;
    const nextIndex = (nav.currentIndex + 1) % total;
    searchNav.value = {...nav, currentIndex: nextIndex, notFound: false};
    void locateCurrentMatch();
  };

  /** 切走会话时，若新目标不是当前导航所属会话则自动清除导航态。 */
  const handleBeforeSwitchSession = (nextSessionId: string): void => {
    if (searchNav.value && searchNav.value.sessionId !== String(nextSessionId)) {
      clearSearchNav();
    }
  };

  return {
    searchNav,
    highlightedMessageId,
    openSearchResult,
    navigatePrev,
    navigateNext,
    clearSearchNav,
    handleBeforeSwitchSession,
  };
}
