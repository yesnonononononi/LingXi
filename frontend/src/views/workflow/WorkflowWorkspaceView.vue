<script setup lang="ts">
import {computed, onMounted, ref, watch} from 'vue';
import {
  PanelLeftCloseIcon,
  PanelLeftOpenIcon,
} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import WorkflowCanvasView from '../../components/chat/WorkflowCanvasView.vue';
import LxSelect from '../../components/common/LxSelect.vue';
import {formatWorkflowDuration} from '../../components/chat/workflow/workflowFormat';
import {t} from '../../i18n';
import {isOk} from '../../utils/api';
import {WorkflowAPI, workflowFailureMessage} from '../../services/workflow';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {toast} from '../../composables/useToast';
import {useConfirm} from '../../composables/useConfirm';
import type {SelectOption} from '../../types/ui';
import type {WorkspaceVO} from '../../types/chat';
import {
  NEW_WORKFLOW_TAB_ID,
  WORKFLOW_RUN_STATUS_KEYS,
  compareWorkflowRunsDesc,
  workflowRunSettled,
  type WorkflowId,
  type WorkflowRunVO,
  type WorkflowVO,
} from '../../types/workflow';
import {useWorkflowRunStream} from './useWorkflowRunStream';

/** 目录栏里每个模板折叠展示的最近运行条数。 */
const RUNS_PER_TEMPLATE = 3;

const props = withDefaults(defineProps<{
  /** 目标工作区候选（工具栏选择器与目录筛选共用同一份工作区列表） */
  workspaces?: WorkspaceVO[];
  /** 当前主题 */
  isDark?: boolean;
  /** 进入工作台时要定位的模板 */
  initialWorkflowId?: string | null;
  /** 进入工作台时要定位的运行实例 */
  initialRunId?: WorkflowId | null;
  /** 进入工作台时的落点视图 */
  initialMode?: 'edit' | 'run';
  /** 外部再次定位同一模板时的刷新信号 */
  focusSeq?: number;
}>(), {
  workspaces: () => [],
  isDark: false,
  initialWorkflowId: null,
  initialRunId: null,
  initialMode: 'edit',
  focusSeq: 0,
});

const {confirm, notice} = useConfirm();

/** 目录页签：模板目录（含各自最近运行）与全部运行记录。 */
const catalogTab = ref<'templates' | 'runs'>('templates');
/** 目录栏收展：收起后只留一个展开按钮，把宽度让给画布。 */
const catalogCollapsed = ref(false);
/** 目录收展按钮文案：展开中与收起后分别指向下一步动作。 */
const catalogToggleLabel = computed<string>(() => (
  catalogCollapsed.value
    ? t('filePreview.workflowCatalogExpand')
    : t('filePreview.workflowCatalogCollapse')
));
/** 目录筛选的工作区：空串表示全部工作区。 */
const workspaceFilter = ref<string>('');

const templates = ref<WorkflowVO[]>([]);
const runs = ref<WorkflowRunVO[]>([]);

/** 当前画布挂载的模板 id；null 表示进入时未指定模板、正在等目录定位，`new` 表示新建模板。 */
const activeWorkflowId = ref<string | null>(props.initialWorkflowId ?? null);
/** 当前激活运行：唯一事件流的订阅键，null 表示没有在跑或待看的运行。 */
const activeRunId = ref<WorkflowId | null>(props.initialRunId ?? null);
/** 画布落点：进入时的视图与目标运行，配合同步自增的定位信号驱动画布跳转。 */
const canvasMode = ref<'edit' | 'run'>(props.initialMode);
const canvasInitialRunId = ref<WorkflowId | undefined>(props.initialRunId ?? undefined);
const focusSeq = ref(props.focusSeq);

/**
 * 画布挂载键：模板或定位信号变化即重建。
 *
 * <p>重建而不是靠 props 增量同步：目录点击是用户主动跳转，重建保证模板加载、视图落点与运行选择
 * 三件事一次到位，不必再往画布里塞一套「外部跳转」状态机。</p>
 */
const canvasKey = computed<string>(() =>
  activeWorkflowId.value === null ? '' : `${activeWorkflowId.value}#${focusSeq.value}`
);

/** 单条运行的独立事件流：按激活运行订阅，切换运行即换流。 */
const stream = useWorkflowRunStream({runId: computed<WorkflowId | null>(() => activeRunId.value)});

