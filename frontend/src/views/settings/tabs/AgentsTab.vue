<script setup lang="ts">
import {computed} from 'vue';
import LxListCard from '../../../components/common/LxListCard.vue';
import {useAgentsTab} from './useAgentsTab';
import DropUpSelect from '../../../components/common/DropUpSelect.vue';
import {resolveToolFullName} from '../../../utils/toolDisplayNames';
import {useTheme} from '../../../composables/useTheme';
import {useI18n} from '../../../i18n';
import {isImageAvatar} from '../../../utils/avatar';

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
  modelOptions,
  selectedModelValue,
  isEditingOrAddingAgent,
  editingAgentId,
  agentForm,
  agentFormError,
  isSubmittingAgent,
  agentToast,
  agentSearchQuery,
  filteredAgents,
  selectedAgentIds,
  batchModelValue,
  isApplyingBatchModel,
  isAllAgentsSelected,
  isAgentSelected,
  toggleAgentSelection,
  toggleAllAgents,
  handleApplyBatchModel,
  loadAgents,
  loadTools,
  getModelName,
  startAddAgent,
  startEditAgent,
  cancelAgentForm,
  toggleAgentTool,
  selectAllAgentTools,
  clearAgentTools,
  handleSaveAgent,
  handleDeleteAgent,
} = useAgentsTab();
</script>

