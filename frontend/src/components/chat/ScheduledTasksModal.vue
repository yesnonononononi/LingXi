<script setup lang="ts">
/**
 * 定时任务弹窗：只做「取数 + 动作编排 + 外壳」。
 *
 * 三块内容各自成件：表单（ScheduledTaskFormPanel）、列表（ScheduledTaskListPane）、
 * 详情与审计（ScheduledTaskDetailPane）。动作准入由详情件从任务自身派生，
 * 这里不再替它算「运行中能不能改」。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import LxModal from '../common/LxModal.vue';
import ScheduledTaskFormPanel from './scheduled/ScheduledTaskFormPanel.vue';
import ScheduledTaskListPane from './scheduled/ScheduledTaskListPane.vue';
import ScheduledTaskDetailPane from './scheduled/ScheduledTaskDetailPane.vue';
import { ScheduledTaskAPI } from '../../services/scheduledTask';
import { AgentAPI } from '../../services/agent';
import { useConfirm } from '../../composables/useConfirm';
import { useApplicationSessionStore } from '../../stores/applicationSessionStore';
import { useTheme } from '../../composables/useTheme';
import { isOk } from '../../utils/api';
import { t } from '../../i18n';
import type { AgentVO, ModelConfig, SessionVO, WorkspaceVO } from '../../types/chat';
import type { ScheduledTaskCommand, ScheduledTaskVO } from '../../types/scheduledTask';

const props = defineProps<{
  isOpen: boolean;
  isDark?: boolean;
  models: ModelConfig[];
  workspaces: WorkspaceVO[];
  deleteSession: (sessionId: string) => Promise<void>;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'openSession', sessionId: string): void;
  /** 任务被删除时，后端连带删掉它派生的审计会话；把 id 交给外壳收口本地会话状态。 */
  (e: 'sessionsRemoved', sessionIds: string[]): void;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);
const { confirm, notice } = useConfirm();
const applicationSessions = useApplicationSessionStore();

/** 打开期间的事件订阅退订句柄；null 表示当前没订阅。 */
let unfollow: (() => void) | null = null;

const tasks = ref<ScheduledTaskVO[]>([]);
const agents = ref<AgentVO[]>([]);
const loading = ref(false);
const saving = ref(false);
const errorMessage = ref('');

const selectedTaskId = ref<string | null>(null);
const auditSessions = ref<SessionVO[]>([]);
const loadingSessions = ref(false);

/**
 * 表单的打开状态与编辑目标收在同一条状态里。
 *
 * <p>拆成两个 ref 时「打开编辑」必须分两步：先置开、再调面板的命令式入口回填。而面板由
 * `v-if` 挂载，置开的同一个 tick 里 `formRef` 还是 null，回填被可选链静默吞掉 ——
 * 表单挂出来全是默认值（编辑任务看不到原配置，这就是那个 bug）。
 * 现在只有「编辑谁」一个真源，面板在 mount 时自行折算初值，顺序问题不复存在。</p>
 */
const editingTask = ref<ScheduledTaskVO | null>(null);
const formOpen = ref(false);

const formRef = ref<InstanceType<typeof ScheduledTaskFormPanel> | null>(null);

const selectedTask = computed(() => tasks.value.find(item => item.id === selectedTaskId.value) ?? null);

