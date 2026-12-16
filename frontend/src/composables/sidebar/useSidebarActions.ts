import {type ComputedRef, ref, type Ref} from 'vue';
import {useConfirm} from '../useConfirm';
import type {BranchedMenuChild, BranchedMenuItem} from '../../components/common/BranchedMenu.vue';
import type {ChatSession, WorkspaceVO} from '../../types/chat';
import {t} from '../../i18n';
import {isWorkspaceSubFolderKey} from './useSessionGrouping';

/**
 * 侧边栏交互动作层：重命名编辑态、项目菜单、删除确认、BranchedMenu 选择/折叠、点击外部关闭菜单。
 *
 * <p>生命周期**不在这里**：{@link useSidebarActions} 只暴露 {@link SidebarActions.installClickOutside}
 * 与 {@link SidebarActions.disposeClickOutside}，由组件在 onMounted/onBeforeUnmount 里显式调用，
 * 便于测试环境按需挂载/卸载，也避免 composable 隐式依赖组件生命周期。</p>
 */

/** 本 composable 需要的最小 emit 契约（组件可以传入更宽的 emit）。 */
export interface SidebarActionEmit {
  (e: 'selectSession', id: string): void;
  (e: 'selectWorkspace', workspace: WorkspaceVO | null): void;
  (e: 'newSession', workspaceId?: string | number | null): void;
  (e: 'deleteWorkspace', id: string | number): void;
  (e: 'renameSession', id: string, name: string): void;
}

export interface SidebarActionsOptions {
  emit: SidebarActionEmit;
  branchedMenuItems: ComputedRef<BranchedMenuItem[]>;
  toggleWorkspaceExpand: (wsId: string | number) => void;
  /** 分区展开态的唯一写入口（按语义键 `ws-<id>` / `ws-unassigned`）。 */
  setSectionOpen: (key: string, open: boolean) => void;
  toggleFullyExpanded: (key: string) => void;
}

export interface SidebarActions {
  editingSessionId: Ref<string | null>;
  editingTitle: Ref<string>;
  activeMenuWorkspaceId: Ref<string | null>;
  handleSelectWorkspace: (ws: WorkspaceVO) => void;
  handleNewSessionInProject: (ws: WorkspaceVO, event: Event) => void;
  toggleProjectMenu: (wsId: string | number, event: Event) => void;
  handleDeleteProject: (ws: WorkspaceVO, event: Event) => Promise<void>;
  /** 进入行内重命名。`event` 只在行按钮直接触发时给：菜单入口没有可拦截的冒泡。 */
  startEdit: (session: ChatSession, event?: Event) => void;
  saveEdit: (session: ChatSession, event: Event) => void;
  handleBranchedSelect: (value: string, item: BranchedMenuChild | BranchedMenuItem) => void;
  handleBranchedToggle: (index: number, isOpen: boolean) => void;
  handleClickOutside: () => void;
  /** 显式关闭工作区菜单（菜单项 stopPropagation 后 click-outside 收不到，必须自己关）。 */
  closeProjectMenu: () => void;
  installClickOutside: () => void;
  disposeClickOutside: () => void;
}

