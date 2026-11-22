<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import SettingsSelect from '../common/SettingsSelect.vue';
import {isImageAvatar} from '../../utils/avatar';
import type {AgentVO, ModelConfig, ToolVO} from '../../types/chat';
import {TeamAPI} from '../../services/team';
import {AgentAPI} from '../../services/agent';
import {ToolAPI} from '../../services/tool';
import {resolveToolFullName} from '../../utils/toolDisplayNames';
import {isOk} from '../../utils/api';
import {toUserFacingError} from '../../utils/error';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';

const props = withDefaults(defineProps<{
  isOpen: boolean;
  isDark?: boolean;
  models?: ModelConfig[];
  /** 是否挂到 body（默认 true）；受限容器渲染场景（视觉基线）置 false */
  teleport?: boolean;
}>(), {
  // 布尔 prop 缺省会被 Vue 转成 false，这里显式给回 true，否则弹窗永远不会 Teleport 到 body
  teleport: true,
  models: () => [],
});

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'created', newTeamId?: number | string): void;
}>();

/** 面板样式；关闭策略交给 LxModal：本弹窗没有 Esc 关闭（沿用既有行为） */
const panelClass = computed(() =>
  [
    'w-full max-w-lg max-h-[85vh] flex flex-col rounded-2xl border shadow-2xl transition-all overflow-hidden',
    isDark.value
      ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' ')
);

// 表单字段
const teamName = ref('');
const teamDescription = ref('');
const selectedAgentIds = ref<(number | string)[]>([]);
const commanderAgentId = ref<number | string>('');

// 数据加载与状态
const availableAgents = ref<AgentVO[]>([]);
const isLoadingAgents = ref(false);
const availableTools = ref<ToolVO[]>([]);
const isLoadingTools = ref(false);
/** 工具列表加载失败提示（区别于「确实没有工具」） */
const toolsError = ref('');
const isSubmitting = ref(false);
const errorMsg = ref('');

// 管理者自定义下拉面板状态（已收敛到 SettingsSelect/LxSelect，无需本地开合状态）

// Agent 表单状态（新建或修改）
const showAgentForm = ref(false);
const editingAgentId = ref<number | string | null>(null); // null 为新建，有 id 为编辑
const isSavingAgent = ref(false);
/** 编辑时详情拉取失败标记：此时禁用保存，避免用空 prompt 覆盖原有设定 */
const agentDetailError = ref('');
const agentFormName = ref('');
const agentFormDesc = ref('');
const agentFormPrompt = ref('');
const agentFormModelId = ref<number | string>('');
const agentFormToolList = ref<string[]>([]);

const loadAgents = async () => {
  isLoadingAgents.value = true;
  errorMsg.value = '';
  try {
    const res = await AgentAPI.list(1, 100);
    if (isOk(res.code) && res.data) {
      availableAgents.value = res.data.records || [];
    }
  } catch (err: any) {
    console.error('加载 Agent 列表失败:', err);
    errorMsg.value = t('chat.team.errLoadAgents');
  } finally {
    isLoadingAgents.value = false;
  }
};

const loadTools = async () => {
  isLoadingTools.value = true;
  toolsError.value = '';
  try {
    const res = await ToolAPI.list();
    if (isOk(res.code) && res.data) {
      availableTools.value = res.data || [];
    } else {
      toolsError.value = t('chat.team.errLoadTools');
    }
  } catch (err: any) {
    console.error('加载工具列表失败:', err);
    toolsError.value = t('chat.team.errLoadToolsHint');
  } finally {
    isLoadingTools.value = false;
  }
};

// 点击外部关闭面板由 LxSelect 自己处理，这里不再监听 document。

// 切换选择成员
const toggleAgentSelection = (agentId: number | string) => {
  const index = selectedAgentIds.value.indexOf(agentId);
  if (index >= 0) {
    selectedAgentIds.value.splice(index, 1);
    if (commanderAgentId.value === agentId) {
      commanderAgentId.value = selectedAgentIds.value[0] || '';
    }
  } else {
    selectedAgentIds.value.push(agentId);
    if (!commanderAgentId.value) {
      commanderAgentId.value = agentId;
    }
  }
};

// 当前已选中的 Agent 列表
const selectedAgents = computed(() => {
  return availableAgents.value.filter(a => selectedAgentIds.value.includes(a.id));
});

// 当前管理者 Agent 对象
const currentCommander = computed(() => {
  return availableAgents.value.find(a => a.id === commanderAgentId.value) || null;
});

