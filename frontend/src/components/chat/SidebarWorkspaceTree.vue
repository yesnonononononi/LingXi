<script setup lang="ts">
/**
 * 【内部接口 · 无兼容承诺】Sidebar 工作区树的**默认实现**。
 *
 * <p><b>为什么内部 props 这么宽（25 项）：</b>本组件是「把 Sidebar 的一段模板抽成函数」，
 * 它不是对外契约。对外契约是 `SidebarTreeSlotProps`（7 项，见 types/sidebarSlots.ts），
 * 宿主注册本组件时走的是内部接口；**替换实现只能收到对外契约**，拿不到这里的任何内部状态。
 * 这正是设计文档 §7.0 的方案③（两套接口），也因此本文件**不做** provide/inject 内部上下文——
 * 那会给替换实现留后门，让契约形同虚设。</p>
 *
 * <p><b>模板逐字迁移：</b>`<template>` 内容是从 `Sidebar.vue` 原 253–639 行原样切出来的，
 * 唯一改动是给两个根节点加了 `data-slot="workspace-tree"`（属性不参与渲染）。
 * 因此 `emit('selectSession', …)` 这类原始写法被保留 —— 下面提供一个同名 `emit` 垫片转调到
 * `props.actions`，保证「一个语义只有一个实现点」。</p>
 *
 * <p><b>为什么 `editingTitle` 传的是 `Ref`：</b>原模板用 `v-model="editingTitle"` 双向绑定
 * 重命名输入框，而该 ref 的所有者是父组件的 `useSidebarActions`。改成受控 prop 必须改写模板
 * （`v-model` → `:value` + `@input`），会破坏"逐字迁移"的可审计性；因此内部接口直接传 Ref，
 * 并在文件头显式声明这一约定（仅限内部，不对替换实现开放）。给 `SidebarSessionRow` 时改走
 * `v-model:editingTitle`：模板里 ref 会自动解包，当 prop 传进去只剩字符串快照，输入框就改不动了。</p>
 *
 * <p><b>会话分支展开态已下沉（2026-11 修正）：</b>原实现用组件内的"折叠集合"（默认不在集合里
 * ⇒ 默认展开）驱动子会话分支，导致每次打开侧边栏都是满屏展开的子代理树。现在改由
 * `composables/sidebar/useSessionBranchExpansion` 提供「默认折叠 + 仅自动展开激活分支 + 手动覆盖优先」
 * 的语义，本组件只负责把 `isBranchExpanded / toggleBranch / setBranchExpanded` 绑到模板上（亮色箭头与
 * BranchedMenu 的 `toggleChild` 共用同一份状态，避免两条渲染路径各记一份）。</p>
 */
import {computed, type Ref} from 'vue';
import type {BranchedMenuChild, BranchedMenuItem} from '../common/BranchedMenu.vue';
import BranchedMenu from '../common/BranchedMenu.vue';
import SessionStateIndicator from './SessionStateIndicator.vue';
import SidebarSessionRow from './SidebarSessionRow.vue';
import SessionPinButton from './SessionPinButton.vue';
import CollapseTransition from '../common/CollapseTransition.vue';
import {t} from '../../i18n';
import {SESSION_VISIBLE_LIMIT} from '../../composables/sidebar/useSessionVisibility';
import {isSessionActive} from '../../utils/session';
import {useSessionBranchExpansion} from '../../composables/sidebar/useSessionBranchExpansion';
import type {ProjectGroup} from '../../composables/sidebar/useSessionGrouping';
import type {ChatSession, WorkspaceVO} from '../../types/chat';
import type {SidebarTreeActions} from '../../types/sidebarSlots';
import LxInput from '../common/LxInput.vue';

defineOptions({ inheritAttrs: false });

/**
 * 内部 props（**无兼容承诺**，随内部重构自由变动）。
 *
 * <p>与对外 `SidebarTreeSlotProps` 的差别：这里给的是组件内既有的 composable 产物与原始 handler，
 * 好让模板能逐字迁移；对外契约给的是装配后的语义模型（`groups`）。两者的唯一联系是
 * `actions`（同一个对象，保证两条路径的行为不会分叉）。</p>
 */
