<script setup lang="ts">
import {computed, inject, onBeforeUnmount, onMounted, ref} from 'vue';
import type {ChatSession, WorkspaceVO} from '../../types/chat';
import logoUrl from '../../assets/lingxi-agent-logo.png';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {
  SidebarFooterSlotProps,
  SidebarGroupNode,
  SidebarTreeActions,
  SidebarTreeSlotProps
} from '../../types/sidebarSlots';
import {SIDEBAR_SLOTS_KEY} from '../../types/sidebarSlots';
import type {SidebarWorkspaceTreeInternalProps} from './SidebarWorkspaceTree.vue';
import SidebarWorkspaceTree from './SidebarWorkspaceTree.vue';
import SidebarFooterBar from './SidebarFooterBar.vue';


import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import CollapseTransition from '../common/CollapseTransition.vue';
import AppMenuBar from '../common/AppMenuBar.vue';
import {buildMenuBarGroups} from '../common/appMenuBar';
import {quitApp, relaunchApp, reloadPage} from '../../utils/platform';
import {useSessionGrouping} from '../../composables/sidebar/useSessionGrouping';
import {SESSION_VISIBLE_LIMIT, useSessionVisibility} from '../../composables/sidebar/useSessionVisibility';
import {useWorkspaceExpansion} from '../../composables/sidebar/useWorkspaceExpansion';
import {useSidebarActions} from '../../composables/sidebar/useSidebarActions';
import {useSessionBatchSelection} from '../../composables/sidebar/useSessionBatchSelection';
import {useConfirm} from '../../composables/useConfirm';
import LxInput from '../common/LxInput.vue';


const props = defineProps<{
  sessions: ChatSession[];
  activeSessionId: string | null;
  activeSubSessionId?: string | number | null;
  workspaces?: WorkspaceVO[];
  /** 工作区列表是否仍在加载：为真时工作区区域渲染骨架屏（区分「还没到」与「确实没有」）。 */
  workspacesLoading?: boolean;
  activeWorkspaceId?: string | number | null;
  isCollapsed: boolean;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'selectSession', id: string): void;
  (e: 'newSession', workspaceId?: string | number | null): void;
  (e: 'deleteSession', id: string): void;
  /** 批量删除选中的会话（侧栏「批量操作」的提交出口，失败明细由 ChatView 负责收口）。 */
  (e: 'deleteSessions', ids: string[]): void;
  (e: 'renameSession', id: string, name: string): void;
  (e: 'togglePin', id: string): void;
  (e: 'selectWorkspace', workspace: WorkspaceVO | null): void;
  (e: 'newWorkspace'): void;
  (e: 'deleteWorkspace', id: string | number): void;
  (e: 'toggleCollapse'): void;
  (e: 'openSettings'): void;
  (e: 'openSettingsTab', tab: string): void;
  (e: 'openModels'): void;
  (e: 'toggleTheme'): void;
  /** 打开定时任务管理面板（全局管理面，不依赖当前会话）。 */
  (e: 'openScheduledTasks'): void;
}>();

/**
 * 两个具名插槽（容器与出现时机归组件，插槽只替换容器内部内容）。
 * 解析顺序：父级 `$slots` > 宿主注入（SIDEBAR_SLOTS_KEY）> 内置默认实现。
 */
defineSlots<{
  /** 工作区树 / 历史分组的全部内容（容器、滚动、折叠态与空态时机由组件拥有）。 */
  workspaceTree(props: SidebarTreeSlotProps): unknown;
  /** 底部入口区内容（容器与布局由组件拥有）。 */
  sidebarFooter(props: SidebarFooterSlotProps): unknown;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => themeIsDark.value);

/**
 * 一级入口按钮的统一几何：整宽 + 内容居中。
 *
 * <p>宽度占满、文字居中由这里一处决定，两个按钮只共用同一个常量，避免各自再写一套类名
 * 出现「一个铺满、一个居中偏左」的错位。</p>
 */
const ENTRY_BUTTON_CLASS =
  'w-full flex items-center justify-center gap-2 px-3 py-2 rounded-lg text-xs font-medium ' +
  'transition-colors cursor-pointer border';