// 监听选中成员变化，确保管理者合法
watch(selectedAgentIds, (newIds) => {
  if (newIds.length === 0) {
    commanderAgentId.value = '';
  } else if (!newIds.includes(commanderAgentId.value)) {
    commanderAgentId.value = newIds[0];
  }
}, { deep: true });

// 打开/切换新建 Agent 表单
const openCreateAgent = () => {
  if (showAgentForm.value && editingAgentId.value === null) {
    closeAgentForm();
    return;
  }
  editingAgentId.value = null;
  agentFormName.value = '';
  agentFormDesc.value = '';
  agentFormPrompt.value = '';
  agentFormToolList.value = [];
  agentFormModelId.value = props.models?.[0]?.id ?? '';
  showAgentForm.value = true;
};

// 打开修改 Agent 表单
const openEditAgent = async (agent: AgentVO) => {
  if (showAgentForm.value && editingAgentId.value === agent.id) {
    closeAgentForm();
    return;
  }
  editingAgentId.value = agent.id;
  agentFormName.value = agent.name || '';
  agentFormDesc.value = agent.description || '';
  agentFormPrompt.value = agent.prompt || '';
  agentFormModelId.value = agent.modelId || props.models?.[0]?.id || '';
  agentFormToolList.value = agent.toolList ? [...agent.toolList] : [];
  agentDetailError.value = '';
  showAgentForm.value = true;

  // 若 prompt 尚未加载，则拉取详情获取完整 prompt 与 modelId
  if (!agent.prompt) {
    try {
      const res = await AgentAPI.findById(agent.id);
      if (isOk(res.code) && res.data) {
        if (editingAgentId.value === agent.id) {
          if (res.data.prompt && !agentFormPrompt.value) {
            agentFormPrompt.value = res.data.prompt;
          }
          if (res.data.modelId && !agentFormModelId.value) {
            agentFormModelId.value = res.data.modelId;
          }
        }
      } else if (editingAgentId.value === agent.id) {
        // 详情未取到：禁用保存，避免用户看到空 prompt 保存后覆盖原有设定
        agentDetailError.value = t('chat.team.errAgentDetail');
      }
    } catch (e) {
      console.error('获取 Agent 详情失败:', e);
      if (editingAgentId.value === agent.id) {
        agentDetailError.value = t('chat.team.errAgentDetail');
      }
    }
  }
};

const closeAgentForm = () => {
  showAgentForm.value = false;
  editingAgentId.value = null;
  agentFormName.value = '';
  agentFormDesc.value = '';
  agentFormPrompt.value = '';
  agentFormToolList.value = [];
  agentFormModelId.value = props.models?.[0]?.id ?? '';
  agentDetailError.value = '';
};

/**
 * 打开时重置表单并拉取依赖数据。
 *
 * <p>必须是函数而不是在声明处内联注册的 `watch(..., immediate: true)`：
 * 立即执行的回调会在 `closeAgentForm`、`loadAgents` 等 `const` 声明求值之前就运行，
 * 触发 TDZ 的 ReferenceError，被 Vue 的错误捕获吞掉后表现为「打开弹窗永远是空列表、也不报错」。
 * 因此由下方位于脚本末尾的 watch 在全部依赖就绪后注册。</p>
 */
const resetForOpen = () => {
  teamName.value = '';
  teamDescription.value = '';
  selectedAgentIds.value = [];
  commanderAgentId.value = '';
  errorMsg.value = '';
  closeAgentForm();
  loadAgents();
  loadTools();
};

watch(
  () => props.isOpen,
  (open) => {
    if (!open) return;
    resetForOpen();
  },
  { immediate: true }
);

// 工具选择辅助逻辑
const toggleTool = (toolName: string) => {
  const index = agentFormToolList.value.indexOf(toolName);
  if (index >= 0) {
    agentFormToolList.value.splice(index, 1);
  } else {
    agentFormToolList.value.push(toolName);
  }
};

const selectAllTools = () => {
  agentFormToolList.value = availableTools.value.map(t => t.name);
};

const clearTools = () => {
  agentFormToolList.value = [];
};