<template>
  <div class="space-y-4">
    <!-- Toast 提示 -->
    <div
      v-if="agentToast"
      class="p-2.5 rounded-xl text-xs bg-lx-success/10 border border-lx-success/20 text-lx-success dark:text-lx-success transition-all flex items-center justify-between"
    >
      <span>{{ agentToast }}</span>
    </div>

    <!-- 列表视图 -->
    <div v-if="!isEditingOrAddingAgent" class="space-y-4">
      <div class="flex items-center justify-between">
        <div>
                    <h4 class="text-base font-bold tracking-tight" :class="isDark ? 'text-lx-primary text-glow-white' : 'text-lx-primary'">
            {{ t('settings.agents.title') }}
          </h4>
          <p class="text-xs mt-0.5" :class="isDark ? 'text-lx-muted text-glow-subtle' : 'text-lx-faint'">
            {{ t('settings.agents.subtitle') }}
          </p>
        </div>
        <button
          type="button"
          @click="startAddAgent"
          class="flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer shadow-sm transition"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
          </svg>
                    <span>{{ t('settings.agents.add') }}</span>
        </button>
      </div>

      <!-- 加载中 -->
            <div v-if="isAgentsLoading" class="py-8 text-center text-xs text-lx-faint">
        {{ t('settings.agents.loading') }}
      </div>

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
        <!-- 工具条：搜索 + 勾选 + 批量改模型，与卡片区同宽一行排布 -->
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
            <input
              v-model="agentSearchQuery"
              type="text"
              :placeholder="t('settings.agents.searchPlaceholder')"
              :class="[
                'w-full h-[30px] pl-8 pr-7 rounded-lg border outline-none text-xs transition',
                isDark
                  ? 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary-soft placeholder-lx-faint focus:border-lx-info'
                  : 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary placeholder-lx-faint focus:border-lx-accent'
              ]"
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

          <label class="flex items-center gap-2 shrink-0 cursor-pointer select-none px-1">
            <input
              type="checkbox"
              :checked="isAllAgentsSelected"
              class="rounded text-lx-accent focus:ring-lx-accent h-3.5 w-3.5 cursor-pointer"
              @change="toggleAllAgents"
            />
            <span class="text-xs text-lx-tertiary">
              {{ t('settings.agents.selectedCount', { count: selectedAgentIds.length }) }}
            </span>
          </label>

          <div class="flex items-center gap-2 shrink-0">
            <span class="text-xs text-lx-muted">
              {{ t('settings.agents.batchLabel') }}
            </span>
            <DropUpSelect
              v-model="batchModelValue"
              :options="modelOptions"
              :isDark="isDark"
              :searchable="true"
              :placeholder="t('settings.agents.batchModelPlaceholder')"
              trigger-class="h-[30px] px-2.5 rounded-lg text-xs border flex items-center justify-between gap-2 cursor-pointer min-w-[8rem]"
            />
            <button
              type="button"
              :disabled="isApplyingBatchModel || selectedAgentIds.length === 0"
              @click="handleApplyBatchModel"
              class="px-3 py-1.5 rounded-lg text-xs font-medium text-lx-primary transition shadow-sm"
              :class="
                isApplyingBatchModel || selectedAgentIds.length === 0
                  ? 'bg-lx-accent cursor-not-allowed'
                  : (isDark ? 'bg-lx-info hover:bg-lx-info-hover text-glow-white' : 'bg-lx-accent hover:bg-lx-accent-hover')
              "
            >
              {{ t('settings.agents.applyBatch') }}
            </button>
          </div>
        </div>

        <!-- 搜索无结果：与「一个智能体都没有」区分开，否则用户以为数据丢了 -->
        <div
          v-if="filteredAgents.length === 0"
          class="py-10 text-center text-xs border border-dashed rounded-2xl border-lx-border-subtle text-lx-faint"
        >
          {{ t('settings.agents.emptySearch') }}
        </div>

        <!-- 智能体卡片列表 -->
        <div v-else class="space-y-3">
          <LxListCard
            v-for="agent in filteredAgents"
            :key="agent.id"
            :highlight="isAgentSelected(agent.id)"
          >
            <div class="flex items-start justify-between gap-3">
              <!-- 勾选列与卡片内容并排；批量改模型只认这一列 -->
              <input
                type="checkbox"
                :checked="isAgentSelected(agent.id)"
                class="mt-1 h-3.5 w-3.5 shrink-0 cursor-pointer rounded text-lx-accent focus:ring-lx-accent"
                @change="toggleAgentSelection(agent.id)"
              />
              <div class="space-y-1.5 min-w-0 flex-1">
                <div class="flex items-center gap-2 flex-wrap">
                  <!-- 头像：URL 走 <img>，其余按 Emoji 文本渲染 -->
                  <img
                    v-if="isImageAvatar(agent.avatar)"
                    :src="agent.avatar"
                    :alt="agent.name"
                    class="w-5 h-5 rounded-full object-cover shrink-0"
                  />
                  <span
                    v-else-if="agent.avatar"
                    class="w-5 h-5 rounded-full flex items-center justify-center text-xs leading-none shrink-0 select-none"
                    :class="isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-active/80'"
                  >{{ agent.avatar }}</span>
                  <span class="text-sm font-semibold truncate" :class="isDark ? 'text-lx-primary text-glow-white' : 'text-lx-primary'">
                    {{ agent.name }}
                  </span>
                  <span
                    class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border"
                    :class="[
                      isDark
                        ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-info text-glow-cyan'
                        : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent'
                    ]"
                  >
                    {{ getModelName(agent.modelId) }}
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
                <!-- 已分配工具展示 -->
                <div class="pt-1">
                  <div class="text-lx-fs-sm font-medium mb-1 flex items-center gap-1.5 text-lx-tertiary">
                    <span>{{ t('settings.agents.assignedTools') }}</span>
                    <span class="text-xs font-normal text-lx-faint">
                      ({{ agent.toolList?.length || 0 }})
                    </span>
                  </div>
                  <div v-if="agent.toolList && agent.toolList.length > 0" class="flex flex-wrap gap-1.5">
                    <span
                      v-for="toolName in agent.toolList"
                      :key="toolName"
                      class="px-2 py-0.5 rounded-md text-lx-fs-xs border"
                      :class="[
                        isDark
                          ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-success'
                          : 'bg-lx-surface border-lx-border text-lx-success shadow-2xs'
                      ]"
                    >
                      {{ resolveToolFullName(toolName) }}
                    </span>
                  </div>
                  <span v-else class="text-lx-fs-sm italic text-lx-faint">{{ t('settings.agents.noTools') }}</span>
                </div>
              </div>

              <!-- 操作按键 -->
              <div class="flex items-center gap-1 shrink-0">
                <button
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

    <!-- 新增 / 编辑表单模式 -->
    <div v-else class="space-y-4">
      <div class="flex items-center justify-between border-b pb-3" :class="isDark ? 'border-lx-border-strong' : 'border-lx-border'">
        <div>
                    <h4 class="text-base font-bold tracking-tight text-lx-primary">
            {{ editingAgentId ? t('settings.agents.editHeading') : t('settings.agents.addHeading') }}
          </h4>
          <p class="text-xs text-lx-muted mt-0.5">
            {{ t('settings.agents.formSubtitle') }}
          </p>
        </div>
        <button
          type="button"
          @click="cancelAgentForm"
          class="px-2.5 py-1 text-xs rounded-lg text-lx-muted hover:text-lx-secondary cursor-pointer"
        >
                    {{ t('common.backToList') }}
        </button>
      </div>

      <div v-if="agentFormError" class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ agentFormError }}
      </div>

      <div class="space-y-3 text-xs">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div>
                        <label class="block font-medium mb-1" :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'">
              {{ t('settings.agents.nameLabel') }} <span class="text-lx-danger">*</span>
            </label>
            <input
              v-model="agentForm.name"
                            :placeholder="t('settings.agents.namePlaceholder')"
              :class="[
                'w-full px-3 py-2 rounded-xl border outline-none text-xs transition',
                isDark ? 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary-soft placeholder:text-lx-faint focus:border-lx-info' : 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary focus:border-lx-accent'
              ]"
            />
          </div>
          <div>
                        <label class="block font-medium mb-1" :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'">
              {{ t('settings.agents.modelLabel') }} <span class="text-lx-danger">*</span>
            </label>
            <!-- 基座模型：与输入框共用同一套分组下拉，替代原生 select 的系统外观 -->
            <DropUpSelect
              v-model="selectedModelValue"
              :options="modelOptions"
              :isDark="isDark"
              :searchable="true"
              :placeholder="t('settings.agents.modelPlaceholder')"
              class="w-full"
              trigger-class="w-full h-[34px] px-3 rounded-xl text-xs border flex items-center justify-between gap-2 cursor-pointer"
            />
          </div>
        </div>

        <div>
          <label class="block font-medium mb-1" :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'">
            {{ t('settings.agents.descriptionLabel') }}
          </label>
          <input
            v-model="agentForm.description"
            :placeholder="t('settings.agents.descriptionPlaceholder')"
            :class="[
              'w-full px-3 py-2 rounded-xl border outline-none text-xs transition',
              isDark ? 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary-soft placeholder:text-lx-faint focus:border-lx-info' : 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary focus:border-lx-accent'
            ]"
          />
        </div>

        <div>
          <label class="block font-medium mb-1" :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'">
            {{ t('settings.agents.avatarLabel') }}
          </label>
          <input
            v-model="agentForm.avatar"
            :placeholder="t('settings.agents.avatarPlaceholder')"
            :class="[
              'w-full px-3 py-2 rounded-xl border outline-none text-xs transition',
              isDark ? 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary-soft placeholder:text-lx-faint focus:border-lx-info' : 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary focus:border-lx-accent'
            ]"
          />
        </div>

        <div>
          <label class="block font-medium mb-1" :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'">
                        {{ t('settings.agents.promptLabel') }} <span class="text-lx-danger">*</span>
          </label>
          <textarea
            v-model="agentForm.prompt"
            rows="3"
            :placeholder="t('settings.agents.promptPlaceholder')"
            :class="[
              'w-full min-h-16 px-3 py-2 rounded-xl border outline-none text-xs resize-y transition',
              isDark ? 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary-soft placeholder:text-lx-faint focus:border-lx-info' : 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary focus:border-lx-accent'
            ]"
          ></textarea>
        </div>

        <!-- 通用标记：决定这个 Agent 能否被非团队会话委派 -->
        <div
          class="flex items-center justify-between gap-4 rounded-xl border px-3 py-2.5"
          :class="isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border bg-lx-canvas-subtle'"
        >
          <div class="min-w-0">
            <label
              for="agent-delegatable-switch"
              class="block font-medium"
              :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'"
            >
              {{ t('settings.agents.delegatableLabel') }}
            </label>
            <p class="text-lx-fs-sm mt-0.5 text-lx-muted">{{ t('settings.agents.delegatableDesc') }}</p>
          </div>
          <button
            id="agent-delegatable-switch"
            type="button"
            role="switch"
            data-testid="agent-delegatable-switch"
            :aria-checked="agentForm.delegatable"
            :aria-label="t('settings.agents.delegatableLabel')"
            :title="t('settings.agents.delegatableHint')"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer',
              agentForm.delegatable ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="agentForm.delegatable = !agentForm.delegatable"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                agentForm.delegatable ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <!-- 工具分配模块 -->
        <div class="pt-1">
          <div class="flex items-center justify-between mb-1.5">
            <label class="block font-medium" :class="isDark ? 'text-lx-secondary text-glow-subtle' : 'text-lx-secondary'">
                            {{ t('settings.agents.toolsLabel') }}
              <span class="font-normal ml-1 text-lx-muted">
                {{ t('settings.agents.toolsCount', { selected: agentForm.toolList.length, total: availableTools.length }) }}
              </span>
            </label>
            <div class="flex items-center gap-2">
              <button
                type="button"
                @click="selectAllAgentTools"
                class="cursor-pointer"
                :class="isDark ? 'text-lx-info hover:text-lx-info-hover text-glow-cyan' : 'text-lx-accent hover:text-lx-accent-hover'"
              >
                                {{ t('settings.agents.selectAll') }}
              </button>
              <span :class="isDark ? 'text-lx-faint' : 'text-lx-muted'">|</span>
              <button
                type="button"
                @click="clearAgentTools"
                class="cursor-pointer"
                :class="isDark ? 'text-lx-muted hover:text-lx-secondary' : 'text-lx-muted hover:text-lx-faint'"
              >
                                {{ t('settings.agents.clear') }}
              </button>
            </div>
          </div>

          <div
            v-if="isToolsLoading"
            class="p-3 text-center border border-dashed rounded-xl border-lx-border-subtle text-lx-faint"
          >
                        {{ t('settings.agents.toolsLoading') }}
          </div>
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
          <div
            v-else
            class="max-h-48 overflow-y-auto rounded-xl border p-2 grid grid-cols-1 sm:grid-cols-2 gap-2 border-lx-border bg-lx-surface-elevated"
          >
            <div
              v-for="tool in availableTools"
              :key="tool.name"
              @click="toggleAgentTool(tool.name)"
              :class="[
                'p-2.5 rounded-lg border transition-all cursor-pointer flex flex-col justify-between text-left',
                agentForm.toolList.includes(tool.name)
                  ? (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-on-accent text-glow-subtle' : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent')
                  : (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-tertiary hover:border-lx-border-subtle' : 'bg-lx-canvas-subtle/80 border-lx-border-subtle text-lx-secondary hover:border-lx-border-strong')
              ]"
            >
              <div class="flex items-center justify-between gap-1">
                <div class="flex items-center gap-2 min-w-0">
                  <input
                    type="checkbox"
                    :checked="agentForm.toolList.includes(tool.name)"
                    class="rounded text-lx-accent focus:ring-lx-accent h-3.5 w-3.5 pointer-events-none"
                  />
                  <span class="font-medium truncate">{{ resolveToolFullName(tool.name) }}</span>
                </div>
                <span
                  class="text-lx-fs-2xs px-1.5 py-0.5 rounded font-normal shrink-0"
                  :class="tool.readOnly ? (isDark ? 'bg-lx-success/20 text-lx-success' : 'bg-lx-success-soft text-lx-success') : (isDark ? 'bg-lx-warning/20 text-lx-warning' : 'bg-lx-warning-soft text-lx-warning')"
                >
                  {{ tool.readOnly ? t('settings.agents.readOnly') : t('settings.agents.readWrite') }}
                </span>
              </div>
              <div v-if="tool.description" class="text-lx-fs-sm truncate mt-1" :class="isDark ? 'text-lx-muted' : 'text-lx-muted'" :title="tool.description">
                {{ tool.description }}
              </div>
            </div>
          </div>
        </div>

        <div class="flex items-center justify-end gap-2 pt-2 border-t border-lx-border-subtle">
          <button
            type="button"
            @click="cancelAgentForm"
            class="px-3 py-1.5 rounded-xl border text-xs cursor-pointer transition"
            :class="isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover text-lx-secondary text-glow-subtle' : 'border-lx-border-strong text-lx-muted hover:text-lx-secondary'"
          >
                        {{ t('common.cancel') }}
          </button>
          <button
            type="button"
            :disabled="isSubmittingAgent"
            @click="handleSaveAgent"
            class="px-4 py-1.5 rounded-xl text-xs font-medium text-lx-primary cursor-pointer transition shadow-sm"
            :class="[
              isSubmittingAgent ? 'bg-lx-accent cursor-not-allowed' : (isDark ? 'bg-lx-info hover:bg-lx-info-hover text-glow-white shadow-lx-glow-accent' : 'bg-lx-accent hover:bg-lx-accent-hover')
            ]"
          >
            {{ isSubmittingAgent ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