/** 入口按钮配色随主题切换（暗色用 desaturate 后的 hover 面，亮色用 active 面，与侧栏其它行一致）。 */
const entryButtonTone = computed(() =>
  isDark.value
    ? 'border-lx-border-subtle text-lx-secondary hover:text-lx-primary-soft hover:bg-lx-surface-hover'
    : 'border-lx-border text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-active/60'
);

// 搜索过滤状态
const isFilterOpen = ref(false);
const filterQuery = ref('');
const isSortAsc = ref(false);


// 会话分组（纯计算）、工作空间展开态、可见性（截断 / 展开态 / BranchedMenu 数据）均已下沉为 composable。
// 顺序不可调换：展开态持有 fullyExpandedWorkspaces（activeSessionId 的 immediate watch 会写它），
// 可见性只能在其之后实例化。
const { projectGroups, unassignedSessions, isWorkspaceActive: isWorkspaceActivePure } = useSessionGrouping({
  sessions: computed(() => props.sessions),
  workspaces: computed(() => props.workspaces),
  filterQuery,
  isSortAsc,
  activeSessionId: computed(() => props.activeSessionId)
});

const { expandedWorkspaces, fullyExpandedWorkspaces, toggleWorkspaceExpand } = useWorkspaceExpansion({
  workspaces: computed(() => props.workspaces),
  activeSessionId: computed(() => props.activeSessionId),
  sessions: computed(() => props.sessions),
  sessionVisibleLimit: SESSION_VISIBLE_LIMIT,
  projectGroups
});

// 批量选择态：必须在 useSessionVisibility 之前创建（操作条与组头 checkbox 都读它）。
const batchSelection = useSessionBatchSelection();
const { batchWorkspaceId, selectedIds, isBatchMode, toggleBatchMode, exit: exitBatchMode, isInScope, isSelected, toggle: toggleBatchSelect, toggleAll: toggleBatchSelectAll } = batchSelection;

const {
  isFullyExpanded,
  toggleFullyExpanded,
  limitSessions,
  setSectionOpen,
  toggleSection,
  branchedMenuItems,
  branchedOpenIndices
} = useSessionVisibility({ projectGroups, unassignedSessions, expandedWorkspaces, fullyExpandedWorkspaces });


// 按照后端 workspace 的 ID（及兼容 workDir）收敛会话。纯计算逻辑已下沉至
// composables/sidebar/useSessionGrouping.ts（保持 workDir 唯一性语义，勿与 watch 内联谓词合并）。
// 模板 6 处调用点的薄包装：签名保持 (ws) => boolean，模板零改动
const isWorkspaceActive = (ws: WorkspaceVO) =>
  isWorkspaceActivePure(ws, props.activeWorkspaceId, props.activeSessionId);

// 交互动作层（重命名编辑态、项目菜单、删除确认、BranchedMenu 选择、点击外部关闭）
const {
  editingSessionId,
  editingTitle,
  activeMenuWorkspaceId,
  handleSelectWorkspace,
  handleNewSessionInProject,
  toggleProjectMenu,
  closeProjectMenu,
  handleDeleteProject,
  startEdit,
  saveEdit,
  handleBranchedSelect,
  handleBranchedToggle,
  installClickOutside,
  disposeClickOutside
} = useSidebarActions({
  emit,
  branchedMenuItems,
  toggleWorkspaceExpand,
  setSectionOpen,
  toggleFullyExpanded
});

/**
 * 宿主注册的渲染器（三层解析的中间层：父级 `$slots` > 宿主注入 > 内置默认实现）。
 *
 * <p>必须**按字段判空**，不能按对象真值判：宿主 `provide(SIDEBAR_SLOTS_KEY, {})` 时对象为真
 * 但两个字段缺省，按对象真值判会把两侧都当成「已注册」，结果整块区域渲染成空白。
 * `inject` 的默认值给 `undefined`，与「未注册」语义一致。</p>
 */
const slotOverrides = inject(SIDEBAR_SLOTS_KEY, undefined);
const injectedTree = computed(() => slotOverrides?.workspaceTree);
const injectedFooter = computed(() => slotOverrides?.sidebarFooter);

