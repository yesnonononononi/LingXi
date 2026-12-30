<script setup lang="ts">
import {computed, ref, useId, watch} from 'vue';
import type {BackgroundTasksState} from '../../views/chat/useBackgroundTasks';
import {type BackgroundTask, formatCompletedTaskDuration, isTaskActive} from '../../types/backgroundTask';
import {t} from '../../i18n';
import BackgroundTaskOutputView from './BackgroundTaskOutputView.vue';
import './taskProgress.css';

type TaskFilter = 'all' | 'running' | 'failed';

/**
 * 后台任务胶囊 + 列表。
 *
 * <p>输出不再挤在列表下面：{@code outputTarget='preview'} 时点一行交给宿主，在右侧预览面板里开一张
 * 「任务输出」标签；只有窄容器（子会话侧栏）还保留内嵌输出，且内嵌用的也是同一个视图组件。</p>
 */
const props = withDefaults(defineProps<{
  feed: BackgroundTasksState;
  isDark?: boolean;
  embedded?: boolean;
  expanded?: boolean;
  /** 输出落点：右侧预览面板，或列表下方内嵌。 */
  outputTarget?: 'preview' | 'inline';
}>(), { expanded: undefined, outputTarget: 'inline' });
const emit = defineEmits<{
  'update:expanded': [value: boolean];
  /** 需要宿主把这条任务的输出放到更大空间时触发（右侧预览面板）。 */
  openTask: [task: BackgroundTask];
}>();
const panelId = useId();
const { tasks, error, loading, now, runningCount, pendingCount, sessionId, selectedId,
  stoppingId, deletingId, deletingFinished, finishedCount,
  refresh, read, stop, removeTask, removeFinished, closeOutput } = props.feed;
const localExpanded = ref(false);
const activeFilter = ref<TaskFilter>('all');
const expanded = computed({ get: () => props.expanded ?? localExpanded.value,
  set: (value: boolean) => { localExpanded.value = value; emit('update:expanded', value); } });
const visible = computed(() => tasks.value.length > 0 || !!error.value);
const summary = computed(() => runningCount.value > 0
  ? t('chat.backgroundTasks.running', { count: runningCount.value })
  : pendingCount.value > 0 ? t('chat.backgroundTasks.pending', { count: pendingCount.value })
  : tasks.value.length ? t('chat.backgroundTasks.finished', { count: tasks.value.length }) : t('chat.backgroundTasks.title'));
const ordered = computed(() => [...tasks.value].sort((left, right) => Number(isTaskActive(right)) - Number(isTaskActive(left))));
const activeCount = computed(() => runningCount.value + pendingCount.value);
const failedCount = computed(() => tasks.value.filter(task => task.status === 'FAILED' || task.status === 'TIMEOUT').length);
const filtered = computed(() => {
  if (activeFilter.value === 'running') return ordered.value.filter(isTaskActive);
  if (activeFilter.value === 'failed') return ordered.value.filter(task => task.status === 'FAILED' || task.status === 'TIMEOUT');
  return ordered.value;
});
const title = (task: BackgroundTask) => task.intention?.trim() || task.command;
function elapsedShort(task: BackgroundTask): string {
  const started = Date.parse(task.createAt);
  return Number.isFinite(started)
    ? `${Math.max(0, Math.floor((now.value - started) / 1000))}s`
    : '';
}
function durationText(task: BackgroundTask): string {
  return task.status === 'RUNNING' ? elapsedShort(task) : formatCompletedTaskDuration(task) ?? '';
}
watch(sessionId, () => {
  expanded.value = false;
  activeFilter.value = 'all';
});
// 预览模式下输出归右侧面板所有：收起列表不该把面板里的任务也关掉。
watch(expanded, value => {
  if (!value && props.outputTarget === 'inline' && selectedId.value) closeOutput(selectedId.value);
});
function openOutput(task: BackgroundTask): void {
  // 预览模式下由宿主决定落点：列表这层不再自己读整段输出。
  if (props.outputTarget === 'preview') emit('openTask', task);
  else void read(task.id);
}
</script>

