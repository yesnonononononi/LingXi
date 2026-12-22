<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxListCard from '../../../components/common/LxListCard.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import {useTeamsTab} from './useTeamsTab';
import TeamsAdvancedSettings from './TeamsAdvancedSettings.vue';
import ExternalConnectionsTab from './ExternalConnectionsTab.vue';
import {useTheme} from '../../../composables/useTheme';
import {useI18n} from '../../../i18n';
import {avatarOptionPrefix, isImageAvatar} from '../../../utils/avatar';
import LxInput from '../../../components/common/LxInput.vue';
import {useVerticalResize} from '../../../composables/useVerticalResize';

type TeamSection = 'teams' | 'external';

const props = withDefaults(defineProps<{
  isDark?: boolean;
  section?: TeamSection;
  hideSectionTabs?: boolean;
}>(), {
  hideSectionTabs: false,
});

const { t } = useI18n();
const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'modelUpdated'): void;
}>();

const {
  teamsList,
  isTeamsLoading,
  teamsErrorMsg,
  isEditingOrAddingTeam,
  editingTeamId,
  teamForm,
  teamFormError,
  isSubmittingTeam,
  agentsList,
  maxMemberSize,
  getAgentName,
  loadTeams,
  startAddTeam,
  startEditTeam,
  cancelTeamForm,
  toggleTeamMember,
  selectedTeamAgents,
  handleSaveTeam,
  handleDeleteTeam,
} = useTeamsTab(() => emit('modelUpdated'));

/** 二级 Tab：本地团队列表 / 外部 ACP 连接。 */
const activeTeamSection = ref<TeamSection>(props.section ?? 'teams');
watch(() => props.section, (next) => {
  if (next) activeTeamSection.value = next;
});

/**
 * 成员搜索关键词：只过滤候选列表的展示，不改动 `teamForm.agentIds`，
 * 已勾选成员不会因为被筛掉而丢失。
 */
const memberKeyword = ref('');

const filteredAgents = computed(() => {
  const keyword = memberKeyword.value.trim().toLowerCase();
  if (!keyword) return agentsList.value;
  return agentsList.value.filter(agent =>
    agent.name?.toLowerCase().includes(keyword)
    || agent.description?.toLowerCase().includes(keyword));
});

/**
 * 管理者下拉的选项模型：`SettingsSelect` 只认字符串 value，
 * 这里统一转成 String(id) 展示，回写时再映射回后端原始 id（number|string），
 * 否则 `agentIds.includes(commanderAgentId)` 会因类型不一致判成「管理者不是成员」。
 */
const commanderOptions = computed(() => selectedTeamAgents.value.map(agent => ({
  value: String(agent.id),
  label: `${avatarOptionPrefix(agent.avatar)}${agent.name}`,
  desc: agent.description || undefined,
})));

const selectCommander = (value: string) => {
  const agent = selectedTeamAgents.value.find(item => String(item.id) === value);
  teamForm.value.commanderAgentId = agent ? agent.id : '';
};

/**
 * 成员选择框高度：默认 288px（原来固定 176px，成员一多就得在小窗口里翻），
 * 右下角可拖拽微调，高度按 localStorage 记住。
 */
const {
  height: memberBoxHeight,
  resizing: memberBoxResizing,
  startResize: startMemberBoxResize,
} = useVerticalResize({
  storageKey: 'lingxi-teams-member-box-height',
  defaultHeight: 288,
  minHeight: 144,
  maxHeight: 512,
});
</script>

