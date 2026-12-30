<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import LxListCard from '../../../components/common/LxListCard.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import ToolAssignGrid from '../../../components/common/ToolAssignGrid.vue';
import { useAgentsTab } from './useAgentsTab';
import ModelSelectTrigger from '../../../components/model/ModelSelectTrigger.vue';
import { useTheme } from '../../../composables/useTheme';
import { useI18n } from '../../../i18n';
import { isImageAvatar } from '../../../utils/avatar';
import LxInput from '../../../components/common/LxInput.vue';
import LxSwitch from '../../../components/common/LxSwitch.vue';
import LxCheckbox from '../../../components/common/LxCheckbox.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import type { AgentPermissionMode } from '../../../types/chat';

const props = defineProps<{
  isDark?: boolean;
}>();

const { t } = useI18n();
const { isDark: globalIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? globalIsDark.value);

const {
  agentsList,
  isAgentsLoading,
  agentsErrorMsg,
  availableTools,
  isToolsLoading,
  toolsErrorMsg,
  availableSkills,
  isSkillsLoading,
  skillsErrorMsg,
  requireSkillsMax,
  modelOptions,
  agentReasoningEffortOptions,
  effortMode,
  customEffortInput,
  customEffortError,
  setEffortMode,
  reasoningEffortMaxLength,
  customReasoningEffortSentinel,
  agentPermissionModeOptions,
  selectedModelValue,
  isEditingOrAddingAgent,
  editingAgentId,
  agentForm,
  isSubmittingAgent,
  agentSearchQuery,
  filteredAgents,
  isBatchMode,
  selectedAgentIds,
  isApplyingBatchModel,
  isBatchDeleting,
  isAllAgentsSelected,
  isAgentSelected,
  isAgentDeletable,
  isDefaultAgent,
  isExternalAgent,
  editingIsDefaultAgent,
  toggleDelegatable,
  toggleAgentSelection,
  toggleAllAgents,
  enterBatchMode,
  exitBatchMode,
  handleApplyBatchModel,
  handleBatchDelete,
  loadAgents,
  loadTools,
  getModelName,
  startAddAgent,
  startEditAgent,
  cancelAgentForm,
  selectAllAgentTools,
  clearAgentTools,
  toggleRequireSkill,
  removeRequireSkill,
  clearRequireSkills,
  missingRequireSkills,
  isRequireSkillLocked,
  handleSaveAgent,
  handleDeleteAgent,
} = useAgentsTab();

const editSubTab = ref<'identity' | 'capabilities' | 'tools' | 'skills'>('identity');
const promptExpanded = ref(false);
const skillSearchQuery = ref('');

const underlineTabBase = 'relative inline-flex items-center gap-1.5 pb-2.5 text-xs transition cursor-pointer';

watch(isEditingOrAddingAgent, (editing) => {
  if (editing) {
    editSubTab.value = 'identity';
    promptExpanded.value = false;
    skillSearchQuery.value = '';
  }
});

const filteredAvailableSkills = computed(() => {
  const keyword = skillSearchQuery.value.trim().toLowerCase();
  if (!keyword) return availableSkills.value;
  return availableSkills.value.filter(skill =>
    skill.name.toLowerCase().includes(keyword)
    || (skill.description ?? '').toLowerCase().includes(keyword)
  );
});

const promptLineCount = computed(() => {
  const val = agentForm.value.prompt || '';
  return val ? val.split('\n').length : 0;
});

const agentModelSelectOptions = computed(() =>
  modelOptions.value.map(option => ({
    label: option.label,
    value: String(option.value),
    group: option.group,
    groupIcon: option.groupIcon,
  })),
);

const handleBatchModelSelect = (modelId: string) => {
  if (!modelId) return;
  void handleApplyBatchModel(modelId);
};

const promptCharCount = computed(() => (agentForm.value.prompt || '').length);

const avatarFallbackChar = computed(() => {
  const name = (agentForm.value.name || '').trim();
  return name ? name.slice(0, 1).toUpperCase() : '?';
});
</script>