<template>
  <div v-if="visible" data-slot="background-tasks" :class="[embedded ? 'background-tasks embedded' : 'background-tasks w-full max-w-lx-chat mx-auto px-4', 'task-progress-surface']" :data-theme="isDark ? 'dark' : 'light'">
    <button type="button" class="task-pill" data-testid="background-task-toggle" data-slot="background-tasks-toggle"
      :aria-label="expanded ? t('common.collapse') : t('chat.backgroundTasks.expand')" :aria-expanded="expanded"
      :aria-controls="panelId" @click="expanded = !expanded; if (expanded) refresh()">
      <svg viewBox="0 0 20 20" aria-hidden="true"><circle cx="10" cy="10" r="7.2"/><path d="M10 5.5V10l3 2"/></svg>
      <span aria-live="polite">{{ summary }}</span>
      <span v-if="error" class="task-error-indicator" :title="error">!</span>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path :d="expanded ? 'm5 7 5 5 5-5' : 'm5 12 5-5 5 5'"/></svg>
    </button>
    <Transition name="task-popup">
    <section v-if="expanded" :id="panelId" class="task-panel" data-testid="background-task-panel" data-slot="background-tasks-panel" :aria-label="t('chat.backgroundTasks.title')">
      <header class="task-panel-header" data-slot="background-tasks-header">
        <div class="task-filter-tabs" role="tablist" :aria-label="t('chat.backgroundTasks.title')">
          <button
            type="button"
            role="tab"
            class="task-filter-tab"
            :class="{ 'is-active': activeFilter === 'all' }"
            :aria-selected="activeFilter === 'all'"
            @click="activeFilter = 'all'"
          >
            <span>{{ t('chat.backgroundTasks.filterAll') }}</span>
            <span class="task-filter-count">{{ tasks.length }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="task-filter-tab"
            :class="{ 'is-active': activeFilter === 'running' }"
            :aria-selected="activeFilter === 'running'"
            @click="activeFilter = 'running'"
          >
            <span>{{ t('chat.backgroundTasks.filterRunning') }}</span>
            <span class="task-filter-count">{{ activeCount }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="task-filter-tab"
            :class="{ 'is-active': activeFilter === 'failed' }"
            :aria-selected="activeFilter === 'failed'"
            @click="activeFilter = 'failed'"
          >
            <span>{{ t('chat.backgroundTasks.filterFailed') }}</span>
            <span class="task-filter-count">{{ failedCount }}</span>
          </button>
        </div>
        <div class="task-header-actions">
          <button v-if="finishedCount" type="button" class="task-clear-btn" data-testid="background-task-delete-finished"
            :disabled="!!deletingId || deletingFinished" @click="removeFinished()">
            {{ deletingFinished ? t('chat.backgroundTasks.deleting') : t('chat.backgroundTasks.deleteFinished') }}
          </button>
          <button type="button" class="task-icon-button" :title="t('common.refresh')" :disabled="loading"
            :aria-label="t('common.refresh')" @click="refresh()">
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M15.8 10a5.8 5.8 0 1 1-1.7-4.1L16 7.8"/><path d="M16 4.2v3.6h-3.6"/></svg>
          </button>
          <button type="button" class="task-icon-button" data-testid="background-task-collapse" :title="t('common.collapse')"
            :aria-label="t('common.collapse')" @click="expanded = false">
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m6 6 8 8M6 14l8-8"/></svg>
          </button>
        </div>
      </header>
      <p v-if="error" role="alert" class="task-error">{{ error }}</p>
      <ul class="task-list" data-slot="background-tasks-list">
        <li v-if="filtered.length === 0" class="task-empty">
          {{ t('chat.backgroundTasks.filterEmpty') }}
        </li>
        <li v-for="task in filtered" :key="task.id" class="task-row" :class="{ 'is-deletable': !isTaskActive(task) }" data-slot="background-tasks-row" :data-status="task.status" :data-task-id="task.id">
          <button type="button" class="task-open" :title="task.command" @click="openOutput(task)">
            <span class="task-dot" aria-hidden="true" />
            <span class="task-name">{{ title(task) }}</span>
            <span class="task-meta">
              <span class="task-state">{{ t(`chat.backgroundTasks.status.${task.status}`) }}</span>
              <span v-if="durationText(task)" class="task-duration" data-testid="background-task-duration">{{ durationText(task) }}</span>
            </span>
          </button>
          <button v-if="task.status === 'RUNNING'" type="button" class="task-stop" data-testid="background-task-stop"
            :disabled="!!stoppingId" :aria-label="t('chat.backgroundTasks.stopNamed', { name: title(task) })" @click="stop(task.id)">
            {{ stoppingId === task.id ? t('chat.backgroundTasks.stopping') : t('chat.backgroundTasks.stop') }}
          </button>
          <button v-else-if="!isTaskActive(task)" type="button" class="task-delete" data-testid="background-task-delete"
            :disabled="!!deletingId" :title="t('chat.backgroundTasks.delete')"
            :aria-label="t('chat.backgroundTasks.deleteNamed', { name: title(task) })" @click="removeTask(task.id)">
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M4 6.2h12"/><path d="M8.2 6.2V4.7c0-.66.54-1.2 1.2-1.2h1.2c.66 0 1.2.54 1.2 1.2v1.5"/><path d="m5.8 6.2.7 9.4c.06.9.81 1.6 1.71 1.6h3.58c.9 0 1.65-.7 1.71-1.6l.7-9.4"/><path d="M9 9.4v4.4m2-4.4v4.4"/></svg>
          </button>
        </li>
      </ul>
      <BackgroundTaskOutputView v-if="outputTarget === 'inline' && selectedId" :feed="feed" :task-id="selectedId"
        embedded closable @close="closeOutput(selectedId)" />
    </section>
    </Transition>
  </div>
</template>

<style scoped>
.background-tasks { margin-bottom: 12px; }
button { cursor: pointer; font: inherit; }
button:focus-visible { outline: 2px solid var(--task-muted); outline-offset: 2px; }
button:disabled { cursor: wait; opacity: .5; }
svg { flex: none; width: 14px; height: 14px; fill: none; stroke: currentColor; stroke-width: 1.5; stroke-linecap: round; stroke-linejoin: round; }

.task-panel {
  border-radius: 12px;
  padding: 0;
  overflow: hidden;
}

.task-panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 38px;
  padding: 0 10px 0 14px;
  border-bottom: 1px solid color-mix(in srgb, var(--task-ink) 7%, transparent);
  color: var(--task-muted);
}

.task-filter-tabs {
  display: flex;
  align-items: center;
  gap: 14px;
  height: 100%;
  min-width: 0;
}

.task-filter-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  font-size: var(--lx-font-size-md);
  font-weight: 500;
  color: var(--task-muted);
  white-space: nowrap;
  transition: color .14s ease;
}
.task-filter-tab:hover,
.task-filter-tab.is-active {
  color: var(--task-ink);
}
.task-filter-tab.is-active::after {
  content: "";
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 1.5px;
  background: var(--task-ink);
}