// 保存 Agent（新建或修改）
const handleSaveAgent = async () => {
  errorMsg.value = '';
  if (agentDetailError.value) {
    errorMsg.value = agentDetailError.value;
    return;
  }
  if (!agentFormName.value.trim()) {
    errorMsg.value = t('chat.team.errAgentName');
    return;
  }
  if (!agentFormPrompt.value.trim()) {
    errorMsg.value = t('chat.team.errAgentPrompt');
    return;
  }
  if (!agentFormModelId.value) {
    errorMsg.value = t('chat.team.errAgentModel');
    return;
  }

  isSavingAgent.value = true;
  try {
    if (editingAgentId.value) {
      // 修改 Agent
      const res = await AgentAPI.update({
        id: editingAgentId.value,
        name: agentFormName.value.trim(),
        description: agentFormDesc.value.trim() || undefined,
        prompt: agentFormPrompt.value.trim(),
        modelId: agentFormModelId.value,
        toolList: agentFormToolList.value.length > 0 ? [...agentFormToolList.value] : [],
      });

      if (isOk(res.code)) {
        await loadAgents();
        closeAgentForm();
      } else {
        errorMsg.value = toUserFacingError(res.errMsg, t('chat.team.errUpdateAgent'));
      }
    } else {
      // 新建 Agent
      const res = await AgentAPI.add({
        name: agentFormName.value.trim(),
        description: agentFormDesc.value.trim() || undefined,
        prompt: agentFormPrompt.value.trim(),
        modelId: agentFormModelId.value,
        toolList: agentFormToolList.value.length > 0 ? [...agentFormToolList.value] : undefined,
      });

      if (isOk(res.code)) {
        await loadAgents();
        const created = availableAgents.value.find(a => a.name === agentFormName.value.trim());
        if (created) {
          if (!selectedAgentIds.value.includes(created.id)) {
            selectedAgentIds.value.push(created.id);
            if (!commanderAgentId.value) {
              commanderAgentId.value = created.id;
            }
          }
        }
        closeAgentForm();
      } else {
        errorMsg.value = toUserFacingError(res.errMsg, t('chat.team.errCreateAgent'));
      }
    }
  } catch (err: any) {
    errorMsg.value = err?.message || t('chat.team.errSaveAgentException');
  } finally {
    isSavingAgent.value = false;
  }
};

// 选择管理者：value 来自下拉的字符串投影，回写时映射回 Agent 的原始 id（可能是 number）
const selectCommander = (value: string) => {
  const agent = selectedAgents.value.find(item => String(item.id) === value);
  commanderAgentId.value = agent ? agent.id : '';
};

/** 管理者下拉的选项（value 走字符串，展示用头像前缀 + 名称 + 描述）。 */
const commanderOptions = computed(() => selectedAgents.value.map(agent => ({
  value: String(agent.id),
  label: `${agent.avatar && !isImageAvatar(agent.avatar) ? `${agent.avatar} ` : ''}${agent.name}`,
  desc: agent.description || t('chat.team.managerDefaultDesc'),
})));

/** 修改 Agent 表单里的模型下拉选项（value 走字符串，回写保留原始 id）。 */
const agentModelOptions = computed(() => (props.models || []).map(model => ({
  value: String(model.id),
  label: model.name || model.modelName || t('session.modelFallback', { id: model.id }),
})));

const selectAgentModel = (value: string) => {
  const model = (props.models || []).find(item => String(item.id) === value);
  agentFormModelId.value = model ? model.id : '';
};

/** 管理者选项里的工具数徽标：选项只带字符串 value，回查一次成员列表。 */
const agentToolCount = (optionValue: string): number =>
  (selectedAgents.value.find(agent => String(agent.id) === optionValue)?.toolList ?? []).length;

// 提交创建团队
const handleSaveTeam = async () => {
  errorMsg.value = '';
  const trimmedName = teamName.value.trim();
  if (!trimmedName) {
    errorMsg.value = t('chat.team.errTeamName');
    return;
  }
  if (selectedAgentIds.value.length === 0) {
    errorMsg.value = t('chat.team.errTeamMembers');
    return;
  }
  if (!commanderAgentId.value) {
    errorMsg.value = t('chat.team.errTeamManager');
    return;
  }

  isSubmitting.value = true;
  try {
    const res = await TeamAPI.add({
      name: trimmedName,
      description: teamDescription.value.trim() || undefined,
      commanderAgentId: commanderAgentId.value,
      agentIds: selectedAgentIds.value
    });

    if (isOk(res.code)) {
      emit('created');
      emit('close');
    } else {
      errorMsg.value = toUserFacingError(res.errMsg, t('chat.team.errCreateTeam'));
    }
  } catch (err: any) {
    errorMsg.value = err?.message || t('chat.team.errCreateTeamException');
  } finally {
    isSubmitting.value = false;
  }
};
</script>

