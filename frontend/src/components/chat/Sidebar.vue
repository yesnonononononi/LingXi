<script setup lang="ts">
import {computed, inject, onBeforeUnmount, onMounted, ref} from 'vue';
import type {ChatSession, SessionSearchHit, WorkspaceVO} from '../../types/chat';
import logoUrl from '../../assets/lingxi-agent-logo.png';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {
  SidebarFooterSlotProps,
  SidebarGroupNode,
  SidebarTreeActions,
  SidebarTreeSlotProps
} from '../../types/sidebarSlots';
import type {SplitDirection} from '../../types/splitView';
import {SIDEBAR_SLOTS_KEY} from '../../types/sidebarSlots';
import type {SidebarWorkspaceTreeInternalProps} from './SidebarWorkspaceTree.vue';
import SidebarWorkspaceTree from './SidebarWorkspaceTree.vue';
import SidebarFooterBar from './SidebarFooterBar.vue';


import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import {useSessionGrouping} from '../../composables/sidebar/useSessionGrouping';
import {useSidebarSessionSearch} from '../../composables/sidebar/useSidebarSessionSearch';
import {useSearchDrawerSlide} from '../../composables/sidebar/useSearchDrawerSlide';
import {SESSION_VISIBLE_LIMIT, useSessionVisibility} from '../../composables/sidebar/useSessionVisibility';
import {useWorkspaceExpansion} from '../../composables/sidebar/useWorkspaceExpansion';
import {useSidebarActions} from '../../composables/sidebar/useSidebarActions';
import {useSessionBatchSelection} from '../../composables/sidebar/useSessionBatchSelection';
import {useConfirm} from '../../composables/useConfirm';
import {useSidebarSlide} from '../../composables/sidebar/useSidebarSlide';
import SessionStateIndicator from './SessionStateIndicator.vue';
import {PIN_PATH} from '../../utils/sessionPinIcons';
import {BRANCH_PATH} from '../../utils/branchIcon';
import {EXTERNAL_SESSION_PATHS, externalSessionBadgeTitle} from '../../utils/externalSessionIcon';
import LxInput from '../common/LxInput.vue';


const props = defineProps<{
  sessions: ChatSession[];
  activeSessionId: string | null;
  activeSubSessionId?: string | number | null;
  workspaces?: WorkspaceVO[];
  /** 工作区列表是否仍在加载：为真时工作区区域渲染骨架屏（区分「还没到」与「确实没有」）。 */
  workspacesLoading?: boolean;
  activeWorkspaceId?: string | number | null;
  /** 当前已在分屏里渲染的会话 id：侧栏会话菜单据此把拆分二项置灰（一条会话只在一个面板里）。 */
  splitSessionIds?: readonly string[];
  isCollapsed: boolean;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'selectSession', id: string): void;
  /** 点击侧栏搜索结果项：携带命中详情与搜索关键词，供主视图定位到目标用户消息。 */
  (e: 'selectSearchResult', hit: SessionSearchHit, query: string): void;
  /** 清空或关闭侧栏搜索时通知主视图收起消息定位导航条。 */
  (e: 'clearSearchMatch'): void;
  (e: 'newSession', workspaceId?: string | number | null): void;
  (e: 'deleteSession', id: string): void;
  /** 批量删除选中的会话（侧栏「批量操作」的提交出口，失败明细由 ChatView 负责收口）。 */
  (e: 'deleteSessions', ids: string[]): void;
  (e: 'renameSession', id: string, name: string): void;
  (e: 'togglePin', id: string): void;
  /** 把该会话拆进新分屏（向右 / 向下）：分屏落在当前会话消息区，不设数量上限。 */
  (e: 'splitSession', id: string, direction: SplitDirection): void;
  (e: 'selectWorkspace', workspace: WorkspaceVO | null): void;
  (e: 'newWorkspace'): void;
  (e: 'deleteWorkspace', id: string | number): void;
  (e: 'openSettings'): void;
  (e: 'openSettingsTab', tab: string): void;
  (e: 'openModels'): void;
  (e: 'toggleTheme'): void;
  /** 打开定时任务管理面板（全局管理面，不依赖当前会话）。 */
  (e: 'openScheduledTasks'): void;
  /** 侧栏宽度过渡起止：true 进入过渡，false 落定（aside 的 width transitionend 或兜底定时器）。 */
  (e: 'slideChange', sliding: boolean): void;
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
 * <p>宽度占满、文字居中由这里一处决定，入口按钮共用同一个常量，避免各自再写一套类名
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

