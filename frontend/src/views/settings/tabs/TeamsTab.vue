<script setup lang="ts">
import {computed, nextTick, ref, watch} from 'vue';
import LxListCard from '../../../components/common/LxListCard.vue';
import LxCardIdentity from '../../../components/common/LxCardIdentity.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import {useTeamsTab} from './useTeamsTab';
import TeamsAdvancedSettings from './TeamsAdvancedSettings.vue';
import ExternalConnectionsTab from './ExternalConnectionsTab.vue';
import {useTheme} from '../../../composables/useTheme';
import {useI18n} from '../../../i18n';
import {isImageAvatar} from '../../../utils/avatar';
import {agentAvatarLetter} from '../../../utils/agentAvatar';
import LxInput from '../../../components/common/LxInput.vue';
import {toast} from '../../../composables/useToast';

type TeamSection = 'teams' | 'external';
type MemberSubTab = 'selected' | 'add';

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
  isSubmittingTeam,
  agentsList,
  maxMemberSize,
  getAgentName,
  loadTeams,
  startAddTeam,
  startEditTeam,
  cancelTeamForm,
  toggleTeamMember,
  isTeamMember,
  setTeamMemberResponsibility,
  selectedTeamAgents,
  handleSaveTeam,
  handleDeleteTeam,
} = useTeamsTab(() => emit('modelUpdated'));

/** 二级 Tab：本地团队列表 / 外部 ACP 连接。 */
const activeTeamSection = ref<TeamSection>(props.section ?? 'teams');
watch(() => props.section, (next) => {
  if (next) activeTeamSection.value = next;
});

/** 团队编辑内成员区二级 Tab：已选成员 / 添加成员。 */
const memberSubTab = ref<MemberSubTab>('selected');
const memberKeyword = ref('');
const memberSearchRef = ref<InstanceType<typeof LxInput> | null>(null);
const avatarLoadFailed = ref(false);

watch(() => teamForm.value.avatar, () => {
  avatarLoadFailed.value = false;
});

watch(isEditingOrAddingTeam, (open) => {
  if (!open) return;
  memberSubTab.value = 'selected';
  memberKeyword.value = '';
  avatarLoadFailed.value = false;
});

const switchMemberSubTab = (tab: MemberSubTab) => {
  if (memberSubTab.value === tab) return;
  memberSubTab.value = tab;
  if (tab === 'add') {
    void nextTick(() => memberSearchRef.value?.focus());
  }
};

/** 行内输入框回传的模型值：空值统一当成空串（= 未填责任）。 */
const updateResponsibility = (agentId: number | string, value: string | number | null | undefined) => {
  setTeamMemberResponsibility(agentId, String(value ?? ''));
};

/** 已选成员：管理者固定置顶，其余按原序展示。 */
const orderedSelectedAgents = computed(() => {
  const cmdId = teamForm.value.commanderAgentId;
  return [...selectedTeamAgents.value].sort((a, b) => {
    if (String(a.agent.id) === String(cmdId)) return -1;
    if (String(b.agent.id) === String(cmdId)) return 1;
    return 0;
  });
});

/** 候选智能体：按搜索词过滤，未加入的排在上方以便直接点选。 */
const candidateAgents = computed(() => {
  const keyword = memberKeyword.value.trim().toLowerCase();
  const base = keyword
    ? agentsList.value.filter(agent =>
      agent.name?.toLowerCase().includes(keyword)
      || agent.description?.toLowerCase().includes(keyword))
    : agentsList.value;
  const selected = teamForm.value.teamAgents.map(member => String(member.agentId));
  return [...base].sort((a, b) => {
    const aj = selected.includes(String(a.id)) ? 1 : 0;
    const bj = selected.includes(String(b.id)) ? 1 : 0;
    return aj - bj;
  });
});

const isMemberLimitReached = computed(() => teamForm.value.teamAgents.length >= maxMemberSize.value);

const handleAddMember = (agentId: number | string) => {
  if (isTeamMember(agentId)) return;
  if (isMemberLimitReached.value) {
    toast(t('settings.teams.errTooManyMembers', { max: maxMemberSize.value }), 'danger');
    return;
  }
  toggleTeamMember(agentId);
};

