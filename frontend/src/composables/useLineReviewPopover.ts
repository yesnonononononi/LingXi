import {ref} from 'vue';

/**
 * 行评论浮层的全局单例状态。
 *
 * <p>同一时刻只允许一个浮层存在：每个标签各管各的开合时，鼠标从 A 划到 B，A 还处在关闭延迟里，
 * 两个浮层叠着显示，第三个又叠上来 —— 界面上就成了三张卡片压在一起。互斥由这一处状态裁决，
 * 标签只负责「请求打开自己」。</p>
 */
const activeId = ref<string | null>(null);

export function useLineReviewPopover() {
  const isActive = (id: string): boolean => activeId.value === id;
  const activate = (id: string): void => {
    activeId.value = id;
  };
  const deactivate = (id: string): void => {
    if (activeId.value === id) activeId.value = null;
  };
  return {isActive, activate, deactivate};
}
