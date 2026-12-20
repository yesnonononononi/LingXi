<script setup lang="ts">
/**
 * 暂停态发送按钮 hover 时向外展开的圆形辐射动作组：继续 / 发送 / 入队。
 *
 * <p>以发送按钮圆心为原点，向右外侧弧线展开圆形节点（无连线）：
 * <ul>
 *   <li>继续：无论输入框是否有文字都显示；</li>
 *   <li>发送：仅在输入框有文字时显示，按当前正文调用 resume + supplement；</li>
 *   <li>入队：仅在输入框有文字且可入队时显示，进入待发送队列。</li>
 * </ul>
 * 动作本体留在输入区（正文、附件与待发送队列都在那里），这里只做呈现与意图上报。</p>
 */
import {computed} from 'vue';
import {t} from '../../i18n';

const props = defineProps<{
  /** 恢复或入队在途：动作都等受理回执，期间整体禁用，避免连点两次。 */
  busy: boolean;
  /** 输入框有正文：无正文时「发送」与「入队」均不出现。 */
  hasText: boolean;
  /** 有可入队的能力与内容：与输入区的入队判据同源。 */
  canEnqueue: boolean;
}>();

const emit = defineEmits<{(e: 'resume'): void; (e: 'send'): void; (e: 'enqueue'): void}>();

type ActionKey = 'resume' | 'send' | 'enqueue';

interface RadialNode {
  key: ActionKey;
  testId: string;
  label: string;
  tip: string;
  /** 相对发送按钮圆心的展开位移（px） */
  dx: number;
  dy: number;
  primary?: boolean;
}

/** 辐射画布尺寸（32px 发送按钮左缘对齐画布左缘，圆心在 (16, 74)）。 */
const CANVAS_W = 112;
const CANVAS_H = 144;

/** 圆形节点通用样式：统一走浮层材质类，hover 时反色高亮，不留刺眼白块。 */
const NODE_BTN =
  'paused-radial-node pointer-events-none group-hover/paused-send:pointer-events-auto group-focus-within/paused-send:pointer-events-auto absolute left-[16px] top-[74px] inline-flex h-9 w-9 shrink-0 items-center justify-center whitespace-nowrap rounded-full border p-0 text-lx-fs-sm font-medium leading-none outline-none select-none cursor-pointer lx-material-popover hover:bg-lx-accent hover:text-lx-on-accent hover:border-lx-accent focus-visible:ring-2 focus-visible:ring-lx-border-focus disabled:opacity-45 disabled:cursor-not-allowed disabled:hover:bg-transparent disabled:hover:text-current disabled:hover:border-lx-border';

const visibleActions = computed<ActionKey[]>(() => {
  const list: ActionKey[] = ['resume'];
  if (props.hasText) {
    list.push('send');
    if (props.canEnqueue) list.push('enqueue');
  }
  return list;
});

const nodes = computed<RadialNode[]>(() => {
  const keys = visibleActions.value;
  const meta: Record<ActionKey, { testId: string; label: string; tip: string; primary?: boolean }> = {
    resume: {
      testId: 'paused-action-resume',
      label: t('chat.controls.pausedActions.resume'),
      tip: t('chat.controls.pausedActions.resumeTip'),
      primary: true,
    },
    send: {
      testId: 'paused-action-send',
      label: t('chat.controls.pausedActions.send'),
      tip: t('chat.controls.pausedActions.sendTip'),
    },
    enqueue: {
      testId: 'paused-action-enqueue',
      label: t('chat.controls.pausedActions.enqueue'),
      tip: t('chat.controls.pausedActions.enqueueTip'),
    },
  };

  if (keys.length === 1) {
    return [{ key: 'resume', ...meta.resume, dx: 62, dy: 0 }];
  }

  if (keys.length === 2) {
    return [
      { key: keys[0]!, ...meta[keys[0]!], dx: 60, dy: -27 },
      { key: keys[1]!, ...meta[keys[1]!], dx: 63, dy: 18 },
    ];
  }

  // 三分支沿右外侧弧线等角（-50° / -14° / +22°，半径 68px）向外展开，底缘严格不超出视口底边
  return [
    { key: 'resume', ...meta.resume, dx: 44, dy: -52 },
    { key: 'send', ...meta.send, dx: 66, dy: -16 },
    { key: 'enqueue', ...meta.enqueue, dx: 63, dy: 25 },
  ];
});

