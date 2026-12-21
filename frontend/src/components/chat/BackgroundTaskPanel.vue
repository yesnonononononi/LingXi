<script setup lang="ts">
import {computed, ref, useId, watch} from 'vue';
import type {BackgroundTasksState} from '../../views/chat/useBackgroundTasks';
import {type BackgroundTask, formatCompletedTaskDuration, isTaskActive} from '../../types/backgroundTask';
import {t} from '../../i18n';
import BackgroundTaskOutputView from './BackgroundTaskOutputView.vue';
import './taskProgress.css';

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
const expanded = computed({ get: () => props.expanded ?? localExpanded.value,
  set: (value: boolean) => { localExpanded.value = value; emit('update:expanded', value); } });
const visible = computed(() => tasks.value.length > 0 || !!error.value);
const summary = computed(() => runningCount.value > 0
  ? t('chat.backgroundTasks.running', { count: runningCount.value })
  : pendingCount.value > 0 ? t('chat.backgroundTasks.pending', { count: pendingCount.value })
  : tasks.value.length ? t('chat.backgroundTasks.finished', { count: tasks.value.length }) : t('chat.backgroundTasks.title'));
const ordered = computed(() => [...tasks.value].sort((left, right) => Number(isTaskActive(right)) - Number(isTaskActive(left))));
const title = (task: BackgroundTask) => task.intention?.trim() || task.command;
function elapsed(task: BackgroundTask): string {
  const started = Date.parse(task.createAt);
  return Number.isFinite(started)
    ? t('chat.backgroundTasks.elapsed', { seconds: Math.max(0, Math.floor((now.value - started) / 1000)) })
    : t('chat.backgroundTasks.status.RUNNING');
}
watch(sessionId, () => { expanded.value = false; });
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
        <svg viewBox="0 0 20 20" aria-hidden="true"><circle cx="10" cy="10" r="7.2"/><path d="M10 5.5V10l3 2"/></svg>
        <span aria-live="polite">{{ summary }}</span>
        <button v-if="finishedCount" type="button" class="task-stop" data-testid="background-task-delete-finished"
          :disabled="!!deletingId || deletingFinished" @click="removeFinished()">
          {{ deletingFinished ? t('chat.backgroundTasks.deleting') : t('chat.backgroundTasks.deleteFinished') }}
        </button>
        <button type="button" class="task-icon-button" :title="t('common.refresh')" :disabled="loading"
          :aria-label="t('common.refresh')" @click="refresh()">↻</button>
        <button type="button" class="task-icon-button" data-testid="background-task-collapse" :title="t('common.collapse')"
          :aria-label="t('common.collapse')" @click="expanded = false"><svg viewBox="0 0 20 20" aria-hidden="true"><path d="m6 6 8 8M6 14l8-8"/></svg></button>
      </header>
      <p v-if="error" role="alert" class="task-error">{{ error }}</p>
      <ul class="task-list" data-slot="background-tasks-list">
        <li v-for="task in ordered" :key="task.id" class="task-row" data-slot="background-tasks-row" :data-status="task.status" :data-task-id="task.id">
          <button type="button" class="task-open" :title="task.command" @click="openOutput(task)">
            <span class="task-icon" aria-hidden="true">
              <svg v-if="task.status === 'RUNNING'" class="task-spin" viewBox="0 0 20 20"><path d="M10 3a7 7 0 1 1-4.95 2.05"/></svg>
              <svg v-else-if="task.status === 'SUCCESS'" viewBox="0 0 20 20"><path d="m4.5 10.5 3.6 3.5 7.4-8"/></svg>
              <svg v-else-if="task.status === 'FAILED' || task.status === 'TIMEOUT'" viewBox="0 0 20 20"><path d="m6 6 8 8M14 6l-8 8"/></svg>
              <svg v-else-if="task.status === 'CANCELLED' || task.status === 'LOST'" viewBox="0 0 20 20"><circle cx="10" cy="10" r="6.5"/><path d="M6.5 10h7"/></svg>
              <svg v-else viewBox="0 0 20 20"><circle cx="10" cy="10" r="6.5"/><path d="M10 6.5V10l2.4 1.6"/></svg>
            </span>
            <span class="task-name">{{ title(task) }}</span>
            <span class="task-meta">
              <span class="task-state">{{ task.status === 'RUNNING' ? elapsed(task) : t(`chat.backgroundTasks.status.${task.status}`) }}</span>
              <span v-if="formatCompletedTaskDuration(task)" class="task-duration" data-testid="background-task-duration">{{ formatCompletedTaskDuration(task) }}</span>
            </span>
          </button>
          <button v-if="task.status === 'RUNNING'" type="button" class="task-stop" data-testid="background-task-stop"
            :disabled="!!stoppingId" :aria-label="t('chat.backgroundTasks.stopNamed', { name: title(task) })" @click="stop(task.id)">
            {{ stoppingId === task.id ? t('chat.backgroundTasks.stopping') : t('chat.backgroundTasks.stop') }}
          </button>
          <button v-if="!isTaskActive(task)" type="button" class="task-delete" data-testid="background-task-delete"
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
button:focus-visible { outline: 2px solid var(--task-muted); outline-offset: 3px; }
button:disabled { cursor: wait; opacity: .5; }
svg { flex: none; width: 15px; height: 15px; fill: none; stroke: currentColor; stroke-width: 1.5; stroke-linecap: round; stroke-linejoin: round; }
.task-panel-header {
  display: flex; gap: 8px; align-items: center;
  padding-bottom: 10px; margin-bottom: 4px;
  border-bottom: 1px solid color-mix(in srgb, var(--task-ink) 8%, transparent);
  color: var(--task-muted);
}
.task-panel-header > span { flex: 1; color: var(--task-ink); font-weight: 500; }
.task-icon-button { display: inline-grid; place-items: center; flex: none; width: 24px; height: 24px; border: 0; background: transparent; border-radius: 7px; color: var(--task-muted); transition: background .14s ease, color .14s ease; }
.task-icon-button:hover { background: var(--task-hover); color: var(--task-ink); }
.task-list { display: flex; flex-direction: column; max-height: 228px; overflow-y: auto; margin: 0; padding: 0; list-style: none; }
.task-row {
  position: relative; display: flex; gap: 8px; align-items: center; min-width: 0; min-height: 36px;
  border-radius: 9px; padding: 5px 8px; transition: background .14s ease;
}
.task-row + .task-row::before {
  content: ""; position: absolute; top: 0; left: 8px; right: 8px; height: 1px;
  background: color-mix(in srgb, var(--task-ink) 7%, transparent); pointer-events: none;
}
.task-row:hover { background: var(--task-hover); }
.task-row:hover::before, .task-row:hover + .task-row::before { opacity: 0; }
.task-open { display: flex; gap: 9px; align-items: center; flex: 1; min-width: 0; border: 0; background: transparent; padding: 0; color: inherit; text-align: left; }
.task-icon { display: inline-grid; place-items: center; flex: none; width: 16px; height: 16px; color: var(--task-muted); }
.task-row[data-status='RUNNING'] .task-icon { color: var(--task-ink); }
.task-row[data-status='FAILED'] .task-icon, .task-row[data-status='TIMEOUT'] .task-icon { color: var(--lx-danger); }
.task-row[data-status='CANCELLED'] .task-icon, .task-row[data-status='LOST'] .task-icon { color: var(--task-delete); }
.task-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--task-ink); }
.task-row[data-status='CANCELLED'] .task-name, .task-row[data-status='LOST'] .task-name { color: var(--task-muted); }
.task-meta { display: inline-flex; align-items: center; gap: 8px; flex: none; }
.task-state { flex: none; font-size: var(--lx-font-size-md); color: var(--task-muted); font-variant-numeric: tabular-nums; }
.task-row[data-status='RUNNING'] .task-state { color: var(--task-ink); font-weight: 500; }
.task-row[data-status='FAILED'] .task-state, .task-row[data-status='TIMEOUT'] .task-state { color: var(--lx-danger); font-weight: 500; }
.task-duration { flex: none; min-width: 44px; text-align: right; font-size: var(--lx-font-size-sm); color: var(--task-muted); opacity: .78; font-variant-numeric: tabular-nums; }
.task-stop { flex: none; padding: 2px 8px; border: 1px solid var(--task-border); border-radius: 6px; background: transparent; color: var(--task-muted); font-size: var(--lx-font-size-sm); transition: background .14s ease, color .14s ease; }
.task-stop:hover { color: var(--task-ink); background: var(--task-hover); }
.task-delete {
  display: inline-grid; place-items: center; flex: none; width: 24px; height: 24px; border: 0; border-radius: 7px;
  background: transparent; color: var(--task-delete); opacity: .42;
  transition: opacity .14s ease, background .14s ease, color .14s ease;
}
.task-row:hover .task-delete, .task-row:focus-within .task-delete { opacity: 1; }
.task-delete:hover:not(:disabled) { background: var(--task-hover); color: var(--task-delete-hover); }
.task-error, .task-error-indicator { color: var(--lx-danger); font-weight: 500; }
.task-error { margin: 5px 0 9px; font-size: var(--lx-font-size-md); overflow-wrap: anywhere; }
@keyframes task-spin { to { transform: rotate(360deg); } }
.task-spin { animation: task-spin .9s linear infinite; }
@media (prefers-reduced-motion: reduce) { .task-spin { animation: none; } }
@media (max-width: 480px) {
  .task-panel { padding: 10px; }
  .task-open { flex-wrap: wrap; column-gap: 6px; row-gap: 2px; }
  .task-name { max-width: calc(100% - 25px); }
  .task-meta { margin-left: 25px; }
  .task-duration { min-width: auto; text-align: left; }
  .task-delete { opacity: .75; }
}
</style>