const sortedRuns = computed<WorkflowRunVO[]>(() => [...runs.value].sort(compareWorkflowRunsDesc));

const workspaceFilterOptions = computed<SelectOption<string>[]>(() => [
  {label: t('filePreview.workflowAllWorkspaces'), value: ''},
  ...props.workspaces.map(ws => ({
    label: ws.name || ws.workDir || t('chat.sidebar.workspace'),
    value: String(ws.id),
  })),
]);

const runsOfTemplate = (workflowId: WorkflowId): WorkflowRunVO[] =>
  sortedRuns.value.filter(run => run.workflowId === workflowId).slice(0, RUNS_PER_TEMPLATE);

const statusLabel = (status: string): string => {
  const key = WORKFLOW_RUN_STATUS_KEYS[status];
  return key ? t(key) : t('filePreview.workflowStatusUnknown');
};

let runsRequestVersion = 0;

/** 最近更新的模板：列表顺序由后端配置决定，取 updateAt 最新的那条。 */
const newestTemplate = (list: readonly WorkflowVO[]): WorkflowVO | null => {
  let newest: WorkflowVO | null = null;
  let newestAt = '';
  for (const item of list) {
    const at = item.updateAt ?? item.createAt ?? '';
    if (newest === null || at > newestAt) {
      newest = item;
      newestAt = at;
    }
  }
  return newest;
};

const resolveInitialWorkflow = (): void => {
  if (activeWorkflowId.value !== null) return;
  activeWorkflowId.value = newestTemplate(templates.value)?.id ?? NEW_WORKFLOW_TAB_ID;
};

const loadTemplates = async (): Promise<void> => {
  try {
    const res = await WorkflowAPI.list();
    if (!isOk(res.code)) return;
    templates.value = res.data ?? [];
    resolveInitialWorkflow();
  } catch (err) {
    console.warn('[WorkflowWorkspaceView] 读取工作流模板列表失败:', err);
    resolveInitialWorkflow();
  }
};

const loadRuns = async (): Promise<void> => {
  const version = ++runsRequestVersion;
  const filter = workspaceFilter.value;
  try {
    const res = await WorkflowAPI.listRuns({workspaceId: filter || undefined});
    if (version !== runsRequestVersion || workspaceFilter.value !== filter) return;
    if (!isOk(res.code)) return;
    runs.value = res.data ?? [];
  } catch (err) {
    console.warn('[WorkflowWorkspaceView] 读取工作流运行记录失败:', err);
  }
};

/**
 * 打开一个模板：落点是编辑视图，不带运行。
 *
 * @param workflowId 模板标识；`new` 表示新建模板
 */
const openTemplate = (workflowId: string): void => {
  activeWorkflowId.value = workflowId;
  activeRunId.value = null;
  canvasMode.value = 'edit';
  canvasInitialRunId.value = undefined;
  focusSeq.value += 1;
};

/**
 * 打开一条运行：定位到它所属的模板并直接落到运行视图。
 *
 * @param run 目录里选中的运行实例
 */
const openRun = (run: WorkflowRunVO): void => {
  activeWorkflowId.value = run.workflowId;
  activeRunId.value = run.id;
  canvasMode.value = 'run';
  canvasInitialRunId.value = run.id;
  focusSeq.value += 1;
};

const handleTitleChange = (): void => {
  void loadTemplates();
};

const handleCreated = (payload: {id: WorkflowId; title: string}): void => {
  activeWorkflowId.value = payload.id;
  void loadTemplates();
};

const handleDeleted = (): void => {
  const current = activeWorkflowId.value;
  templates.value = templates.value.filter(item => item.id !== current);
  openTemplate(templates.value[0]?.id ?? NEW_WORKFLOW_TAB_ID);
};

/** 画布换选运行（含触发新运行、切历史运行）：事件流跟着换订阅。 */
const handleActiveRunChange = (runId: WorkflowId): void => {
  const next = runId === '' ? null : runId;
  if (next === activeRunId.value) return;
  activeRunId.value = next;
  void loadRuns();
};

/**
 * 删除一条终态运行：先确认，删除成功后按快照对账 —— 不把「点过删除」当成已删掉。
 */
