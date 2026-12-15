<script setup lang="ts">
import {computed, ref, useId} from 'vue';
import {WORKFLOW_RUN_STATUS_KEYS, type WorkflowRunVO} from '../../types/workflow';
import {formatWorkflowDuration} from './workflow/workflowFormat';
import {t} from '../../i18n';
import './taskProgress.css';

/**
 * 工作流运行胶囊 + 历史列表浮层。
 *
 * <p>对齐 `TeamCollabPanel` / `BackgroundTaskPanel` 的胶囊与向上浮层样式，
 * 保证刷新页面后即便工作流预览面板已收起，用户仍能随时看到在跑或已跑过的工作流并一键直达。</p>
 */
const props = withDefaults(defineProps<{
  runs: WorkflowRunVO[];
  expanded?: boolean;
  isDark?: boolean;
}>(), {expanded: undefined});

const emit = defineEmits<{
  'update:expanded': [value: boolean];
  openRun: [run: WorkflowRunVO];
}>();

const panelId = useId();
const localExpanded = ref(false);
const expanded = computed({
  get: () => props.expanded ?? localExpanded.value,
  set: (value: boolean) => { localExpanded.value = value; emit('update:expanded', value); },
});

const runningRun = computed<WorkflowRunVO | null>(() =>
  props.runs.find(run => run.status === 'RUNNING') ?? null
);
const suspendedRun = computed<WorkflowRunVO | null>(() =>
  props.runs.find(run => run.status === 'SUSPENDED') ?? null
);

const summary = computed<string>(() => {
  if (runningRun.value) {
    return t('chat.workflowDock.running', {title: runningRun.value.workflowTitle});
  }
  if (suspendedRun.value) {
    return t('chat.workflowDock.suspended', {title: suspendedRun.value.workflowTitle});
  }
  return t('chat.workflowDock.runs', {count: props.runs.length});
});

const statusLabel = (status: string): string => {
  const key = WORKFLOW_RUN_STATUS_KEYS[status];
  return key ? t(key) : t('filePreview.workflowStatusUnknown');
};

const openRun = (run: WorkflowRunVO): void => {
  expanded.value = false;
  emit('openRun', run);
};
</script>

<template>
  <div v-if="runs.length" data-slot="workflow-runs" class="workflow-dock-runs">
    <button
      type="button"
      class="task-pill"
      data-testid="workflow-runs-toggle"
      data-slot="workflow-runs-toggle"
      :aria-label="expanded ? t('common.collapse') : t('chat.workflowDock.expand')"
      :aria-expanded="expanded"
      :aria-controls="panelId"
      @click="expanded = !expanded"
    >
      <span
        v-if="runningRun || suspendedRun"
        class="workflow-pill-dot"
        :class="runningRun ? 'is-running' : 'is-suspended'"
        aria-hidden="true"
      />
      <svg v-else viewBox="0 0 20 20" aria-hidden="true">
        <circle cx="5" cy="10" r="2.2" />
        <circle cx="15" cy="6" r="2.2" />
        <circle cx="15" cy="14" r="2.2" />
        <path d="M7.2 10h2.3c1.2 0 1.6-.6 2.1-2 .4-1.1.8-2 1.2-2M9.5 10c1.2 0 1.6.6 2.1 2 .4 1.1.8 2 1.2 2" />
      </svg>
      <span class="workflow-pill-text" aria-live="polite">{{ summary }}</span>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path :d="expanded ? 'm5 7 5 5 5-5' : 'm5 12 5-5 5 5'" /></svg>
    </button>
    <Transition name="task-popup">
      <section
        v-if="expanded"
        :id="panelId"
        class="task-panel"
        data-testid="workflow-runs-panel"
        data-slot="workflow-runs-panel"
        :aria-label="t('chat.workflowDock.title')"
      >
        <header class="task-panel-header" data-slot="workflow-runs-header">
          <svg viewBox="0 0 20 20" aria-hidden="true">
            <circle cx="5" cy="10" r="2.2" />
            <circle cx="15" cy="6" r="2.2" />
            <circle cx="15" cy="14" r="2.2" />
            <path d="M7.2 10h2.3c1.2 0 1.6-.6 2.1-2 .4-1.1.8-2 1.2-2M9.5 10c1.2 0 1.6.6 2.1 2 .4 1.1.8 2 1.2 2" />
          </svg>
          <span aria-live="polite">{{ t('chat.workflowDock.title') }}</span>
          <button
            type="button"
            class="task-icon-button"
            data-testid="workflow-runs-collapse"
            :title="t('common.collapse')"
            :aria-label="t('common.collapse')"
            @click="expanded = false"
          >
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m6 6 8 8M6 14l8-8" /></svg>
          </button>
        </header>
        <ul class="task-list" data-slot="workflow-runs-list">
          <li
            v-for="run in runs"
            :key="run.id"
            class="task-row"
            data-slot="workflow-runs-row"
            :data-status="run.status"
            :data-run-id="run.id"
          >
            <button
              type="button"
              class="task-open"
              :title="run.workflowTitle"
              @click="openRun(run)"
            >
              <span class="workflow-run-dot" :class="`is-${run.status.toLowerCase()}`" aria-hidden="true" />
              <span class="task-name">{{ run.workflowTitle }}</span>
              <span class="workflow-run-meta">{{ formatWorkflowDuration(run.durationMs) }}</span>
              <span class="task-state">{{ statusLabel(run.status) }}</span>
            </button>
          </li>
        </ul>
      </section>
    </Transition>
  </div>