const teamAvatarInitial = computed(() => {
  const name = teamForm.value.name.trim();
  return name ? name.slice(0, 1) : '团';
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
            <LxCardIdentity
              :avatar="team.avatar"
              :name="team.name"
              :description="team.description || t('settings.teams.noDescription')"
            >
              <template #badges>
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
                  {{ t('settings.teams.memberCount', { count: team.teamAgents?.length || 0 }) }}
                </span>
              </template>

              <!-- 团队规则展示：全员提示词注入列，非空才展示 -->
              <p v-if="team.rules" class="text-xs text-lx-tertiary line-clamp-2">
                {{ t('settings.teams.rulesSummary', { rules: team.rules }) }}
              </p>

              <!-- 团队成员标签列表 -->
              <div class="pt-1">
                <div class="text-lx-fs-sm font-medium text-lx-tertiary dark:text-lx-muted mb-1 flex items-center gap-1.5">
                  <span>{{ t('settings.teams.membersLabel') }}</span>
                </div>
                <div v-if="team.teamAgents && team.teamAgents.length > 0" class="flex flex-wrap gap-1.5">
                  <span
                    v-for="member in team.teamAgents"
                    :key="member.agentId"
                    class="px-2 py-0.5 rounded-md text-lx-fs-xs border flex items-center gap-1"
                    :class="[
                      String(member.agent.id) === String(team.commanderAgentId)
                        ? (isDark ? 'bg-lx-info/20 border-lx-info/40 text-lx-info font-medium' : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent font-medium')
                        : (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-tertiary' : 'bg-lx-surface border-lx-border text-lx-secondary shadow-2xs')
                    ]"
                  >
                    <!-- 成员小头像：URL 走 <img>，其余按 Emoji 文本渲染 -->
                    <img
                      v-if="isImageAvatar(member.agent.avatar)"
                      :src="member.agent.avatar"
                      :alt="member.agent.name"
                      class="w-3.5 h-3.5 rounded-full object-cover shrink-0"
                    />
                    <span v-else-if="member.agent.avatar" class="leading-none shrink-0 select-none">{{ member.agent.avatar }}</span>
                    <span>{{ member.agent.name }}</span>
                    <!-- 责任分工：团队内分工，未填不占位 -->
                    <span v-if="member.responsibility" class="text-lx-fs-2xs text-lx-muted">{{ member.responsibility }}</span>
                    <span v-if="String(member.agent.id) === String(team.commanderAgentId)" class="text-lx-fs-2xs px-1 py-0.2 rounded bg-lx-info/20 text-lx-info font-normal">
                      {{ t('settings.teams.commander') }}
                    </span>
                    <span v-if="member.agent.toolList?.length" class="text-lx-fs-2xs text-lx-muted">
                      {{ t('settings.teams.toolCount', { count: member.agent.toolList.length }) }}
                    </span>
                  </span>
                </div>
                <span v-else class="text-lx-fs-sm text-lx-muted italic">{{ t('settings.teams.noMemberDetail') }}</span>
              </div>
            </LxCardIdentity>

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
    <div v-else class="flex-1 min-h-0 flex flex-col">
      <!-- 顶部返回与标题行 -->
      <div class="shrink-0 flex items-center gap-2.5 pb-4 mb-5 border-b border-lx-border-faint">
        <button
          type="button"
          @click="cancelTeamForm"
          :title="t('common.backToList')"
          :aria-label="t('common.backToList')"
          class="w-7 h-7 rounded-md border border-lx-border-subtle bg-lx-surface text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover flex items-center justify-center shrink-0 transition-colors cursor-pointer"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M15 19l-7-7 7-7" />
          </svg>
        </button>
        <h4 class="text-[17px] font-semibold tracking-tight text-lx-primary truncate">
          {{ editingTeamId ? (teamForm.name || t('settings.teams.unnamedTeam')) : t('settings.teams.addHeading') }}
        </h4>
      </div>


      <!-- 基本信息区：104px 标签列 + 统一右边界控件列 -->
      <section class="shrink-0 space-y-4 pb-6 mb-5 border-b border-lx-border-faint">
        <div class="grid grid-cols-1 sm:grid-cols-[104px_minmax(0,1fr)] items-start sm:items-center gap-1.5 sm:gap-4">
          <label class="text-xs font-medium text-lx-secondary">
            {{ t('settings.teams.nameLabel') }} <span class="text-lx-danger">*</span>
          </label>
          <LxInput
            v-model="teamForm.name"
            :placeholder="t('settings.teams.namePlaceholder')"
            class="w-full h-9 !rounded-lg !border !border-lx-border-subtle focus:!border-lx-border-strong !outline-none !ring-0"
          />
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-[104px_minmax(0,1fr)] items-start gap-1.5 sm:gap-4">
          <label class="text-xs font-medium text-lx-secondary sm:pt-2">
            {{ t('settings.teams.descriptionLabel') }}
          </label>
          <LxInput
            v-model="teamForm.description"
            multiline
            rows="2"
            :placeholder="t('settings.teams.descriptionPlaceholder')"
            class="w-full resize-none leading-relaxed !rounded-lg !border !border-lx-border-subtle focus:!border-lx-border-strong !outline-none !ring-0"
          />
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-[104px_minmax(0,1fr)] items-start gap-1.5 sm:gap-4">
          <label class="text-xs font-medium text-lx-secondary sm:pt-2">
            {{ t('settings.teams.rulesLabel') }}
          </label>
          <LxInput
            v-model="teamForm.rules"
            multiline
            rows="3"
            :placeholder="t('settings.teams.rulesPlaceholder')"
            class="w-full resize-none leading-relaxed !rounded-lg !border !border-lx-border-subtle focus:!border-lx-border-strong !outline-none !ring-0"
          />
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-[104px_minmax(0,1fr)] items-start sm:items-center gap-1.5 sm:gap-4">
          <!-- 头像留在标签列（输入框左侧隔离带），右列整宽让给 URL 输入框，与上方两行输入框左右边界对齐 -->
          <div class="flex items-center gap-2 sm:justify-between w-full min-w-0">
            <label class="text-xs font-medium text-lx-secondary">
              {{ t('settings.teams.avatarLabel') }}
            </label>
            <div
              class="w-9 h-9 rounded-full border border-lx-border-subtle bg-lx-surface-sunken shrink-0 overflow-hidden flex items-center justify-center text-xs font-semibold text-lx-secondary select-none"
            >
              <img
                v-if="isImageAvatar(teamForm.avatar) && !avatarLoadFailed"
                :src="teamForm.avatar"
                :alt="teamForm.name || t('settings.teams.unnamedTeam')"
                class="w-full h-full object-cover"
                @error="avatarLoadFailed = true"
              />
              <span v-else-if="teamForm.avatar.trim() && !isImageAvatar(teamForm.avatar)" class="leading-none">
                {{ teamForm.avatar.trim().slice(0, 2) }}
              </span>
              <span v-else>{{ teamAvatarInitial }}</span>
            </div>
          </div>
          <div class="relative w-full min-w-0">
            <LxInput
              v-model="teamForm.avatar"
              :placeholder="t('settings.teams.avatarPlaceholder')"
              class="w-full h-9 !rounded-lg !border !border-lx-border-subtle focus:!border-lx-border-strong !outline-none !ring-0"
              :class="teamForm.avatar.trim() ? '!pr-12' : ''"
            />
            <button
              v-if="teamForm.avatar.trim()"
              type="button"
              @click="teamForm.avatar = ''"
              class="absolute right-1.5 top-1/2 -translate-y-1/2 h-7 px-2 rounded-md text-xs text-lx-muted hover:text-lx-primary transition-colors cursor-pointer"
            >
              清空
            </button>
          </div>
        </div>
      </section>

      <!-- 团队成员区：二级 Tab（已选成员 / 添加成员）+ 同容器固定高度表格 -->
      <section class="flex-1 min-h-0 flex flex-col">
        <div class="shrink-0 flex items-center justify-between gap-4 border-b border-lx-border-faint mb-3">
          <div class="flex items-center gap-6" role="tablist">
            <button
              type="button"
              role="tab"
              :aria-selected="memberSubTab === 'selected'"
              @click="switchMemberSubTab('selected')"
              class="relative h-9 text-[13px] inline-flex items-center transition-colors cursor-pointer bg-transparent border-0 p-0"
              :class="memberSubTab === 'selected' ? 'text-lx-primary font-semibold' : 'text-lx-muted hover:text-lx-primary'"
            >
              <span>已选成员</span>
              <span
                v-if="memberSubTab === 'selected'"
                class="absolute left-0 right-0 -bottom-px h-[2px] rounded-sm bg-lx-accent"
              />
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="memberSubTab === 'add'"
              @click="switchMemberSubTab('add')"
              class="relative h-9 text-[13px] inline-flex items-center transition-colors cursor-pointer bg-transparent border-0 p-0"
              :class="memberSubTab === 'add' ? 'text-lx-primary font-semibold' : 'text-lx-muted hover:text-lx-primary'"
            >
              <span>添加成员</span>
              <span
                v-if="memberSubTab === 'add'"
                class="absolute left-0 right-0 -bottom-px h-[2px] rounded-sm bg-lx-accent"
              />
            </button>
          </div>

          <!-- 仅在「添加成员」下展示轻量搜索框 -->
          <div v-if="memberSubTab === 'add'" class="pb-1.5 w-52 sm:w-60">
            <LxInput
              ref="memberSearchRef"
              v-model="memberKeyword"
              type="search"
              size="sm"
              autocomplete="off"
              spellcheck="false"
              data-testid="team-member-search"
              class="w-full h-7 !rounded-md !border !border-lx-border-subtle focus:!border-lx-border-strong !outline-none !ring-0"
              :placeholder="t('settings.teams.memberSearchPlaceholder')"
              :label="t('settings.teams.memberSearchPlaceholder')"
            />
          </div>
        </div>

        <!-- 固定视口表格卡片 -->
        <div class="flex-1 min-h-0 flex flex-col rounded-lg border border-lx-border-subtle bg-lx-surface overflow-hidden">
          <!-- 已选成员视图 -->
          <template v-if="memberSubTab === 'selected'">
            <div
              class="shrink-0 grid grid-cols-[minmax(0,1fr)_minmax(0,160px)_104px_56px] items-center gap-3 px-4 h-9 border-b border-lx-border-faint bg-lx-surface-sunken/60 text-[11px] font-medium text-lx-muted select-none"
            >
              <span>成员</span>
              <span>责任</span>
              <span>角色</span>
              <span class="text-right">操作</span>
            </div>

            <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain divide-y divide-lx-border-faint [scrollbar-gutter:stable]">
              <div v-if="orderedSelectedAgents.length === 0" class="py-12 text-center space-y-1.5">
                <p class="text-xs font-medium text-lx-secondary">尚未配置成员</p>
                <button
                  type="button"
                  @click="switchMemberSubTab('add')"
                  class="text-xs text-lx-muted hover:text-lx-primary underline underline-offset-4 cursor-pointer bg-transparent border-0 p-0"
                >
                  前往「添加成员」选择智能体
                </button>
              </div>

              <div
                v-for="row in orderedSelectedAgents"
                :key="row.agent.id"
                class="grid grid-cols-[minmax(0,1fr)_minmax(0,160px)_104px_56px] items-center gap-3 px-4 py-2.5 hover:bg-lx-surface-hover/70 transition-colors"
              >
                <div class="flex items-center gap-3 min-w-0">
                  <div
                    class="w-7 h-7 rounded-full shrink-0 overflow-hidden flex items-center justify-center text-[11px] font-medium select-none"
                    :class="teamForm.commanderAgentId === row.agent.id
                      ? 'bg-lx-accent text-lx-on-accent'
                      : 'bg-lx-surface-sunken text-lx-secondary border border-lx-border-faint'"
                  >
                    <img
                      v-if="isImageAvatar(row.agent.avatar)"
                      :src="row.agent.avatar"
                      :alt="row.agent.name"
                      class="w-full h-full object-cover"
                    />
                    <span v-else-if="row.agent.avatar" class="leading-none">{{ row.agent.avatar }}</span>
                    <span v-else>{{ agentAvatarLetter(row.agent.name) }}</span>
                  </div>
                  <div class="min-w-0 flex-1">
                    <div class="text-[13px] font-medium text-lx-primary truncate">{{ row.agent.name }}</div>
                    <div class="text-[11px] text-lx-muted truncate mt-0.5">
                      {{ row.agent.description || t('settings.agents.noDescription') }}
                    </div>
                  </div>
                </div>

                <!-- 责任分工：团队内分工，可空；只存不注入提示词 -->
                <LxInput
                  :model-value="row.responsibility"
                  size="sm"
                  class="w-full h-7 !rounded-md !border !border-lx-border-subtle focus:!border-lx-border-strong !outline-none !ring-0"
                  :placeholder="t('settings.teams.responsibilityPlaceholder')"
                  :label="t('settings.teams.responsibilityLabel')"
                  maxlength="100"
                  @update:model-value="updateResponsibility(row.agent.id, $event)"
                />

                <div class="flex items-center">
                  <span
                    v-if="teamForm.commanderAgentId === row.agent.id"
                    class="inline-flex items-center gap-1.5 text-xs font-medium text-lx-primary"
                  >
                    <span class="w-1.5 h-1.5 rounded-full bg-lx-accent shrink-0" />
                    {{ t('settings.teams.commander') }}
                  </span>
                  <button
                    v-else
                    type="button"
                    @click="teamForm.commanderAgentId = row.agent.id"
                    class="text-xs text-lx-muted hover:text-lx-primary transition-colors cursor-pointer bg-transparent border-0 p-0 text-left"
                  >
                    {{ t('settings.teams.setAsCommander') }}
                  </button>
                </div>

                <div class="text-right">
                  <button
                    type="button"
                    @click="toggleTeamMember(row.agent.id)"
                    class="text-xs text-lx-faint hover:text-lx-danger transition-colors cursor-pointer bg-transparent border-0 p-0"
                  >
                    移除
                  </button>
                </div>
              </div>
            </div>
          </template>

          <!-- 添加成员视图 -->
          <template v-else>
            <div
              class="shrink-0 grid grid-cols-[minmax(0,1fr)_72px_72px] items-center gap-3 px-4 h-9 border-b border-lx-border-faint bg-lx-surface-sunken/60 text-[11px] font-medium text-lx-muted select-none"
            >
              <span>智能体</span>
              <span>工具数</span>
              <span class="text-right">操作</span>
            </div>

            <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain divide-y divide-lx-border-faint [scrollbar-gutter:stable]">
              <div v-if="agentsList.length === 0" class="py-12 text-center text-xs text-lx-muted">
                {{ t('settings.teams.noAgents') }}
              </div>
              <div v-else-if="candidateAgents.length === 0" class="py-12 text-center text-xs text-lx-muted">
                {{ t('settings.teams.memberSearchEmpty', { keyword: memberKeyword.trim() }) }}
              </div>

              <div
                v-for="agent in candidateAgents"
                :key="agent.id"
                class="grid grid-cols-[minmax(0,1fr)_72px_72px] items-center gap-3 px-4 py-2.5 hover:bg-lx-surface-hover/70 transition-colors"
                :class="isTeamMember(agent.id) ? 'opacity-60' : ''"
              >
                <div class="flex items-center gap-3 min-w-0">
                  <div class="w-7 h-7 rounded-full bg-lx-surface-sunken border border-lx-border-faint shrink-0 overflow-hidden flex items-center justify-center text-[11px] font-medium text-lx-secondary select-none">
                    <img
                      v-if="isImageAvatar(agent.avatar)"
                      :src="agent.avatar"
                      :alt="agent.name"
                      class="w-full h-full object-cover"
                    />
                    <span v-else-if="agent.avatar" class="leading-none">{{ agent.avatar }}</span>
                    <span v-else>{{ agentAvatarLetter(agent.name) }}</span>
                  </div>
                  <div class="min-w-0 flex-1">
                    <div class="text-[13px] font-medium text-lx-primary truncate">{{ agent.name }}</div>
                    <div class="text-[11px] text-lx-muted truncate mt-0.5">
                      {{ agent.description || t('settings.agents.noDescription') }}
                    </div>
                  </div>
                </div>

                <div class="text-xs tabular-nums text-lx-muted">
                  {{ agent.toolList?.length ?? 0 }}
                </div>

                <div class="text-right">
                  <button
                    v-if="isTeamMember(agent.id)"
                    type="button"
                    @click="toggleTeamMember(agent.id)"
                    class="text-xs text-lx-faint hover:text-lx-danger transition-colors cursor-pointer bg-transparent border-0 p-0"
                  >
                    已加入
                  </button>
                  <button
                    v-else
                    type="button"
                    :disabled="isMemberLimitReached"
                    @click="handleAddMember(agent.id)"
                    class="text-xs font-medium transition-colors bg-transparent border-0 p-0"
                    :class="isMemberLimitReached ? 'text-lx-faint opacity-50 cursor-not-allowed' : 'text-lx-secondary hover:text-lx-primary cursor-pointer'"
                  >
                    添加
                  </button>
                </div>
              </div>
            </div>
          </template>
        </div>
      </section>

      <!-- 底部操作按钮 -->
      <div class="shrink-0 flex items-center justify-end gap-2 pt-4 mt-5 border-t border-lx-border-faint">
        <button
          type="button"
          @click="cancelTeamForm"
          class="h-8 px-4 rounded-lg border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary hover:text-lx-primary text-xs font-medium transition-colors cursor-pointer"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          :disabled="isSubmittingTeam"
          @click="handleSaveTeam"
          class="h-8 px-5 rounded-lg text-xs font-medium text-lx-on-accent transition"
          :class="[
            isSubmittingTeam
              ? 'bg-lx-accent opacity-50 cursor-not-allowed'
              : 'bg-lx-accent hover:bg-lx-accent-hover cursor-pointer'
          ]"
        >
          {{ isSubmittingTeam ? t('common.saving') : t('common.save') }}
        </button>
      </div>
    </div>
  </div>
</template>
