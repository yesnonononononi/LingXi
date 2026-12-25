/**
 * 分屏草稿交接。
 *
 * <p>同一条会话只在一个面板里，因此它可以被主视图和分屏轮流持有。主视图切到一条正开在分屏里的
 * 会话时，两边的草稿归属会撞在一起：主视图的草稿读（切会话即读库）立刻发出，而分屏的草稿写
 * 要等它卸载才发 —— 读比写跑在前面，主视图输入框就被灌回旧草稿。</p>
 *
 * <p>所以切换前先让分屏把草稿落盘（{@link flushSplitPaneDraft}），主视图读到的就是用户刚打的内容。</p>
 */

const flushers = new Map<string, () => Promise<void>>();

/** 分屏登记自己的草稿落盘入口；返回注销句柄（分屏卸载时调用）。 */
export function registerSplitPaneDraft(sessionId: string, flush: () => Promise<void>): () => void {
  flushers.set(sessionId, flush);
  return () => {
    if (flushers.get(sessionId) === flush) flushers.delete(sessionId);
  };
}

/** 切进某会话前把分屏里属于它的草稿写完（没有分屏在渲染它时是空操作）。 */
export async function flushSplitPaneDraft(sessionId: string): Promise<void> {
  await flushers.get(sessionId)?.();
}
