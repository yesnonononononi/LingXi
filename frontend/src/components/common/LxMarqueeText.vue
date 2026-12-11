<script setup lang="ts">
/**
 * 单行文本：放不下时尾部省略，鼠标进入所在会话行后像跑马灯一样向左循环滚动。
 *
 * <p><b>为什么要滚</b>：会话名一长，侧栏只能看到前十几个字，用户区分「深度调研-A」和
 * 「深度调研-B」得先 hover 出一个气泡再读一遍 —— 名字就在眼前却要抬头看别处。</p>
 *
 * <p>循环靠「同一段文字摆两份 + 位移半条轨道」实现：轨道宽 = 两份（各带一个尾部间距），
 * 移到 -50% 时第二份正好落在第一份的起点，接缝不可见。位移量写死成 -50% 是刻意的 ——
 * 按「溢出多少滑多少」收尾会停在半路，看着像卡住。</p>
 *
 * <p>速度按字宽折算成常速（约 60px/s）：长标题不会疯跑，短标题不会磨蹭。
 * 文字没溢出时完全不进滚动分支，仍是普通的「…」截断。</p>
 */
import {onBeforeUnmount, onMounted, ref} from 'vue';

const props = defineProps<{text: string}>();

/** 两份文字之间的空档（px）：接缝处不留空会看成连字。 */
const GAP_PX = 24;
/** 滚动线速度（px/s）。 */
const SPEED = 60;

const root = ref<HTMLElement | null>(null);
const sample = ref<HTMLElement | null>(null);
const scrolling = ref(false);
const duration = ref(0);
let frame = 0;
let hoverTarget: HTMLElement | null = null;

/**
 * 量一次宽度决定要不要滚，且先等一帧。
 *
 * <p>hover 这一态本身会改行内可用宽度（亮色路径给操作条让出 padding、暗色路径把行内操作
 * 插回 flex 流），在这一帧之前量到的可见宽度偏大，会得出「没溢出」的错误结论。</p>
 */
function onEnter(): void {
  // 系统要求减少动态效果：不开跑马灯，静止态的「…」就是全部信息
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  frame = requestAnimationFrame(() => {
    const el = sample.value;
    if (!el || el.scrollWidth <= el.clientWidth) return;
    duration.value = Math.round((el.scrollWidth + GAP_PX) * 1000 / SPEED);
    scrolling.value = true;
  });
}

function onLeave(): void {
  cancelAnimationFrame(frame);
  scrolling.value = false;
}

/**
 * 触发面取**整行**而不是文字本身。
 *
 * <p>挂在文字上时，鼠标从标题移向行内操作条（重命名 / 删除）就会触发 mouseleave，
 * 名字当场跳回开头再重滚一遍 —— hover 一下整行，文字却在抖。
 * `session-row` / `tree-row` 是亮色自绘行与暗色 BranchedMenu 行各自的锚点。</p>
 */
onMounted(() => {
  hoverTarget = root.value?.closest('[data-slot="session-row"], [data-slot="tree-row"]') ?? root.value ?? null;
  hoverTarget?.addEventListener('mouseenter', onEnter);
  hoverTarget?.addEventListener('mouseleave', onLeave);
});

onBeforeUnmount(() => {
  cancelAnimationFrame(frame);
  hoverTarget?.removeEventListener('mouseenter', onEnter);
  hoverTarget?.removeEventListener('mouseleave', onLeave);
  hoverTarget = null;
});
</script>

<template>
  <div ref="root" class="min-w-0 flex-1 overflow-hidden">
    <!-- 静止态：常规截断，保留省略号（跑马灯本身没有「后面还有字」的视觉线索） -->
    <div v-if="!scrolling" ref="sample" class="truncate">{{ props.text }}</div>
    <!--
      滚动态：两份文字接力。第二份给 `aria-hidden`，否则读屏会把标题念两遍。
      要不要滚由 onEnter 判定，这里只负责跑。
    -->
    <div v-else class="lx-marquee flex w-max whitespace-nowrap" :style="{animationDuration: `${duration}ms`}">
      <span class="pr-6">{{ props.text }}</span>
      <span class="pr-6" aria-hidden="true">{{ props.text }}</span>
    </div>
  </div>
</template>

<style>
/*
 * 刻意不写 scoped：scoped 会给选择器追加 [data-v-*]，把优先级抬到主题包之上。
 * 这里留一条普通全局规则，主题想接管随时能覆盖。
 */
.lx-marquee {
  animation-name: lx-marquee-scroll;
  animation-timing-function: linear;
  animation-iteration-count: infinite;
  will-change: transform;
}

@keyframes lx-marquee-scroll {
  from {
    transform: translateX(0);
  }
  to {
    /* 轨道 = 两份文字：走半条轨道正好接上第二份的起点 */
    transform: translateX(-50%);
  }
}
</style>