export interface SidebarWorkspaceTreeInternalProps {
  /** `useSessionGrouping` 的领域分组（含会话全量，组内置顶会话排最前）。 */
  readonly projectGroups: ProjectGroup[];
  /** 未归属任何工作区的会话（「历史对话」分区）。 */
  readonly unassignedSessions: ChatSession[];
  /** `useWorkspaceExpansion` 的展开态（按 workspace id 字符串键控）。 */
  readonly expandedWorkspaces: Record<string, boolean>;
  /** `useSessionVisibility` 产出的 BranchedMenu 数据（暗色分支）。 */
  readonly branchedMenuItems: BranchedMenuItem[];
  readonly branchedOpenIndices: number[];
  /** 行内重命名：正在编辑的会话 id。 */
  readonly editingSessionId: string | null;
  /** 行内重命名的输入值。传 Ref 是为了让 `v-model` 在原模板里保持原样（见文件头）。 */
  readonly editingTitle: Ref<string>;
  /** 当前打开三点菜单的 workspace id。 */
  readonly activeMenuWorkspaceId: string | null;
  readonly activeSessionId: string | null;
  readonly activeSubSessionId?: string | null;
  readonly isCollapsed: boolean;
  readonly isDark: boolean;
  /** 工作区列表是否仍在加载：为真时渲染骨架屏，不渲染分区与空态。 */
  readonly workspacesLoading: boolean;
  /** `useSessionVisibility.limitSessions`：按上限截断（供 v-for 直接使用）。 */
  readonly limitSessions: (key: string, sessions: ChatSession[]) => ChatSession[];
  readonly isFullyExpanded: (key: string) => boolean;
  readonly toggleFullyExpanded: (key: string) => void;
  readonly toggleWorkspaceExpand: (wsId: string | number) => void;
  readonly isWorkspaceActive: (ws: WorkspaceVO) => boolean;
  readonly handleSelectWorkspace: (ws: WorkspaceVO) => void;
  readonly handleNewSessionInProject: (ws: WorkspaceVO, event: Event) => void;
  readonly toggleProjectMenu: (wsId: string | number, event: Event) => void;
  readonly handleDeleteProject: (ws: WorkspaceVO, event: Event) => Promise<void>;
  readonly startEdit: (session: ChatSession, event: Event) => void;
  readonly saveEdit: (session: ChatSession, event: Event) => void;
  readonly handleBranchedSelect: (value: string, item: BranchedMenuChild | BranchedMenuItem) => void;
  readonly handleBranchedToggle: (index: number, isOpen: boolean) => void;
  /** 语义动作集合：`emit` 垫片转调它，保证「一个语义只有一个实现点」。 */
  readonly actions: SidebarTreeActions;
}

const props = defineProps<SidebarWorkspaceTreeInternalProps>();


// 重命名输入框的双向绑定：`editingTitle` 的所有者是父组件的 useSidebarActions。
// 直接持有同一个 Ref（脚本作用域不会自动解包），模板 `v-model="editingTitle"` 才能写回 .value。
// 说明：这条不能改成 props 解构 —— 解构后 v-model 会编译成对只读 props 赋值。
const editingTitle = props.editingTitle;

// 同名局部别名：让模板保持逐字迁移（零改名）。
// **值必须包成 computed**：props 变化时纯常量不会跟着变（实测事故：`isDark` 固定为初始值
// ⇒ 亮色下仍渲染 BranchedMenu 暗色分支）。computed 在模板里会被自动解包，读取写法不变。
const projectGroups = computed(() => props.projectGroups);
const unassignedSessions = computed(() => props.unassignedSessions);
const expandedWorkspaces = computed(() => props.expandedWorkspaces);

