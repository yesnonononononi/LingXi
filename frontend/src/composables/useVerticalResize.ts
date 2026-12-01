/**
 * 纵向可拖拽调高，并把用户拖出来的高度记在 localStorage 里。
 *
 * <p><b>为什么单独抽出来：</b>「拖拽改尺寸」的取值逻辑（起点快照、按下时的位移换算、
 * 上下限夹紧、松手落库）和渲染完全无关，塞进 SFC 里会和业务状态混在一起；
 * 抽成组合式函数后，高度是唯一真值，模板只负责喂样式。</p>
 *
 * <p><b>为什么只在松手时落库：</b>拖动过程中每帧写 localStorage 会把主线程拖成幻灯片，
 * 而且中途高度没有留存价值；记忆的是「用户最终停在哪儿」。</p>
 *
 * <p><b>夹紧是必须的：</b>持久化值可能来自旧版本或手改过的 localStorage，
 * 超出上下限会直接吃掉整个表单的可见区域，所以读回来和拖动中都夹一次。</p>
 */

import type {Ref} from 'vue';
import {onBeforeUnmount, ref} from 'vue';

export interface VerticalResizeOptions {
  /** localStorage 键：`lingxi-<关注点>` 命名风格 */
  storageKey: string;
  /** 默认高度（px） */
  defaultHeight: number;
  /** 下限（px）：再矮就看不出一行内容 */
  minHeight: number;
  /** 上限（px）：再高会把同一表单里的其它字段顶出视口 */
  maxHeight: number;
}

export interface VerticalResizeHandle {
  /** 当前高度（px），直接绑到目标元素的 style 上 */
  height: Ref<number>;
  /** 拖拽中：用于给拖拽手柄加高亮，避免松手前毫无反馈 */
  resizing: Ref<boolean>;
  /** 绑到手柄的 `@pointerdown` */
  startResize: (event: PointerEvent) => void;
}

export function useVerticalResize(options: VerticalResizeOptions): VerticalResizeHandle {
  const {storageKey, defaultHeight, minHeight, maxHeight} = options;
  const clamp = (value: number): number => Math.min(maxHeight, Math.max(minHeight, value));

  const height = ref(clamp(readStoredHeight(storageKey, defaultHeight)));
  const resizing = ref(false);
  let dragStart: { y: number; height: number } | undefined;

  const stopResize = (): void => {
    if (!dragStart) return;
    dragStart = undefined;
    resizing.value = false;
    window.removeEventListener('pointermove', moveResize);
    window.removeEventListener('pointerup', stopResize);
    window.removeEventListener('pointercancel', stopResize);
    localStorage.setItem(storageKey, String(height.value));
  };

  const moveResize = (event: PointerEvent): void => {
    if (!dragStart) return;
    // 向下拖 = 变高，与手柄位于右下角的语义一致
    height.value = clamp(dragStart.height + event.clientY - dragStart.y);
  };

  const startResize = (event: PointerEvent): void => {
    if (event.button !== 0) return;
    event.preventDefault();
    dragStart = {y: event.clientY, height: height.value};
    resizing.value = true;
    window.addEventListener('pointermove', moveResize);
    window.addEventListener('pointerup', stopResize);
    window.addEventListener('pointercancel', stopResize);
  };

  onBeforeUnmount(stopResize);

  return {height, resizing, startResize};
}

/** 读回上次高度；没存过或存成了垃圾值就用默认高度（夹紧交给调用方）。 */
function readStoredHeight(storageKey: string, defaultHeight: number): number {
  const stored = Number(localStorage.getItem(storageKey));
  return Number.isFinite(stored) && stored > 0 ? stored : defaultHeight;
}