/** 注册项是否就是内置默认实现（决定用内部 props 还是对外契约渲染，见下方模板注释）。 */
const isDefaultTree = computed(() => injectedTree.value === SidebarWorkspaceTree);

/**
 * 语义键 → 组件内部状态键。
 *
 * <p><b>为什么需要这个映射（与设计稿 §4.4 的一处偏差）：</b>插槽的语义键统一为 `ws-<id>` /
 * `ws-unassigned`（与 BranchedMenu 的 value 对齐），但组件内部 `fullyExpandedWorkspaces` 对
 * **工作区分组**用的键是 `String(workspace.id)`（见 useWorkspaceExpansion 的 activeSessionId watch
 * 与亮色分支的 toggle），只有历史分组用 `ws-unassigned`。若直接拿 `ws-<id>` 去查，`isFullyExpanded`
 * 恒为 false ⇒ 对外语义模型会谎报「未展开」。这里显式还原真实键，避免把内部键口径泄漏成契约的一部分。</p>
 *
 * @param groupKey 语义键（`ws-12` / `ws-unassigned`）
 * @returns 组件内部使用的工作区 id 字符串 / `ws-unassigned`
 */
const internalKeyOf = (groupKey: string): string =>
  groupKey === 'ws-unassigned' ? 'ws-unassigned' : groupKey.replace(/^ws-/, '');

/**
 * 树内容区的唯一行为入口集合（10 个回调，每个 1:1 对应组件内既有实现点）。
 *
 * <p>消费者只能调用这些回调，拿不到 `emit` —— 这样替换实现无法自造一条事件路径（§5.3 D2）。</p>
 */
const treeActions: SidebarTreeActions = {
  onSelectSession: (id: string) => emit('selectSession', id),
  onSelectWorkspace: (workspace: WorkspaceVO | null) => {
    // 历史分组（null）只有「选中」语义：不切换任何工作区展开态，直接上报给宿主。
    if (workspace === null) { emit('selectWorkspace', null); return; }
    handleSelectWorkspace(workspace);
  },
  onToggleGroup: (groupKey: string) => {
    // 三分区（置顶 / 各 folder / 历史对话）都有独立折叠态，按语义键写，
    // 点一个分区不会波及其它分区（索引只是投影，见 useSessionVisibility）。
    toggleSection(groupKey);
  },
  onToggleMore: (groupKey: string) => toggleFullyExpanded(internalKeyOf(groupKey)),
  onStartEdit: (id: string) => {
    const session = props.sessions.find((item) => item.id === id);
    if (!session) return;
    // 复用既有 startEdit：它需要 Event（内部会 stopPropagation 并写 editingSessionId/editingTitle）。
    startEdit(session, new Event('click'));
  },
  onRenameSession: (id: string, name: string) => emit('renameSession', id, name),
  onTogglePin: (id: string) => emit('togglePin', id),
  onDeleteSession: (id: string) => emit('deleteSession', id),
  onNewSession: (workspaceId?: string | number | null) => emit('newSession', workspaceId),
  onNewWorkspace: () => emit('newWorkspace'),
  onDeleteWorkspace: (id: string | number) => emit('deleteWorkspace', id)
};

/**
 * 语义层装配：把 `projectGroups`（领域模型）+ `unassignedSessions` 投影成插槽契约模型。
 *
 * <p>三个必须由这里做、不能外移的决定：①「历史对话」分组以 `workspace: null` 表达（它在一处被折进
 * branchedMenuItems，在另一处是独立区块）；②截断与「展开显示」还原成 `truncated`/`totalCount`
 * （伪条目 `<more-*>` 属渲染细节）；③`active` 复用组件既有的 `isWorkspaceActive` 判定，
 * 保证两种默认实现与替换实现的选中态一致。</p>
 *
 * <p>置顶会话不再是独立分区：它就是所属 folder 里的第一行（见 useSessionGrouping 的
 * sortPinnedFirst），所以这里也不产出 `kind: 'pinned'` 的节点。</p>
 */
