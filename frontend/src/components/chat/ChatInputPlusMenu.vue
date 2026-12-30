<script setup lang="ts">
/**
 * 输入区「+」分组菜单：左侧一级分组，右侧对应二级浮层。
 *
 * <p>二级浮层挂在**各自分组行的 wrapper** 上（wrapper `relative` + 浮层 `left-full top-0`），
 * 因此浮层天然与所属行顶端对齐。历史原型用绝对定位 + JS 量 offsetTop，行高或顺序一变就错层，
 * 这里不需要任何测量代码。</p>
 *
 * <p>本组件只做展示与交互，数据一律由宿主注入、动作一律 emit 回宿主：
 * 团队 / 技能 / MCP 的加载与写入都在宿主，菜单不自己发请求，避免两处状态各自为政。</p>
 *
 * <p>一级条目分两类：带 `run` 的是**直动作**条目（点下立刻 emit，无浮层、无展开箭头），
 * 其余展开自己的二级浮层。只包一个按钮的浮层等于给同一个动作多加一次点击。</p>
 */
import {computed, ref, watch} from 'vue';
import {Tick02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {McpConnectionStateVO, McpVO, SkillVO, TeamVO} from '../../types/chat';
import type {AcpPeerView} from '../../services/acpPeers';
import type {RegisteredPluginInfo} from '../../plugins/types';
import {isImageAvatar} from '../../utils/avatar';
import {BROWSER_CONTROL_SKILL_NAME} from '../../utils/chatCommand';
import {MUTED} from '../../utils/promptBarStyles';
import {t} from '../../i18n';
import LxSkeleton from '../common/LxSkeleton.vue';
import LxInput from '../common/LxInput.vue';

/** 带二级浮层的分组：只有这些 key 会进入 `activeGroup`。 */
type PlusPanelGroup = 'teams' | 'skills' | 'mcp' | 'plugins' | 'connections';

/**
 * 一级条目。`run` 存在即直动作条目：点下立刻执行，不展开二级浮层、也不画展开箭头。
 *
 * <p>新增「点一下就该发生」的入口时挂 `run`，不要再为它单造一层只有一个按钮的浮层。</p>
 */
interface PlusGroupEntry {
  key: string;
  labelKey: string;
  /** 直动作：点下立即执行。 */
  run?: () => void;
  /** 直动作条目的说明文案键：浮层没了，提示改挂 title，而不是随浮层一起丢掉。 */
  hintKey?: string;
}

const PANEL_GROUPS: readonly string[] = ['teams', 'skills', 'mcp', 'plugins', 'connections'];

/** 单一判据：谁能展开二级浮层（也是 `activeGroup` 的类型守卫）。 */
const isPanelGroup = (key: string): key is PlusPanelGroup => PANEL_GROUPS.includes(key);

const props = defineProps<{
  isDark?: boolean;
  teams: TeamVO[];
  selectedTeamId?: string | number | null;
  /**
   * 执行绑定（团队 / 单 Agent）已锁定：当前会话正在执行或提交在途。
   *
   * <p>判据在宿主，与后端闸门同口径（`CREATED`/`RUNNING`/`SUSPENDED` 全拦）；
   * 菜单只负责禁用并说明原因 —— 注定被拒的请求不必真发出去。</p>
   */
  bindingLocked?: boolean;
  /** 绑定锁定时的说明文案（缺省退回运行中锁定文案）。 */
  bindingLockedReason?: string;
  /** 本地正式会话禁止原地切换为外部 ACP 指挥者团队。 */
  externalTeamBlocked?: boolean;
  skills: SkillVO[];
  skillsLoading: boolean;
  skillsError: string;
  mcpServers: McpVO[];
  mcpStates: McpConnectionStateVO[];
  mcpLoading: boolean;
  mcpError: string;
  /** 按 `String(server.id)` 标记该行动作进行中；进行中禁用按钮，避免连点发出两次请求。 */
  mcpBusy?: Record<string, boolean>;
  /** 已注册插件（宿主注入）：前端本地状态，不需要按需加载。 */
  plugins: RegisteredPluginInfo[];
  /** 按插件 id 标记启停进行中，激活是异步的，进行中禁用按钮挡连点。 */
  pluginBusy?: Record<string, boolean>;
  /** 已登记的外部 ACP Agent 连接列表。 */
  acpPeers?: AcpPeerView[];
  acpPeersLoading?: boolean;
  acpPeersError?: string;
  acpPeerBusy?: Record<string, boolean>;
  /** 打开时要直接展开的分组（`/team` 之类命令直达协作面板，不必再点一次）。 */
  initialGroup?: string | null;
  /** 当前会话是否绑定了外部 ACP 智能体（不支持本地 MCP 与内置浏览器技能）。 */
  externalAgent?: boolean;
}>();

const isExternalCommanderTeam = (team: TeamVO): boolean => {
  const commander = (team.teamAgents ?? []).find(member => String(member.agentId) === String(team.commanderAgentId))?.agent;
  return commander?.kind === 'EXTERNAL';
};

const isTeamOptionDisabled = (team: TeamVO): boolean =>
  Boolean(props.bindingLocked) || (Boolean(props.externalTeamBlocked) && isExternalCommanderTeam(team));

const teamOptionTitle = (team: TeamVO): string | undefined => {
  if (props.bindingLocked) return props.bindingLockedReason || t('chat.input.bindingLocked');
  if (props.externalTeamBlocked && isExternalCommanderTeam(team)) return t('chat.input.externalBindingLocked');
  return undefined;
};

const emit = defineEmits<{
  (e: 'uploadFile'): void;
  (e: 'selectTeam', teamId: string | number | null): void;
  (e: 'selectSkill', skill: SkillVO): void;
  (e: 'openMcpSettings'): void;
  /** 行内启停 / 重连同样只报告意图：请求与状态写入都在宿主，菜单不自己发请求。 */
  (e: 'toggleMcp', server: McpVO): void;
  (e: 'reconnectMcp', server: McpVO): void;
  /** 插件启停同样只报告意图：启停记录与副作用回收都在 pluginHost。 */
  (e: 'togglePlugin', plugin: RegisteredPluginInfo): void;
  (e: 'openPluginsSettings'): void;
  (e: 'probeAcpPeer', peer: AcpPeerView): void;
  (e: 'openConnectionsSettings'): void;
  /** 某个分组被展开：数据加载在宿主，菜单只报告意图（否则点开的永远是一张空面板）。 */
  (e: 'openGroup', group: PlusPanelGroup): void;
}>();

const GROUPS: PlusGroupEntry[] = [
  {key: 'files', labelKey: 'chat.input.plusFiles', run: () => emit('uploadFile'), hintKey: 'chat.input.plusPasteHint'},
  {key: 'teams', labelKey: 'chat.input.plusTeams'},
  {key: 'skills', labelKey: 'chat.input.plusSkills'},
  {key: 'mcp', labelKey: 'chat.input.plusMcp'},
  {key: 'plugins', labelKey: 'chat.input.plusPlugins'},
  {key: 'connections', labelKey: 'chat.input.plusConnections'},
];

/** 菜单行：二级浮层内所有可点项共用一套排版，避免各分支各写一份。 */
const ROW = 'flex items-center gap-2.5 w-full px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] text-left bg-transparent border-0 outline-none cursor-pointer transition-colors hover:bg-lx-primary/8';
/** 禁用行：降透明度，光标改成不可用，hover 背景不再响应（`disabled:` 变体特异性高于 ROW 的 `cursor-pointer`）。 */
const LOCKED_ROW = 'opacity-50 disabled:cursor-not-allowed disabled:hover:bg-transparent';
const PANEL_SHELL = 'absolute left-full top-0 ml-2 w-[280px] p-2 rounded-[14px] border border-lx-border-subtle dark:border-transparent lx-material-popover [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both] motion-reduce:[animation:none]';

const activeGroup = ref<PlusPanelGroup | null>(null);
const teamQuery = ref('');
const skillQuery = ref('');

// 宿主每次打开菜单都可能指定默认分组，跟着 prop 走而不是只在初始化时读一次
watch(
  () => props.initialGroup,
  (group) => { activeGroup.value = group && isPanelGroup(group) ? group : null; },
  { immediate: true }
);

/** 外部 ACP 智能体不支持的一级分组禁用原因（非外部或受支持时返回 undefined）。 */
const disabledReasonFor = (key: string): string | undefined => {
  if (!props.externalAgent) return undefined;
  if (key === 'mcp') return t('chat.input.externalUnsupportedMcp');
  return undefined;
};

watch(
  () => props.externalAgent,
  (external) => {
    if (external && activeGroup.value === 'mcp') {
      activeGroup.value = null;
    }
  },
);

/** 内置浏览器技能强依赖本地 lingxi-browser MCP，外部 ACP 下置灰禁选。 */
const isSkillOptionDisabled = (skill: SkillVO): boolean =>
  Boolean(props.externalAgent) && skill.name === BROWSER_CONTROL_SKILL_NAME;

const skillOptionTitle = (skill: SkillVO): string =>
  isSkillOptionDisabled(skill)
    ? t('chat.input.externalUnsupportedBrowserSkill')
    : t('chat.input.skillPickTip', {name: skill.name});

const toggleGroup = (key: PlusPanelGroup): void => {
  if (disabledReasonFor(key)) return;
  const next = activeGroup.value === key ? null : key;
  activeGroup.value = next;
  if (next) emit('openGroup', next);
};

/** 一级条目点击：直动作条目就地执行，其余走展开 / 收起。 */
const handleGroupClick = (entry: PlusGroupEntry): void => {
  if (disabledReasonFor(entry.key)) return;
  if (entry.run) {
    entry.run();
    return;
  }
  if (isPanelGroup(entry.key)) toggleGroup(entry.key);
};

const filteredTeams = computed<TeamVO[]>(() => {
  const query = teamQuery.value.trim().toLowerCase();
  if (!query) return props.teams;
  return props.teams.filter(team => (team.name ?? '').toLowerCase().includes(query));
});

const filteredSkills = computed<SkillVO[]>(() => {
  const query = skillQuery.value.trim().toLowerCase();
  if (!query) return props.skills;
  return props.skills.filter(skill =>
    skill.name.toLowerCase().includes(query) || skill.description.toLowerCase().includes(query)
  );
});

/** 行内动作按钮：浮层只有 280px 宽，按钮固定不换行、不参与 flex 收缩，状态文案先让位。 */
const ACTION_BTN = 'shrink-0 px-1.5 py-0.5 rounded-md border-0 outline-none cursor-pointer whitespace-nowrap text-lx-fs-xs leading-[16px] transition-colors bg-lx-primary/10 text-lx-primary hover:bg-lx-primary/16 disabled:opacity-50 disabled:cursor-not-allowed';

/** MCP 服务可能已配置但从未连过：状态缺失就只说「未连接」，不编造工具数。加载中整块只渲染占位，所以这里不必再判 loading。 */
const findMcpState = (server: McpVO): McpConnectionStateVO | undefined =>
  props.mcpStates.find(item => String(item.id) === String(server.id));

const mcpStatusText = (server: McpVO): string => {
  const state = findMcpState(server);
  if (!state) return t('chat.input.plusMcpDisconnected');
  switch (state.state) {
    case 'CONNECTED':
      return typeof state.toolCount === 'number'
        ? t('chat.input.plusMcpConnected', {count: state.toolCount})
        : t('chat.input.plusMcpConnectedNoCount');
    case 'FAILED':
      return t('chat.input.plusMcpFailed');
    case 'AUTHORIZATION_REQUIRED':
      return t('chat.input.plusMcpAuthRequired');
    case 'DISABLED':
      return t('chat.input.plusMcpDisabled');
    default:
      return t('chat.input.plusMcpDisconnected');
  }
};

type McpRowAction = 'ENABLE' | 'DISABLE' | 'RECONNECT' | 'AUTHORIZE';

/**
 * 一行只给一个动作，收敛成单一函数（模板里不写多重条件）。
 *
 * <p>配置态优先于运行态：`status === 0` 或状态表说 DISABLED 时，连接表里的残留值没有意义，
 * 只能「启用」；其余没有连接（缺失 / DISCONNECTED）与连接失败一样靠重建连接恢复，不另设按钮。</p>
 *
 * <p>需要授权的服务单独一档：重连只会再吃一次 401，把用户直接送到设置页的「去授权」才是下一步。</p>
 */
const resolveMcpAction = (server: McpVO): McpRowAction => {
  const state = findMcpState(server);
  if (server.status === 0 || state?.state === 'DISABLED') return 'ENABLE';
  if (state?.state === 'CONNECTED') return 'DISABLE';
  if (state?.state === 'AUTHORIZATION_REQUIRED') return 'AUTHORIZE';
  return 'RECONNECT';
};

const mcpActionLabel = (server: McpVO): string => {
  switch (resolveMcpAction(server)) {
    case 'ENABLE':
      return t('chat.input.plusMcpEnable');
    case 'DISABLE':
      return t('chat.input.plusMcpDisable');
    case 'AUTHORIZE':
      return t('chat.input.plusMcpAuthorize');
    default:
      return t('chat.input.plusMcpReconnect');
  }
};

const isMcpBusy = (server: McpVO): boolean => props.mcpBusy?.[String(server.id)] === true;

const runMcpAction = (server: McpVO): void => {
  if (isMcpBusy(server)) return;
  const action = resolveMcpAction(server);
  if (action === 'AUTHORIZE') {
    emit('openMcpSettings');
    return;
  }
  if (action === 'RECONNECT') {
    emit('reconnectMcp', server);
    return;
  }
  emit('toggleMcp', server);
};

const isPluginBusy = (plugin: RegisteredPluginInfo): boolean => props.pluginBusy?.[plugin.id] === true;

const runPluginToggle = (plugin: RegisteredPluginInfo): void => {
  if (isPluginBusy(plugin)) return;
  emit('togglePlugin', plugin);
};
</script>

<template>
  <SlotOutlet name="conversation.input.popoverShell" kind="hoc" entry-key="plus" :owner="{ kind: 'plus' }">
  <div
    data-slot="chat-input-plus-menu"
    class="bottom-full z-50 absolute left-0 p-1.5 rounded-[14px] border border-lx-border-subtle lx-material-popover [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both] motion-reduce:[animation:none]"
    :class="isDark !== false ? 'border-transparent text-lx-secondary' : 'border-lx-border text-lx-primary-soft'"
    role="menu"
  >
    <div class="w-[188px]">
      <div v-for="group in GROUPS" :key="group.key">
        <button
          type="button"
          class="flex items-center gap-2 w-full px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] text-left bg-transparent border-0 outline-none transition-colors"
          :class="disabledReasonFor(group.key)
            ? 'opacity-45 cursor-not-allowed text-lx-muted'
            : (activeGroup === group.key
              ? 'cursor-pointer bg-lx-primary/8 text-lx-primary'
              : 'cursor-pointer text-lx-primary hover:bg-lx-primary/6')"
          :disabled="Boolean(disabledReasonFor(group.key))"
          :aria-disabled="disabledReasonFor(group.key) ? 'true' : undefined"
          :data-group-action="group.run ? '' : undefined"
          :aria-expanded="group.run ? undefined : activeGroup === group.key"
          :title="disabledReasonFor(group.key) ?? (group.hintKey ? t(group.hintKey) : undefined)"
          @click="handleGroupClick(group)"
        >
          <span class="w-3.5 h-3.5 shrink-0 text-lx-primary/60">
            <svg v-if="group.key === 'files'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <path stroke-linecap="round" stroke-linejoin="round" d="M4 7h5l2 2h9v10H4z" />
              <path stroke-linecap="round" d="M12 12.5v4M10 14.5h4" />
            </svg>
            <svg v-else-if="group.key === 'teams'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <circle cx="9" cy="9" r="3.2" />
              <path stroke-linecap="round" d="M3.5 20a5.5 5.5 0 0111 0M16 6.5a3.2 3.2 0 010 6M17 20a5.2 5.2 0 00-1.6-3.7" />
            </svg>
            <svg v-else-if="group.key === 'skills'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <path stroke-linecap="round" stroke-linejoin="round" d="M6 19L18 5M8 5h10v10" />
            </svg>
            <svg v-else-if="group.key === 'mcp'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <path stroke-linecap="round" d="M10 13a5 5 0 007 0l2-2a5 5 0 00-7-7l-1 1" />
              <path stroke-linecap="round" d="M14 11a5 5 0 00-7 0l-2 2a5 5 0 007 7l1-1" />
            </svg>
            <svg v-else-if="group.key === 'connections'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <circle cx="6" cy="12" r="2.5" />
              <circle cx="18" cy="7" r="2.5" />
              <circle cx="18" cy="17" r="2.5" />
              <path stroke-linecap="round" d="M8.3 11l7.4-3M8.3 13l7.4 3" />
            </svg>
            <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <path stroke-linecap="round" stroke-linejoin="round" d="M9.5 4h5v2.2a2 2 0 104 0V4H20v5h-2.2a2 2 0 100 4H20v7h-5.5v-2.2a2 2 0 10-4 0V20H4v-7h2.2a2 2 0 100-4H4V4z" />
            </svg>
          </span>
          <span class="flex-1 min-w-0 truncate">{{ t(group.labelKey) }}</span>
          <svg v-if="!group.run" class="w-3 h-3 shrink-0 text-lx-primary/45" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
            <path stroke-linecap="round" stroke-linejoin="round" d="M9 5l7 7-7 7" />
          </svg>
        </button>

        <!-- 协作（团队） -->
        <div
          v-if="activeGroup === group.key && group.key === 'teams'"
          :class="PANEL_SHELL"
          data-slot="chat-input-plus-submenu"
          role="menu"
        >
          <LxInput v-model="teamQuery" type="text" variant="plain" size="sm" class="w-full px-1.5 py-1 select-text" :placeholder="t('chat.input.plusTeamSearch')" />
            <p v-if="bindingLocked" class="px-2 pt-1 text-xs leading-snug" :class="MUTED">
              {{ bindingLockedReason || t('chat.input.bindingLocked') }}
            </p>
            <div class="max-h-32 overflow-y-auto scrollbar-thin mt-1">
            <button
              type="button"
              :class="[ROW, bindingLocked ? LOCKED_ROW : '']"
              :disabled="bindingLocked"
              :title="bindingLocked ? (bindingLockedReason || t('chat.input.bindingLocked')) : undefined"
              @click="emit('selectTeam', null)"
            >
              <span class="flex-1 min-w-0 truncate text-lx-primary">{{ t('chat.input.teamUnspecified') }}</span>
              <HugeiconsIcon v-if="!selectedTeamId" :icon="Tick02Icon as IconArray" :size="14" :stroke-width="2.5" class="shrink-0 text-lx-primary" />
            </button>
            <p v-if="!filteredTeams.length" class="px-2 py-2 text-xs text-center" :class="MUTED">
              {{ teams.length ? t('chat.input.plusTeamNoMatch') : t('chat.input.plusTeamEmpty') }}
            </p>
            <button
              v-for="team in filteredTeams"
              :key="team.id"
              type="button"
              :class="[ROW, isTeamOptionDisabled(team) ? LOCKED_ROW : '']"
              :disabled="isTeamOptionDisabled(team)"
              :title="teamOptionTitle(team)"
              @click="!isTeamOptionDisabled(team) && emit('selectTeam', team.id)"
            >
              <img
                v-if="team.avatar && isImageAvatar(team.avatar)"
                :src="team.avatar"
                :alt="team.name"
                class="w-4 h-4 rounded-full object-cover shrink-0"
              />
              <span
                v-else-if="team.avatar"
                class="w-4 h-4 rounded-full flex items-center justify-center text-lx-fs-xs leading-none shrink-0 select-none bg-lx-primary/10"
              >{{ team.avatar }}</span>
              <span class="flex-1 min-w-0 truncate text-lx-primary">{{ team.name }}</span>
              <HugeiconsIcon v-if="String(team.id) === String(selectedTeamId ?? '')" :icon="Tick02Icon as IconArray" :size="14" :stroke-width="2.5" class="shrink-0 text-lx-primary" />
            </button>
          </div>
        </div>

        <!-- 技能 -->
        <div
          v-else-if="activeGroup === group.key && group.key === 'skills'"
          :class="PANEL_SHELL"
          data-slot="chat-input-plus-submenu"
          role="menu"
        >
          <LxInput v-model="skillQuery" type="text" variant="plain" size="sm" class="w-full px-1.5 py-1 select-text" :placeholder="t('chat.input.searchSkill')" />
            <div class="max-h-32 overflow-y-auto scrollbar-thin mt-1">
            <!-- 加载中只留占位：占位和列表并存过一次，列表渲染后占位消失会把滚动框顶得一跳 -->
            <LxSkeleton v-if="skillsLoading" variant="list" :rows="3" compact :label="t('chat.input.skillLoading')" />
            <template v-else>
              <p v-if="skillsError" class="px-2 py-2 text-xs text-center text-lx-danger">{{ t('chat.input.skillLoadFailed') }}</p>
              <p v-else-if="!filteredSkills.length" class="px-2 py-2 text-xs text-center" :class="MUTED">
                {{ skills.length ? t('chat.input.noMatchedSkill') : t('chat.input.skillEmpty') }}
              </p>
              <button
                v-for="skill in filteredSkills"
                :key="skill.name"
                type="button"
                :class="[ROW, isSkillOptionDisabled(skill) ? LOCKED_ROW : '']"
                :disabled="isSkillOptionDisabled(skill)"
                :aria-disabled="isSkillOptionDisabled(skill) ? 'true' : undefined"
                :title="skillOptionTitle(skill)"
                @click="!isSkillOptionDisabled(skill) && emit('selectSkill', skill)"
              >
                <span class="shrink-0 max-w-[45%] truncate font-medium text-lx-primary">{{ skill.name }}</span>
                <span class="flex-1 min-w-0 truncate text-right" :class="MUTED">{{ skill.description }}</span>
              </button>
            </template>
          </div>
        </div>

        <!-- MCP -->
        <div
          v-else-if="activeGroup === group.key && group.key === 'mcp'"
          :class="PANEL_SHELL"
          data-slot="chat-input-plus-submenu"
          role="menu"
        >
            <div class="max-h-32 overflow-y-auto scrollbar-thin">
            <!-- 同上：加载中只有占位。每行右侧不再各自复读「正在加载」，那是同一件事说五遍 -->
            <LxSkeleton v-if="mcpLoading" variant="list" :rows="3" compact :label="t('chat.input.plusMcpLoading')" />
            <template v-else>
              <p v-if="mcpError" class="px-2 py-2 text-xs text-center text-lx-danger break-all">{{ mcpError }}</p>
              <p v-else-if="!mcpServers.length" class="px-2 py-2 text-xs text-center" :class="MUTED">{{ t('chat.input.plusMcpEmpty') }}</p>
              <!-- 行容器必须是 div：HTML 不允许 button 嵌套 button，左侧「打开设置」与右侧动作各是一个 button -->
              <div
                v-for="server in mcpServers"
                :key="server.id"
                class="flex items-center justify-between gap-2 w-full px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] transition-colors hover:bg-lx-primary/8"
                :data-testid="`plus-mcp-row-${server.id}`"
              >
                <button
                  type="button"
                  class="flex items-center gap-2 flex-1 min-w-0 px-0 py-0 text-left bg-transparent border-0 outline-none cursor-pointer"
                  @click="emit('openMcpSettings')"
                >
                  <span class="min-w-0 truncate text-lx-primary">{{ server.name }}</span>
                </button>
                <div class="flex items-center gap-1.5 min-w-0 justify-end">
                  <span class="min-w-0 truncate text-xs" :class="MUTED">{{ mcpStatusText(server) }}</span>
                  <button
                    type="button"
                    :class="ACTION_BTN"
                    :disabled="isMcpBusy(server)"
                    :aria-busy="isMcpBusy(server) ? 'true' : undefined"
                    :aria-label="`${mcpActionLabel(server)} ${server.name}`"
                    :data-testid="`plus-mcp-action-${server.id}`"
                    @click="runMcpAction(server)"
                  >{{ mcpActionLabel(server) }}</button>
                </div>
              </div>
            </template>
          </div>
          <div class="mt-1 pt-1 border-t border-lx-border-subtle">
            <button type="button" :class="ROW" @click="emit('openMcpSettings')">
              <span class="truncate text-lx-primary">{{ t('chat.input.plusMcpSettings') }}</span>
            </button>
          </div>
        </div>

        <!-- 插件：启停即生效，不需要像 MCP 那样等连接，行内只留一个动作按钮 -->
        <div
          v-else-if="activeGroup === group.key && group.key === 'plugins'"
          :class="PANEL_SHELL"
          data-slot="chat-input-plus-submenu"
          role="menu"
        >
          <div class="max-h-32 overflow-y-auto scrollbar-thin">
            <p v-if="!plugins.length" class="px-2 py-2 text-xs text-center" :class="MUTED">{{ t('chat.input.plusPluginEmpty') }}</p>
            <!-- 行容器是 div：HTML 不允许 button 嵌套 button，名字本身不可点，动作是右侧独立按钮 -->
            <div
              v-for="plugin in plugins"
              :key="plugin.id"
              class="flex items-center justify-between gap-2 w-full px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] transition-colors hover:bg-lx-primary/8"
              :data-testid="`plus-plugin-row-${plugin.id}`"
            >
              <span class="min-w-0 truncate text-lx-primary">{{ plugin.name }}</span>
              <button
                type="button"
                :class="ACTION_BTN"
                :disabled="isPluginBusy(plugin)"
                :aria-busy="isPluginBusy(plugin) ? 'true' : undefined"
                :aria-label="`${plugin.active ? t('chat.input.plusPluginDisable') : t('chat.input.plusPluginEnable')} ${plugin.name}`"
                :data-testid="`plus-plugin-action-${plugin.id}`"
                @click="runPluginToggle(plugin)"
              >{{ plugin.active ? t('chat.input.plusPluginDisable') : t('chat.input.plusPluginEnable') }}</button>
            </div>
          </div>
          <div class="mt-1 pt-1 border-t border-lx-border-subtle">
            <button type="button" :class="ROW" @click="emit('openPluginsSettings')">
              <span class="truncate text-lx-primary">{{ t('chat.input.plusPluginSettings') }}</span>
            </button>
          </div>
        </div>

        <!-- 外部连接（已登记的外部 ACP Agent） -->
        <div
          v-else-if="activeGroup === group.key && group.key === 'connections'"
          :class="PANEL_SHELL"
          data-slot="chat-input-plus-submenu"
          role="menu"
        >
          <div class="max-h-36 overflow-y-auto scrollbar-thin">
            <LxSkeleton v-if="acpPeersLoading" variant="list" :rows="3" compact :label="t('chat.input.plusConnectionsLoading')" />
            <template v-else>
              <p v-if="acpPeersError" class="px-2 py-2 text-xs text-center text-lx-danger break-all">{{ acpPeersError }}</p>
              <p v-else-if="!(acpPeers?.length)" class="px-2 py-2 text-xs text-center" :class="MUTED">{{ t('chat.input.plusConnectionsEmpty') }}</p>
              <div
                v-for="peer in acpPeers"
                :key="peer.id"
                class="flex items-center justify-between gap-2 w-full px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] transition-colors hover:bg-lx-primary/8"
                :data-testid="`plus-connection-row-${peer.id}`"
              >
                <div class="flex items-center gap-2 min-w-0 flex-1">
                  <span
                    class="w-2 h-2 rounded-full shrink-0"
                    :class="peer.probeStatus === 'READY' ? 'bg-emerald-500' : peer.probeStatus === 'ERROR' ? 'bg-lx-danger' : 'bg-lx-muted/50'"
                  />
                  <span class="min-w-0 truncate text-lx-primary">{{ peer.name }}</span>
                </div>
                <div class="flex items-center gap-1.5 shrink-0">
                  <span class="text-xs" :class="MUTED">
                    {{ peer.probeStatus === 'READY' ? t('chat.input.plusConnectionsOnline') : peer.probeStatus === 'ERROR' ? t('chat.input.plusConnectionsOffline') : t('chat.input.plusConnectionsUnknown') }}
                  </span>
                  <button
                    type="button"
                    :class="ACTION_BTN"
                    :disabled="Boolean(acpPeerBusy?.[String(peer.id)])"
                    @click="emit('probeAcpPeer', peer)"
                  >{{ t('chat.input.plusConnectionsProbe') }}</button>
                </div>
              </div>
            </template>
          </div>
          <div class="mt-1 pt-1 border-t border-lx-border-subtle">
            <button type="button" :class="ROW" @click="emit('openConnectionsSettings')">
              <span class="truncate text-lx-primary">{{ t('chat.input.plusConnectionsSettings') }}</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
  </SlotOutlet>
</template>
