<script setup lang="ts">
import {computed, useId} from 'vue';
import type {ChecklistState} from '../../views/chat/useChecklist';
import {t} from '../../i18n';
import './taskProgress.css';

const props = defineProps<{ feed: ChecklistState; expanded: boolean; executing: boolean }>();
const emit = defineEmits<{ 'update:expanded': [value: boolean] }>();
const panelId = useId();
const { snapshot, error, loading, refresh } = props.feed;
const steps = computed(() => [...(snapshot.value?.steps ?? [])].sort((left, right) => left.seq - right.seq));
// 失败和跳过保留原状态，只统计已处理数量，避免把终态收口误报为全部成功。
const settled = computed(() => steps.value.filter(step => ['COMPLETED', 'FAILED', 'SKIPPED'].includes(step.status)).length);
function toggle() { emit('update:expanded', !props.expanded); if (!props.expanded) void refresh(); }
</script>

<template>
  <div v-if="snapshot || error" data-slot="checklist" class="checklist-tasks">
    <button type="button" class="task-pill" data-testid="checklist-toggle" data-slot="checklist-toggle" :aria-expanded="expanded"
      :aria-controls="panelId" :title="snapshot ? t('chat.checklist.progress', { settled, total: steps.length }) : error" @click="toggle">
      <svg viewBox="0 0 20 20" aria-hidden="true"><rect x="2.5" y="2.5" width="15" height="15" rx="3"/><path d="m5.5 7 1 1 2-2m2.5 1H15m-9.5 6 1 1 2-2m2.5 1H15"/></svg>
      <span>{{ t('chat.checklist.title') }}</span>
      <span v-if="snapshot" aria-live="polite">{{ settled }}/{{ steps.length }}</span>
      <span v-if="snapshot?.status === 'FAILED'">{{ t('chat.checklist.failedResult') }}</span>
      <span v-else-if="snapshot?.status === 'CLOSED'">{{ t('chat.checklist.closedResult') }}</span>
      <span v-else-if="snapshot?.status === 'DELETED'">{{ t('chat.checklist.deletedResult') }}</span>
      <span v-if="error" :title="error">!</span>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path :d="expanded ? 'm5 7 5 5 5-5' : 'm5 12 5-5 5 5'"/></svg>
    </button>
    <Transition name="task-popup">
    <section v-if="expanded" :id="panelId" class="task-panel" data-testid="checklist-panel" data-slot="checklist-panel"
      :aria-label="t('chat.checklist.title')">
      <header class="checklist-header" data-slot="checklist-header">
        <span class="checklist-title" :title="snapshot?.title || t('chat.checklist.title')">{{ snapshot?.title || t('chat.checklist.title') }}</span>
        <div class="checklist-header-actions">
          <span v-if="snapshot" class="checklist-progress">{{ settled }}/{{ steps.length }}</span>
          <button type="button" class="checklist-icon-button" :title="t('common.refresh')" :disabled="loading"
            :aria-label="t('common.refresh')" @click="refresh">
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M15.8 10a5.8 5.8 0 1 1-1.7-4.1L16 7.8"/><path d="M16 4.2v3.6h-3.6"/></svg>
          </button>
          <button type="button" class="checklist-icon-button" :title="t('common.collapse')"
            :aria-label="t('common.collapse')" @click="emit('update:expanded', false)">
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m6 6 8 8M6 14l8-8"/></svg>
          </button>
        </div>
      </header>
      <p v-if="error" role="alert" class="checklist-note is-error">{{ error }}</p>
      <p v-if="snapshot?.status === 'UNFINISHED'" class="checklist-note">{{ t('chat.checklist.unfinished') }}</p>
      <p v-else-if="snapshot?.status === 'FAILED'" class="checklist-note is-error">{{ t('chat.checklist.failedResult') }}</p>
      <p v-else-if="snapshot?.status === 'CLOSED'" class="checklist-note">{{ t('chat.checklist.closedResult') }}</p>
      <p v-else-if="snapshot?.status === 'DELETED'" class="checklist-note">{{ t('chat.checklist.deletedNote') }}</p>
      <ul class="checklist-steps" data-slot="checklist-steps">
        <li v-for="step in steps" :key="step.stepId" :data-status="step.status" class="checklist-step" data-slot="checklist-step">
          <svg v-if="step.status === 'IN_PROGRESS' && snapshot?.status === 'ACTIVE' && executing" class="checklist-icon checklist-loading" viewBox="0 0 20 20"
            role="img" :aria-label="t('chat.checklist.status.IN_PROGRESS')" data-testid="checklist-loading">
            <path v-for="index in 8" :key="index" d="M10 2v3" :transform="`rotate(${index * 45} 10 10)`" :opacity="index / 8" />
          </svg>
          <svg v-else class="checklist-icon" viewBox="0 0 20 20" aria-hidden="true">
            <path v-if="step.status === 'COMPLETED'" d="m4 10 4 4 8-8" />
            <path v-else-if="step.status === 'FAILED'" d="m5 5 10 10M5 15 15 5" />
            <path v-else-if="step.status === 'SKIPPED'" d="M4 10h12" />
            <circle v-else cx="10" cy="10" r="6" />
          </svg>
          <span class="checklist-content">{{ step.content }}</span>
          <span class="checklist-status">{{ snapshot?.status === 'DELETED'
            ? t(`chat.checklist.status.${step.status}`)
            : snapshot?.status === 'UNFINISHED' && step.status === 'IN_PROGRESS'
              ? t('chat.checklist.unfinished') : step.status === 'IN_PROGRESS' && !executing
                ? t('chat.checklist.paused') : t(`chat.checklist.status.${step.status}`) }}</span>
        </li>
      </ul>
    </section>
    </Transition>
  </div>