// 搜索状态（后端按「会话标题 > 纯用户消息并集」检索）
const {
  isSearchOpen: isFilterOpen,
  query: filterQuery,
  trimmedQuery,
  isSearching,
  results: searchResults,
  loading: isSearchLoading,
  error: searchError,
  toggleSearch,
  clearQuery: clearSearchQuery,
  dispose: disposeSearch,
} = useSidebarSessionSearch({
  onClear: () => emit('clearSearchMatch'),
});
const searchDrawerRef = ref<HTMLElement | null>(null);
const searchInputRef = ref<InstanceType<typeof LxInput> | null>(null);
const scrollListRef = ref<HTMLElement | null>(null);
const {isMounted: isSearchBoxMounted, dispose: disposeSearchSlide} = useSearchDrawerSlide({
  isOpen: isFilterOpen,
  drawerRef: searchDrawerRef,
  siblingRef: scrollListRef,
  onFocus: () => searchInputRef.value?.inputEl?.focus({preventScroll: true}),
});
const isSortAsc = ref(false);

const resolveWorkspaceLabel = (session: ChatSession): string => {
  const wsList = props.workspaces ?? [];
  if (session.workspaceId !== undefined && session.workspaceId !== null && String(session.workspaceId).trim() !== '') {
    const matched = wsList.find(w => String(w.id) === String(session.workspaceId));
    if (matched) return matched.name || matched.workDir || '';
  }
  const dir = (session.projectDir || session.workDir || session.cwd || '').trim();
  if (!dir) return '';
  const matched = wsList.find(w => (w.workDir || '').trim() === dir);
  return matched ? (matched.name || matched.workDir || '') : '';
};

const handleSearchInputKeydown = (event: KeyboardEvent): void => {
  if (event.key !== 'Escape') return;
  if (filterQuery.value) {
    clearSearchQuery();
  } else {
    toggleSearch();
  }
};