const panelClass = computed(() =>
  [
    'w-[980px] max-w-[calc(100vw-2rem)] h-[680px] max-h-[calc(100vh-2rem)] rounded-2xl shadow-2xl border flex flex-col overflow-hidden',
    formOpen.value ? 'p-0' : 'p-6',
    isDark.value
      ? 'bg-lx-canvas border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' '),
);

/** 审计会话只在这个入口加载：由选中的任务驱动，避免与列表刷新各发一次。 */
async function loadAuditSessions(taskId: string): Promise<void> {
  loadingSessions.value = true;
  try {
    const res = await ScheduledTaskAPI.sessions(taskId);
    if (isOk(res.code) && res.data) {
      auditSessions.value = res.data;
    } else {
      auditSessions.value = [];
      // 审计列表拉不到要说出来：静默当空列表会让用户以为任务从没跑过。
      errorMessage.value = res.errMsg || t('chat.scheduledTasks.auditLoadFailed');
    }
  } catch (err) {
    auditSessions.value = [];
    errorMessage.value = err instanceof Error ? err.message : t('chat.scheduledTasks.auditLoadFailed');
  } finally {
    loadingSessions.value = false;
  }
}

async function loadAgents(): Promise<void> {
  try {
    const res = await AgentAPI.list(1, 100);
    if (isOk(res.code) && res.data?.records) {
      agents.value = res.data.records;
    }
  } catch {
    // 智能体列表只影响表单下拉，取不到就保持空并可留空选择，不拦任务本身的增删改。
    agents.value = [];
  }
}

async function loadTasks(preserveSelection = true): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    const res = await ScheduledTaskAPI.list();
    if (!isOk(res.code) || !res.data) {
      errorMessage.value = res.errMsg || t('chat.scheduledTasks.loadFailed');
      return;
    }
    tasks.value = res.data;
    const keep = preserveSelection && tasks.value.some(item => item.id === selectedTaskId.value);
    const nextId = keep ? selectedTaskId.value : (tasks.value[0]?.id ?? null);
    if (nextId === selectedTaskId.value) {
      // 选中项没变，watch 不会触发，这里补一次刷新。
      if (nextId) {
        await loadAuditSessions(nextId);
      } else {
        auditSessions.value = [];
      }
    } else {
      selectedTaskId.value = nextId;
    }
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : t('chat.scheduledTasks.loadFailed');
  } finally {
    loading.value = false;
  }
}

watch(() => props.isOpen, (open) => {
  followEvents(open);
  if (!open) return;
  formOpen.value = false;
  editingTask.value = null;
  void loadTasks();
  void loadAgents();
});

/**
 * 面板打开期间跟随应用事件流：任务定义被别处改动（包括 Agent 用 create_scheduled_task 建出来的）
 * 或某次执行结算后，列表自己重取一次，用户不必关掉再开。
 *
 * <p>只在打开时订阅：关掉后没有任何界面要看这份快照，继续收事件只会白发请求。</p>
 */
function followEvents(open: boolean): void {
  if (open && !unfollow) {
    const reload = (): void => {
      if (props.isOpen) void loadTasks();
    };
    const offChanged = applicationSessions.onScheduledTaskChanged(reload);
    const offRun = applicationSessions.onScheduledTaskEvent(reload);
    unfollow = () => {
      offChanged();
      offRun();
    };
  } else if (!open && unfollow) {
    unfollow();
    unfollow = null;
  }
}

onUnmounted(() => followEvents(false));

watch(selectedTaskId, (id) => {
  if (!id || !props.isOpen) {
    auditSessions.value = [];
    return;
  }
  void loadAuditSessions(id);
});

function openCreateForm(): void {
  errorMessage.value = '';
  editingTask.value = null;
  formOpen.value = true;
}

function openEditForm(task: ScheduledTaskVO): void {
  errorMessage.value = '';
  editingTask.value = task;
  formOpen.value = true;
}

async function saveForm(command: ScheduledTaskCommand, files: File[], editingId: string | null): Promise<void> {
  saving.value = true;
  errorMessage.value = '';
  try {
    const res = editingId
      ? await ScheduledTaskAPI.update(editingId, command)
      : await ScheduledTaskAPI.create(command);
    if (!isOk(res.code) || !res.data) {
      errorMessage.value = res.errMsg || t('chat.scheduledTasks.saveFailed');
      return;
    }
    let saved = res.data;
    for (let index = 0; index < files.length; index += 1) {
      const uploadRes = await ScheduledTaskAPI.uploadAttachment(saved.id, files[index]);
      if (!isOk(uploadRes.code) || !uploadRes.data) {
        formRef.value?.markUploadRetry(saved.id, index);
        selectedTaskId.value = saved.id;
        await loadTasks();
        errorMessage.value = uploadRes.errMsg || t('chat.scheduledTasks.uploadFailed');
        return;
      }
      saved = uploadRes.data;
    }
    selectedTaskId.value = saved.id;
    formOpen.value = false;
    await loadTasks();
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : t('chat.scheduledTasks.saveFailed');
  } finally {
    saving.value = false;
  }
}

async function handleTogglePause(task: ScheduledTaskVO): Promise<void> {
  const res = task.status === 'PAUSED'
    ? await ScheduledTaskAPI.resume(task.id, false)
    : await ScheduledTaskAPI.pause(task.id);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks();
}

async function handleRunNow(task: ScheduledTaskVO): Promise<void> {
  const res = await ScheduledTaskAPI.resume(task.id, true);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks();
}