// 会话分支（子代理）展开态：默认折叠，只有「当前激活分支」自动展开，手动操作写成覆盖记录。
// 逻辑下沉到 composables/sidebar/useSessionBranchExpansion.ts（可脱离组件单测）。
const activeSessionId = computed(() => props.activeSessionId);
const activeSubSessionIdOf = computed(() => props.activeSubSessionId ?? null);
/** 全量会话：激活的是子会话时，要靠它反查所属根会话才能自动展开对应分支。 */
const allSessions = computed(() => [
  ...projectGroups.value.flatMap(group => group.sessions),
  ...unassignedSessions.value
]);
const {isBranchExpanded, setBranchExpanded, toggleBranch} = useSessionBranchExpansion({
  sessions: allSessions,
  activeSessionId,
  activeSubSessionId: activeSubSessionIdOf
});
const branchedMenuItems = computed(() => props.branchedMenuItems.map(group => ({...group,
  children: group.children?.map(session => ({...session, expanded: isBranchExpanded(session.value)})),
})));
const branchedOpenIndices = computed(() => props.branchedOpenIndices);
const editingSessionId = computed(() => props.editingSessionId);
const activeMenuWorkspaceId = computed(() => props.activeMenuWorkspaceId);
const isCollapsed = computed(() => props.isCollapsed);
const isDark = computed(() => props.isDark);
// 函数类 props 只做透传，身份稳定，不需要包 computed。
const limitSessions = props.limitSessions;
const isFullyExpanded = props.isFullyExpanded;
const toggleFullyExpanded = props.toggleFullyExpanded;
const toggleWorkspaceExpand = props.toggleWorkspaceExpand;
const isWorkspaceActive = props.isWorkspaceActive;
const handleSelectWorkspace = props.handleSelectWorkspace;
const handleNewSessionInProject = props.handleNewSessionInProject;
const toggleProjectMenu = props.toggleProjectMenu;
const handleDeleteProject = props.handleDeleteProject;
const startEdit = props.startEdit;
const saveEdit = props.saveEdit;
const handleBranchedSelect = props.handleBranchedSelect;
const handleBranchedToggle = props.handleBranchedToggle;

/**
 * 加载骨架的行宽（占行内容宽百分比）：只要错落感，不追求逐行复刻。
 *
 * <p>骨架行的外壳照抄**真实行**的类名，两套渲染路径各按各的实测尺寸走：
 * 暗色是 `BranchedMenu` 头部行（行 x=22 / 高 28.8 / 14×14 图标在 x=28 / 文字 50 起），
 * 亮色是分组行（行 x=8 / 高 31 / 12px 折叠箭头 + 16×16 文件夹图标 / 文字 58 起）。
 * 不这么做的话，骨架切到内容时横竖各跳一下。</p>
 */
const SKELETON_WIDTHS = ['56%', '44%', '52%', '38%'] as const;
/** 骨架行数：整屏工作区常见 3~4 个，多了反而像加载失败在刷屏。 */
const SKELETON_ROWS = [1, 2, 3, 4] as const;
/** 第 row 行的骨架条宽度：按行序循环取值，避免四行一样宽。 */
const skeletonWidth = (row: number): string => SKELETON_WIDTHS[(row - 1) % SKELETON_WIDTHS.length];

/**
 * 分组行（folder 项）点击：**只切换展开态**。
 *
 * <p>不能接 `handleSelectWorkspace`：那是「用户主动切项目」语义，会走
 * `switchWorkspaceTo` → `ensureDraftSession` 建出一条草稿会话并抢走 `localActiveId`。
 * 展开态下的分组行左侧是展开箭头，用户点它只是想看/收起组内会话，被切到一个空白新会话
 * 属于凭空造状态（同一行还按点击位置分裂成两种语义，表现为「点 folder 有概率触发新会话」）。
 * 切项目只有显式入口：行尾 `+`（该项目新建会话）、顶部项目下拉、收起态图标。</p>
 */
const toggleGroupExpand = (workspace: WorkspaceVO): void => {
  if (workspace.id != null) toggleWorkspaceExpand(workspace.id);
};