const treeGroups = computed<SidebarGroupNode[]>(() => {
  const nodes: SidebarGroupNode[] = [];
  nodes.push(...projectGroups.value.map((group) => {
    const internalKey = String(group.workspace.id);
    const visible = limitSessions(internalKey, group.sessions);
    return {
      key: 'ws-' + internalKey,
      kind: 'workspace' as const,
      workspace: group.workspace,
      label: group.workspace.name || group.workspace.workDir || t('session.workspace'),
      sessions: visible,
      totalCount: group.sessions.length,
      truncated: visible.length < group.sessions.length,
      expanded: isFullyExpanded(internalKey),
      active: isWorkspaceActive(group.workspace)
    };
  }));
  if (unassignedSessions.value.length > 0) {
    const visible = limitSessions('ws-unassigned', unassignedSessions.value);
    nodes.push({
      key: 'ws-unassigned',
      kind: 'history',
      workspace: null,
      label: t('chat.sidebar.history'),
      sessions: visible,
      totalCount: unassignedSessions.value.length,
      truncated: visible.length < unassignedSessions.value.length,
      expanded: isFullyExpanded('ws-unassigned'),
      active: false
    });
  }
  return nodes;
});

const { confirm } = useConfirm();

/**
 * 切换批量模式。
 *
 * <p><b>不动展开态</b>：进入批量模式不替用户展开/折叠任何分组。用户点的是「对这个工作区的会话
 * 做批量操作」，不是「把这个分组打开」—— 折叠态进去就是折叠态，展开态进去就保持展开，
 * 想看更多自己点组头或「查看更多」。</p>
 */
const handleToggleBatchMode = (workspaceId: string | number): void => {
  // 菜单项自己 stopPropagation，全局 click-outside 收不到这次点击，必须显式关菜单：
  // 否则那个浮层会一直压在操作条上。
  closeProjectMenu();
  toggleBatchMode(workspaceId);
};

/**
 * 提交批量删除：确认后**先退出批量模式**，再上报给宿主。
 *
 * <p>退出必须先行：删除是异步的（后端逐棵树删，可能几十秒），选择态留着会让用户
 * 对着正在消失的行继续勾选，也让「已选 3 项」这类文案在请求飞行期间持续说谎。</p>
 *
 * <p>活跃会话在前端由 checkbox 置灰挡掉（与单条删除同一判据），后端闸门是第二道；
 * 这里不再自己过滤一遍 —— 能勾到的就是可删的。</p>
 */
const handleBatchDelete = async (): Promise<void> => {
  const ids = [...selectedIds.value];
  if (ids.length === 0) return;
  const ok = await confirm({
    title: t('chat.sidebar.batchDeleteTitle'),
    content: t('chat.sidebar.batchDeleteConfirm', { count: ids.length }),
    type: 'danger',
    confirmText: t('common.remove')
  });
  if (!ok) return;
  exitBatchMode();
  emit('deleteSessions', ids);
};

/** `workspaceTree` 插槽 props（对外契约，7 项）。 */
const treeSlotProps = computed<SidebarTreeSlotProps>(() => ({
  groups: treeGroups.value,
  activeSessionId: props.activeSubSessionId == null ? props.activeSessionId : String(props.activeSubSessionId),
  isCollapsed: props.isCollapsed,
  isDark: isDark.value,
  sessionLimit: SESSION_VISIBLE_LIMIT,
  editingSessionId: editingSessionId.value,
  actions: treeActions
}));

/**
 * 工作区树**默认实现**的内部 props（内部接口，无兼容承诺）。
 *
 * <p>`editingTitle` 传的是 Ref 本身（不是 `.value`）：原模板用 `v-model` 双向绑定重命名输入框，
 * 传值会让输入框变成只读。这里在 script 作用域里组对象，模板不会再自动解包，
 * 因此子组件拿到的是真正的 Ref —— 这是内部接口专有的约定，对外契约不这样写。</p>
 */
