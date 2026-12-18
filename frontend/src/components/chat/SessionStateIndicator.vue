<script setup lang="ts">
import {computed} from 'vue';
import type {ChatSession} from '../../types/chat';
import {resolveSessionIndicator} from '../../utils/sessionIndicator';
import {t} from '../../i18n';

/**
 * 侧栏会话行的状态标记：状态用彩色圆点表达（运行中保留三根柱图标）。
 * 状态判据唯一源是 {@link resolveSessionIndicator}，与「多久没动过」标签互斥。
 */
const props = defineProps<{ session: Pick<ChatSession, 'isRead' | 'renderStatus' | 'subSessions'>; active?: boolean }>();
const state = computed(() => resolveSessionIndicator(props.session, props.active));
const labels = computed<Record<string, string>>(() => ({
  WAITING: t('chat.sidebar.stateWaiting'),
  COMPLETED: t('chat.sidebar.stateCompleted'),
  FAILED: t('chat.sidebar.stateFailed'),
  RUNNING: t('chat.sidebar.stateRunning'),
}));
const label = computed(() => (state.value ? labels.value[state.value] : ''));
</script>

<template>
  <span
    v-if="state"
    class="session-state-indicator inline-flex items-center justify-center w-4 h-4 shrink-0 ml-auto"
    :data-state="state"
    :title="label"
    role="img"
    :aria-label="label"
  >
    <span v-if="state === 'RUNNING'" class="session-running-bars" aria-hidden="true"><i /><i /><i /></span>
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
@media (prefers-reduced-motion: reduce) { .session-running-bars i { animation: none; } }
</style>