</template>

<style scoped>
button { cursor: pointer; font: inherit; }
button:focus-visible { outline: 2px solid var(--task-muted); outline-offset: 3px; }
svg { flex: none; width: 15px; height: 15px; fill: none; stroke: currentColor; stroke-width: 1.4; stroke-linecap: round; stroke-linejoin: round; }
.workflow-pill-text { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.workflow-pill-dot,
.workflow-run-dot { flex: none; width: 7px; height: 7px; border-radius: 999px; background: var(--task-muted); }
.workflow-pill-dot.is-running,
.workflow-run-dot.is-running { background: var(--lx-accent); animation: wf-dock-pulse 1.1s ease-in-out infinite; }
.workflow-pill-dot.is-suspended,
.workflow-run-dot.is-suspended { background: var(--lx-warning); }
.workflow-run-dot.is-succeeded { background: var(--lx-success); }
.workflow-run-dot.is-failed,
.workflow-run-dot.is-interrupted { background: var(--lx-danger); }
@keyframes wf-dock-pulse { 0%, 100% { opacity: 0.4; } 50% { opacity: 1; } }
.task-panel-header { display: flex; gap: 8px; align-items: center; margin-bottom: 13px; color: var(--task-muted); }
.task-panel-header > span { flex: 1; }
.task-icon-button { display: inline-grid; place-items: center; flex: none; width: 22px; height: 22px; border: 0; background: transparent; border-radius: 6px; color: var(--task-muted); }
.task-icon-button:hover { background: var(--task-hover); color: var(--task-ink); }
.task-list { display: flex; flex-direction: column; gap: 2px; max-height: 210px; overflow-y: auto; margin: 0; padding: 0; list-style: none; }
.task-row { display: flex; gap: 8px; align-items: center; min-width: 0; min-height: 30px; border-radius: 8px; padding: 2px 5px; }
.task-row:hover { background: var(--task-hover); }
.task-open { display: flex; gap: 8px; align-items: center; flex: 1; min-width: 0; border: 0; background: transparent; padding: 0; color: inherit; text-align: left; }
.task-name { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.workflow-run-meta { flex: none; font-size: var(--lx-font-size-xs); color: var(--task-muted); font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; }
.task-state { flex: none; margin-left: auto; font-size: var(--lx-font-size-md); color: var(--task-muted); }
.task-row[data-status='FAILED'] .task-state,
.task-row[data-status='INTERRUPTED'] .task-state { color: var(--lx-danger); font-weight: 500; }
@media (max-width: 480px) { .task-panel { padding: 10px; } }
@media (prefers-reduced-motion: reduce) { .workflow-pill-dot.is-running, .workflow-run-dot.is-running { animation: none; } }
</style>