// 会话分组（纯计算）、工作空间展开态、可见性（截断 / 展开态 / BranchedMenu 数据）均已下沉为 composable。
// 顺序不可调换：展开态持有 fullyExpandedWorkspaces（activeSessionId 的 immediate watch 会写它），
// 可见性只能在其之后实例化。
const { projectGroups, unassignedSessions, isWorkspaceActive: isWorkspaceActivePure } = useSessionGrouping({
  sessions: computed(() => props.sessions),
  workspaces: computed(() => props.workspaces),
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
  isSectionOpen,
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
    // 行内重命名的入口就是菜单项，没有可拦截的行点击冒泡。
    startEdit(session);
  },
  onRenameSession: (id: string, name: string) => emit('renameSession', id, name),
  onTogglePin: (id: string) => emit('togglePin', id),
  onSplitSession: (id: string, direction: SplitDirection) => emit('splitSession', id, direction),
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

/** `workspaceTree` 插槽 props（对外契约，6 项）。 */
const treeSlotProps = computed<SidebarTreeSlotProps>(() => ({
  groups: treeGroups.value,
  activeSessionId: props.activeSubSessionId == null ? props.activeSessionId : String(props.activeSubSessionId),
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
  splitPaneSessionIds: props.splitSessionIds ?? [],
  isDark: isDark.value,
  workspacesLoading: props.workspacesLoading === true,
  limitSessions,
  isFullyExpanded,
  toggleFullyExpanded,
  isSectionOpen,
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

/** `sidebarFooter` 插槽 props（对外契约，2 项）+ 默认实现的同一份 props。 */
const footerSlotProps = computed<SidebarFooterSlotProps>(() => ({
  isDark: isDark.value,
  onOpenSettings: () => emit('openSettings')
}));

/**
 * 侧栏不再自带窗口 chrome（折叠按钮 + 应用菜单条已上移到横跨全屏的 `ChatTopBar`）：
 * 收起后整列宽度为 0，菜单没地方放，位置也不该跟着侧栏宽度跑，所以整套入口归顶栏管。
 */

const asideRef = ref<HTMLElement | null>(null);
const {settle: settleSidebarSlide} = useSidebarSlide(
  () => props.isCollapsed,
  sliding => emit('slideChange', sliding),
);

/** 只认 aside 自己的 width 过渡落定：按钮配色、表面层背景等过渡事件同样会冒泡到根节点。 */
const handleSlideEnd = (event: TransitionEvent): void => {
  if (event.target === asideRef.value && event.propertyName === 'width') settleSidebarSlide();
};

onMounted(() => {
  installClickOutside();
});

onBeforeUnmount(() => {
  disposeClickOutside();
  disposeSearch();
  disposeSearchSlide();
});

</script>

<template>
  <aside
    ref="asideRef"
    data-slot="sidebar"
    :class="[
      // 侧栏是整列独立面板，但**表面**让开条带：底色与虚化都在下面的表面层上，从条带下沿起铺。
      // 条带那 36px 由聊天页那层全宽条带表面统一铺，两边同款不叠加 —— 叠了就是两层玻璃，
      // 侧栏右缘会变成一条横穿顶栏的线。
      // 收起 = **整列隐藏**（宽 0，内容靠 overflow 裁掉），不再留一条 64px 图标条：
      // 会话栏一收起就彻底让位给对话区。因此整棵侧栏树里都没有「收起态排版」这种东西，
      // 宽度动画只管推进裁切窗口。
      'relative shrink-0 overflow-hidden transition-[width] duration-300 ease-[cubic-bezier(0.16,1,0.3,1)] z-30 select-none',
      'h-full text-lx-primary-soft',
      isCollapsed ? 'w-0' : 'w-64'
    ]"
    @transitionend="handleSlideEnd"
  >
    <!-- 表面层：铺在整列背后，顶端从条带下沿开始（.lx-titlebar-offset-top）。
         虚化必须挂在这一层，不能挂 aside —— backdrop-filter 会给 fixed 后代造包含块，
         挂在外层时任何 fixed 子元素都会以侧栏而非视口为原点错位。
         宽度靠 inset-x-0 跟随 aside 的宽度动画，不用自己再写一条过渡。
         右上角不收圆：圆角在聊天列那一侧做（ChatView 的 chat-column-corner-cove）。 -->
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
    <!-- 表面槽位的宿主边界：整列（含插件接管的表面）从条带下沿起铺，条带上那 36px 只归聊天页那层
         全宽条带表面。边界必须落在 <SlotOutlet> 外面 —— `single` 槽位是把默认内容整个替换掉，
         约束写进默认内容等于没有约束：插件根节点只要 height:100%，表面就从窗口最顶端起铺，
         半透明表面与右缘竖线会横穿顶栏。
         宽度也在这层定：展开/收起只切裁切窗口（256 ↔ 0），不重排插件表面与内容。 -->
    <div class="h-full lx-titlebar-inset w-64">
    <SlotOutlet name="conversation.sidebar.surface" kind="single" :owner="{ isCollapsed, isDark }">
    <!-- 固定宽度画布：内容永远按展开宽度（256px）排版，外层 0 ↔ 256 的宽度动画只推进裁切窗口：
         收起时整列滑出窗口，展开瞬间也不会文字重新折行挤压。 -->
    <div class="relative h-full flex flex-col">
    <!-- 本列内容从条带下沿起排（外层 lx-titlebar-inset 提供）：条带里那一行归顶栏所有，折叠按钮与
         应用菜单都在 `ChatTopBar` 里，不随侧栏宽度移动。 -->

    <!-- Logo 行：内容区第一行（条带下方），左对齐，**纯展示**。
         它曾经整行都是新会话入口，现在入口下移到下方的两个整宽按钮，Logo 不再可点：
         同一区域并排放两个语义相同的入口会让人猜「点哪个才算新建」。 -->
    <div class="shrink-0 px-3 pt-1 pb-2 flex items-center">
      <div class="flex items-center gap-2 p-1">
        <img :src="logoUrl" alt="LingXi" class="h-8 w-8 object-contain drop-shadow-sm" />
        <span
          class="font-bold text-base tracking-tight text-lx-primary dark:text-lx-primary-soft"
        >
          LingXi
        </span>
      </div>
    </div>

    <!-- 主入口按钮组（新建会话 / 定时任务）：整宽 + 文字居中，作为侧栏的一级动作。 -->
    <div class="shrink-0 px-3 pb-2 space-y-1">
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
    <div class="px-4 pt-3 pb-1 flex items-center justify-between shrink-0 text-lx-muted">
      <span class="font-medium text-xs tracking-tight">{{ t('chat.sidebar.workspace') }}</span>
      <div class="flex items-center gap-1">
        <!-- Search / Filter Icon -->
        <button
          @click="toggleSearch"
          data-testid="sidebar-search-toggle"
          :aria-expanded="isFilterOpen"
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

    <!-- 搜索栏与工作区列表共用裁切容器：搜索栏展开/收起走 GPU FLIP 位移，避免逐帧改 height 触发整棵侧栏重排掉帧。 -->
    <div class="flex-1 min-h-0 flex flex-col overflow-hidden">
    <!-- Filter Search Input Box -->
    <div v-if="isSearchBoxMounted" ref="searchDrawerRef" class="px-3 pb-1.5 shrink-0">
      <div class="relative flex items-center">
        <LxInput
          ref="searchInputRef"
          v-model="filterQuery"
          data-slot="sidebar-filter-input"
          data-testid="sidebar-search-input"
          size="sm"
          :placeholder="t('chat.sidebar.searchWorkspacePlaceholder')"
          class="w-full pr-6"
          @keydown="handleSearchInputKeydown"
        />
        <button
          v-if="filterQuery"
          type="button"
          data-testid="sidebar-search-clear"
          :title="t('chat.sidebar.searchClear')"
          :aria-label="t('chat.sidebar.searchClear')"
          class="absolute right-1.5 p-0.5 rounded text-lx-faint hover:text-lx-primary transition-colors cursor-pointer"
          @click="clearSearchQuery"
        >
          <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12"/>
          </svg>
        </button>
      </div>
    </div>

    <!-- Workspaces List / Search Results (Scrollable Area) -->
    <!-- `flex flex-col`：让工作区树能撑满可视高度，批量操作条靠 `mt-auto` 真正停在底部；
         不这么做的话内容不足时 sticky 元素只能停在内容末尾，离底栏还差一截。 -->
    <div ref="scrollListRef" class="flex-1 min-h-0 overflow-y-auto px-2 py-1 space-y-0.5 scrollbar-thin flex flex-col">
      <div v-if="isSearching" data-testid="sidebar-search-results" class="space-y-0.5 py-0.5">
        <div
          v-if="isSearchLoading"
          data-testid="sidebar-search-loading"
          class="px-2.5 py-4 text-center text-xs text-lx-faint select-none"
        >
          {{ t('chat.sidebar.searchLoading') }}
        </div>
        <div
          v-else-if="searchError"
          data-testid="sidebar-search-error"
          class="px-2.5 py-4 text-center text-xs text-lx-danger select-none"
        >
          {{ searchError }}
        </div>
        <div
          v-else-if="searchResults.length === 0"
          data-testid="sidebar-search-empty"
          class="px-2.5 py-6 text-center text-xs text-lx-faint select-none"
        >
          {{ t('chat.sidebar.searchEmpty') }}
        </div>
        <template v-else>
          <button
            v-for="hit in searchResults"
            :key="hit.session.id"
            type="button"
            data-testid="sidebar-search-result-item"
            :data-session-id="hit.session.id"
            :data-match-type="hit.matchType"
            :class="[
              'w-full flex flex-col gap-0.5 px-2.5 py-2 rounded-lg text-left transition-colors cursor-pointer',
              String(hit.session.id) === String(props.activeSessionId)
                ? 'bg-lx-surface-active text-lx-primary'
                : 'text-lx-secondary hover:bg-lx-surface-hover hover:text-lx-primary'
            ]"
            @click="emit('selectSearchResult', hit, trimmedQuery)"
          >
            <div class="flex items-center gap-2 min-w-0">
              <span class="flex-1 min-w-0 truncate text-xs font-medium">
                {{ hit.session.title || t('session.newConversation') }}
              </span>
              <span
                v-if="hit.session.externalPeerKey"
                data-testid="session-external-badge"
                :title="externalSessionBadgeTitle(hit.session)"
                class="flex shrink-0 items-center text-lx-muted"
              >
                <svg class="w-3 h-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path v-for="(d, idx) in EXTERNAL_SESSION_PATHS" :key="idx" :d="d" />
                </svg>
              </span>
              <span
                v-if="hit.session.branchSourceSessionId != null"
                data-testid="session-branch-badge"
                :title="t('chat.sidebar.branchBadge')"
                class="flex shrink-0 items-center text-lx-accent"
              >
                <svg class="w-3 h-3" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
                  <path :d="BRANCH_PATH" />
                </svg>
              </span>
              <span
                v-if="hit.session.isPinned === true"
                data-testid="session-pin-badge"
                :title="t('chat.sidebar.pinnedBadge')"
                class="flex shrink-0 items-center text-lx-warning"
              >
                <svg class="w-3 h-3" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
                  <path :d="PIN_PATH" />
                </svg>
              </span>
              <SessionStateIndicator
                :session="hit.session"
                :active="String(hit.session.id) === String(props.activeSessionId)"
              />
              <span
                data-testid="sidebar-search-match-badge"
                class="shrink-0 rounded px-1.5 py-0.5 text-[10px] leading-none bg-lx-surface-sunken text-lx-muted"
              >
                {{
                  hit.matchedMessageIds.length > 0
                    ? t('chat.sidebar.searchMatchMessages', { count: hit.matchedMessageIds.length })
                    : t('chat.sidebar.searchMatchTitle')
                }}
              </span>
            </div>
            <span
              v-if="resolveWorkspaceLabel(hit.session)"
              class="truncate text-[11px] text-lx-faint"
            >
              {{ resolveWorkspaceLabel(hit.session) }}
            </span>
          </button>
        </template>
      </div>
      <template v-else>
        <slot name="workspaceTree" v-bind="treeSlotProps">
          <SlotOutlet name="sidebar.workspaceTree" kind="single" :owner="treeSlotProps">
            <component :is="injectedTree" v-if="injectedTree && !isDefaultTree" v-bind="treeSlotProps" />
            <SidebarWorkspaceTree v-else v-bind="treeDefaultProps" />
          </SlotOutlet>
        </slot>
      </template>
    </div>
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
    </div>
  </aside>
</template>