</template>

<style scoped>
button { cursor: pointer; font: inherit; }
button:focus-visible { outline: 2px solid var(--task-muted); outline-offset: 2px; }
button:disabled { opacity: .5; cursor: wait; }
svg { flex: none; width: 14px; height: 14px; fill: none; stroke: currentColor; stroke-width: 1.5; stroke-linecap: round; stroke-linejoin: round; }

.task-panel {
  border-radius: 12px;
  padding: 0;
  overflow: hidden;
}

.checklist-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 38px;
  padding: 0 10px 0 14px;
  border-bottom: 1px solid color-mix(in srgb, var(--task-ink) 7%, transparent);
  color: var(--task-muted);
}

.checklist-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-md);
  font-weight: 500;
  color: var(--task-ink);
}

.checklist-header-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
}

.checklist-progress {
  padding-right: 6px;
  font-size: var(--lx-font-size-sm);
  color: var(--task-delete);
  font-variant-numeric: tabular-nums;
}

.checklist-icon-button {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 26px;
  height: 26px;
  border: 0;
  background: transparent;
  border-radius: 7px;
  color: var(--task-muted);
  transition: background .14s ease, color .14s ease;
}
.checklist-icon-button:hover:not(:disabled) {
  background: var(--task-hover);
  color: var(--task-ink);
}

.checklist-note {
  margin: 8px 14px 2px;
  font-size: var(--lx-font-size-sm);
  color: var(--task-muted);
  overflow-wrap: anywhere;
}
.checklist-note.is-error {
  color: var(--lx-danger);
  font-weight: 500;
}

.checklist-steps {
  display: flex;
  flex-direction: column;
  max-height: 260px;
  overflow-y: auto;
  margin: 0;
  padding: 6px;
  list-style: none;
  scrollbar-width: thin;
  scrollbar-color: color-mix(in srgb, var(--task-ink) 16%, transparent) transparent;
}
.checklist-steps::-webkit-scrollbar { width: 5px; }
.checklist-steps::-webkit-scrollbar-track { background: transparent; }
.checklist-steps::-webkit-scrollbar-thumb {
  background: color-mix(in srgb, var(--task-ink) 16%, transparent);
  border-radius: 99px;
}
.checklist-steps::-webkit-scrollbar-thumb:hover {
  background: color-mix(in srgb, var(--task-ink) 28%, transparent);
}

.checklist-step {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  min-height: 32px;
  flex: none;
  border-radius: 6px;
  padding: 5px 8px;
  color: var(--task-muted);
  transition: background .12s ease;
}
.checklist-step:hover { background: var(--task-hover); }

.checklist-icon {
  flex: none;
  width: 14px;
  height: 14px;
  color: var(--task-delete);
}
.checklist-step[data-status='IN_PROGRESS'] .checklist-icon { color: var(--task-ink); }
.checklist-step[data-status='FAILED'] .checklist-icon { color: var(--lx-danger); }

.checklist-content {
  flex: 1;
  min-width: 0;
  font-size: var(--lx-font-size-md);
  color: var(--task-ink);
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.checklist-step[data-status='IN_PROGRESS'] .checklist-content { font-weight: 500; }
.checklist-step[data-status='SKIPPED'] .checklist-content { color: var(--task-muted); }

.checklist-status {
  flex: none;
  font-size: var(--lx-font-size-sm);
  color: var(--task-muted);
  text-align: right;
  white-space: nowrap;
}
.checklist-step[data-status='IN_PROGRESS'] .checklist-status {
  color: var(--task-ink);
  font-weight: 500;
}
.checklist-step[data-status='FAILED'] .checklist-status {
  color: var(--lx-danger);
  font-weight: 500;
}

.checklist-loading { animation: checklist-spin .9s steps(8) infinite; }
@keyframes checklist-spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) { .checklist-loading { animation: none; } }

@media (max-width: 480px) {
  .checklist-header { padding: 0 8px 0 10px; gap: 8px; }
}
</style>
