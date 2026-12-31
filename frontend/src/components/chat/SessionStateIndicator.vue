<script setup lang="ts">
import {computed} from 'vue';
import type {ChatSession} from '../../types/chat';
import {resolveSessionIndicator} from '../../utils/sessionIndicator';
import {t} from '../../i18n';

/**
 * 侧栏会话行的状态标记：状态用彩色圆点表达（主运行中用三根律动柱，旁路侧栏运行中用轻量旋转细环）。
 * 状态判据唯一源是 {@link resolveSessionIndicator}，与「多久没动过」标签互斥。
 */
const props = defineProps<{ session: Pick<ChatSession, 'isRead' | 'renderStatus' | 'subSessions' | 'hasRunningSideChat'>; active?: boolean }>();
const state = computed(() => resolveSessionIndicator(props.session, props.active));
const labels = computed<Record<string, string>>(() => ({
  WAITING: t('chat.sidebar.stateWaiting'),
  COMPLETED: t('chat.sidebar.stateCompleted'),
  FAILED: t('chat.sidebar.stateFailed'),
  RUNNING: t('chat.sidebar.stateRunning'),
  SIDE_RUNNING: t('chat.sidebar.stateSideRunning'),
}));
const label = computed(() => (state.value ? labels.value[state.value] : ''));
</script>

<template>
  <span
    v-if="state"
    class="session-state-indicator inline-flex items-center justify-center w-4 h-4 shrink-0"
    :data-state="state"
    :title="label"
    role="img"
    :aria-label="label"
  >
    <span v-if="state === 'RUNNING'" class="session-running-bars" aria-hidden="true"><i /><i /><i /></span>
    <span v-else-if="state === 'SIDE_RUNNING'" class="session-side-running-ring" aria-hidden="true" />
    <span v-else class="session-state-dot" aria-hidden="true" />
  </span>
</template>

<style scoped>
/* 布局 display/尺寸放在模板 Tailwind 类上，避免无层级 scoped 规则压过父级的 group-hover/*:hidden。 */
.session-state-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--lx-text-faint); }
[data-state="COMPLETED"] .session-state-dot { background: var(--lx-success); }
[data-state="FAILED"] .session-state-dot { background: var(--lx-danger); }
.session-running-bars { display: flex; gap: 2px; align-items: center; height: 14px; color: var(--lx-accent); }
.session-running-bars i { width: 3px; height: 9px; border-radius: 2px; background: currentColor; animation: session-running 1s ease-in-out infinite; }
.session-running-bars i:nth-child(2) { height: 13px; opacity: .65; animation-delay: -.65s; }
.session-running-bars i:nth-child(3) { height: 7px; opacity: .35; animation-delay: -.3s; }
@keyframes session-running { 0%, 100% { transform: scaleY(.5); } 50% { transform: scaleY(1); } }
/* 侧栏对话运行中：与主会话实心三柱同色系但更轻盈的旋转细环，纯合成层 rotate 动画。 */
.session-side-running-ring {
  --side-ring-thickness: 1.75px;
  --side-ring-color: color-mix(in srgb, var(--lx-accent) 76%, var(--lx-text-muted));
  --side-ring-track: color-mix(in srgb, var(--lx-accent) 16%, transparent);
  --side-ring-duration: 1.1s;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: conic-gradient(from 0deg, var(--side-ring-color) 0deg 135deg, transparent 135deg) var(--side-ring-track);
  animation: session-side-running var(--side-ring-duration) linear infinite;
}
@supports (background-clip: border-area) {
  .session-side-running-ring {
    background-clip: border-area;
    border: var(--side-ring-thickness) solid transparent;
    background-origin: border-box;
  }
}
@supports not (background-clip: border-area) {
  .session-side-running-ring {
    --side-ring-cut: calc(100% - var(--side-ring-thickness));
    mask-image: radial-gradient(farthest-side, transparent var(--side-ring-cut), black var(--side-ring-cut));
    -webkit-mask-image: radial-gradient(farthest-side, transparent var(--side-ring-cut), black var(--side-ring-cut));
  }
}
@keyframes session-side-running {
  to { rotate: 1turn; }
}
@media (forced-colors: active) {
  .session-side-running-ring {
    forced-color-adjust: none;
    --side-ring-color: CanvasText;
    --side-ring-track: Canvas;
  }
}
@media (prefers-reduced-motion: reduce) {
  .session-running-bars i { animation: none; }
  .session-side-running-ring { --side-ring-duration: 6s; }
}
</style>