.task-filter-count {
  font-size: var(--lx-font-size-sm);
  color: var(--task-delete);
  font-variant-numeric: tabular-nums;
}

.task-header-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
}

.task-clear-btn {
  border: 0;
  background: transparent;
  color: var(--task-muted);
  font-size: var(--lx-font-size-md);
  font-weight: 500;
  padding: 4px 8px;
  border-radius: 6px;
  transition: background .14s ease, color .14s ease;
}
.task-clear-btn:hover:not(:disabled) {
  background: var(--task-hover);
  color: var(--task-ink);
}

.task-icon-button {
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
.task-icon-button:hover:not(:disabled) {
  background: var(--task-hover);
  color: var(--task-ink);
}

.task-list {
  display: flex;
  flex-direction: column;
  height: 204px;
  overflow-y: auto;
  margin: 0;
  padding: 6px;
  list-style: none;
  scrollbar-width: thin;
  scrollbar-color: color-mix(in srgb, var(--task-ink) 16%, transparent) transparent;
}
.task-list::-webkit-scrollbar { width: 5px; }
.task-list::-webkit-scrollbar-track { background: transparent; }
.task-list::-webkit-scrollbar-thumb {
  background: color-mix(in srgb, var(--task-ink) 16%, transparent);
  border-radius: 99px;
}
.task-list::-webkit-scrollbar-thumb:hover {
  background: color-mix(in srgb, var(--task-ink) 28%, transparent);
}

.task-empty {
  flex: 1;
  display: grid;
  place-items: center;
  font-size: var(--lx-font-size-md);
  color: var(--task-delete);
}

.task-row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  height: 32px;
  flex: none;
  border-radius: 6px;
  padding: 0 8px;
  transition: background .12s ease;
}
.task-row:hover { background: var(--task-hover); }

