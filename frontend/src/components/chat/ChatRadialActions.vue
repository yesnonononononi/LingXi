<script setup lang="ts">
/**
 * 输入区主按钮 hover 时向外展开的圆形辐射动作组：挂起态给恢复动作（继续 / 发送 / 入队），执行中给暂停。
 *
 * <p>以发送按钮圆心为原点，向左上方弧线展开圆形节点（无连线），避免在右侧面板展开或窄列下被主对话列裁切。
 * 两种状态互斥，节点策略随 {@code phase} 切换：
 * <ul>
 *   <li>{@code paused}：继续无论如何都显示；发送仅输入框有正文时显示，按当前正文调用 resume + supplement；
 *       入队还要在可入队时显示，进入待发送队列；</li>
 *   <li>{@code running}：只给一个「暂停」，与挂起态同一圆心。</li>
 * </ul>
 * 动作本体留在调用方（正文、附件、待发送队列都在输入区），这里只做呈现与意图上报。</p>
 */
import {computed} from 'vue';
import {t} from '../../i18n';

const props = defineProps<{
  /** 动作组所属状态：{@code paused} 挂起后的恢复动作，{@code running} 执行中的暂停动作。 */
  phase: 'paused' | 'running';
  /**
   * 动作在途：等受理回执（执行中态是整个等待窗口），期间整体禁用。
   *
   * <p>不能只禁用「请求发送中」那一瞬：挂起是协作式的，等待期间同一圆心会从「暂停」变成「继续」，
   * 不禁用的话连点就会把刚停下的执行又拉起来。</p>
   */
  busy: boolean;
  /** 输入框有正文：无正文时「发送」与「入队」均不出现（仅挂起态使用）。 */
  hasText?: boolean;
  /** 有可入队的能力与内容：与输入区的入队判据同源（仅挂起态使用）。 */
  canEnqueue?: boolean;
}>();

const emit = defineEmits<{(e: 'resume'): void; (e: 'send'): void; (e: 'enqueue'): void; (e: 'pause'): void}>();

type ActionKey = 'resume' | 'send' | 'enqueue' | 'pause';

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

/** 辐射画布尺寸（32px 发送按钮位于画布右下角 [96..128, 96..128]，圆心在 (112, 112)，不向右或向下溢出）。 */
const CANVAS_W = 128;
const CANVAS_H = 128;

/** 节点通用样式：短文案保持 36px 圆形，英文等较长文案自动撑开为胶囊，避免文字溢出圆框。 */
const NODE_BTN =
  'radial-action-node pointer-events-none group-hover/radial-send:pointer-events-auto group-focus-within/radial-send:pointer-events-auto absolute left-[112px] top-[112px] inline-flex h-9 min-w-9 shrink-0 items-center justify-center whitespace-nowrap rounded-full border px-2 text-lx-fs-sm font-medium leading-none outline-none select-none cursor-pointer lx-material-popover hover:bg-lx-accent hover:text-lx-on-accent hover:border-lx-accent focus-visible:ring-2 focus-visible:ring-lx-border-focus disabled:opacity-45 disabled:cursor-not-allowed disabled:hover:bg-transparent disabled:hover:text-current disabled:hover:border-lx-border';