const removeRun = async (run: WorkflowRunVO): Promise<void> => {
  const ok = await confirm({
    title: t('filePreview.workflowRunDelete'),
    content: t('filePreview.workflowRunDeleteConfirm', {title: run.workflowTitle}),
    type: 'danger',
    confirmText: t('common.remove'),
  });
  if (!ok) return;
  try {
    const res = await WorkflowAPI.deleteRun(run.id);
    if (!isOk(res.code)) {
      void notice(workflowFailureMessage(res, t('filePreview.workflowRunDeleteFailed')));
      return;
    }
  } catch (err) {
    void notice(resolveUserFacingMessage(err, t('filePreview.workflowRunDeleteFailed')));
    return;
  }
  const deletedActive = activeRunId.value === run.id;
  if (deletedActive) {
    activeRunId.value = null;
    canvasInitialRunId.value = undefined;
  }
  await loadRuns();
  if (deletedActive) {
    // 删掉的正是当前查看的运行：重新定位画布，避免详情仍指向已不存在的节点
    focusSeq.value += 1;
  }
  toast(t('filePreview.workflowRunDeleted'), 'success');
};

watch(workspaceFilter, () => {
  void loadRuns();
});

// 每次运行事件推进都重拉一次运行列表：目录里的状态、耗时与实例数没有别的实时来源。
watch(() => stream.revision.value, () => {
  if (activeRunId.value !== null) void loadRuns();
});

watch(() => props.focusSeq, () => {
  activeWorkflowId.value = props.initialWorkflowId ?? null;
  activeRunId.value = props.initialRunId ?? null;
  canvasMode.value = props.initialMode;
  canvasInitialRunId.value = props.initialRunId ?? undefined;
  resolveInitialWorkflow();
  focusSeq.value += 1;
});

onMounted(() => {
  void loadTemplates();
  void loadRuns();
});
</script>