/**
 * 扇形透明鼠标桥：仅覆盖发送按钮右侧外缘（x >= 32）到各圆形节点之间的扇区，
 * 指针从发送按钮移向任意圆形按钮时不会跨空隙收起，同时完全不遮挡发送按钮本体。
 */
const hoverBridgePath = computed(() => {
  const count = nodes.value.length;
  if (count === 1) {
    return 'M 32 56 L 96 56 L 96 92 L 32 92 Z';
  }
  if (count === 2) {
    return 'M 32 58 L 58 29 L 97 29 L 97 110 L 61 110 L 32 90 Z';
  }
  return 'M 20 58 L 42 4 L 78 4 L 100 40 L 97 117 L 61 117 L 32 90 L 32 58 Z';
});

const trigger = (key: ActionKey): void => {
  if (key === 'resume') emit('resume');
  else if (key === 'send') emit('send');
  else emit('enqueue');
};
</script>

<template>
  <!-- 显隐交给命名 group：仅鼠标悬停或键盘聚焦发送按钮（group/paused-send）时向外展开。 -->
  <div
    data-testid="paused-actions"
    data-slot="chat-input-paused-actions"
    role="group"
    :aria-label="t('chat.controls.pausedActions.label')"
    class="paused-actions-root pointer-events-none absolute left-0 top-[-58px] z-50 h-[144px] w-[112px]"
  >
    <svg
      :viewBox="`0 0 ${CANVAS_W} ${CANVAS_H}`"
      class="pointer-events-none absolute inset-0 h-full w-full overflow-visible"
      aria-hidden="true"
    >
      <path
        :d="hoverBridgePath"
        fill="transparent"
        class="pointer-events-none group-hover/paused-send:pointer-events-auto group-focus-within/paused-send:pointer-events-auto"
      />
    </svg>

    <button
      v-for="(node, idx) in nodes"
      :key="node.key"
      type="button"
      :data-testid="node.testId"
      :class="[
        NODE_BTN,
        node.primary ? 'border-lx-border-strong' : 'border-lx-border',
      ]"
      :style="{
        '--tx': `${node.dx}px`,
        '--ty': `${node.dy}px`,
        transitionDelay: `${idx * 24}ms`,
      }"
      :disabled="busy"
      :title="node.tip"
      @click="trigger(node.key)"
    >{{ node.label }}</button>
  </div>
</template>

<style scoped>
.paused-radial-node {
  opacity: 0;
  transform: translate(-50%, -50%) translate(0px, 0px) scale(0.5);
  transition:
    opacity 180ms cubic-bezier(0.22, 1, 0.36, 1),
    transform 220ms cubic-bezier(0.22, 1, 0.36, 1),
    background-color 150ms ease-out,
    border-color 150ms ease-out,
    color 150ms ease-out;
}

:global(.group\/paused-send:hover) .paused-radial-node,
:global(.group\/paused-send:focus-within) .paused-radial-node {
  opacity: 1;
  transform: translate(-50%, -50%) translate(var(--tx), var(--ty)) scale(1);
}

:global(.group\/paused-send:hover) .paused-radial-node:active:not(:disabled),
:global(.group\/paused-send:focus-within) .paused-radial-node:active:not(:disabled) {
  transform: translate(-50%, -50%) translate(var(--tx), var(--ty)) scale(0.94);
}

@media (prefers-reduced-motion: reduce) {
  .paused-radial-node {
    transition: none;
  }
}
</style>
