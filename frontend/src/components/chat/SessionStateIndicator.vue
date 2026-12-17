<script setup lang="ts">
import {computed} from 'vue';
import type {ChatSession} from '../../types/chat';
import {resolveSessionIndicator} from '../../utils/sessionIndicator';
import {t} from '../../i18n';

/**
 * 侧栏会话行的状态标记：状态用文字表达（运行中保留三根柱图标），不再用彩色圆点。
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
  <span v-if="state" class="session-state-indicator" :data-state="state" :title="label" role="img" :aria-label="label">
    <span v-if="state === 'RUNNING'" class="session-running-bars" aria-hidden="true"><i /><i /><i /></span>
    <span v-else class="session-state-label" aria-hidden="true">{{ label }}</span>
  </span>
</template>

<style scoped>
.session-state-indicator { display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; margin-left: auto; }
.session-state-label { font-size: var(--lx-font-size-xs); line-height: 1; white-space: nowrap; color: var(--lx-text-faint); }
[data-state="WAITING"] .session-state-label { color: var(--lx-warning); }
[data-state="FAILED"] .session-state-label { color: var(--lx-danger); }
.session-running-bars { display: flex; gap: 2px; align-items: center; height: 14px; color: var(--lx-accent); }
.session-running-bars i { width: 3px; height: 9px; border-radius: 2px; background: currentColor; animation: session-running 1s ease-in-out infinite; }
.session-running-bars i:nth-child(2) { height: 13px; opacity: .65; animation-delay: -.65s; }
.session-running-bars i:nth-child(3) { height: 7px; opacity: .35; animation-delay: -.3s; }
@keyframes session-running { 0%, 100% { transform: scaleY(.5); } 50% { transform: scaleY(1); } }
@media (prefers-reduced-motion: reduce) { .session-running-bars i { animation: none; } }
</style>