<template>
  <div class="workflow-workspace">
    <aside
      class="workflow-catalog"
      :class="{'is-collapsed': catalogCollapsed}"
      data-slot="workflow-catalog"
      :aria-label="t('filePreview.workflowDirectoryAria')"
    >
      <div class="workflow-catalog-head">
        <div class="workflow-catalog-head-top">
          <div v-if="!catalogCollapsed" class="workflow-catalog-tabs" role="tablist">
            <button
              type="button"
              role="tab"
              data-slot="workflow-catalog-templates"
              :aria-selected="catalogTab === 'templates'"
              :class="['workflow-catalog-tab', {'is-active': catalogTab === 'templates'}]"
              @click="catalogTab = 'templates'"
            >
              {{ t('filePreview.workflowCatalogTemplates') }}
            </button>
            <button
              type="button"
              role="tab"
              data-slot="workflow-catalog-runs"
              :aria-selected="catalogTab === 'runs'"
              :class="['workflow-catalog-tab', {'is-active': catalogTab === 'runs'}]"
              @click="catalogTab = 'runs'"
            >
              {{ t('filePreview.workflowCatalogRuns') }}
            </button>
          </div>
          <button
            type="button"
            class="workflow-catalog-toggle"
            data-slot="workflow-catalog-toggle"
            :aria-expanded="!catalogCollapsed"
            :title="catalogToggleLabel"
            :aria-label="catalogToggleLabel"
            @click="catalogCollapsed = !catalogCollapsed"
          >
            <HugeiconsIcon
              :icon="((catalogCollapsed ? PanelLeftOpenIcon : PanelLeftCloseIcon) as IconArray)"
              :size="16"
              :stroke-width="1.8"
              aria-hidden="true"
            />
          </button>
        </div>
        <div v-if="!catalogCollapsed" class="workflow-catalog-filter">
          <LxSelect
            v-model="workspaceFilter"
            variant="popup"
            size="sm"
            :options="workspaceFilterOptions"
            :label="t('chat.sidebar.workspace')"
            :placeholder="t('chat.sidebar.workspace')"
          />
        </div>
      </div>

      <div v-if="!catalogCollapsed" class="workflow-catalog-body">
        <template v-if="catalogTab === 'templates'">
          <p v-if="templates.length === 0" class="workflow-catalog-empty">
            {{ t('filePreview.workflowNoTemplates') }}
          </p>
          <ul v-else class="workflow-template-list">
            <li v-for="template in templates" :key="template.id" class="workflow-template">
              <button
                type="button"
                class="workflow-template-row"
                :class="{'is-active': activeWorkflowId === template.id}"
                @click="openTemplate(template.id)"
              >
                <span class="workflow-template-name">{{ template.title }}</span>
              </button>
              <ul v-if="runsOfTemplate(template.id).length" class="workflow-run-list">
                <li v-for="run in runsOfTemplate(template.id)" :key="run.id">
                  <button
                    type="button"
                    class="workflow-run-row"
                    :class="{'is-active': activeRunId === run.id}"
                    @click="openRun(run)"
                  >
                    <span class="workflow-run-dot" :class="`is-${run.status.toLowerCase()}`" aria-hidden="true" />
                    <span class="workflow-run-status">{{ statusLabel(run.status) }}</span>
                    <span class="workflow-run-duration">{{ formatWorkflowDuration(run.durationMs) }}</span>
                  </button>
                </li>
              </ul>
            </li>
          </ul>
        </template>

        <template v-else>
          <p v-if="sortedRuns.length === 0" class="workflow-catalog-empty">
            {{ t('filePreview.workflowRunsEmpty') }}
          </p>
          <ul v-else class="workflow-template-list">
            <li v-for="run in sortedRuns" :key="run.id" class="workflow-run-entry">
              <button
                type="button"
                class="workflow-run-row"
                :class="{'is-active': activeRunId === run.id}"
                @click="openRun(run)"
              >
                <span class="workflow-run-dot" :class="`is-${run.status.toLowerCase()}`" aria-hidden="true" />
                <span class="workflow-run-label">{{ run.workflowTitle }}</span>
                <span class="workflow-run-status">{{ statusLabel(run.status) }}</span>
                <span class="workflow-run-duration">{{ formatWorkflowDuration(run.durationMs) }}</span>
              </button>
              <button
                v-if="workflowRunSettled(run.status)"
                type="button"
                class="workflow-run-delete"
                :title="t('filePreview.workflowRunDelete')"
                :aria-label="t('filePreview.workflowRunDelete')"
                @click="removeRun(run)"
              >
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                  <path stroke-linecap="round" d="M6 6l12 12M18 6L6 18" />
                </svg>
              </button>
            </li>
          </ul>
        </template>
      </div>

      <button
        v-if="!catalogCollapsed"
        type="button"
        data-slot="workflow-catalog-new"
        :class="['workflow-catalog-new', {'is-active': activeWorkflowId === NEW_WORKFLOW_TAB_ID}]"
        @click="openTemplate(NEW_WORKFLOW_TAB_ID)"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
          <path stroke-linecap="round" d="M12 5v14M5 12h14" />
        </svg>
        <span class="truncate">{{ t('filePreview.workflowNewTemplate') }}</span>
      </button>
    </aside>

    <!-- 目标工作区默认取目录筛选的工作区：在某个工作区下看运行，新建的运行也就落在那里 -->
    <WorkflowCanvasView
      v-if="activeWorkflowId !== null"
      :key="canvasKey"
      class="workflow-workspace-canvas"
      :workflowId="activeWorkflowId"
      :workspaceId="workspaceFilter || null"
      :workspaces="props.workspaces"
      :stream="stream"
      :initialMode="canvasMode"
      :initialRunId="canvasInitialRunId"
      :focusSeq="focusSeq"
      :isDark="props.isDark"
      @titleChange="handleTitleChange"
      @created="handleCreated"
      @deleted="handleDeleted"
      @activeRunChange="handleActiveRunChange"
    />
  </div>
</template>

<style scoped>
/* 配色只用面板令牌（同 WorkflowCanvasView）：`--file-*` 是中性墨阶，语义色取 `--lx-*`。 */
.workflow-workspace {
  display: flex;
  min-width: 0;
  min-height: 0;
  height: 100%;
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-md, 12px);
  /* 工作台容器重设字阶：比全局字阶低两档，目录、画布与检查器共用令牌即整页生效。 */
  --lx-font-size-2xs: calc(9px * var(--lx-font-scale, 1));
  --lx-font-size-xs: calc(9px * var(--lx-font-scale, 1));
  --lx-font-size-sm: calc(9px * var(--lx-font-scale, 1));
  --lx-font-size-md: calc(10px * var(--lx-font-scale, 1));
  --lx-font-size-lg: calc(11px * var(--lx-font-scale, 1));
  --lx-font-size-xl: calc(12px * var(--lx-font-scale, 1));
  --lx-font-size-2xl: calc(13px * var(--lx-font-scale, 1));
  --lx-font-size-3xl: calc(14px * var(--lx-font-scale, 1));
}