<template>
  <LxModal
    :open="isOpen"
    :teleport="teleport"
    overlay-class="z-50 bg-lx-surface-hover backdrop-blur-sm animate-in fade-in duration-150"
    :panel-class="panelClass"
    :aria-label="t('chat.team.title')"
    :close-on-esc="false"
    @close="emit('close')"
  >
    <!-- Header -->
    <div class="px-6 py-4 flex items-center justify-between border-b shrink-0" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/50'">
      <h3 class="text-base font-semibold flex items-center gap-2">
        <svg class="w-5 h-5 text-lx-info" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M17 20h5v-2a3 3 0 00-5.356-1.857M17 20H7m10 0v-2c0-.656-.126-1.283-.356-1.857M7 20H2v-2a3 3 0 015.356-1.857M7 20v-2c0-.656.126-1.283.356-1.857m0 0a5.002 5.002 0 019.288 0M15 7a3 3 0 11-6 0 3 3 0 016 0zm6 3a2 2 0 11-4 0 2 2 0 014 0zM7 10a2 2 0 11-4 0 2 2 0 014 0z" />
        </svg>
        <span class="dark:text-lx-primary dark:text-glow-white">{{ t('chat.team.title') }}</span>
      </h3>
      <button
        @click="emit('close')"
        class="p-1 rounded-lg text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover transition-colors cursor-pointer"
      >
        <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
        </svg>
      </button>
    </div>

    <!-- Body Scrollable -->
    <div class="px-6 py-4 space-y-4 overflow-y-auto text-sm">
      <div v-if="errorMsg" class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ errorMsg }}
      </div>

      <!-- 团队名称 -->
      <div>
        <label class="block text-xs font-medium text-lx-secondary dark:text-lx-tertiary mb-1">
          {{ t('chat.team.nameLabel') }} <span class="text-lx-danger">*</span>
        </label>
        <input
          v-model="teamName"
          data-testid="team-name-input"
          autoFocus
          :placeholder="t('chat.team.namePlaceholder')"
          :class="[
            'w-full px-3 py-2 rounded-xl border text-sm outline-none transition',
            isDark
              ? 'bg-lx-surface-hover border-lx-border-subtle focus:border-lx-info/80 text-lx-primary placeholder:text-lx-faint'
              : 'bg-lx-canvas-subtle border-lx-border-strong focus:border-lx-accent text-lx-primary placeholder:text-lx-faint'
          ]"
        />
      </div>

      <!-- 团队描述 -->
      <div>
        <label class="block text-xs font-medium text-lx-secondary dark:text-lx-tertiary mb-1">
          {{ t('chat.team.descLabel') }}
        </label>
        <textarea
          v-model="teamDescription"
          rows="2"
          :placeholder="t('chat.team.descPlaceholder')"
          :class="[
            'w-full px-3 py-2 rounded-xl border text-sm outline-none resize-none transition',
            isDark
              ? 'bg-lx-surface-hover border-lx-border-subtle focus:border-lx-info/80 text-lx-primary placeholder:text-lx-faint'
              : 'bg-lx-canvas-subtle border-lx-border-strong focus:border-lx-accent text-lx-primary placeholder:text-lx-faint'
          ]"
        ></textarea>
      </div>

      <!-- 团队成员 Agent 列表 -->
      <div>
        <div class="flex items-center justify-between mb-1.5">
          <label class="block text-xs font-medium text-lx-secondary dark:text-lx-tertiary">
            {{ t('chat.team.membersLabel') }} <span class="text-lx-danger">*</span>
            <span class="text-lx-fs-sm font-normal text-lx-faint ml-1">
              {{ t('chat.team.selectedCount', { count: selectedAgentIds.length }) }}
            </span>
          </label>
          <button
            type="button"
            @click="openCreateAgent"
            class="text-xs text-lx-accent hover:text-lx-accent-hover cursor-pointer flex items-center gap-1"
          >
            <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
            </svg>
            <span>{{ showAgentForm && editingAgentId === null ? t('chat.team.collapseNew') : t('chat.team.newAgent') }}</span>
          </button>
        </div>

        <!-- 新建 / 编辑 Agent 卡片表单 -->
        <div
          v-if="showAgentForm"
          class="mb-3 p-3.5 rounded-xl border border-lx-accent/30 bg-lx-accent/5 space-y-2.5 text-xs animate-in fade-in duration-150"
        >
          <div class="flex items-center justify-between">
            <div class="font-medium text-lx-accent flex items-center gap-1.5">
              <svg v-if="editingAgentId" class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
              </svg>
              <span>{{ editingAgentId ? t('chat.team.editAgent', { name: agentFormName || t('chat.team.unnamed') }) : t('chat.team.newAgentMember') }}</span>
            </div>
            <button
              type="button"
              @click="closeAgentForm"
              class="text-lx-muted hover:text-lx-tertiary dark:hover:text-lx-secondary cursor-pointer"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
              </svg>
            </button>
          </div>

          <!-- 详情拉取失败提示：禁用保存，避免覆盖原有 prompt -->
          <div
            v-if="agentDetailError"
            class="p-2 rounded-lg text-lx-fs-sm border"
            :class="isDark ? 'bg-lx-danger/10 border-lx-danger/30 text-lx-danger' : 'bg-lx-danger-soft border-lx-danger-soft text-lx-danger'"
          >
            {{ agentDetailError }}
          </div>

          <div class="grid grid-cols-2 gap-2">
            <div>
              <label class="block text-lx-tertiary dark:text-lx-muted mb-0.5">{{ t('chat.team.agentNameLabel') }}</label>
              <input
                v-model="agentFormName"
                :placeholder="t('chat.team.agentNamePlaceholder')"
                :class="[
                  'w-full px-2.5 py-1.5 rounded-lg border outline-none',
                  isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary focus:border-lx-info/80' : 'bg-lx-surface border-lx-border-strong text-lx-primary'
                ]"
              />
            </div>
            <div>
              <label class="block text-lx-tertiary dark:text-lx-muted mb-0.5">{{ t('chat.team.agentModelLabel') }}</label>
              <SettingsSelect
                id="team-agent-model"
                data-testid="team-agent-model"
                :label="t('chat.team.agentModelLabel')"
                :model-value="String(agentFormModelId ?? '')"
                :options="agentModelOptions"
                @update:model-value="selectAgentModel"
              />
            </div>
          </div>

          <div>
            <label class="block text-lx-tertiary dark:text-lx-muted mb-0.5">{{ t('chat.team.agentDescLabel') }}</label>
            <input
              v-model="agentFormDesc"
              :placeholder="t('chat.team.agentDescPlaceholder')"
              :class="[
                'w-full px-2.5 py-1.5 rounded-lg border outline-none',
                isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary focus:border-lx-info/80' : 'bg-lx-surface border-lx-border-strong text-lx-primary'
              ]"
            />
          </div>

          <div>
            <label class="block text-lx-tertiary dark:text-lx-muted mb-0.5">{{ t('chat.team.agentPromptLabel') }}</label>
            <textarea
              v-model="agentFormPrompt"
              rows="2"
              :placeholder="t('chat.team.agentPromptPlaceholder')"
              :class="[
                'w-full px-2.5 py-1.5 rounded-lg border outline-none resize-none',
                isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary focus:border-lx-info/80' : 'bg-lx-surface border-lx-border-strong text-lx-primary'
              ]"
            ></textarea>
          </div>

          <!-- 工具分配 -->
          <div>
            <div class="flex items-center justify-between mb-1">
              <label class="block text-lx-tertiary dark:text-lx-muted font-medium">
                {{ t('chat.team.assignTools') }}
                <span class="text-lx-fs-sm font-normal text-lx-faint ml-1">
                  {{ t('chat.team.assignedCount', { selected: agentFormToolList.length, total: availableTools.length }) }}
                </span>
              </label>
              <div class="flex items-center gap-2 text-lx-fs-sm">
                <button
                  type="button"
                  @click="selectAllTools"
                  class="text-lx-accent hover:text-lx-accent-hover cursor-pointer"
                >
                  {{ t('chat.team.selectAll') }}
                </button>
                <span class="text-lx-muted">|</span>
                <button
                  type="button"
                  @click="clearTools"
                  class="text-lx-faint hover:text-lx-muted cursor-pointer"
                >
                  {{ t('chat.team.clear') }}
                </button>
              </div>
            </div>

            <!-- 工具列表卡片容器 -->
            <div
              v-if="isLoadingTools"
              class="p-2 text-center text-lx-muted text-xs rounded-lg border border-dashed"
              :class="isDark ? 'border-lx-border-strong bg-lx-surface/30' : 'border-lx-border-strong bg-lx-canvas-subtle/50'"
            >
              {{ t('chat.team.loadingTools') }}
            </div>
            <div
              v-else-if="toolsError"
              class="p-2 text-center text-xs rounded-lg border border-dashed flex items-center justify-center gap-2"
              :class="isDark ? 'border-lx-danger/40 bg-lx-danger/10 text-lx-danger' : 'border-lx-danger-soft bg-lx-danger-soft text-lx-danger'"
            >
              <span>{{ toolsError }}</span>
              <button
                type="button"
                @click="loadTools"
                class="underline hover:no-underline cursor-pointer"
              >
                {{ t('common.retry') }}
              </button>
            </div>
            <div
              v-else-if="availableTools.length === 0"
              class="p-2 text-center text-lx-muted text-xs rounded-lg border border-dashed"
              :class="isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border-strong bg-lx-canvas-subtle/50'"
            >
              {{ t('chat.team.noTools') }}
            </div>
            <div
              v-else
              class="max-h-36 overflow-y-auto rounded-lg border p-1.5 grid grid-cols-1 sm:grid-cols-2 gap-1.5"
              :class="isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border bg-lx-surface'"
            >
              <div
                v-for="tool in availableTools"
                :key="tool.name"
                @click="toggleTool(tool.name)"
                :class="[
                  'p-1.5 rounded-md border transition-all cursor-pointer flex flex-col justify-between text-left',
                  agentFormToolList.includes(tool.name)
                    ? (isDark ? 'bg-lx-info/20 border-lx-info/50 text-lx-on-accent' : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent')
                    : (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-tertiary hover:border-lx-border-strong' : 'bg-lx-canvas-subtle/80 border-lx-border text-lx-secondary hover:border-lx-border-strong')
                ]"
              >
                <div class="flex items-center justify-between gap-1">
                  <div class="flex items-center gap-1.5 min-w-0">
                    <input
                      type="checkbox"
                      :checked="agentFormToolList.includes(tool.name)"
                      class="rounded text-lx-accent focus:ring-lx-accent h-3 w-3 pointer-events-none accent-lx-info"
                    />
                    <span class="font-medium truncate text-lx-fs-sm">{{ resolveToolFullName(tool.name) }}</span>
                  </div>
                  <span
                    class="text-lx-fs-2xs px-1 py-0.2 rounded font-normal shrink-0 border"
                    :class="tool.readOnly ? (isDark ? 'bg-lx-success/20 border-lx-success/30 text-lx-success' : 'bg-lx-success-soft border-lx-success-soft text-lx-success') : (isDark ? 'bg-lx-warning/20 border-lx-warning/30 text-lx-warning' : 'bg-lx-warning-soft border-lx-warning-soft text-lx-warning')"
                  >
                    {{ tool.readOnly ? t('chat.team.readOnly') : t('chat.team.readWrite') }}
                  </span>
                </div>
                <div v-if="tool.description" class="text-lx-fs-xs text-lx-faint truncate mt-0.5" :title="tool.description">
                  {{ tool.description }}
                </div>
              </div>
            </div>
          </div>

          <div class="flex justify-end items-center gap-2 pt-1">
            <button
              type="button"
              @click="closeAgentForm"
              class="px-2.5 py-1 text-lx-faint hover:text-lx-secondary rounded-lg cursor-pointer"
            >
              {{ t('common.cancel') }}
            </button>
            <button
              type="button"
              :disabled="isSavingAgent || !!agentDetailError"
              @click="handleSaveAgent"
              class="px-3 py-1 bg-lx-accent hover:bg-lx-accent-hover disabled:opacity-50 text-lx-on-accent rounded-lg cursor-pointer shadow-sm transition"
            >
              {{ isSavingAgent ? t('common.saving') : (editingAgentId ? t('common.save') : t('chat.team.saveAndJoin')) }}
            </button>
          </div>
        </div>

        <!-- Agent 列表容器 -->
        <div
          class="rounded-xl border divide-y overflow-y-auto max-h-48"
          :class="[
            isDark ? 'border-lx-border-subtle divide-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border divide-lx-border-faint bg-lx-canvas-subtle'
          ]"
        >
          <div v-if="isLoadingAgents" class="p-4 text-center text-xs text-lx-faint">
            {{ t('chat.team.loadingAgents') }}
          </div>
          <div v-else-if="availableAgents.length === 0" class="p-4 text-center text-xs text-lx-faint">
            {{ t('chat.team.noAgents') }}
          </div>
          <template v-else>
            <div
              v-for="agent in availableAgents"
              :key="agent.id"
              :data-testid="'team-agent-option-' + agent.id"
              @click="toggleAgentSelection(agent.id)"
              :class="[
                'group p-2.5 flex items-center justify-between cursor-pointer transition-colors',
                selectedAgentIds.includes(agent.id)
                  ? (isDark ? 'bg-lx-info/15' : 'bg-lx-accent-soft')
                  : (isDark ? 'hover:bg-lx-surface-hover' : 'hover:bg-lx-surface-sunken/80'),
                editingAgentId === agent.id ? 'ring-1 ring-lx-accent/50' : ''
              ]"
            >
            <div class="flex items-center gap-2.5 min-w-0 flex-1 mr-2">
              <input
                type="checkbox"
                :checked="selectedAgentIds.includes(agent.id)"
                class="rounded text-lx-accent focus:ring-lx-accent h-4 w-4 pointer-events-none"
              />
              <div class="truncate">
                <div class="flex items-center gap-1.5">
                  <span class="text-xs font-medium text-lx-primary-soft dark:text-lx-secondary truncate">
                    {{ agent.name }}
                  </span>
                  <span
                    v-if="agent.toolList && agent.toolList.length > 0"
                    class="px-1.5 py-0.5 text-lx-fs-xs rounded bg-lx-accent/15 text-lx-accent dark:text-lx-accent border border-lx-accent/20"
                    :title="agent.toolList.map(name => resolveToolFullName(name)).join(t('common.listSeparator'))"
                  >
                    {{ t('chat.team.toolCount', { count: agent.toolList.length }) }}
                  </span>
                  <span
                    v-else
                    class="px-1.5 py-0.5 text-lx-fs-xs rounded bg-lx-surface-active/10 text-lx-faint"
                  >
                    {{ t('chat.team.noTool') }}
                  </span>
                </div>
                <div class="text-lx-fs-sm text-lx-muted truncate">
                  {{ agent.description || t('chat.team.noDescription') }}
                </div>
              </div>
            </div>

            <!-- 右侧动作区：修改 Agent & 管理者状态 -->
            <div class="flex items-center gap-1.5 shrink-0">
              <!-- 修改 Agent 按钮 -->
              <button
                type="button"
                @click.stop="openEditAgent(agent)"
                class="p-1 rounded-md text-lx-muted hover:text-lx-accent-hover hover:bg-lx-accent-hover/10 transition-colors cursor-pointer"
                :title="t('chat.team.editAgentTip')"
              >
                <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
                </svg>
              </button>

              <!-- 管理者标识或快捷设为管理者 -->
              <span
                v-if="commanderAgentId === agent.id"
                class="shrink-0 px-2 py-0.5 text-lx-fs-xs rounded-full bg-lx-accent/20 text-lx-accent border border-lx-accent/30 font-medium"
              >
                {{ t('chat.team.manager') }}
              </span>
              <button
                v-else-if="selectedAgentIds.includes(agent.id)"
                type="button"
                @click.stop="commanderAgentId = agent.id"
                class="opacity-0 group-hover:opacity-100 px-1.5 py-0.5 text-lx-fs-xs rounded text-lx-muted hover:text-lx-accent-hover hover:bg-lx-accent-hover/10 transition-all cursor-pointer"
                :title="t('chat.team.setManagerTip')"
              >
                {{ t('chat.team.setManager') }}
              </button>
            </div>
            </div>
          </template>
        </div>
      </div>

      <!-- 团队管理者选择：统一用 SettingsSelect（LxSelect 壳），外观与设置页一致、自带进出场过渡 -->
      <div v-if="selectedAgents.length > 0">
        <label class="block text-xs font-medium text-lx-secondary dark:text-lx-tertiary mb-1.5">
          {{ t('chat.team.managerLabel') }} <span class="text-lx-danger">*</span>
          <span class="text-lx-fs-sm font-normal text-lx-faint ml-1">
            {{ t('chat.team.managerHint') }}
          </span>
        </label>

        <SettingsSelect
          id="team-modal-commander-select"
          data-testid="team-commander-select"
          :label="t('chat.team.managerLabel')"
          :placeholder="t('chat.team.managerPlaceholder')"
          :model-value="String(commanderAgentId ?? '')"
          :options="commanderOptions"
          @update:model-value="selectCommander"
        >
          <!-- 触发器内容：盾牌图标 + 名称 + 管理者徽标 + 描述（外壳样式归 SettingsSelect，这里只管内容） -->
          <template #trigger="{ isOpen: isCommanderOpen }">
            <div v-if="currentCommander" class="flex items-center gap-2.5 min-w-0">
              <div class="w-7 h-7 rounded-lg bg-lx-info/15 text-lx-info flex items-center justify-center shrink-0">
                <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 12l2 2 4-4m5.618-4.016A11.955 11.955 0 0112 2.944a11.955 11.955 0 01-8.618 3.04A12.02 12.02 0 003 9c0 5.591 3.824 10.29 9 11.622 5.176-1.332 9-6.03 9-11.622 0-1.042-.133-2.052-.382-3.016z" />
                </svg>
              </div>
              <div class="truncate text-left">
                <div class="flex items-center gap-1.5">
                  <span class="text-xs font-semibold text-lx-primary dark:text-lx-primary-soft truncate">{{ currentCommander.name }}</span>
                  <span class="px-1.5 py-0.2 text-lx-fs-2xs rounded-full bg-lx-info/20 text-lx-info font-medium">{{ t('chat.team.manager') }}</span>
                </div>
                <div class="text-lx-fs-sm text-lx-muted truncate max-w-[320px]">
                  {{ currentCommander.description || t('chat.team.managerDefaultDesc') }}
                </div>
              </div>
            </div>
            <div v-else class="text-xs text-lx-muted">{{ t('chat.team.managerPlaceholder') }}</div>

            <svg
              class="w-4 h-4 text-lx-muted shrink-0 transition-transform duration-200 ml-2"
              :class="{ 'rotate-180': isCommanderOpen }"
              fill="none"
              stroke="currentColor"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7" />
            </svg>
          </template>

          <!-- 选项内容：勾选圈 + 名称 + 工具数 + 描述 + 当前管理者徽标 -->
          <template #option="{ option, selected }">
            <div class="flex items-center gap-2.5 min-w-0">
              <div
                class="w-4 h-4 rounded-full flex items-center justify-center shrink-0 border transition"
                :class="selected
                  ? 'bg-lx-info border-lx-info text-lx-on-accent font-bold'
                  : (isDark ? 'border-lx-border-strong bg-transparent' : 'border-lx-border-strong bg-transparent')"
              >
                <svg v-if="selected" class="w-2.5 h-2.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="3" d="M5 13l4 4L19 7" />
                </svg>
              </div>

              <div class="truncate">
                <div class="flex items-center gap-1.5">
                  <span class="truncate font-medium">{{ option.label }}</span>
                  <span v-if="agentToolCount(option.value)" class="text-lx-fs-xs text-lx-muted">
                    {{ t('chat.team.toolCountShort', { count: agentToolCount(option.value) }) }}
                  </span>
                </div>
                <div v-if="option.description" class="text-lx-fs-xs text-lx-muted truncate max-w-[280px]">
                  {{ option.description }}
                </div>
              </div>
            </div>

            <span
              v-if="selected"
              class="text-lx-fs-xs px-1.5 py-0.5 rounded bg-lx-info/15 text-lx-info border border-lx-info/30 font-medium shrink-0 ml-2"
            >
              {{ t('chat.team.currentManager') }}
            </span>
          </template>
        </SettingsSelect>
      </div>
    </div>

    <!-- Footer -->
    <div class="px-6 py-3 flex items-center justify-end border-t shrink-0" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/50'">
      <div class="flex items-center gap-2">
        <button
          type="button"
          @click="emit('close')"
          :class="[
            'px-4 py-1.5 text-xs rounded-xl border transition cursor-pointer',
            isDark ? 'border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-tertiary hover:bg-lx-surface-sunken'
          ]"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          :disabled="isSubmitting"
          @click="handleSaveTeam"
          class="px-4 py-1.5 text-xs rounded-xl text-lx-primary font-medium shadow-md transition cursor-pointer"
          :class="isDark ? 'bg-lx-accent hover:bg-lx-accent-hover shadow-[0_0_15px_color-mix(in_srgb,var(--lx-accent)_40%,transparent)]' : 'bg-lx-accent hover:bg-lx-accent-hover disabled:opacity-50'"
        >
          {{ isSubmitting ? t('chat.team.creating') : t('chat.team.createTeam') }}
        </button>
      </div>
    </div>
  </LxModal>
</template>
