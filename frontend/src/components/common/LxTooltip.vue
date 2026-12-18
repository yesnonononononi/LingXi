<script setup lang="ts">
/**
 * 全局悬浮提示（tooltip）：hover 触发元素后延迟弹出，内容 = 标题 + 若干「字段 / 读数」行。
 *
 * <p><b>为什么要一个组件</b>：原生 `title` 只吃纯文本，样式、延迟、换行全由系统决定，
 * 想加一行「创建时间」只能把字段拼进字符串；各处一旦这么拼，提示就一处一个样。
 * 这里给唯一出口：触发内容走默认插槽，文案走 `title` 与 `meta`。</p>
 *
 * <p>浮层挂到 `<body>` 并 `position: fixed`：侧栏是 `overflow: hidden` 的滚动容器，
 * 原地渲染的气泡会被行容器裁掉一半。材质走 `style.css` 里的浮层 utility（见其入口约定），
 * 不在这里自拼底色与阴影；圆角 / 边框 / 内边距 / 坐标这些几何留给本组件。</p>
 */
import {computed, onBeforeUnmount, ref} from 'vue';

const props = withDefaults(defineProps<{
  /** 气泡主文案（通常是完整标题） */
  title?: string;
  /** 元信息行：字段名 + 已格式化好的读数；文字本身自成一句时可省掉字段名，整行就是正文 */
  meta?: Array<{label?: string; value: string}>;
  /** 出现延迟（ms）：鼠标扫过列表时逐行闪提示比没有提示更烦 */
  delay?: number;
}>(), {title: '', meta: () => [], delay: 320});

const visible = ref(false);
const pos = ref<{left: number; top: number; above: boolean} | null>(null);
let timer: ReturnType<typeof setTimeout> | null = null;
/** 当前展示/待展示气泡对应的触发元素，`show` 时置位，`hide` 时清零。 */
let anchor: HTMLElement | null = null;

/**
 * 捕获阶段监听滚动，仅在滚动源包含当前触发元素（或整页滚动）时收起气泡。
 *
 * <p>窗口内存在其他独立滚动区（如右侧聊天区流式自动滚底、后台任务输出）时，
 * 不核对 `event.target` 会导致旁路滚动把侧栏正在 hover 的气泡关掉。</p>
 */
function onScroll(event: Event): void {
  const target = event.target;
  if (
    target === window ||
    target === document ||
    (anchor !== null && target instanceof Node && target.contains(anchor))
  ) {
    hide();
  }
}

/**
 * 收起气泡并摘掉窗口级监听。
 *
 * <p>滚动或缩放时气泡的固定坐标会失真，重新定位比重新算便宜，所以直接收掉。</p>
 */
function hide(): void {
  if (timer !== null) {
    clearTimeout(timer);
    timer = null;
  }
  anchor = null;
  if (!visible.value) return;
  visible.value = false;
  pos.value = null;
  window.removeEventListener('scroll', onScroll, true);
  window.removeEventListener('resize', hide);
}

/** 进入触发元素：延时后按触发元素的视口矩形定位。 */
function show(event: MouseEvent): void {
  const el = event.currentTarget as HTMLElement | null;
  hide();
  if (!el) return;
  anchor = el;
  timer = setTimeout(() => {
    timer = null;
    const rect = el.getBoundingClientRect();
    // 下半屏向上弹：向下弹会被窗口底边切掉，而量气泡自身高度还得多等一帧，不值得
    const above = rect.bottom > window.innerHeight * 0.55;
    pos.value = {left: rect.left, top: above ? rect.top - 6 : rect.bottom + 6, above};
    visible.value = true;
    window.addEventListener('scroll', onScroll, true);
    window.addEventListener('resize', hide);
  }, props.delay);
}

const bubbleStyle = computed(() => pos.value === null ? {} : {
  left: `${pos.value.left}px`,
  top: `${pos.value.top}px`,
  transform: pos.value.above ? 'translateY(-100%)' : undefined,
});

onBeforeUnmount(hide);
</script>

<template>
  <span
    v-bind="$attrs"
    class="inline-flex min-w-0 w-full"
    @mouseenter="show"
    @mouseleave="hide"
  >
    <slot />
  </span>

  <Teleport to="body">
    <div
      v-if="visible && pos"
      role="tooltip"
      data-slot="lx-tooltip"
      class="pointer-events-none fixed z-[1100] max-w-[18rem] rounded-lx-md border px-2 py-1 text-[11px] leading-[16px] lx-material-popover border-lx-border-strong"
      :style="bubbleStyle"
    >
      <div v-if="props.title" class="break-words text-lx-primary">{{ props.title }}</div>
      <div v-for="(row, index) in props.meta" :key="`${index}-${row.label ?? ''}`" class="mt-0.5 flex items-baseline gap-1.5">
        <span v-if="row.label" class="shrink-0 text-lx-tertiary">{{ row.label }}</span>
        <span class="text-lx-secondary">{{ row.value }}</span>
      </div>
    </div>
  </Teleport>
</template>
