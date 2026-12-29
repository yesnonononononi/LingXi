/**
 * 消息列表窗口化（虚拟滚动）的几何适配器：复用通用 {@code utils/virtualWindow.ts}，
 * 固定消息列表的行距与默认参数，保持对外契约与单测兼容。
 */
import {
  DEFAULT_VIRTUAL_OVERSCAN_PX,
  DEFAULT_VIRTUAL_ROW_HEIGHT_PX,
  allocateSlotKeys,
  computeVirtualWindowPlan,
  virtualRowSlotHeight,
  type VirtualWindowAnchor,
  type VirtualWindowInput,
  type VirtualWindowPlan,
  type VirtualWindowResult,
} from '../../utils/virtualWindow';

/** 与模板行槽底部内边距同值：行距属于行槽高度，漏掉它会让滚动映射逐行累积偏差。 */
export const MESSAGE_ROW_GAP_PX = 12;

/** 未测行的固定兜底行高（聊天里一条消息大致的高度量级）。 */
export const DEFAULT_ROW_HEIGHT_PX = DEFAULT_VIRTUAL_ROW_HEIGHT_PX;

/** 视口上下各多渲染的缓冲高度：滚一下就能直接看见，不必等下一帧补渲染。 */
export const DEFAULT_OVERSCAN_PX = DEFAULT_VIRTUAL_OVERSCAN_PX;

export type WindowAnchor = VirtualWindowAnchor;
export type MessageWindowPlan = VirtualWindowPlan;
export type WindowPlanInput = Omit<VirtualWindowInput, 'rowGap'>;
export type WindowPlanResult = VirtualWindowResult;

export function messageSlotKeys(
  messages: readonly {id: string}[],
  identities?: WeakMap<object, string>,
): string[] {
  return allocateSlotKeys(messages, message => message.id, identities);
}

/** 单行槽高：量到就用实测值，没量到用兜底值，两者都加上行距。 */
export function messageRowSlotHeight(
  id: string,
  heights: ReadonlyMap<string, number>,
  fallback: number,
): number {
  return virtualRowSlotHeight(id, heights, fallback, MESSAGE_ROW_GAP_PX);
}

export function computeWindowPlan(input: WindowPlanInput): WindowPlanResult {
  return computeVirtualWindowPlan({
    ...input,
    fallback: input.fallback ?? DEFAULT_ROW_HEIGHT_PX,
    overscan: input.overscan ?? DEFAULT_OVERSCAN_PX,
    rowGap: MESSAGE_ROW_GAP_PX,
  });
}

export function planMessageWindow(
  ids: readonly string[],
  heights: ReadonlyMap<string, number>,
  fallback: number,
  viewTop: number,
  viewBottom: number,
  overscan: number = DEFAULT_OVERSCAN_PX,
): MessageWindowPlan {
  const {start, end, topSpacer, bottomSpacer} = computeWindowPlan({
    keys: ids,
    heights,
    fallback,
    viewTop,
    viewHeight: viewBottom - viewTop,
    overscan,
  });
  return {start, end, topSpacer, bottomSpacer};
}