/**
 * 会话行动作集合：全部转调 `actions`（侧栏唯一的 emit 出口）与父组件的重命名处理器。
 * 行组件只拿到这些回调，拿不到 `emit` —— 与树内容区的「唯一行为入口」约束一致。
 */
const rowHandlers = {
  onSelect: (id: string) => props.actions.onSelectSession(id),
  onStartEdit: startEdit,
  onSaveEdit: saveEdit,
  onDelete: (id: string) => props.actions.onDeleteSession(id),
  onTogglePin: (id: string) => props.actions.onTogglePin(id)
};

/** 原模板里出现过的 emit 事件（只有这两个，多的名字属于迁移错误）。 */
interface TreeEmitShim {
  (e: 'selectSession', id: string): void;
  (e: 'deleteSession', id: string): void;
}

/**
 * `emit` 垫片：把原模板里的 `emit('selectSession' | 'deleteSession', …)` 转调到 `props.actions`。
 *
 * <p>为什么不做成"改成调用 actions"的模板改写：那会改动 5 处模板行，破坏"逐字迁移"的可审计性；
 * 垫片只有一处实现，且未知名直接抛错（迁移漏事件时会在开发期立刻暴露，而不是静默失效）。</p>
 */
const emitShim = (event: string, ...args: readonly unknown[]): void => {
  if (event === 'selectSession') {
    props.actions.onSelectSession(String(args[0]));
    return;
  }
  if (event === 'deleteSession') {
    props.actions.onDeleteSession(String(args[0]));
    return;
  }
  throw new Error(`SidebarWorkspaceTree: 未支持的 emit 事件「${event}」（模板与本组件契约不一致）`);
};
const emit = emitShim as TreeEmitShim;
</script>