const treeDefaultProps = computed<SidebarWorkspaceTreeInternalProps>(() => ({
  projectGroups: projectGroups.value,
  unassignedSessions: unassignedSessions.value,
  expandedWorkspaces: expandedWorkspaces.value,
  branchedMenuItems: branchedMenuItems.value,
  branchedOpenIndices: branchedOpenIndices.value,
  editingSessionId: editingSessionId.value,
  editingTitle,
  activeMenuWorkspaceId: activeMenuWorkspaceId.value,
  activeSessionId: props.activeSessionId,
  activeSubSessionId: props.activeSubSessionId == null ? null : String(props.activeSubSessionId),
  isCollapsed: props.isCollapsed,
  isDark: isDark.value,
  workspacesLoading: props.workspacesLoading === true,
  limitSessions,
  isFullyExpanded,
  toggleFullyExpanded,
  toggleWorkspaceExpand,
  isWorkspaceActive,
  handleSelectWorkspace,
  handleNewSessionInProject,
  toggleProjectMenu,
  handleDeleteProject,
  startEdit,
  saveEdit,
  handleBranchedSelect,
  handleBranchedToggle,
  // 批量操作（内部实现专有能力，不进对外插槽契约：替换实现可以完全不提供批量模式）
  isBatchMode: isBatchMode.value,
  batchWorkspaceId: batchWorkspaceId.value,
  batchSelectedIds: selectedIds.value,
  isBatchInScope: isInScope,
  isBatchSelected: isSelected,
  toggleBatchMode: handleToggleBatchMode,
  toggleBatchSelect,
  toggleBatchSelectAll,
  submitBatchDelete: handleBatchDelete,
  actions: treeActions
}));

/** `sidebarFooter` 插槽 props（对外契约，3 项）+ 默认实现的同一份 props。 */
const footerSlotProps = computed<SidebarFooterSlotProps>(() => ({
  isCollapsed: props.isCollapsed,
  isDark: isDark.value,
  onOpenSettings: () => emit('openSettings')
}));

/**
 * 标题栏菜单条的分组（应用级动作，与会话列表无关）。
 *
 * <p>重启/退出走后端与主进程，本组件只发意图：Web 端没有这两个通道，
 * `relaunchApp` / `quitApp` 会返回 false，不做任何假动作。</p>
 */
const menuBarGroups = computed(() => buildMenuBarGroups({
  sidebarCollapsed: props.isCollapsed,
  isDark: isDark.value,
  openSettings: () => emit('openSettings'),
  openAbout: () => emit('openSettingsTab', 'about'),
  toggleSidebar: () => emit('toggleCollapse'),
  toggleTheme: () => emit('toggleTheme'),
  reloadPage: () => void reloadPage(),
  relaunch: () => void relaunchApp(),
  quit: () => void quitApp()
}));

onMounted(() => {
  installClickOutside();
});

onBeforeUnmount(() => {
  disposeClickOutside();
});

</script>