const visibleActions = computed<ActionKey[]>(() => {
  if (props.phase === 'running') return ['pause'];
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
    pause: {
      testId: 'running-action-pause',
      label: t('chat.controls.runningActions.pause'),
      // 等待窗口里换提示语：禁用只说明「点不了」，得让人知道是在等执行停到检查点。
      tip: props.busy
        ? t('chat.controls.runningActions.pausingTip')
        : t('chat.controls.runningActions.pauseTip'),
      primary: true,
    },
  };

  // 单分支正上方居中对齐主按钮；双/三分支以主按钮圆心为原点沿等半径四分之一圆弧均匀排布，
  // 保证「继续」与主按钮垂直对齐、「入队」与主按钮水平对齐，且相邻节点间距完全一致。
  if (keys.length === 1) {
    return [{ key: keys[0]!, ...meta[keys[0]!], dx: 0, dy: -54 }];
  }

  if (keys.length === 2) {
    return [
      { key: keys[0]!, ...meta[keys[0]!], dx: 0, dy: -64 },
      { key: keys[1]!, ...meta[keys[1]!], dx: -52, dy: -37 },
    ];
  }

  // R = 72px，角度 90° / 45° / 0°：相邻圆心距同为 55.2px（边缘净距 19.2px）
  return [
    { key: 'resume', ...meta.resume, dx: 0, dy: -72 },
    { key: 'send', ...meta.send, dx: -51, dy: -51 },
    { key: 'enqueue', ...meta.enqueue, dx: -72, dy: 0 },
  ];
});

/**
 * 扇形透明鼠标桥：紧贴发送按钮上缘（y=96）与左缘（x=96）覆盖左上方各节点扇区，
 * 指针从发送按钮移向任意按钮时不会跨空隙收起，同时完全不遮挡发送按钮本体。
 */
const hoverBridgePath = computed(() => {
  const count = nodes.value.length;
  if (count === 1) {
    return 'M 94 96 L 94 40 L 130 40 L 130 96 Z';
  }
  if (count === 2) {
    return 'M 96 96 L 42 96 L 42 57 L 94 30 L 130 30 L 130 96 Z';
  }
  return 'M 96 128 L 22 128 L 22 94 L 43 43 L 94 22 L 130 22 L 130 96 L 96 96 Z';
});

const groupLabel = computed(() =>
  props.phase === 'paused' ? t('chat.controls.pausedActions.label') : t('chat.controls.runningActions.label'));

const trigger = (key: ActionKey): void => {
  if (key === 'resume') emit('resume');
  else if (key === 'send') emit('send');
  else if (key === 'enqueue') emit('enqueue');
  else emit('pause');
};
</script>

<template>
  <!-- 显隐交给命名 group：仅鼠标悬停或键盘聚焦发送按钮（group/radial-send）时向外展开。 -->
  <div
    :data-testid="`${phase}-actions`"
    :data-slot="`chat-input-${phase}-actions`"
    role="group"
    :aria-label="groupLabel"
    class="radial-actions-root pointer-events-none absolute left-[-96px] top-[-96px] z-50 h-[128px] w-[128px]"
  >
    <svg
      :viewBox="`0 0 ${CANVAS_W} ${CANVAS_H}`"
      class="pointer-events-none absolute inset-0 h-full w-full overflow-visible"
      aria-hidden="true"
    >
      <path
        :d="hoverBridgePath"
        fill="transparent"
        class="pointer-events-none group-hover/radial-send:pointer-events-auto group-focus-within/radial-send:pointer-events-auto"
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
      @mousedown.prevent
      @click="trigger(node.key)"
    >{{ node.label }}</button>
  </div>
</template>

<style>
.radial-action-node {
  opacity: 0;
  transform: translate(-50%, -50%) translate(0px, 0px) scale(0.5);
  transition:
    opacity 180ms cubic-bezier(0.22, 1, 0.36, 1),
    transform 220ms cubic-bezier(0.22, 1, 0.36, 1),
    background-color 150ms ease-out,
    border-color 150ms ease-out,
    color 150ms ease-out;
}

.group\/radial-send:hover .radial-action-node,
.group\/radial-send:focus-within .radial-action-node {
  opacity: 1;
  transform: translate(-50%, -50%) translate(var(--tx), var(--ty)) scale(1);
}

.group\/radial-send:hover .radial-action-node:active:not(:disabled),
.group\/radial-send:focus-within .radial-action-node:active:not(:disabled) {
  transform: translate(-50%, -50%) translate(var(--tx), var(--ty)) scale(0.94);
}

@media (prefers-reduced-motion: reduce) {
  .radial-action-node {
    transition: none;
  }
}
</style>