async function handleDeleteTask(task: ScheduledTaskVO): Promise<void> {
  const ok = await confirm({
    title: t('chat.scheduledTasks.deleteTitle'),
    content: t('chat.scheduledTasks.deleteConfirm'),
  });
  if (!ok) return;
  const res = await ScheduledTaskAPI.delete(task.id);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  // 删除是级联的：后端把该任务的审计会话一并删了，本地要跟着忘掉它们。
  // id 统一转字符串：消费方（handleSessionsRemoved）按 string[] 处理，且雪花 id 不能用 number 传。
  emit('sessionsRemoved', auditSessions.value.map(item => String(item.id)));
  await loadTasks(false);
}

async function handleDeleteAttachment(task: ScheduledTaskVO, attachmentId: string): Promise<void> {
  const res = await ScheduledTaskAPI.deleteAttachment(task.id, attachmentId);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks();
}

async function handleDeleteAuditSession(sessionId: string): Promise<void> {
  await props.deleteSession(sessionId);
  if (selectedTaskId.value) {
    await loadAuditSessions(selectedTaskId.value);
  }
}

function handleOpenAuditSession(sessionId: string): void {
  emit('openSession', sessionId);
  emit('close');
}
</script>

<template>
  <LxModal
    :open="isOpen"
    :close-on-backdrop="!formOpen"
    :close-on-esc="!formOpen"
    :aria-label="t('chat.scheduledTasks.title')"
    overlay-class="z-50 bg-lx-overlay backdrop-blur-sm"
    transition-name="lx-modal"
    :panel-class="panelClass"
    @close="emit('close')"
  >
    <div
      class="flex items-center justify-between gap-4 border-b border-lx-border-subtle"
      :class="formOpen ? 'h-13 px-5 flex-none' : 'pb-4'"
    >
      <div>
        <h2 class="font-semibold text-lx-primary" :class="formOpen ? 'text-sm' : 'text-base'">
          {{ formOpen ? (editingTask ? t('chat.scheduledTasks.edit') : t('chat.scheduledTasks.create')) : t('chat.scheduledTasks.title') }}
        </h2>
        <p v-if="!formOpen" class="text-xs text-lx-tertiary mt-0.5">{{ t('chat.scheduledTasks.subtitle') }}</p>
      </div>
      <div class="flex items-center gap-2">
        <button
          v-if="!formOpen"
          type="button"
          class="px-3 py-1.5 rounded-lg text-xs font-medium bg-lx-accent text-lx-on-accent hover:opacity-90 cursor-pointer"
          @click="openCreateForm"
        >
          {{ t('chat.scheduledTasks.create') }}
        </button>
        <button
          type="button"
          class="rounded-lg text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover cursor-pointer"
          :class="formOpen ? 'w-7 h-7 grid place-items-center text-base leading-none' : 'px-2.5 py-1.5 text-xs'"
          :aria-label="t('common.close')"
          @click="formOpen ? (formOpen = false) : emit('close')"
        >
          {{ formOpen ? '×' : t('common.close') }}
        </button>
      </div>
    </div>

    <div
      v-if="errorMessage"
      class="rounded-xl border border-lx-danger/40 bg-lx-danger/10 px-3 py-2 text-xs text-lx-danger"
      :class="formOpen ? 'mx-5 mt-3' : 'mt-3'"
    >
      {{ errorMessage }}
    </div>

    <ScheduledTaskFormPanel
      v-if="formOpen"
      :key="editingTask?.id ?? 'new'"
      ref="formRef"
      :models="models"
      :workspaces="workspaces"
      :agents="agents"
      :saving="saving"
      :initial-task="editingTask"
      @submit="saveForm"
      @cancel="formOpen = false"
      @invalid="errorMessage = $event"
    />

    <div v-else class="mt-4 flex-1 min-h-0 grid grid-cols-12 gap-4">
      <ScheduledTaskListPane
        :tasks="tasks"
        :loading="loading"
        :selected-task-id="selectedTaskId"
        @select="selectedTaskId = $event"
      />
      <ScheduledTaskDetailPane
        v-if="selectedTask"
        :task="selectedTask"
        :audit-sessions="auditSessions"
        :loading-sessions="loadingSessions"
        @toggle-pause="handleTogglePause"
        @run-now="handleRunNow"
        @edit="openEditForm"
        @remove="handleDeleteTask"
        @remove-attachment="handleDeleteAttachment"
        @open-session="handleOpenAuditSession"
        @remove-session="handleDeleteAuditSession"
      />
    </div>
  </LxModal>
</template>