export function useSidebarActions(options: SidebarActionsOptions): SidebarActions {
  const { emit, branchedMenuItems, toggleWorkspaceExpand, setSectionOpen, toggleFullyExpanded } = options;

  const editingSessionId = ref<string | null>(null);
  const editingTitle = ref('');
  const activeMenuWorkspaceId = ref<string | null>(null);

  const { confirm } = useConfirm();

  const handleSelectWorkspace = (ws: WorkspaceVO) => {
    emit('selectWorkspace', ws);
    if (ws.id != null) {
      toggleWorkspaceExpand(ws.id);
    }
  };

  const handleNewSessionInProject = (ws: WorkspaceVO, event: Event) => {
    event.stopPropagation();
    emit('selectWorkspace', ws);
    emit('newSession', ws.id);
  };

  const toggleProjectMenu = (wsId: string | number, event: Event) => {
    event.stopPropagation();
    const key = String(wsId);
    activeMenuWorkspaceId.value = activeMenuWorkspaceId.value === key ? null : key;
  };

  /**
   * 关掉当前打开的工作区菜单。
   *
   * <p>菜单项自己 `stopPropagation`（否则点击会冒泡到工作区行的展开/折叠），
   * 于是 document 上的 click-outside 收不到这次点击 —— 菜单项的 handler 必须**自己**关菜单，
   * 不能指望那个全局监听。</p>
   */
  const closeProjectMenu = () => {
    activeMenuWorkspaceId.value = null;
  };

  const handleDeleteProject = async (ws: WorkspaceVO, event: Event) => {
    event.stopPropagation();
    closeProjectMenu();
    if (!ws.id) return;
    const ok = await confirm({
      title: t('chat.sidebar.deleteWorkspace'),
      content: t('chat.sidebar.deleteWorkspaceConfirm', { name: ws.name || ws.workDir || '' }),
      type: 'danger',
      confirmText: t('common.remove')
    });
    if (ok) {
      emit('deleteWorkspace', ws.id);
    }
  };

  const startEdit = (session: ChatSession, event?: Event) => {
    event?.stopPropagation();
    editingSessionId.value = session.id;
    editingTitle.value = session.title;
  };

  const saveEdit = (session: ChatSession, event: Event) => {
    event.stopPropagation();
    if (editingTitle.value.trim()) {
      emit('renameSession', session.id, editingTitle.value.trim());
    }
    editingSessionId.value = null;
  };

  const handleBranchedSelect = (value: string, item: BranchedMenuChild | BranchedMenuItem) => {
    if (isWorkspaceSubFolderKey(value) || ('isGroup' in item && item.isGroup)) {
      return;
    }
    if ('ownerSessionId' in item && item.ownerSessionId) {
      emit('selectSession', value);
      return;
    }
    if (value.startsWith('more-')) {
      toggleFullyExpanded(value.slice(5));
      return;
    }
    if (item.raw) {
      if ('title' in item.raw) {
        const session = item.raw as ChatSession;
        // 只发「选中会话」。**不能**顺手 emit('selectWorkspace')：那是用户主动切换工作空间的语义，
        // 会走 switchWorkspaceTo → 建草稿会话并把 activeId 抢过去，导致点开的历史会话挂载不上。
        // 下拉框的项目高亮由会话详情回填（useChatSessionList 的 syncWorkspaceId）负责。
        emit('selectSession', session.id);
      } else {
        const ws = item.raw as WorkspaceVO;
        handleSelectWorkspace(ws);
      }
    } else {
      emit('selectSession', value);
    }
  };

  /**
   * 折叠/展开一个分区。
   *
   * <p>按**语义键**写回，不能只认工作区：置顶与历史对话同样有折叠开关，早前这条分支
   * 对它们什么都不做，于是折叠状态只存在于 BranchedMenu 内部，父层一重算就丢。</p>
   */
  const handleBranchedToggle = (index: number, isOpen: boolean) => {
    const item = branchedMenuItems.value[index];
    if (item?.value) setSectionOpen(item.value, isOpen);
  };

  const handleClickOutside = () => {
    closeProjectMenu();
  };

  // 幂等：重复 install 不会重复绑定（先 remove 再 add，保证监听数量恒为 1）
  const installClickOutside = () => {
    document.removeEventListener('click', handleClickOutside);
    document.addEventListener('click', handleClickOutside);
  };

  const disposeClickOutside = () => {
    document.removeEventListener('click', handleClickOutside);
  };

  return {
    editingSessionId,
    editingTitle,
    activeMenuWorkspaceId,
    handleSelectWorkspace,
    handleNewSessionInProject,
    toggleProjectMenu,
    handleDeleteProject,
    startEdit,
    saveEdit,
    handleBranchedSelect,
    handleBranchedToggle,
    handleClickOutside,
    closeProjectMenu,
    installClickOutside,
    disposeClickOutside
  };
}