<template>
  <div>
    <!-- 列表视图：跟随外层设置页自然滚动 -->
    <div v-if="!isEditingOrAddingAgent" class="space-y-4">
      <div class="flex items-center justify-between gap-4">
        <p class="text-xs leading-relaxed text-lx-muted min-w-0">
          {{ t('settings.agents.subtitle') }}
        </p>
        <button
          type="button"
          @click="startAddAgent"
          class="flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer shadow-sm transition shrink-0"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
          </svg>
          <span>{{ t('settings.agents.add') }}</span>
        </button>
      </div>

      <!-- 加载中 -->
      <LxSkeleton v-if="isAgentsLoading" variant="cards" :rows="3" :label="t('settings.agents.loading')" />

      <!-- 加载失败 -->
      <div v-else-if="agentsErrorMsg" class="py-6 text-center text-xs text-lx-danger space-y-2">
        <p>{{ agentsErrorMsg }}</p>
        <button
          type="button"
          @click="loadAgents"
          class="px-3 py-1 text-xs border border-lx-danger/30 text-lx-danger hover:bg-lx-danger/10 rounded-lg cursor-pointer"
        >
          {{ t('common.retry') }}
        </button>
      </div>

      <!-- 空状态 -->
      <div
        v-else-if="agentsList.length === 0"
        class="py-12 text-center text-xs border border-dashed rounded-2xl border-lx-border-subtle text-lx-faint"
      >
        {{ t('settings.agents.empty') }}
      </div>

      <template v-else>
        <!-- 工具条：默认仅展示搜索与「批量操作」入口；进入批量模式后展开全选与批量动作菜单 -->
        <div class="flex flex-wrap items-center gap-2">
          <!-- 搜索框：只过滤展示，不动已勾选项（勾了再搜不会丢选择） -->
          <div class="relative flex-1 min-w-[7rem]">
            <svg
              class="absolute left-2.5 top-1/2 -translate-y-1/2 w-3.5 h-3.5 pointer-events-none text-lx-faint"
              fill="none"
              stroke="currentColor"
              viewBox="0 0 24 24"
            >
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M21 21l-4.35-4.35M17 11a6 6 0 11-12 0 6 6 0 0112 0z" />
            </svg>
            <LxInput
              v-model="agentSearchQuery"
              type="text"
              :placeholder="t('settings.agents.searchPlaceholder')"
              size="sm"
              class="w-full h-[30px] pl-8 pr-7"
            />
            <button
              v-if="agentSearchQuery"
              type="button"
              :title="t('settings.agents.clearSearch')"
              class="absolute right-1.5 top-1/2 -translate-y-1/2 p-0.5 rounded cursor-pointer text-lx-faint hover:text-lx-tertiary"
              @click="agentSearchQuery = ''"
            >
              <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.4" d="M6 6l12 12M18 6L6 18" />
              </svg>
            </button>
          </div>

          <button
            v-if="!isBatchMode"
            type="button"
            @click="enterBatchMode"
            class="h-[30px] px-3 rounded-lg border border-lx-border-subtle bg-lx-surface text-xs font-medium text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer shrink-0"
          >
            {{ t('settings.agents.batchManage') }}
          </button>

          <template v-else>
            <label class="flex items-center gap-2 shrink-0 cursor-pointer select-none px-1">
              <LxCheckbox
                :model-value="isAllAgentsSelected"
                @update:model-value="toggleAllAgents"
              />
              <span class="text-xs text-lx-tertiary">
                {{ t('settings.agents.selectedCount', { count: selectedAgentIds.length }) }}
              </span>
            </label>

            <div class="agents-batch-actions flex items-center gap-2 shrink-0">
              <!-- 批量设置基座模型：复用全局 SettingsSelect（按供应商分组 + 搜索 + 图标） -->
              <SettingsSelect
                id="agent-batch-model-select"
                :label="t('settings.agents.batchSetModel')"
                model-value=""
                :options="agentModelSelectOptions"
                :searchable="true"
                panel-width="content"
                align="right"
                :panel-min-width="240"
                trigger-class="agents-batch-model-trigger"
                :disabled="selectedAgentIds.length === 0 || isApplyingBatchModel || isBatchDeleting || agentModelSelectOptions.length === 0"
                data-testid="agent-batch-model-select"
                @update:model-value="handleBatchModelSelect"
              >
                <template #trigger="{ isOpen: menuOpen }">
                  <span>{{ t('settings.agents.batchSetModel') }}</span>
                  <svg
                    class="w-3 h-3 shrink-0 transition-transform duration-150"
                    :class="{ 'rotate-180': menuOpen }"
                    fill="none"
                    stroke="currentColor"
                    viewBox="0 0 24 24"
                    aria-hidden="true"
                  >
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 9l6 6 6-6" />
                  </svg>
                </template>
              </SettingsSelect>
              <button
                type="button"
                :disabled="selectedAgentIds.length === 0 || isApplyingBatchModel || isBatchDeleting"
                @click="handleBatchDelete"
                class="h-[30px] px-2.5 rounded-lg border border-lx-border-subtle bg-lx-surface text-xs font-medium text-lx-danger hover:bg-lx-danger/10 transition cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
              >
                {{ t('settings.agents.batchDelete') }}
              </button>
              <button
                type="button"
                :disabled="isApplyingBatchModel || isBatchDeleting"
                @click="exitBatchMode"
                class="h-[30px] px-2.5 rounded-lg border border-lx-border-subtle bg-lx-surface text-xs text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
              >
                {{ t('common.cancel') }}
              </button>
            </div>
          </template>
        </div>

        <!-- 搜索无结果：与「一个智能体都没有」区分开，否则用户以为数据丢了 -->
        <div
          v-if="filteredAgents.length === 0"
          class="py-10 text-center text-xs border border-dashed rounded-2xl border-lx-border-subtle text-lx-faint"
        >
          {{ t('settings.agents.emptySearch') }}
        </div>

        <!-- 智能体卡片列表 -->
        <div v-else class="space-y-3 pb-2">
          <LxListCard
            v-for="agent in filteredAgents"
            :key="agent.id"
            :highlight="isBatchMode && isAgentSelected(agent.id)"
          >
            <div class="flex items-start justify-between gap-3">
              <!-- 勾选列仅在批量模式下显示 -->
              <LxCheckbox
                v-if="isBatchMode"
                :model-value="isAgentSelected(agent.id)"
                class="mt-0.5"
                @update:model-value="toggleAgentSelection(agent.id)"
              />
              <!-- 头像与「名称 + 描述」列水平排列 -->
              <div class="flex items-start gap-3 min-w-0 flex-1">
                <!-- 头像：URL 走 <img>，其余按 Emoji 文本渲染 -->
                <img
                  v-if="isImageAvatar(agent.avatar)"
                  :src="agent.avatar"
                  :alt="agent.name"
                  class="w-10 h-10 rounded-full object-cover shrink-0"
                />
                <span
                  v-else-if="agent.avatar"
                  class="w-10 h-10 rounded-full flex items-center justify-center text-xl leading-none shrink-0 select-none"
                  :class="isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-active/80'"
                >{{ agent.avatar }}</span>
                <!-- 名称行与描述垂直排列 -->
                <div class="space-y-1.5 min-w-0 flex-1">
                  <div class="flex items-center gap-2 flex-wrap">
                    <span class="text-sm font-semibold truncate text-lx-primary">
                      {{ agent.name }}
                    </span>
                    <!-- 内置标记：出厂自带，可编辑与禁用但不可删除 -->
                    <span
                      v-if="agent.builtinKey"
                      data-testid="agent-builtin-badge"
                      class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border"
                      :class="[
                        isDark
                          ? 'bg-lx-surface-active border-lx-border-strong text-lx-primary-soft'
                          : 'bg-lx-canvas-subtle border-lx-border text-lx-secondary'
                      ]"
                      :title="isDefaultAgent(agent) ? t('settings.agents.defaultAgentHint') : t('settings.agents.builtinHint')"
                    >
                      {{ t('settings.agents.builtinBadge') }}
                    </span>
                    <!-- 外部智能体标记：由「外部连接」设置管理 -->
                    <span
                      v-if="isExternalAgent(agent)"
                      data-testid="agent-external-badge"
                      class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border"
                      :class="[
                        isDark
                          ? 'bg-lx-accent/15 border-lx-accent/30 text-lx-accent'
                          : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent'
                      ]"
                      title="由「外部连接」设置中的 ACP 节点同步生成"
                    >
                      外部 ACP
                    </span>
                    <span
                      v-if="!isExternalAgent(agent)"
                      class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border"
                      :class="[
                        isDark
                          ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary'
                          : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent'
                      ]"
                    >
                      {{ getModelName(agent.modelId, agent.followDefaultModel) }}
                    </span>
                    <!-- 通用标记：只有标记过的 Agent 才会进入非团队会话的委派目录 -->
                    <span
                      v-if="agent.delegatable"
                      data-testid="agent-delegatable-badge"
                      class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border"
                      :class="[
                        isDark
                          ? 'bg-lx-success/15 border-lx-success/30 text-lx-success'
                          : 'bg-lx-success/10 border-lx-success/25 text-lx-success'
                      ]"
                      :title="t('settings.agents.delegatableHint')"
                    >
                      {{ t('settings.agents.delegatableBadge') }}
                    </span>
                  </div>
                  <p class="text-xs line-clamp-2 text-lx-muted">
                    {{ agent.description || t('settings.agents.noDescription') }}
                  </p>
                </div>
              </div>

              <!-- 操作按键 -->
              <div class="flex items-center gap-1 shrink-0">
                <button
                  v-if="!isExternalAgent(agent)"
                  type="button"
                  @click="startEditAgent(agent)"
                  class="p-1.5 rounded-lg text-lx-muted hover:text-lx-accent-hover transition cursor-pointer"
                  :title="t('settings.agents.editAction')"
                >
                  <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
                  </svg>
                </button>
                <button
                  v-if="isAgentDeletable(agent)"
                  type="button"
                  @click="handleDeleteAgent(agent)"
                  class="p-1.5 rounded-lg text-lx-muted hover:text-lx-danger-hover transition cursor-pointer"
                  :title="t('settings.agents.deleteAction')"
                >
                  <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
                  </svg>
                </button>
              </div>
            </div>
          </LxListCard>
        </div>
      </template>
    </div>

    <!-- 新增 / 编辑表单模式：下划线二级 Tab + 自然外层滚动 -->
    <div v-else class="space-y-5 pb-6">
      <!-- 吸顶操作栏：返回 + 名称 + 取消/保存 -->
      <div class="sticky top-0 z-10 -mx-1 px-1 py-2.5 bg-lx-canvas border-b border-lx-border-faint flex items-center justify-between gap-3">
        <div class="flex items-center gap-2 min-w-0">
          <button
            type="button"
            @click="cancelAgentForm"
            :title="t('common.backToList')"
            :aria-label="t('common.backToList')"
            class="p-1.5 -ml-1 rounded-lg text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer shrink-0"
          >
            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15 19l-7-7 7-7" />
            </svg>
          </button>
          <h4 class="text-sm font-semibold tracking-tight text-lx-primary truncate">
            {{ editingAgentId ? (agentForm.name.trim() || t('settings.agents.editHeading')) : t('settings.agents.addHeading') }}
          </h4>
        </div>

        <div class="flex items-center gap-2 shrink-0">
          <button
            type="button"
            @click="cancelAgentForm"
            class="px-3 py-1.5 rounded-xl border border-lx-border-subtle bg-lx-surface text-xs text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover cursor-pointer transition"
          >
            {{ t('common.cancel') }}
          </button>
          <button
            type="button"
            :disabled="isSubmittingAgent"
            @click="handleSaveAgent"
            class="px-4 py-1.5 rounded-xl text-xs font-medium text-lx-on-accent transition shadow-sm"
            :class="[
              isSubmittingAgent
                ? 'bg-lx-accent opacity-50 cursor-not-allowed'
                : 'bg-lx-accent hover:bg-lx-accent-hover cursor-pointer shadow-lx-glow-accent'
            ]"
          >
            {{ isSubmittingAgent ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>


      <!-- 下划线二级 Tab：角色与提示词 / 模型与推理 / 工具设置 / 技能设置 -->
      <div role="tablist" class="flex items-center gap-5 border-b border-lx-border-faint">
        <button
          type="button"
          role="tab"
          :aria-selected="editSubTab === 'identity'"
          data-testid="agent-form-tab-identity"
          :class="[underlineTabBase, editSubTab === 'identity' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="editSubTab = 'identity'"
        >
          <span>{{ t('settings.agents.formTabIdentity') }}</span>
          <span v-if="editSubTab === 'identity'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="editSubTab === 'capabilities'"
          data-testid="agent-form-tab-capabilities"
          :class="[underlineTabBase, editSubTab === 'capabilities' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="editSubTab = 'capabilities'"
        >
          <span>{{ t('settings.agents.formTabCapabilities') }}</span>
          <span v-if="editSubTab === 'capabilities'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="editSubTab === 'tools'"
          data-testid="agent-form-tab-tools"
          :class="[underlineTabBase, editSubTab === 'tools' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="editSubTab = 'tools'"
        >
          <span>{{ t('settings.agents.formTabTools') }}</span>
          <span class="text-[11px] font-normal tabular-nums text-lx-faint">
            {{ agentForm.toolList.length }}/{{ availableTools.length }}
          </span>
          <span v-if="editSubTab === 'tools'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="editSubTab === 'skills'"
          data-testid="agent-form-tab-skills"
          :class="[underlineTabBase, editSubTab === 'skills' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="editSubTab = 'skills'"
        >
          <span>{{ t('settings.agents.formTabSkills') }}</span>
          <span class="text-[11px] font-normal tabular-nums text-lx-faint">
            {{ agentForm.requireSkills.length }}/{{ requireSkillsMax }}
          </span>
          <span v-if="editSubTab === 'skills'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
      </div>

      <!-- Tab 1：角色与提示词（单列垂直排布） -->
      <div v-show="editSubTab === 'identity'" role="tabpanel" class="space-y-4 text-xs">
        <!-- 身份信息 -->
        <section class="rounded-xl border border-lx-border-subtle bg-lx-surface-card p-5 space-y-4">
          <h5 class="text-xs font-semibold text-lx-primary">
            {{ t('settings.agents.sectionIdentity') }}
          </h5>

          <div>
            <label class="block font-medium mb-1.5 text-lx-secondary">
              {{ t('settings.agents.nameLabel') }} <span class="text-lx-danger">*</span>
            </label>
            <LxInput
              v-model="agentForm.name"
              :placeholder="t('settings.agents.namePlaceholder')"
              class="w-full"
            />
          </div>

          <div>
            <label class="block font-medium mb-1.5 text-lx-secondary">
              {{ t('settings.agents.avatarLabel') }}
            </label>
            <div class="flex items-center gap-3">
              <div
                class="w-9 h-9 rounded-full shrink-0 overflow-hidden border border-lx-border-subtle bg-lx-surface-hover flex items-center justify-center"
              >
                <img
                  v-if="isImageAvatar(agentForm.avatar)"
                  :src="agentForm.avatar"
                  :alt="agentForm.name || t('settings.agents.avatarLabel')"
                  class="w-full h-full object-cover"
                />
                <span
                  v-else-if="agentForm.avatar.trim()"
                  class="text-base leading-none select-none"
                >{{ agentForm.avatar.trim() }}</span>
                <span
                  v-else
                  class="text-xs font-semibold text-lx-muted select-none"
                >{{ avatarFallbackChar }}</span>
              </div>
              <LxInput
                v-model="agentForm.avatar"
                :placeholder="t('settings.agents.avatarPlaceholder')"
                class="flex-1 min-w-0"
              />
            </div>
          </div>

          <div>
            <label class="block font-medium mb-1.5 text-lx-secondary">
              {{ t('settings.agents.descriptionLabel') }}
            </label>
            <LxInput
              v-model="agentForm.description"
              :placeholder="t('settings.agents.descriptionPlaceholder')"
              class="w-full"
            />
          </div>
        </section>

        <!-- 角色设定 / 提示词（视觉重心） -->
        <section class="rounded-xl border border-lx-border-subtle bg-lx-surface-card p-5 space-y-2.5">
          <div class="flex items-center justify-between gap-3">
            <label class="font-semibold text-lx-primary">
              {{ t('settings.agents.promptLabel') }} <span class="text-lx-danger">*</span>
            </label>
            <button
              type="button"
              @click="promptExpanded = !promptExpanded"
              class="text-xs text-lx-muted hover:text-lx-primary transition cursor-pointer"
            >
              {{ promptExpanded ? t('settings.agents.promptCollapse') : t('settings.agents.promptExpand') }}
            </button>
          </div>
          <LxInput
            v-model="agentForm.prompt"
            multiline
            :rows="promptExpanded ? 18 : 10"
            :placeholder="t('settings.agents.promptPlaceholder')"
            :class="['w-full font-mono text-xs leading-relaxed resize-y', promptExpanded ? 'min-h-[360px]' : 'min-h-[220px]']"
          />
          <div class="text-right text-[11px] tabular-nums text-lx-faint">
            {{ t('settings.agents.promptStats', { lines: promptLineCount, chars: promptCharCount }) }}
          </div>
        </section>
      </div>

      <!-- Tab 2：模型与工具能力（单列垂直排布 + 复用全局下拉组件 + 无内层高度锁定） -->
      <div v-show="editSubTab === 'capabilities'" role="tabpanel" class="space-y-4 text-xs">
        <!-- 模型与推理 -->
        <section class="rounded-xl border border-lx-border-subtle bg-lx-surface-card p-5 space-y-4">
          <h5 class="text-xs font-semibold text-lx-primary">
            {{ t('settings.agents.sectionModel') }}
          </h5>

          <div>
            <div class="flex items-center justify-between gap-3 mb-1.5">
              <label class="font-medium text-lx-secondary">
                {{ t('settings.agents.modelLabel') }}
                <span v-if="!agentForm.followDefaultModel" class="text-lx-danger">*</span>
              </label>
              <label class="flex items-center gap-1.5 cursor-pointer select-none">
                <LxCheckbox
                  v-model="agentForm.followDefaultModel"
                  data-testid="agent-follow-default-model"
                />
                <span class="text-lx-secondary">{{ t('settings.agents.followDefaultModelLabel') }}</span>
              </label>
            </div>
            <!-- 基座模型：统一复用 SettingsSelect + ModelSelectTrigger -->
            <SettingsSelect
              id="agent-model-select"
              :label="t('settings.agents.modelLabel')"
              :model-value="String(selectedModelValue ?? '')"
              :options="agentModelSelectOptions"
              :searchable="true"
              :disabled="agentForm.followDefaultModel"
              :placeholder="t('settings.agents.modelPlaceholder')"
              data-testid="agent-model-select"
              @update:model-value="selectedModelValue = $event"
            >
              <template #trigger="{ selected, isOpen: menuOpen }">
                <ModelSelectTrigger :selected="selected" :is-open="menuOpen" :placeholder="t('settings.agents.modelPlaceholder')" />
              </template>
            </SettingsSelect>
          </div>

          <div>
            <span class="block font-medium mb-1.5 text-lx-secondary">
              {{ t('settings.agents.reasoningEffortLabel') }}
            </span>
            <!-- 思考强度：复用全局 SettingsSelect，选「自定义…」时展开 LxInput -->
            <SettingsSelect
              id="agent-effort-select"
              :label="t('settings.agents.reasoningEffortLabel')"
              :model-value="effortMode"
              :options="agentReasoningEffortOptions"
              :is-dark="isDark"
              data-testid="agent-reasoning-effort"
              @update:model-value="setEffortMode(String($event))"
            />
            <div v-if="effortMode === customReasoningEffortSentinel" class="mt-2 space-y-1">
              <LxInput
                id="agent-effort-custom-input"
                v-model="customEffortInput"
                :maxlength="reasoningEffortMaxLength"
                :placeholder="t('reasoning.customPlaceholder')"
                data-testid="agent-reasoning-effort-custom"
                class="w-full"
                @update:model-value="customEffortError = ''"
              />
              <p v-if="customEffortError" class="text-[11px] text-lx-danger">{{ customEffortError }}</p>
              <p v-else class="text-[11px] text-lx-muted">{{ t('reasoning.customHint') }}</p>
            </div>
          </div>

          <div>
            <label for="agent-max-steps-input" class="block font-medium mb-1.5 text-lx-secondary">
              {{ t('settings.agents.maxStepsLabel') }}
            </label>
            <!-- 最大循环轮数：留空表示未声明，沿用框架默认（500） -->
            <LxInput
              id="agent-max-steps-input"
              v-model.number="agentForm.maxSteps"
              type="number"
              min="1"
              step="1"
              :placeholder="t('settings.agents.maxStepsPlaceholder')"
              data-testid="agent-max-steps"
              class="w-full"
            />
            <p class="mt-1 text-[11px] text-lx-muted">{{ t('settings.agents.maxStepsDesc') }}</p>
          </div>

          <div>
            <div class="flex items-center justify-between gap-3 mb-1.5">
              <span class="font-medium text-lx-secondary">
                {{ t('settings.agents.permissionModeLabel') }}
                <span v-if="!agentForm.followDefaultPermission" class="text-lx-danger">*</span>
              </span>
              <label class="flex items-center gap-1.5 cursor-pointer select-none">
                <LxCheckbox
                  v-model="agentForm.followDefaultPermission"
                  :disabled="editingIsDefaultAgent"
                  data-testid="agent-follow-default-permission"
                />
                <span class="text-lx-secondary">{{ t('settings.agents.followDefaultPermissionLabel') }}</span>
              </label>
            </div>
            <!-- 权限档位：该智能体执行时的审批与文件边界；默认智能体的这一档位就是全局权限 -->
            <SettingsSelect
              id="agent-permission-select"
              :label="t('settings.agents.permissionModeLabel')"
              :model-value="agentForm.permissionMode"
              :options="agentPermissionModeOptions"
              :is-dark="isDark"
              :disabled="agentForm.followDefaultPermission"
              data-testid="agent-permission-mode"
              @update:model-value="agentForm.permissionMode = $event as AgentPermissionMode"
            />
            <p class="mt-1 text-[11px] text-lx-muted">
              {{ editingIsDefaultAgent ? t('settings.agents.defaultAgentPermissionHint') : t('settings.agents.permissionModeDesc') }}
            </p>
          </div>
        </section>

        <!-- 通用子代理开关 -->
        <section class="flex items-center justify-between gap-4 rounded-xl border border-lx-border-subtle bg-lx-surface-card px-5 py-3.5">
          <div class="min-w-0">
            <label
              for="agent-delegatable-switch"
              class="block font-medium text-lx-primary"
            >
              {{ t('settings.agents.delegatableLabel') }}
            </label>
            <p class="text-[11px] mt-0.5 text-lx-muted">
              {{ editingIsDefaultAgent ? t('settings.agents.defaultAgentDelegatableHint') : t('settings.agents.delegatableShortDesc') }}
            </p>
          </div>
          <LxSwitch
            id="agent-delegatable-switch"
            data-testid="agent-delegatable-switch"
            :model-value="agentForm.delegatable"
            :label="t('settings.agents.delegatableLabel')"
            :aria-disabled="editingIsDefaultAgent ? 'true' : undefined"
            :disabled="editingIsDefaultAgent"
            :title="editingIsDefaultAgent ? t('settings.agents.defaultAgentDelegatableHint') : t('settings.agents.delegatableHint')"
            @update:model-value="toggleDelegatable"
          />
        </section>
      </div>

      <!-- Tab 3：工具设置 -->
      <div v-show="editSubTab === 'tools'" role="tabpanel" class="space-y-4 text-xs">
        <!-- 分配工具：自然延展，不再锁定内层滚动 -->
        <section class="rounded-xl border border-lx-border-subtle bg-lx-surface-card p-5 space-y-3">
          <div class="flex items-center justify-between gap-3">
            <label class="font-semibold text-lx-primary">
              {{ t('settings.agents.toolsLabel') }}
              <span class="font-normal ml-1 tabular-nums text-lx-muted">
                {{ t('settings.agents.toolsCount', { selected: agentForm.toolList.length, total: availableTools.length }) }}
              </span>
            </label>
            <div class="flex items-center gap-2 shrink-0">
              <button
                type="button"
                @click="selectAllAgentTools"
                class="cursor-pointer text-lx-accent hover:text-lx-accent-hover transition"
              >
                {{ t('settings.agents.selectAll') }}
              </button>
              <span class="text-lx-faint">|</span>
              <button
                type="button"
                @click="clearAgentTools"
                class="cursor-pointer text-lx-muted hover:text-lx-primary transition"
              >
                {{ t('settings.agents.clear') }}
              </button>
            </div>
          </div>

          <LxSkeleton
            v-if="isToolsLoading"
            variant="grid"
            :rows="4"
            :label="t('settings.agents.toolsLoading')"
          />
          <div
            v-else-if="toolsErrorMsg"
            class="p-3 text-center border border-dashed rounded-xl flex items-center justify-center gap-2 border-lx-danger-border text-lx-danger"
          >
            <span>{{ toolsErrorMsg }}</span>
            <button
              type="button"
              @click="loadTools"
              class="text-lx-accent hover:text-lx-accent-hover cursor-pointer"
            >
              {{ t('common.retry') }}
            </button>
          </div>
          <div
            v-else-if="availableTools.length === 0"
            class="p-3 text-center border border-dashed rounded-xl border-lx-border-subtle text-lx-faint"
          >
            {{ t('settings.agents.noToolsRegistered') }}
          </div>
          <ToolAssignGrid
            v-else
            v-model="agentForm.toolList"
            :tools="availableTools"
            :is-dark="isDark"
          />
        </section>
      </div>

      <!-- Tab 4：技能设置 -->
      <div v-show="editSubTab === 'skills'" role="tabpanel" class="space-y-4 text-xs">
        <!-- 预置技能：每次执行时预先喂给模型的技能正文 -->
        <section class="rounded-xl border border-lx-border-subtle bg-lx-surface-card p-5 space-y-3">
          <div class="flex items-center justify-between gap-3">
            <label class="font-semibold text-lx-primary">
              {{ t('settings.agents.requireSkillsLabel') }}
              <span class="font-normal ml-1 tabular-nums text-lx-muted">
                {{ t('settings.agents.requireSkillsCount', { selected: agentForm.requireSkills.length, max: requireSkillsMax }) }}
              </span>
            </label>
            <button
              v-if="agentForm.requireSkills.length > 0"
              type="button"
              @click="clearRequireSkills"
              class="cursor-pointer text-lx-muted hover:text-lx-primary transition"
            >
              {{ t('settings.agents.clear') }}
            </button>
          </div>
          <p class="text-[11px] text-lx-muted">
            {{ t('settings.agents.requireSkillsHint', { max: requireSkillsMax }) }}
          </p>

          <div
            v-if="!isSkillsLoading && !skillsErrorMsg && missingRequireSkills.length > 0"
            class="rounded-xl border border-lx-danger-border bg-lx-surface p-3 space-y-2"
          >
            <p class="text-xs text-lx-danger">
              {{ t('settings.agents.missingRequireSkillsHint') }}
            </p>
            <div class="flex flex-wrap gap-2">
              <button
                v-for="name in missingRequireSkills"
                :key="name"
                type="button"
                :data-testid="`agent-missing-skill-${name}`"
                class="inline-flex items-center gap-1.5 rounded-lg border border-lx-danger-border px-2.5 py-1 text-xs text-lx-danger hover:bg-lx-surface-hover transition cursor-pointer"
                @click="removeRequireSkill(name)"
              >
                <span>{{ name }}</span>
                <span class="opacity-80">{{ t('settings.agents.removeRequireSkill') }}</span>
              </button>
            </div>
          </div>

          <LxSkeleton
            v-if="isSkillsLoading"
            variant="grid"
            :rows="2"
            :label="t('settings.agents.requireSkillsLabel')"
          />
          <div
            v-else-if="skillsErrorMsg"
            class="p-3 text-center border border-dashed rounded-xl border-lx-danger-border text-lx-danger"
          >
            {{ skillsErrorMsg || t('settings.agents.errLoadSkills') }}
          </div>
          <div
            v-else-if="availableSkills.length === 0"
            class="p-3 text-center border border-dashed rounded-xl border-lx-border-subtle text-lx-faint"
          >
            {{ t('settings.agents.noSkillsAvailable') }}
          </div>
          <template v-else>
            <div class="relative">
              <svg
                class="absolute left-2.5 top-1/2 -translate-y-1/2 w-3.5 h-3.5 pointer-events-none text-lx-faint"
                fill="none"
                stroke="currentColor"
                viewBox="0 0 24 24"
              >
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M21 21l-4.35-4.35M17 11a6 6 0 11-12 0 6 6 0 0112 0z" />
              </svg>
              <LxInput
                v-model="skillSearchQuery"
                type="text"
                data-testid="agent-skills-search"
                :placeholder="t('settings.agents.searchSkillsPlaceholder')"
                size="sm"
                class="w-full h-[30px] pl-8 pr-7"
              />
              <button
                v-if="skillSearchQuery"
                type="button"
                :title="t('settings.agents.clearSearch')"
                class="absolute right-1.5 top-1/2 -translate-y-1/2 p-0.5 rounded cursor-pointer text-lx-faint hover:text-lx-tertiary"
                @click="skillSearchQuery = ''"
              >
                <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.4" d="M6 6l12 12M18 6L6 18" />
                </svg>
              </button>
            </div>

            <div
              v-if="filteredAvailableSkills.length === 0"
              class="p-3 text-center border border-dashed rounded-xl border-lx-border-subtle text-lx-faint"
            >
              {{ t('settings.agents.noMatchingSkills') }}
            </div>
            <div v-else class="max-h-80 overflow-y-auto pr-1 scrollbar-thin">
              <div class="grid grid-cols-1 sm:grid-cols-2 gap-2">
                <button
                  v-for="skill in filteredAvailableSkills"
                  :key="skill.name"
                  type="button"
                  :data-testid="`agent-skill-${skill.name}`"
                  :disabled="isRequireSkillLocked(skill.name)"
                  class="rounded-xl border px-3 py-2 text-left transition-colors cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
                  :class="agentForm.requireSkills.includes(skill.name)
                    ? 'bg-lx-surface-selected border-lx-border text-lx-primary'
                    : 'bg-lx-surface border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover hover:border-lx-border hover:text-lx-secondary'"
                  @click="toggleRequireSkill(skill.name)"
                >
                  <div class="flex items-center gap-2 min-w-0">
                    <LxCheckbox
                      :model-value="agentForm.requireSkills.includes(skill.name)"
                      class="pointer-events-none"
                    />
                    <span class="truncate font-medium">{{ skill.name }}</span>
                  </div>
                  <p
                    v-if="skill.description"
                    class="text-lx-fs-2xs mt-1 text-lx-muted truncate"
                    :title="skill.description"
                  >
                    {{ skill.description }}
                  </p>
                </button>
              </div>
            </div>
          </template>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 批量设置模型触发器与同排按钮保持 30px 同高、边框与悬浮态一致 */
.agents-batch-actions :deep(.agents-batch-model-trigger) {
  width: auto;
  height: 30px;
  padding: 0 0.75rem;
  gap: 0.375rem;
  border: 1px solid var(--lx-border-subtle);
  border-radius: 0.5rem;
  background: var(--lx-surface);
  color: var(--lx-text-secondary);
  font-weight: 500;
}
.agents-batch-actions :deep(.agents-batch-model-trigger:hover:not(:disabled)),
.agents-batch-actions :deep(.agents-batch-model-trigger:focus-visible),
.agents-batch-actions :deep(.agents-batch-model-trigger.is-open) {
  background: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}
</style>
