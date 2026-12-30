import type {ChatMessage} from '../../types/chat';
import {useVirtualScroll} from '../../composables/useVirtualScroll';
import {
  DEFAULT_OVERSCAN_PX,
  DEFAULT_ROW_HEIGHT_PX,
  MESSAGE_ROW_GAP_PX,
} from './messageWindow';

export interface VirtualMessageScrollOptions {
  /** 当前展示的消息序列（旧 → 新） */
  messages: () => readonly ChatMessage[];
  /** 当前会话标识：换了会话，窗口与行高表都得整份作废 */
  sessionId: () => string | number | undefined;
  /** 滚动容器：ScrollCursorLoader 的 getContainer() */
  container: () => HTMLElement | null;
  /** 渲染窗口的宿主元素：占位与消息槽都在它里面，坐标以它的顶边为原点（里面不许有 padding / 横幅） */
  list: () => HTMLElement | null;
  /** 列表被骨架屏或错误态遮蔽时为 true：暂停测量与窗口计算，退出后立即对账 */
  suspended?: () => boolean;
  /** 宿主自动吸底跟随意图（如 useChatScroll.shouldAutoScroll）；返回 undefined 时退化为距底阈值判断 */
  followBottom?: () => boolean | undefined;
}

/**
 * 消息列表的窗口化渲染适配器：复用通用 {@link useVirtualScroll}，
 * 只保留消息域的字段映射与按 `serverMessageId / id` 定位的薄封装。
 *
 * <p>渲染切片直接导出 {@link visibleEntries}，调用方不得自行按 `plan` 再切一次，
 * 否则窗口算术会出现第二份实现。</p>
 */
export function useMessageVirtualScroll(options: VirtualMessageScrollOptions) {
  const {
    ready,
    plan,
    slotKeys,
    visibleEntries,
    sync,
    handleScroll,
    scrollToBottom,
    scrollToIndex,
  } = useVirtualScroll<ChatMessage>({
    items: options.messages,
    getKey: message => message.id,
    resetKey: options.sessionId,
    container: options.container,
    list: options.list,
    suspended: options.suspended,
    followBottom: options.followBottom,
    rowGap: MESSAGE_ROW_GAP_PX,
    fallbackRowHeight: DEFAULT_ROW_HEIGHT_PX,
    overscan: DEFAULT_OVERSCAN_PX,
    slotAttr: 'data-message-slot',
    keyAttr: 'data-message-id',
    datasetKey: 'messageId',
  });

  /**
   * 精准滚动到指定消息（按 {@code serverMessageId} 或本地 {@code id} 定位）。
   */
  const scrollToMessage = (targetMessageId: string): boolean => {
    if (!targetMessageId) return false;
    const messages = options.messages();
    const targetIndex = messages.findIndex(
      m => String(m.serverMessageId ?? '') === targetMessageId || String(m.id) === targetMessageId,
    );
    return scrollToIndex(targetIndex, 0.25);
  };

  return {ready, plan, slotKeys, visibleEntries, sync, handleScroll, scrollToBottom, scrollToMessage};
}
