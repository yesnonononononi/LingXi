<script setup lang="ts" generic="T extends object">
/**
 * 通用虚拟列表组件：封装 {@link useVirtualScroll}，支持外部滚动容器、变高行测量与阈值降级。
 *
 * <p>当条目数未达 `minVirtualizeCount` 或尚未进入窗口化（`!ready`）时，直接把插槽节点渲染在
 * 根容器下（不加额外行槽包裹 div），确保小列表与既有 DOM 层级契约零侵入。</p>
 */
import {computed, ref} from 'vue';
import {useVirtualScroll} from '../../composables/useVirtualScroll';

const props = withDefaults(defineProps<{
  /** 条目序列（旧 → 新） */
  items: readonly T[];
  /** 提取每条记录的业务键 */
  getKey: (item: T) => string;
  /** 外部滚动容器元素（须已挂载 overflow-y-auto） */
  container: HTMLElement | null;
  /** 作用域重置键：变更时清空行高缓存与窗口 */
  resetKey?: string | number;
  /** 暂停窗口测量与更新（如被骨架屏/隐藏态遮蔽） */
  suspended?: boolean;
  /** 是否贴底跟随（undefined 时退化为距底容差判定） */
  followBottom?: boolean;
  /** 虚拟化模式下每行底部间距（px） */
  rowGap?: number;
  /** 未测行的兜底行高（px） */
  fallbackRowHeight?: number;
  /** 视口上下缓冲高度（px） */
  overscan?: number;
  /** 启用虚拟化的最小条目数；小于该值时直出渲染 */
  minVirtualizeCount?: number;
  /** 容器尚未排版完成时的初始估算视口高度（px），用于折叠展开首帧避免全量挂载 */
  initialViewHeight?: number;
  /** 非虚拟化模式下的根容器 class（如 `space-y-1`） */
  listClass?: string;
}>(), {
  resetKey: undefined,
  suspended: false,
  followBottom: undefined,
  rowGap: 0,
  fallbackRowHeight: 32,
  overscan: 240,
  minVirtualizeCount: 0,
  initialViewHeight: 0,
  listClass: '',
});

const listRef = ref<HTMLElement | null>(null);

const {
  ready,
  plan,
  visibleEntries,
  sync,
  handleScroll,
  scrollToBottom,
  scrollToIndex,
} = useVirtualScroll<T>({
  items: () => props.items,
  getKey: item => props.getKey(item),
  resetKey: () => props.resetKey,
  container: () => props.container,
  list: () => listRef.value,
  suspended: () => props.suspended,
  followBottom: () => props.followBottom,
  rowGap: props.rowGap,
  fallbackRowHeight: props.fallbackRowHeight,
  overscan: props.overscan,
  minVirtualizeCount: props.minVirtualizeCount,
  initialViewHeight: props.initialViewHeight,
});

const topSpacerHeight = computed(() => (ready.value ? plan.value.topSpacer : 0));
const bottomSpacerHeight = computed(() => (ready.value ? plan.value.bottomSpacer : 0));
const rowGapStyle = computed(() => (props.rowGap > 0 ? {paddingBottom: `${props.rowGap}px`} : undefined));

defineExpose({
  ready,
  sync,
  handleScroll,
  scrollToBottom,
  scrollToIndex,
});
</script>

<template>
  <div ref="listRef" :class="ready ? 'w-full min-w-0' : listClass">
    <template v-if="ready">
      <div
        v-if="topSpacerHeight > 0"
        class="pointer-events-none"
        :style="{height: `${topSpacerHeight}px`}"
        aria-hidden="true"
      />
      <template v-for="entry in visibleEntries" :key="entry.key">
        <div class="min-w-0" :style="rowGapStyle">
          <div :data-virtual-slot="entry.key" :data-virtual-key="entry.key" class="min-w-0">
            <slot :item="entry.item" :index="entry.index" :item-key="entry.key" />
          </div>
        </div>
      </template>
      <div
        v-if="bottomSpacerHeight > 0"
        class="pointer-events-none"
        :style="{height: `${bottomSpacerHeight}px`}"
        aria-hidden="true"
      />
    </template>
    <template v-else>
      <template v-for="entry in visibleEntries" :key="entry.key">
        <slot :item="entry.item" :index="entry.index" :item-key="entry.key" />
      </template>
    </template>
  </div>
</template>
