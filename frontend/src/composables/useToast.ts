import {readonly, ref} from 'vue';

/**
 * 全局轻提示（toast）。
 *
 * <p>定位：只陈述「刚刚那次操作的结果」，不需要用户拍板；需要用户确认的场景走
 * {@link ./useConfirm}。队列是模块级单例，由挂在 App 根部的 `ToastHost` 统一渲染，
 * 任何组件调用 {@link toast} 都不必自己创建容器。</p>
 */

/** 语气：`info` 普通结果、`success` 操作成功、`danger` 操作失败。 */
export type ToastType = 'info' | 'success' | 'danger';

export interface ToastItem {
  id: number;
  message: string;
  type: ToastType;
}

/** 默认展示时长：够读完一行提示，又不至于长期糊在界面上。 */
const DEFAULT_DURATION_MS = 3000;

const items = ref<ToastItem[]>([]);
const timers = new Map<number, ReturnType<typeof setTimeout>>();
let seq = 0;

const remove = (id: number): void => {
  const timer = timers.get(id);
  if (timer !== undefined) {
    clearTimeout(timer);
    timers.delete(id);
  }
  items.value = items.value.filter(item => item.id !== id);
};

/**
 * 弹出一条提示。
 *
 * <p>同一文案正在展示时只续命、不叠加：连点同一个按钮不该刷出一列一模一样的提示。</p>
 *
 * @param message 提示文案（调用方负责取 i18n 译文）。
 * @param type 视觉类型，默认普通信息。
 * @param durationMs 展示时长。
 * @returns 该条提示的 id，可交给 {@link dismiss} 提前关闭。
 */
export const toast = (message: string, type: ToastType = 'info', durationMs = DEFAULT_DURATION_MS): number => {
  const existing = items.value.find(item => item.message === message);
  const id = existing ? existing.id : ++seq;
  if (!existing) {
    items.value = [...items.value, {id, message, type}];
  }
  const previous = timers.get(id);
  if (previous !== undefined) {
    clearTimeout(previous);
  }
  timers.set(id, setTimeout(() => remove(id), durationMs));
  return id;
};

/** 立即关闭指定提示（点击关闭时用）。 */
export const dismiss = (id: number): void => remove(id);

/** 组件侧只读视图：渲染队列归 ToastHost 独占，外部不直接改。 */
export const useToast = () => ({toasts: readonly(items), toast, dismiss});