<template>
  <aside
    data-slot="sidebar"
    :class="[
      // 整列从窗口顶开始排（条带行落在标题栏条带里），但**表面**让开条带：底色与虚化都在下面的
      // 表面层上，从条带下沿起铺。条带那 36px 由 ChatView 的条带表面层统一铺，两边同款不叠加。
      'relative shrink-0 overflow-hidden transition-[width] duration-300 ease-[cubic-bezier(0.16,1,0.3,1)] z-30 select-none',
      'h-full text-lx-primary-soft',
      isCollapsed ? 'w-16' : 'w-64'
    ]"
  >
    <!-- 表面层：铺在整列背后，顶端从条带下沿开始（.lx-titlebar-offset-top）。
         虚化必须挂在这一层，不能挂 aside —— backdrop-filter 会给 fixed 后代造包含块，
         挂在外层时任何 fixed 子元素都会以侧栏而非视口为原点错位。
         宽度靠 inset-x-0 跟随 aside 的宽度动画，不用自己再写一条过渡。 -->
    <div
      :class="[
        'pointer-events-none absolute inset-x-0 bottom-0 transition-[background-color] duration-300 lx-titlebar-offset-top bg-lx-surface-sidebar'
      ]"
      :style="{
        backdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
        WebkitBackdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
      }"
      aria-hidden="true"
    />
    <!-- 固定宽度画布：内容按目标宽度（展开 256px / 收起 64px）一次性排版，外层宽度动画只推进裁切窗口，杜绝展开瞬间文字折行挤压 -->
    <SlotOutlet name="conversation.sidebar.surface" kind="single" :owner="{ isCollapsed, isDark }">
    <div :class="['relative h-full flex flex-col', isCollapsed ? 'w-16' : 'w-64']">
    <!-- 标题栏条带行：只放展开 / 收起按钮，占原来 Logo 的位置（条带最左）。条带是窗口拖动区，
         这一行保留 drag，按钮自己标 no-drag。 -->
    <div class="shrink-0 px-3 flex items-center lx-titlebar-band" style="-webkit-app-region: drag;">
      <!-- Collapse / Expand Icon Button [|] -->
      <button
        @click="emit('toggleCollapse')"
        :title="t('chat.sidebar.toggleSidebar')"
        style="-webkit-app-region: no-drag;"
        :class="[
          'p-1.5 rounded-lg transition-colors cursor-pointer',
          isDark
            ? 'hover:bg-lx-surface-hover text-lx-muted hover:text-lx-primary-soft'
            : 'hover:bg-lx-surface-active/70 text-lx-muted hover:text-lx-primary',
          isCollapsed ? 'mx-auto' : ''
        ]"
      >
        <!-- Sidebar Panel Icon [|] -->
        <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor">
          <rect x="3" y="3" width="18" height="18" rx="2.5" stroke-width="1.8"/>
          <line x1="9" y1="3" x2="9" y2="21" stroke-width="1.8"/>
        </svg>
      </button>

      <!-- 标题栏菜单条：紧跟在折叠按钮右侧，与参考资料同样的「左上角菜单」位置。
           收起态（64px）放不下文字页签，整块不渲染，条带里只剩折叠按钮。 -->
      <AppMenuBar v-if="!isCollapsed" :groups="menuBarGroups" class="ml-1" />
    </div>

    <!-- Logo 行：内容区第一行（条带下方），左对齐，**纯展示**。
         它曾经整行都是新会话入口，现在入口下移到下方的两个整宽按钮，Logo 不再可点：
         同一区域并排放两个语义相同的入口会让人猜「点哪个才算新建」。 -->
    <div
      class="shrink-0 pt-1 pb-2 flex items-center"
      :class="isCollapsed ? 'px-2 justify-center' : 'px-3'"
    >
      <div class="flex items-center gap-2 p-1">
        <img :src="logoUrl" alt="LingXi" class="h-8 w-8 object-contain drop-shadow-sm" />
        <span
          v-if="!isCollapsed"
          class="font-bold text-base tracking-tight text-lx-primary dark:text-lx-primary-soft"
        >
          LingXi
        </span>
      </div>
    </div>

    <!-- 主入口按钮组（新建会话 / 定时任务）：整宽 + 文字居中，作为侧栏的一级动作。
         收起态只有 64px 宽，塞不下这两个词，直接不渲染（图标化会让两个入口都猜不出语义）。 -->
    <div v-if="!isCollapsed" class="shrink-0 px-3 pb-2 space-y-1">
      <button
        type="button"
        data-slot="sidebar-new-session"
        data-entry="new-session"
        :title="t('chat.sidebar.newChat')"
        :class="[ENTRY_BUTTON_CLASS, entryButtonTone]"
        @click="emit('newSession', activeWorkspaceId)"
      >
        <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 5v14M5 12h14"/>
        </svg>
        <span class="truncate">{{ t('chat.sidebar.newChat') }}</span>
      </button>

      <button
        type="button"
        data-slot="sidebar-scheduled-tasks"
        data-entry="scheduled-tasks"
        :title="t('chat.sidebar.scheduledTasks')"
        :class="[ENTRY_BUTTON_CLASS, entryButtonTone]"
        @click="emit('openScheduledTasks')"
      >
        <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <circle cx="12" cy="12" r="9" stroke-width="1.8"/>
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 7.5V12l3 1.8"/>
        </svg>
        <span class="truncate">{{ t('chat.sidebar.scheduledTasks') }}</span>
      </button>
    </div>


    <!-- Workspaces Section Header -->
    <div v-if="!isCollapsed" class="px-4 pt-3 pb-1 flex items-center justify-between shrink-0 text-lx-muted">
      <span class="font-medium text-xs tracking-tight">{{ t('chat.sidebar.workspace') }}</span>
      <div class="flex items-center gap-1">
        <!-- Search / Filter Icon -->
        <button
          @click="isFilterOpen = !isFilterOpen"
          :class="[
            'p-1 rounded-md transition-colors cursor-pointer',
            isFilterOpen
              ? 'text-lx-accent'
              : 'text-lx-faint hover:text-lx-secondary dark:hover:text-lx-primary-soft hover:bg-lx-surface-active/70 dark:hover:bg-lx-surface-hover'
          ]"
          :title="t('chat.sidebar.searchWorkspace')"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M21 21l-6-6m2-5a7 7 0 11-14 0 7 7 0 0114 0z"/>
          </svg>
        </button>

        <!-- Sort / Switch Icon -->
        <button
          @click="isSortAsc = !isSortAsc"
          class="p-1 rounded-md text-lx-faint hover:text-lx-secondary dark:hover:text-lx-primary-soft hover:bg-lx-surface-active/70 dark:hover:bg-lx-surface-hover transition-colors cursor-pointer"
          :title="isSortAsc ? t('chat.sidebar.sortDefault') : t('chat.sidebar.sortByName')"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M7 16V4m0 0L3 8m4-4l4 4m6 4v12m0 0l4-4m-4 4l-4-4"/>
          </svg>
        </button>

        <!-- Add Workspace Icon -->
        <button
          @click="emit('newWorkspace')"
          class="p-1 rounded-md text-lx-faint hover:text-lx-secondary dark:hover:text-lx-primary-soft hover:bg-lx-surface-active/70 dark:hover:bg-lx-surface-hover transition-colors cursor-pointer"
          :title="t('chat.sidebar.newWorkspace')"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4"/>
          </svg>
        </button>
      </div>
    </div>

    <!-- Filter Search Input Box -->
    <CollapseTransition>
      <div v-if="!isCollapsed && isFilterOpen" class="px-3 pb-1.5 shrink-0">
        <LxInput
          v-model="filterQuery"
          data-slot="sidebar-filter-input"
          size="sm"
          :placeholder="t('chat.sidebar.searchWorkspacePlaceholder')"
          class="w-full"
          autoFocus
        />
      </div>
    </CollapseTransition>

    <!-- Workspaces List (Scrollable Area) -->
    <!-- `flex flex-col`：让工作区树能撑满可视高度，批量操作条靠 `mt-auto` 真正停在底部；
         不这么做的话内容不足时 sticky 元素只能停在内容末尾，离底栏还差一截。 -->
    <div class="flex-1 overflow-y-auto px-2 py-1 space-y-0.5 scrollbar-thin flex flex-col">
      <slot name="workspaceTree" v-bind="treeSlotProps">
        <SlotOutlet name="sidebar.workspaceTree" kind="single" :owner="treeSlotProps">
          <component :is="injectedTree" v-if="injectedTree && !isDefaultTree" v-bind="treeSlotProps" />
          <SidebarWorkspaceTree v-else v-bind="treeDefaultProps" />
        </SlotOutlet>
      </slot>
    </div>

    <!-- Bottom Left Settings Bar (Image style) -->
    <div
      data-slot="sidebar-footer-bar"
      :class="['p-3 border-t shrink-0', isDark ? 'border-lx-border-subtle' : 'border-lx-border/80']"
    >
      <slot name="sidebarFooter" v-bind="footerSlotProps">
        <SlotOutlet name="sidebar.footer" kind="single" :owner="footerSlotProps">
          <component :is="injectedFooter" v-if="injectedFooter" v-bind="footerSlotProps" />
          <SidebarFooterBar v-else v-bind="footerSlotProps" />
        </SlotOutlet>
      </slot>
    </div>
    </div>
    </SlotOutlet>
  </aside>
</template>