.task-open {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1;
  min-width: 0;
  height: 100%;
  border: 0;
  background: transparent;
  padding: 0;
  color: inherit;
  text-align: left;
  transition: padding-right .12s ease;
}
.task-row.is-deletable:hover .task-open,
.task-row.is-deletable:focus-within .task-open {
  padding-right: 30px;
}

.task-dot {
  width: 6px;
  height: 6px;
  border-radius: 99px;
  flex: none;
  background: var(--task-delete);
}
.task-row[data-status='RUNNING'] .task-dot {
  background: var(--task-ink);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--task-ink) 14%, transparent);
}
.task-row[data-status='PENDING'] .task-dot {
  background: transparent;
  border: 1.5px solid var(--task-ink);
}
.task-row[data-status='FAILED'] .task-dot,
.task-row[data-status='TIMEOUT'] .task-dot {
  background: var(--lx-danger);
}
.task-row[data-status='CANCELLED'] .task-dot,
.task-row[data-status='LOST'] .task-dot {
  background: transparent;
  border: 1.5px solid var(--task-delete);
}

.task-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-md);
  color: var(--task-ink);
}
.task-row[data-status='RUNNING'] .task-name { font-weight: 500; }
.task-row[data-status='CANCELLED'] .task-name,
.task-row[data-status='LOST'] .task-name { color: var(--task-muted); }

.task-meta {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  flex: none;
}

.task-state {
  font-size: var(--lx-font-size-sm);
  color: var(--task-muted);
  text-align: right;
  white-space: nowrap;
}
.task-row[data-status='RUNNING'] .task-state {
  color: var(--task-ink);
  font-weight: 500;
}
.task-row[data-status='FAILED'] .task-state,
.task-row[data-status='TIMEOUT'] .task-state {
  color: var(--lx-danger);
  font-weight: 500;
}

.task-duration {
  font-size: var(--lx-font-size-sm);
  color: var(--task-delete);
  text-align: right;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.task-row[data-status='RUNNING'] .task-duration {
  color: var(--task-muted);
  font-weight: 500;
}


.task-stop {
  flex: none;
  height: 24px;
  padding: 0 9px;
  border: 1px solid var(--task-border);
  border-radius: 6px;
  background: var(--task-bg);
  color: var(--task-muted);
  font-size: var(--lx-font-size-sm);
  font-weight: 500;
  transition: background .14s ease, color .14s ease, border-color .14s ease;
}
.task-stop:hover:not(:disabled) {
  border-color: color-mix(in srgb, var(--lx-danger) 28%, transparent);
  background: color-mix(in srgb, var(--lx-danger) 8%, transparent);
  color: var(--lx-danger);
}

.task-delete {
  position: absolute;
  right: 5px;
  top: 50%;
  transform: translateY(-50%);
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--task-delete);
  opacity: 0;
  pointer-events: none;
  transition: opacity .12s ease, background .14s ease, color .14s ease;
}
.task-row:hover .task-delete,
.task-row:focus-within .task-delete {
  opacity: 1;
  pointer-events: auto;
}
.task-delete:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lx-danger) 8%, transparent);
  color: var(--lx-danger);
}

.task-error, .task-error-indicator { color: var(--lx-danger); font-weight: 500; }
.task-error { margin: 8px 14px 2px; font-size: var(--lx-font-size-md); overflow-wrap: anywhere; }

@media (max-width: 480px) {
  .task-panel-header { padding: 0 8px 0 10px; gap: 8px; }
  .task-filter-tabs { gap: 10px; }
  .task-meta { gap: 6px; }
  .task-row.is-deletable .task-open { padding-right: 30px; }
  .task-delete { opacity: .75; pointer-events: auto; }
}
</style>