.workflow-catalog {
  display: flex;
  flex: none;
  flex-direction: column;
  width: 240px;
  min-height: 0;
  border-right: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--lx-surface-sidebar);
}

.workflow-catalog-head {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px 8px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
}

.workflow-catalog-head-top {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.workflow-catalog-tabs {
  flex: 1 1 auto;
  display: flex;
  gap: 4px;
  min-width: 0;
}

.workflow-catalog-toggle {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  transition: background-color 100ms ease-out, color 100ms ease-out;
}

.workflow-catalog-toggle:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-catalog.is-collapsed {
  width: 44px;
}

.workflow-catalog.is-collapsed .workflow-catalog-head {
  padding: 8px 0;
  border-bottom: 0;
}

.workflow-catalog.is-collapsed .workflow-catalog-head-top {
  justify-content: center;
}

.workflow-catalog-tab {
  flex: 1 1 0;
  padding: 4px 8px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  font-family: inherit;
  font-size: var(--lx-font-size-lg, 13px);
  font-weight: 600;
  line-height: 18px;
  cursor: pointer;
  transition: background-color 100ms ease-out, color 100ms ease-out, border-color 100ms ease-out;
}

.workflow-catalog-tab:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-catalog-tab.is-active {
  border-color: var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-catalog-filter {
  min-width: 0;
}

.workflow-catalog-body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: 6px;
}

.workflow-catalog-empty {
  margin: 16px 8px;
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-md, 12px);
  line-height: 18px;
}

.workflow-template-list,
.workflow-run-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.workflow-template-row,
.workflow-run-row {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--file-ink, var(--lx-text-primary));
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color 100ms ease-out, border-color 100ms ease-out;
}

.workflow-template-row:hover,
.workflow-run-row:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-template-row.is-active,
.workflow-run-row.is-active {
  border-color: var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
}

.workflow-template-name,
.workflow-run-label {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-lg, 13px);
  font-weight: 600;
}

.workflow-template-name {
  font-weight: 500;
}

.workflow-run-list {
  padding-left: 12px;
}

.workflow-run-row {
  padding: 4px 8px;
}

.workflow-run-entry {
  display: flex;
  align-items: center;
  gap: 2px;
}

.workflow-run-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--file-muted, var(--lx-text-muted));
}

.workflow-run-dot.is-running,
.workflow-run-dot.is-prepared {
  background: var(--lx-accent);
}

.workflow-run-dot.is-succeeded {
  background: var(--lx-success);
}

.workflow-run-dot.is-failed,
.workflow-run-dot.is-interrupted {
  background: var(--lx-danger);
}

.workflow-run-dot.is-suspended {
  background: var(--lx-warning);
}

.workflow-run-status,
.workflow-run-duration {
  flex: none;
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-sm, 11px);
  font-variant-numeric: tabular-nums;
  line-height: 14px;
}

.workflow-run-status {
  font-weight: 600;
}

.workflow-run-delete {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  transition: background-color 100ms ease-out, color 100ms ease-out;
}

.workflow-run-delete:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--lx-danger);
}

.workflow-run-delete svg,
.workflow-catalog-new svg {
  width: 12px;
  height: 12px;
}

.workflow-catalog-new {
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 6px;
  padding: 8px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-muted, var(--lx-text-muted));
  font-family: inherit;
  font-size: var(--lx-font-size-lg, 13px);
  font-weight: 600;
  cursor: pointer;
  transition: background-color 100ms ease-out, color 100ms ease-out, border-color 100ms ease-out;
}

.workflow-catalog-new:hover,
.workflow-catalog-new.is-active {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-workspace-canvas {
  flex: 1 1 0;
  min-width: 0;
  min-height: 0;
}

@media (prefers-reduced-motion: reduce) {
  .workflow-catalog-tab,
  .workflow-catalog-toggle,
  .workflow-template-row,
  .workflow-run-row,
  .workflow-run-delete,
  .workflow-catalog-new {
    transition: none;
  }
}
</style>