<template>
  <div class="h-full min-h-0 flex flex-col gap-4">
    <!-- 二级 Tab：团队协作 / 外部连接 -->
    <div v-if="!hideSectionTabs" class="shrink-0 flex items-center gap-2 border-b border-lx-border-subtle pb-2">
      <button
        type="button"
        class="px-3 py-1.5 rounded-lg text-xs font-medium cursor-pointer transition-colors"
        :class="activeTeamSection === 'teams'
          ? 'bg-lx-accent-soft text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-accent-soft/60'"
        @click="activeTeamSection = 'teams'"
      >
        团队列表
      </button>
      <button
        type="button"
        class="px-3 py-1.5 rounded-lg text-xs font-medium cursor-pointer transition-colors"
        :class="activeTeamSection === 'external'
          ? 'bg-lx-accent-soft text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-accent-soft/60'"
        @click="activeTeamSection = 'external'"
      >
        外部连接
      </button>
    </div>

    <ExternalConnectionsTab v-if="activeTeamSection === 'external'" class="flex-1 min-h-0" />

    <!-- 列表视图 -->
    <div v-else-if="!isEditingOrAddingTeam" class="flex-1 min-h-0 flex flex-col gap-4">
      <div class="shrink-0 flex items-center justify-between gap-4">
        <p class="text-xs text-lx-muted leading-relaxed min-w-0">
          {{ t('settings.teams.subtitle') }}
        </p>
        <button
          type="button"
          @click="startAddTeam"
          class="flex shrink-0 items-center gap-1.5 px-3 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer shadow-sm transition"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
          </svg>
                    <span>{{ t('settings.teams.add') }}</span>
        </button>
      </div>

      <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-4 pr-1 pb-2 [scrollbar-gutter:stable]">
      <!-- 加载中 -->
      <LxSkeleton v-if="isTeamsLoading" variant="cards" :rows="3" :label="t('settings.teams.loading')" />

      <!-- 加载失败 -->
      <div v-else-if="teamsErrorMsg" class="py-6 text-center text-xs text-lx-danger space-y-2">
        <p>{{ teamsErrorMsg }}</p>
        <button
          type="button"
          @click="loadTeams"
                    class="px-3 py-1 text-xs border border-lx-danger/30 text-lx-danger hover:bg-lx-danger/10 rounded-lg cursor-pointer"
        >
          {{ t('common.retry') }}
        </button>
      </div>

      <!-- 空状态 -->
      <div
        v-else-if="teamsList.length === 0"
        class="py-12 text-center text-xs text-lx-faint border border-dashed rounded-2xl"
                :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border'"
      >
        {{ t('settings.teams.empty') }}
      </div>

      <!-- 团队卡片列表 -->
      <div v-else class="space-y-3">
        <LxListCard
          v-for="team in teamsList"
          :key="team.id"
        >
          <div class="flex items-start justify-between gap-3">
            <div class="space-y-1.5 min-w-0 flex-1">
              <div class="flex items-center gap-2 flex-wrap">
                <!-- 头像：URL 走 <img>，其余按 Emoji 文本渲染 -->
                <img
                  v-if="isImageAvatar(team.avatar)"
                  :src="team.avatar"
                  :alt="team.name"
                  class="w-5 h-5 rounded-full object-cover shrink-0"
                />
                <span
                  v-else-if="team.avatar"
                  class="w-5 h-5 rounded-full flex items-center justify-center text-xs leading-none shrink-0 select-none"
                  :class="isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-active/80'"
                >{{ team.avatar }}</span>
                <span class="text-sm font-semibold text-lx-primary">
                  {{ team.name }}
                </span>
                <!-- 管理者徽章 -->
                <span
                  class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border flex items-center gap-1"
                  :class="[
                    isDark
                      ? 'bg-lx-info/15 border-lx-info/30 text-lx-info'
                      : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent'
                  ]"
                >
                  <svg class="w-3 h-3 text-lx-info" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 12l2 2 4-4m5.618-4.016A11.955 11.955 0 0112 2.944a11.955 11.955 0 01-8.618 3.04A12.02 12.02 0 003 9c0 5.591 3.824 10.29 9 11.622 5.176-1.332 9-6.03 9-11.622 0-1.042-.133-2.052-.382-3.016z" />
                  </svg>
                  <span>{{ t('settings.teams.commanderPrefix', { name: team.commanderName || getAgentName(team.commanderAgentId) || t('settings.teams.unassigned') }) }}</span>
                </span>
                <!-- 成员总数徽章 -->
                <span
                  class="px-2 py-0.5 rounded-full text-lx-fs-xs font-medium border"
                  :class="[
                    isDark
                      ? 'bg-lx-accent/15 border-lx-accent/30 text-lx-accent'
                      : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent'
                  ]"
                >
                  {{ t('settings.teams.memberCount', { count: team.agents?.length || 0 }) }}
                </span>
              </div>

              <!-- 团队描述展示 -->
                            <p class="text-xs text-lx-muted line-clamp-2">
                {{ team.description || t('settings.teams.noDescription') }}
              </p>

              <!-- 团队成员标签列表 -->
              <div class="pt-1">
                <div class="text-lx-fs-sm font-medium text-lx-tertiary dark:text-lx-muted mb-1 flex items-center gap-1.5">
                  <span>{{ t('settings.teams.membersLabel') }}</span>
                </div>
                <div v-if="team.agents && team.agents.length > 0" class="flex flex-wrap gap-1.5">
                  <span
                    v-for="agent in team.agents"
                    :key="agent.id"
                    class="px-2 py-0.5 rounded-md text-lx-fs-xs border flex items-center gap-1"
                    :class="[
                      agent.id === team.commanderAgentId
                        ? (isDark ? 'bg-lx-info/20 border-lx-info/40 text-lx-info font-medium' : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent font-medium')
                        : (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-tertiary' : 'bg-lx-surface border-lx-border text-lx-secondary shadow-2xs')
                    ]"
                  >
                    <!-- 成员小头像：URL 走 <img>，其余按 Emoji 文本渲染 -->
                    <img
                      v-if="isImageAvatar(agent.avatar)"
                      :src="agent.avatar"
                      :alt="agent.name"
                      class="w-3.5 h-3.5 rounded-full object-cover shrink-0"
                    />
                    <span v-else-if="agent.avatar" class="leading-none shrink-0 select-none">{{ agent.avatar }}</span>
                    <span>{{ agent.name }}</span>
                                        <span v-if="agent.id === team.commanderAgentId" class="text-lx-fs-2xs px-1 py-0.2 rounded bg-lx-info/20 text-lx-info font-normal">
                      {{ t('settings.teams.commander') }}
                    </span>
                    <span v-if="agent.toolList?.length" class="text-lx-fs-2xs text-lx-muted">
                      {{ t('settings.teams.toolCount', { count: agent.toolList.length }) }}
                    </span>
                  </span>
                </div>
                <span v-else class="text-lx-fs-sm text-lx-muted italic">{{ t('settings.teams.noMemberDetail') }}</span>
              </div>
            </div>

            <!-- 操作按键：编辑 & 删除 -->
            <div class="flex items-center gap-1 shrink-0">
              <button
                type="button"
                @click="startEditTeam(team)"
                class="p-1.5 rounded-lg text-lx-faint hover:text-lx-info-hover hover:bg-lx-surface-hover transition cursor-pointer"
                :title="t('settings.teams.editAction')"
              >
                <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
                </svg>
              </button>
              <button
                type="button"
                @click="handleDeleteTeam(team)"
                class="p-1.5 rounded-lg text-lx-faint hover:text-lx-danger-hover hover:bg-lx-surface-hover transition cursor-pointer"
                :title="t('settings.teams.deleteAction')"
              >
                <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
                </svg>
              </button>
            </div>
          </div>
        </LxListCard>
      </div>
      <!-- 全局高级配置：规模上限与通用子代理委派模式，默认折叠置于页尾 -->
      <TeamsAdvancedSettings />
      </div>
    </div>

    <!-- 新增 / 编辑团队表单模式 -->
    <div v-else class="flex-1 min-h-0 flex flex-col gap-4">
      <div class="shrink-0 flex items-center justify-between border-b pb-3" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border'">
        <div>
          <h4 class="text-base font-bold tracking-tight text-lx-primary">
                        {{ editingTeamId ? t('settings.teams.editHeading', { name: teamForm.name || t('settings.teams.unnamedTeam') }) : t('settings.teams.addHeading') }}
          </h4>
          <p class="text-xs text-lx-muted dark:text-lx-primary mt-0.5">
            {{ t('settings.teams.formSubtitle') }}
          </p>
        </div>
        <button
          type="button"
          @click="cancelTeamForm"
          class="px-2.5 py-1 text-xs rounded-lg text-lx-muted hover:text-lx-secondary cursor-pointer"
        >
                    {{ t('common.backToList') }}
        </button>
      </div>

      <!-- 表单错误信息提示 -->
      <div v-if="teamFormError" class="shrink-0 p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ teamFormError }}
      </div>

      <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-3.5 pr-1 pb-2 text-xs [scrollbar-gutter:stable]">
        <!-- 团队名称 -->
        <div>
          <label class="block text-lx-secondary dark:text-lx-tertiary font-medium mb-1">
                        {{ t('settings.teams.nameLabel') }} <span class="text-lx-danger">*</span>
          </label>
          <LxInput
            v-model="teamForm.name"
            :placeholder="t('settings.teams.namePlaceholder')"
            class="w-full"
          />
        </div>

        <!-- 团队描述 (编辑团队描述) -->
        <div>
          <label class="block text-lx-secondary dark:text-lx-tertiary font-medium mb-1">
                        {{ t('settings.teams.descriptionLabel') }}
          </label>
          <LxInput
            v-model="teamForm.description"
            multiline
            rows="2"
            :placeholder="t('settings.teams.descriptionPlaceholder')"
            class="w-full resize-none"
          ></LxInput>
        </div>

        <!-- 团队头像 -->
        <div>
          <label class="block text-lx-secondary dark:text-lx-tertiary font-medium mb-1">
            {{ t('settings.teams.avatarLabel') }}
          </label>
          <LxInput
            v-model="teamForm.avatar"
            :placeholder="t('settings.teams.avatarPlaceholder')"
            class="w-full"
          />
        </div>

        <!-- 团队成员选择：列表高度可拖拽（右下角手柄），拖过的值会被记住 -->
        <div class="relative">
          <div class="flex items-center justify-between mb-1.5">
            <label class="block text-lx-secondary dark:text-lx-tertiary font-medium">
                            {{ t('settings.teams.membersSelectLabel') }} <span class="text-lx-danger">*</span>
              <span class="text-lx-muted font-normal ml-1">
                {{ t('settings.teams.membersSelectCount', { selected: teamForm.agentIds.length, max: maxMemberSize }) }}
              </span>
            </label>
          </div>

          <!-- 成员搜索：只筛候选列表，已勾选但被筛掉的成员仍然保留在 teamForm.agentIds 里 -->
          <div class="mb-1.5">
            <LxInput
              v-model="memberKeyword"
              type="search"
              size="sm"
              autocomplete="off"
              spellcheck="false"
              data-testid="team-member-search"
              class="w-full"
              :placeholder="t('settings.teams.memberSearchPlaceholder')"
              :label="t('settings.teams.memberSearchPlaceholder')"
            />
          </div>

          <div
            class="rounded-xl border divide-y overflow-y-auto"
            :class="[
              isDark ? 'border-lx-border-subtle divide-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border divide-lx-border-faint bg-lx-canvas'
            ]"
            :style="{ height: `${memberBoxHeight}px` }"
          >
            <div v-if="agentsList.length === 0" class="p-4 text-center text-xs text-lx-muted">
              {{ t('settings.teams.noAgents') }}
            </div>
            <div v-else-if="filteredAgents.length === 0" class="p-4 text-center text-xs text-lx-muted">
              {{ t('settings.teams.memberSearchEmpty', { keyword: memberKeyword.trim() }) }}
            </div>
            <div
              v-for="agent in filteredAgents"
              :key="agent.id"
              @click="toggleTeamMember(agent.id)"
              :class="[
                'p-2.5 flex items-center justify-between cursor-pointer transition-colors text-xs',
                teamForm.agentIds.includes(agent.id)
                  ? (isDark ? 'bg-lx-info/15' : 'bg-lx-canvas')
                  : (isDark ? 'hover:bg-lx-surface-hover' : 'hover:bg-lx-surface-sunken')
              ]"
            >
              <div class="flex items-center gap-2.5 min-w-0 flex-1 mr-2">
                <input
                  type="checkbox"
                  :checked="teamForm.agentIds.includes(agent.id)"
                  class="rounded text-lx-accent focus:ring-lx-accent h-4 w-4 pointer-events-none"
                />
                <div class="truncate">
                <div class="flex items-center gap-1.5">
                  <!-- 成员小头像：URL 走 <img>，其余按 Emoji 文本渲染 -->
                  <img
                    v-if="isImageAvatar(agent.avatar)"
                    :src="agent.avatar"
                    :alt="agent.name"
                    class="w-3.5 h-3.5 rounded-full object-cover shrink-0"
                  />
                  <span
                    v-else-if="agent.avatar"
                    class="text-lx-fs-xs leading-none shrink-0 select-none"
                  >{{ agent.avatar }}</span>
                  <span class="font-medium text-lx-primary-soft dark:text-lx-secondary truncate">
                    {{ agent.name }}
                  </span>
                    <span
                      v-if="agent.toolList && agent.toolList.length > 0"
                      class="px-1.5 py-0.2 text-lx-fs-2xs rounded bg-lx-accent/15 text-lx-accent dark:text-lx-accent border border-lx-accent/20"
                    >
                                            {{ t('settings.teams.agentToolCount', { count: agent.toolList.length }) }}
                    </span>
                  </div>
                  <div class="text-lx-fs-sm text-lx-muted truncate">
                    {{ agent.description || t('settings.agents.noDescription') }}
                  </div>
                </div>
              </div>

              <div class="flex items-center gap-1.5 shrink-0">
                <span
                  v-if="teamForm.commanderAgentId === agent.id"
                  class="px-2 py-0.5 text-lx-fs-xs rounded-full bg-lx-info/20 text-lx-info border border-lx-info/30 font-medium"
                >
                                    {{ t('settings.teams.commander') }}
                </span>
                <button
                  v-else-if="teamForm.agentIds.includes(agent.id)"
                  type="button"
                  @click.stop="teamForm.commanderAgentId = agent.id"
                  class="px-1.5 py-0.5 text-lx-fs-xs rounded text-lx-muted hover:text-lx-info-hover hover:bg-lx-info/10 cursor-pointer transition"
                >
                                    {{ t('settings.teams.setAsCommander') }}
                </button>
              </div>
            </div>
          </div>

          <!-- 拖拽手柄：贴在选择框右下角，只改高度，不参与列表滚动 -->
          <span
            role="separator"
            aria-orientation="horizontal"
            :aria-label="t('settings.teams.membersResizeHint')"
            :title="t('settings.teams.membersResizeHint')"
            class="absolute bottom-0 right-0 z-10 flex h-4 w-4 cursor-ns-resize touch-none items-end justify-end p-0.5 text-lx-faint transition-colors hover:text-lx-tertiary"
            :class="memberBoxResizing ? 'text-lx-tertiary' : ''"
            @pointerdown="startMemberBoxResize"
          >
            <svg class="h-2.5 w-2.5" viewBox="0 0 10 10" fill="none" stroke="currentColor" stroke-width="1.2" aria-hidden="true">
              <path stroke-linecap="round" d="M9 3L3 9M9 6.5L6.5 9" />
            </svg>
          </span>
        </div>

        <!-- 团队管理者选择 -->
        <div>
          <label class="block text-lx-secondary dark:text-lx-tertiary font-medium mb-1">
                        {{ t('settings.teams.commanderLabel') }} <span class="text-lx-danger">*</span>
            <span class="text-lx-muted font-normal ml-1">
              {{ t('settings.teams.commanderHint') }}
            </span>
          </label>

          <div v-if="selectedTeamAgents.length === 0" class="text-xs text-lx-warning dark:text-lx-warning p-2.5 rounded-xl border border-lx-warning/30 bg-lx-warning/5">
                        {{ t('settings.teams.selectMembersFirst') }}
          </div>

          <SettingsSelect
            v-else
            id="team-commander-select"
            data-testid="team-commander-select"
            :label="t('settings.teams.commanderLabel')"
            :placeholder="t('chat.team.managerPlaceholder')"
            :model-value="String(teamForm.commanderAgentId ?? '')"
            :options="commanderOptions"
            @update:model-value="selectCommander"
          />
        </div>
      </div>

      <!-- 底部操作按钮 -->
      <div class="shrink-0 flex items-center justify-end gap-2.5 pt-3 border-t" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border'">
        <button
          type="button"
          @click="cancelTeamForm"
          :class="[
            'px-4 py-1.5 rounded-xl border text-xs font-medium transition cursor-pointer',
            isDark
              ? 'border-lx-border-subtle hover:bg-lx-surface-hover text-lx-tertiary'
              : 'border-lx-border hover:bg-lx-canvas-subtle text-lx-secondary'
          ]"
        >
                      {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          :disabled="isSubmittingTeam"
          @click="handleSaveTeam"
          class="px-4 py-1.5 rounded-xl text-xs font-medium text-lx-on-accent transition shadow-sm"
          :class="[
            isSubmittingTeam
              ? 'bg-lx-accent opacity-50 cursor-not-allowed'
              : 'bg-lx-accent hover:bg-lx-accent-hover cursor-pointer shadow-lx-glow-accent'
          ]"
        >
          {{ isSubmittingTeam ? t('common.saving') : t('common.save') }}
        </button>
      </div>
    </div>
  </div>
</template>
