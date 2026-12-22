import {ref, type Ref} from 'vue';
import {
    type ContextFactCard,
    ContextFactFeed,
    DEFAULT_CONTEXT_FACT_LIMIT,
    toContextFactCard,
} from '../utils/contextFacts';

export interface UseContextFactsOptions {
  limit?: number;
}

/** 上下文事实卡片（实时渲染）的 Vue 外壳：仅支持手动关闭与上限淘汰，判定全在 {@link ContextFactFeed}。 */
export function useContextFacts(options: UseContextFactsOptions = {}) {
  const feed = new ContextFactFeed(options.limit ?? DEFAULT_CONTEXT_FACT_LIMIT);
  const cards: Ref<ContextFactCard[]> = ref([]);

  const sync = (): void => {
    cards.value = feed.list();
  };

  /**
   * 消费一条运行时事件。
   *
   * @returns true 表示这条事件是上下文事实（已被本模块消费），false 表示与它无关
   */
  const accept = (event: { type: string }, now: number = Date.now()): boolean => {
    const card = toContextFactCard(event, now);
    if (!card) return false;
    // 重复事实也返回 true：它确实是上下文事实，只是不必重复呈现
    if (feed.push(card)) {
      sync();
    }
    return true;
  };

  const dismiss = (id: string): void => {
    feed.dismiss(id);
    sync();
  };

  const clear = (): void => {
    feed.clear();
    sync();
  };

  return {cards, accept, dismiss, clear};
}