<template>
      <!-- Collapsed view for icons -->
      <div v-if="isCollapsed" class="space-y-1 py-1" data-slot="workspace-tree">
        <!-- 收起态：工作区列表还在路上时给三枚方形占位，避免「一片空白」被读成没有项目 -->
        <template v-if="workspacesLoading">
          <div
            v-for="index in 3"
            :key="`ws-skeleton-${index}`"
            data-slot="workspace-skeleton"
            class="p-2 flex items-center justify-center"
            aria-hidden="true"
          >
            <span class="lx-skeleton block h-4 w-4 rounded-md" />
          </div>
        </template>
        <template v-else>
        <div
          v-for="group in projectGroups"
          :key="group.workspace.id"
          @click="handleSelectWorkspace(group.workspace)"
          data-slot="workspace-row"
          :data-active="isWorkspaceActive(group.workspace) ? 'true' : undefined"
          :class="[
            'p-2 rounded-xl flex items-center justify-center cursor-pointer transition',
            isWorkspaceActive(group.workspace)
              ? 'bg-lx-accent-soft text-lx-accent'
              : 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-secondary'
          ]"
          :title="group.workspace.name || group.workspace.workDir"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
          </svg>
        </div>
        </template>
      </div>

      <!-- Expanded Workspace Tree View -->
      <div v-else class="space-y-0.5" data-slot="workspace-tree">
        <!-- 加载中：两个分区都还没有权威内容，用骨架占位，不把「还没到」渲染成「分区是空的」。
             骨架行照抄真实行的外壳类名，两套主题各对齐各的实测尺寸（见 SKELETON_WIDTHS 注释）。 -->
        <div v-if="workspacesLoading" data-slot="workspace-skeleton" role="status" aria-busy="true">
          <span class="sr-only">{{ t('chat.sidebar.workspaceLoading') }}</span>
          <div v-if="isDark" class="py-1 pl-3.5" aria-hidden="true">
            <div v-for="row in SKELETON_ROWS" :key="`ws-skeleton-${row}`" class="flex items-center gap-2 h-[29px] px-1.5">
              <span class="lx-skeleton h-3.5 w-3.5 shrink-0 rounded-md" />
              <span class="lx-skeleton h-3 rounded-md" :style="{ width: skeletonWidth(row) }" />
            </div>
          </div>
          <div v-else class="space-y-0.5" aria-hidden="true">
            <div v-for="row in SKELETON_ROWS" :key="`ws-skeleton-${row}`" class="rounded-lg">
              <div class="flex items-center gap-1.5 px-2.5 h-[31px]">
                <span class="lx-skeleton h-3 w-3 shrink-0 rounded" />
                <span class="lx-skeleton h-4 w-4 shrink-0 rounded-md" />
                <span class="lx-skeleton h-4 rounded-md" :style="{ width: skeletonWidth(row) }" />
              </div>
            </div>
          </div>
        </div>

        <!-- Empty State if no workspaces and no unassigned sessions -->
        <div v-else-if="projectGroups.length === 0 && unassignedSessions.length === 0" class="px-2 py-6 text-center text-xs text-lx-faint select-none">
                    {{ t('chat.sidebar.noWorkspace') }}
        </div>

        <!-- Dark Mode: 使用 BranchedMenu 树形分支结构渲染 -->
        <div v-else-if="isDark" class="py-1">
          <BranchedMenu
            :items="branchedMenuItems"
            :active="activeSubSessionId || activeSessionId || ''"
            :openIndices="branchedOpenIndices"
            :lineWidth="1.2"
            :rowHeight="34"
            :indent="36"
            :trunk="14"
            :radius="8"
            :fontSize="13"
            className="w-full"
            @select="handleBranchedSelect"
            @toggle="handleBranchedToggle"
            @toggleChild="setBranchExpanded"
          >
            <!-- Header Prefix: 文件夹图标 -->
            <template #header-prefix="{ item }">
              <svg
                class="w-3.5 h-3.5 shrink-0 transition-colors"
                :class="item.raw && isWorkspaceActive(item.raw) ? 'text-lx-primary-soft' : 'text-lx-faint'"
                fill="none"
                stroke="currentColor"
                viewBox="0 0 24 24"
              >
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
              </svg>
            </template>

            <!-- Header Label: 标题 -->
            <template #header-label="{ item }">
              <span
                class="truncate text-xs tracking-wide"
                :class="item.raw && isWorkspaceActive(item.raw) ? 'text-lx-primary font-medium' : ''"
              >
                {{ item.label }}
              </span>
            </template>

            <!-- Header Actions: 工作区操作与新建会话 -->
            <template #header-actions="{ item }">
              <div v-if="item.raw" class="flex items-center gap-1 shrink-0">
                <div class="relative">
                                    <button
                    @click="toggleProjectMenu(item.raw.id, $event)"
                    class="p-0.5 rounded opacity-0 group-hover/head:opacity-80 hover:opacity-100 hover:text-lx-primary-soft transition cursor-pointer"
                    :title="t('chat.sidebar.workspaceActions')"
                  >
                    <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                      <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 5v.01M12 12v.01M12 19v.01M12 6a1 1 0 110-2 1 1 0 010 2zm0 7a1 1 0 110-2 1 1 0 010 2zm0 7a1 1 0 110-2 1 1 0 010 2z" />
                    </svg>
                  </button>

                  <!-- Context Menu Floating Panel -->
                  <Transition
                    enter-active-class="transition duration-150 ease-out"
                    enter-from-class="opacity-0 scale-95 translate-y-1"
                    enter-to-class="opacity-100 scale-100 translate-y-0"
                    leave-active-class="transition duration-100 ease-in"
                    leave-from-class="opacity-100 scale-100 translate-y-0"
                    leave-to-class="opacity-0 scale-95 translate-y-1"
                  >
                    <div
                      v-if="activeMenuWorkspaceId === String(item.raw.id)"
                      data-slot="tree-menu"
                      class="absolute right-0 top-6 w-32 py-1 rounded-xl border border-lx-border-subtle lx-material-popover text-lx-secondary z-50 text-xs"
                    >
                      <button
                                                @click="handleDeleteProject(item.raw, $event)"
                        class="w-full text-left px-3 py-1.5 hover:bg-lx-danger/10 text-lx-danger transition-colors flex items-center gap-1.5 cursor-pointer"
                      >
                        <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
                        </svg>
                        <span>{{ t('chat.sidebar.deleteWorkspaceLabel') }}</span>
                      </button>
                    </div>
                  </Transition>
                </div>

                <button
                                    @click="handleNewSessionInProject(item.raw, $event)"
                  class="p-0.5 rounded opacity-0 group-hover/head:opacity-80 hover:opacity-100 hover:text-lx-primary transition cursor-pointer"
                  :title="t('chat.sidebar.newSessionInWorkspace')"
                >
                  <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
                  </svg>
                </button>
              </div>
            </template>

            <!-- Item Label: 会话标题或行内编辑器 -->
            <template #item-label="{ item }">
              <div class="flex-1 truncate min-w-0 pr-1">
                <LxInput
                  v-if="!item.ownerSessionId && editingSessionId === item.value"
                  v-model="editingTitle"
                  @blur="saveEdit(item.raw, $event)"
                  @keyup.enter="saveEdit(item.raw, $event)"
                  @click.stop
                  variant="plain"
                  size="sm"
                  class="w-full px-0.5"
                  autoFocus
                />
                <span v-else class="block truncate" :title="item.label">{{ item.label }}</span>
              </div>
            </template>

            <!-- Item Actions: 置顶、重命名与删除 -->
            <template #item-actions="{ item }">
              <SessionStateIndicator v-if="item.raw" :session="item.raw" :active="String(item.raw.id) === (item.ownerSessionId ? activeSubSessionId : activeSessionId)" />
              <!-- 子会话跟随根会话置顶，没有自己的入口（后端也会拒绝）。 -->
              <SessionPinButton
                v-if="item.raw && !item.ownerSessionId"
                :pinned="item.raw.isPinned === true"
                @toggle="actions.onTogglePin(String(item.raw.id))"
              />
              <div
                v-if="item.raw && !item.ownerSessionId && editingSessionId !== item.value"
                class="hidden group-hover/kid:flex items-center gap-1 opacity-70 shrink-0"
                @click.stop
              >
                                <button
                  @click.stop="startEdit(item.raw, $event)"
                  class="p-0.5 hover:text-lx-primary transition cursor-pointer"
                  :title="t('chat.sidebar.rename')"
                >
                  <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
                  </svg>
                </button>
                                <button
                  :disabled="isSessionActive(item.raw, { activeSessionId })"
                  @click.stop="isSessionActive(item.raw, { activeSessionId }) ? undefined : emit('deleteSession', item.value)"
                  :class="[
                    'p-0.5 transition',
                    isSessionActive(item.raw, { activeSessionId })
                      ? 'opacity-30 cursor-not-allowed text-lx-faint'
                      : 'hover:text-lx-danger-hover cursor-pointer'
                  ]"
                  :title="isSessionActive(item.raw, { activeSessionId }) ? t('chat.sidebar.deleteSessionActiveBlocked') : t('common.remove')"
                >
                  <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
                  </svg>
                </button>
              </div>
            </template>
          </BranchedMenu>
        </div>

        <!-- Light Mode: 既有会话列表渲染 -->
        <div v-else class="space-y-0.5">
          <!-- Each Workspace Group Item -->
          <div
            v-for="group in projectGroups"
            :key="group.workspace.id"
            data-slot="workspace-group"
            class="rounded-lg transition-colors"
          >
            <!-- Workspace Row (Folder Icon + Name)：整行只有一个语义——展开/折叠（见 toggleGroupExpand） -->
            <div
              @click="toggleGroupExpand(group.workspace)"
              data-slot="workspace-row"
              :data-active="isWorkspaceActive(group.workspace) ? 'true' : undefined"
              :class="[
                'group relative flex items-center justify-between px-2.5 py-1.5 rounded-lg cursor-pointer text-xs transition-colors',
                isWorkspaceActive(group.workspace)
                  ? 'bg-lx-accent-soft text-lx-accent font-medium'
                  : 'text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover'
              ]"
            >
              <!-- Left: Chevron Indicator + Folder Icon + Workspace Name（点击冒泡到整行，不另挂处理器） -->
              <div class="flex items-center gap-1.5 truncate min-w-0 pr-1">
                <svg
                  class="w-3 h-3 shrink-0 transition-transform duration-200 text-lx-muted group-hover:text-lx-tertiary"
                  :class="expandedWorkspaces[String(group.workspace.id)] ? 'rotate-90' : 'rotate-0'"
                  fill="none"
                  stroke="currentColor"
                  viewBox="0 0 24 24"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
                </svg>
                <svg
                  class="w-4 h-4 shrink-0 transition-colors text-lx-muted group-hover:text-lx-tertiary"
                  fill="none"
                  stroke="currentColor"
                  viewBox="0 0 24 24"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
                </svg>
                <span class="truncate">{{ group.workspace.name || group.workspace.workDir }}</span>
              </div>

              <!-- Right: Three Dots Menu ⋮ and New Chat + -->
              <div class="flex items-center gap-1 shrink-0">
                <!-- Three Dots Context Menu ⋮ -->
                <div class="relative">
                  <button
                    @click="toggleProjectMenu(group.workspace.id!, $event)"
                                        :class="[
                      'p-0.5 rounded transition-opacity cursor-pointer',
                      isWorkspaceActive(group.workspace) ? 'opacity-80 hover:opacity-100' : 'opacity-0 group-hover:opacity-80 hover:opacity-100',
                      'hover:text-lx-primary'
                    ]"
                    :title="t('chat.sidebar.workspaceActions')"
                  >
                    <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                      <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 5v.01M12 12v.01M12 19v.01M12 6a1 1 0 110-2 1 1 0 010 2zm0 7a1 1 0 110-2 1 1 0 010 2zm0 7a1 1 0 110-2 1 1 0 010 2z" />
                    </svg>
                  </button>

                  <!-- Context Menu Floating Panel -->
                  <Transition
                    enter-active-class="transition duration-150 ease-out"
                    enter-from-class="opacity-0 scale-95 translate-y-1"
                    enter-to-class="opacity-100 scale-100 translate-y-0"
                    leave-active-class="transition duration-100 ease-in"
                    leave-from-class="opacity-100 scale-100 translate-y-0"
                    leave-to-class="opacity-0 scale-95 translate-y-1"
                  >
                    <div
                      v-if="activeMenuWorkspaceId === String(group.workspace.id)"
                      data-slot="tree-menu"
                      class="absolute right-0 top-6 w-32 py-1 rounded-xl border lx-material-popover border-lx-border text-lx-secondary z-50 text-xs"
                    >
                      <button
                                                @click="handleDeleteProject(group.workspace, $event)"
                        class="w-full text-left px-3 py-1.5 hover:bg-lx-danger/10 text-lx-danger transition-colors flex items-center gap-1.5 cursor-pointer"
                      >
                        <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
                        </svg>
                        <span>{{ t('chat.sidebar.deleteWorkspaceLabel') }}</span>
                      </button>
                    </div>
                  </Transition>
                </div>

                <!-- + New Chat in this Workspace -->
                <button
                                    @click="handleNewSessionInProject(group.workspace, $event)"
                  :class="[
                    'p-0.5 rounded transition-opacity cursor-pointer',
                    isWorkspaceActive(group.workspace) ? 'opacity-80 hover:opacity-100' : 'opacity-0 group-hover:opacity-80 hover:opacity-100',
                    'hover:text-lx-accent-hover'
                  ]"
                  :title="t('chat.sidebar.newSessionInWorkspace')"
                >
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
                  </svg>
                </button>
              </div>
            </div>

            <!-- Sessions under this Workspace -->
            <CollapseTransition>
              <div v-if="expandedWorkspaces[String(group.workspace.id)] && group.sessions.length > 0">
                <div class="pl-4 pr-1 py-0.5 space-y-0.5">
                  <!--
                    TransitionGroup 承担「pin 之后置顶会话滑到组首」的位移动画（FLIP move）。
                    每行多包一层 div：SidebarSessionRow 的根有两个（行 + 分支子会话折叠容器），
                    移动类只能落在一个元素上，否则 move 动画加不上去。
                  -->
                  <TransitionGroup tag="div" name="session-move" class="space-y-0.5" data-slot="session-rows">
                    <div v-for="session in limitSessions(String(group.workspace.id), group.sessions)" :key="session.id">
                      <SidebarSessionRow
                        :session="session"
                        :activeId="activeSessionId"
                        :activeSubSessionId="activeSubSessionId"
                        :editingSessionId="editingSessionId"
                        v-model:editingTitle="editingTitle"
                        :isBranchExpanded="isBranchExpanded"
                        :toggleBranch="toggleBranch"
                        v-bind="rowHandlers"
                      />
                    </div>
                  </TransitionGroup>

                  <!-- 展开显示 / 收起 -->
                  <button
                    v-if="group.sessions.length > SESSION_VISIBLE_LIMIT"
                    @click.stop="toggleFullyExpanded(String(group.workspace.id))"
                    class="w-full text-left px-2 py-1.5 rounded-lg text-xs transition-colors cursor-pointer text-lx-faint hover:text-lx-tertiary"
                  >
                    {{ isFullyExpanded(String(group.workspace.id)) ? t('chat.sidebar.collapseDisplay') : t('chat.sidebar.expandDisplay', { count: group.sessions.length }) }}
                  </button>
                </div>
              </div>
            </CollapseTransition>
          </div>

          <!-- Unassigned Sessions Section (if any) -->
          <div v-if="unassignedSessions.length > 0" class="pt-2">
                        <div class="px-2 py-1 text-lx-fs-sm font-medium text-lx-muted tracking-wider">
              {{ t('chat.sidebar.history') }}
            </div>
            <div class="space-y-0.5">
              <TransitionGroup tag="div" name="session-move" class="space-y-0.5" data-slot="session-rows">
                <div v-for="session in limitSessions('ws-unassigned', unassignedSessions)" :key="session.id">
                  <SidebarSessionRow
                    :session="session"
                    :activeId="activeSessionId"
                    :activeSubSessionId="activeSubSessionId"
                    :editingSessionId="editingSessionId"
                    v-model:editingTitle="editingTitle"
                    :isBranchExpanded="isBranchExpanded"
                    :toggleBranch="toggleBranch"
                    v-bind="rowHandlers"
                  />
                </div>
              </TransitionGroup>
              <button
                v-if="unassignedSessions.length > SESSION_VISIBLE_LIMIT"
                @click.stop="toggleFullyExpanded('ws-unassigned')"
                class="w-full text-left px-2 py-1.5 rounded-lg text-xs transition-colors cursor-pointer text-lx-faint hover:text-lx-tertiary"
              >
                {{ isFullyExpanded('ws-unassigned') ? t('chat.sidebar.collapseDisplay') : t('chat.sidebar.expandDisplay', { count: unassignedSessions.length }) }}
              </button>
            </div>
          </div>
        </div>
      </div>
</template>

<style scoped>
/*
 * pin 之后置顶会话滑到组首的位移动画（TransitionGroup 的 move 类）。
 *
 * <p>只动 transform：行内高度与父容器的「展开显示」不受影响，滚动位置也不跳。
 * 260ms + 收尾缓出与侧栏宽度动画同一档手感；`prefers-reduced-motion` 下直接取消。</p>
 */
.session-move-move,
.session-move-enter-active,
.session-move-leave-active {
  transition: transform 260ms cubic-bezier(0.16, 1, 0.3, 1), opacity 160ms ease;
}
.session-move-enter-from,
.session-move-leave-to {
  opacity: 0;
}
.session-move-leave-active {
  position: absolute;
  width: 100%;
}
@media (prefers-reduced-motion: reduce) {
  .session-move-move,
  .session-move-enter-active,
  .session-move-leave-active {
    transition: none;
  }
}
</style>
