import {computed, ref, watch, type ComputedRef, type Ref} from 'vue';
import type {ToastType} from '../../composables/useToast';
import {GitAPI, type GitWorktree} from '../../services/git';
import {ApiError} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import type {WorkspaceBranchState, WorkspaceVO} from '../../types/chat';

/** 待建工作树意图：用户开启「在新工作树中工作」并选定/新建分支后暂存，首次发送时落盘。 */
export interface PendingWorktreeIntent {
  name: string;
  create: boolean;
}

/** 发送前置钩子返回：proceed=false 时中止本次发送；sessionOverride 非空时按该目录建草稿会话。 */
export type BeforeSendPrepareResult =
  | { proceed: true; sessionOverride?: { cwd: string; projectDir: string } }
  | { proceed: false };

export interface WorkspaceBranchOptions {
  /** 当前激活项目（未绑定项目时输入区不展示分支控件） */
  activeWorkspace: ComputedRef<WorkspaceVO | null>;
  /** 顶部项目展示名 */
  projectName: ComputedRef<string>;
  /** 当前会话的实际物理工作目录（无会话时回落项目目录） */
  activeWorkspaceDir: ComputedRef<string | null>;
  /** 当前激活项目的逻辑目录（工作树会话创建时写入 session.projectDir） */
  activeProjectDir: ComputedRef<string | null>;
  /** 轻提示回调 */
  toast: (message: string, tone?: ToastType) => void;
}

/**
 * 已被检出分支的归属表：分支 → 检出它的工作树目录。
 *
 * <p>当前分支（本工作区自己的检出）不进表：普通模式下它以当前分支的勾选态表达，
 * 工作树模式下再由菜单组件将其与表内分支一并置灰不可选。</p>
 */
const collectCheckedOutBranches = (
  worktrees: readonly GitWorktree[],
  currentBranch: string | null,
): Record<string, string> => {
  const map: Record<string, string> = {};
  for (const worktree of worktrees) {
    if (!worktree.branch || worktree.branch === currentBranch) continue;
    map[worktree.branch] = worktree.path;
  }
  return map;
};

const extractGitError = (err: unknown, fallback: string): string => {
  if (err instanceof ApiError) {
    return err.rawMessage || err.message || fallback;
  }
  if (err instanceof Error && err.message) {
    return err.message;
  }
  return fallback;
};

/**
 * 当前激活工作区的本地 Git 分支与工作树意图管理。
 *
 * <p>工作树模式下选择/新建分支只记录 {@link pendingWorktree} 意图、不调用 {@code switchBranch}，
 * 主工作树检出保持不动；直到用户首次发送消息时经 {@link prepareSend} 调 {@code POST /git/worktrees}
 * 落盘新工作树，并把工作树路径与归属项目目录交回发送链路建草稿会话。</p>
 */
export function useWorkspaceBranch(options: WorkspaceBranchOptions) {
  const {activeWorkspace, projectName, activeWorkspaceDir, activeProjectDir, toast} = options;

  const workspaceIsGitRepo = ref(false);
  const localWorkspaceBranches = ref<string[]>([]);
  const selectedWorkspaceBranch = ref<string | null>(null);
  const useWorkspaceWorktree = ref(false);
  const pendingWorktree: Ref<PendingWorktreeIntent | null> = ref(null);
  const checkedOutBranches = ref<Record<string, string>>({});
  const workspaceBranchesLoading = ref(false);
  let branchLoadSeq = 0;

  const loadWorkspaceBranches = async (cwd: string, loadOptions?: { silent?: boolean }): Promise<void> => {
    const seq = ++branchLoadSeq;
    workspaceBranchesLoading.value = true;
    try {
      const statusRes = await GitAPI.status(cwd);
      if (seq !== branchLoadSeq) return;
      if (!isOk(statusRes.code) || !statusRes.data?.isRepo) {
        workspaceIsGitRepo.value = false;
        localWorkspaceBranches.value = [];
        selectedWorkspaceBranch.value = null;
        useWorkspaceWorktree.value = false;
        pendingWorktree.value = null;
        checkedOutBranches.value = {};
        if (!isOk(statusRes.code) && !loadOptions?.silent) {
          toast(statusRes.errMsg || '读取仓库状态失败', 'danger');
        }
        return;
      }

      workspaceIsGitRepo.value = true;
      selectedWorkspaceBranch.value = statusRes.data.branch ?? null;

      const branchRes = await GitAPI.listBranches(cwd, false);
      if (seq !== branchLoadSeq) return;
      if (isOk(branchRes.code) && branchRes.data) {
        localWorkspaceBranches.value = branchRes.data.items
          .filter(item => !item.remote)
          .map(item => item.name);
        selectedWorkspaceBranch.value = branchRes.data.current ?? selectedWorkspaceBranch.value;
      } else if (!loadOptions?.silent) {
        toast(branchRes.errMsg || '读取本地分支失败', 'danger');
      }

      // 工作树列表决定哪些分支已在别处检出：这些分支不可在当前工作区切过去，也不可再建新工作树。
      const worktreeRes = await GitAPI.listWorktrees(cwd);
      if (seq !== branchLoadSeq) return;
      if (isOk(worktreeRes.code) && worktreeRes.data) {
        checkedOutBranches.value = collectCheckedOutBranches(worktreeRes.data.items, selectedWorkspaceBranch.value);
      } else {
        checkedOutBranches.value = {};
        if (!loadOptions?.silent) {
          toast(worktreeRes.errMsg || '读取工作树失败', 'danger');
        }
      }
    } catch (err: unknown) {
      if (seq === branchLoadSeq && !loadOptions?.silent) {
        toast(extractGitError(err, '读取本地分支失败'), 'danger');
      }
    } finally {
      if (seq === branchLoadSeq) {
        workspaceBranchesLoading.value = false;
      }
    }
  };

  watch(activeWorkspaceDir, (cwd) => {
    branchLoadSeq += 1;
    workspaceIsGitRepo.value = false;
    localWorkspaceBranches.value = [];
    selectedWorkspaceBranch.value = null;
    useWorkspaceWorktree.value = false;
    pendingWorktree.value = null;
    checkedOutBranches.value = {};
    workspaceBranchesLoading.value = false;
    if (cwd) {
      void loadWorkspaceBranches(cwd, { silent: true });
    }
  }, { immediate: true });

  const activeWorkspaceBranchState = computed<WorkspaceBranchState | null>(() => {
    if (!activeWorkspace.value || !workspaceIsGitRepo.value) return null;
    return {
      projectName: projectName.value,
      currentBranch: selectedWorkspaceBranch.value,
      branches: localWorkspaceBranches.value,
      checkedOutBranches: checkedOutBranches.value,
      useWorktree: useWorkspaceWorktree.value,
      pendingBranch: pendingWorktree.value?.name ?? null,
      loading: workspaceBranchesLoading.value,
    };
  });

  const handleOpenBranchMenu = (): void => {
    const cwd = activeWorkspaceDir.value;
    if (!cwd) return;
    void loadWorkspaceBranches(cwd);
  };

  const handleSelectBranch = async (branch: string): Promise<void> => {
    const cwd = activeWorkspaceDir.value;
    if (!cwd) return;
    if (useWorkspaceWorktree.value) {
      if (branch === selectedWorkspaceBranch.value || Boolean(checkedOutBranches.value[branch])) return;
      pendingWorktree.value = { name: branch, create: false };
      return;
    }
    if (branch === selectedWorkspaceBranch.value) return;
    try {
      const res = await GitAPI.switchBranch({ cwd, name: branch, create: false, startPoint: null });
      if (isOk(res.code) && res.data) {
        selectedWorkspaceBranch.value = res.data.branch ?? branch;
      } else {
        toast(res.errMsg || '切换分支失败', 'danger');
      }
    } catch (err: unknown) {
      toast(extractGitError(err, '切换分支失败'), 'danger');
    }
  };

  const handleToggleWorktree = (enabled: boolean): void => {
    useWorkspaceWorktree.value = enabled;
    if (!enabled) {
      pendingWorktree.value = null;
    }
  };

  /** 新建分支：普通模式直接创建并检出；工作树模式只记录待建意图，首次发送时经 worktree add -b 落盘。 */
  const handleCreateBranch = async (name: string): Promise<void> => {
    const trimmed = name.trim();
    const cwd = activeWorkspaceDir.value;
    if (!trimmed || !cwd) return;
    if (useWorkspaceWorktree.value) {
      if (trimmed === selectedWorkspaceBranch.value || Boolean(checkedOutBranches.value[trimmed])) {
        const path = checkedOutBranches.value[trimmed];
        toast(
          path
            ? t('chat.input.branchCheckedOutTip', { path })
            : t('chat.input.branchCurrentCheckedOutTip'),
          'danger',
        );
        return;
      }
      pendingWorktree.value = { name: trimmed, create: true };
      return;
    }
    try {
      const res = await GitAPI.switchBranch({ cwd, name: trimmed, create: true, startPoint: null });
      if (isOk(res.code) && res.data) {
        selectedWorkspaceBranch.value = res.data.branch ?? trimmed;
        await loadWorkspaceBranches(cwd, { silent: true });
      } else {
        toast(res.errMsg || '新建分支失败', 'danger');
      }
    } catch (err: unknown) {
      toast(extractGitError(err, '新建分支失败'), 'danger');
    }
  };

  /** 删除分支：分支列表以删除后的服务端回执为准，不在本地推算。 */
  const handleDeleteBranch = async (branch: string): Promise<void> => {
    const cwd = activeWorkspaceDir.value;
    if (!cwd) return;
    try {
      const res = await GitAPI.deleteBranch({ cwd, name: branch });
      if (isOk(res.code) && res.data) {
        localWorkspaceBranches.value = res.data.items
          .filter(item => !item.remote)
          .map(item => item.name);
        if (pendingWorktree.value?.name === branch) {
          pendingWorktree.value = null;
        }
      } else {
        toast(res.errMsg || '删除分支失败', 'danger');
      }
    } catch (err: unknown) {
      toast(extractGitError(err, '删除分支失败'), 'danger');
    }
  };

  /**
   * 发送前置钩子：工作树模式下把待建意图落盘为真实工作树，返回目录覆写供发送链路建草稿会话。
   *
   * <p>未开开关直接放行；已开开关但未选/新建分支时提示并中止发送；建工作树失败时原样 toast 并中止。</p>
   */
  const prepareSend = async (): Promise<BeforeSendPrepareResult> => {
    if (!useWorkspaceWorktree.value) {
      return { proceed: true };
    }
    const intent = pendingWorktree.value;
    if (!intent) {
      toast(t('chat.input.branchWorktreeNeedBranch'), 'info');
      return { proceed: false };
    }
    const cwd = activeWorkspaceDir.value;
    if (!cwd) {
      toast(t('chat.input.branchWorktreeNoRepo'), 'danger');
      return { proceed: false };
    }
    const projectDir = activeProjectDir.value || cwd;
    try {
      const res = await GitAPI.addWorktree({
        cwd,
        branch: intent.name,
        createBranch: intent.create,
        startPoint: null,
      });
      if (!isOk(res.code) || !res.data?.path) {
        toast(res.errMsg || t('chat.input.branchWorktreeCreateFailed'), 'danger');
        return { proceed: false };
      }
      useWorkspaceWorktree.value = false;
      pendingWorktree.value = null;
      return {
        proceed: true,
        sessionOverride: { cwd: res.data.path, projectDir },
      };
    } catch (err: unknown) {
      toast(extractGitError(err, t('chat.input.branchWorktreeCreateFailed')), 'danger');
      return { proceed: false };
    }
  };

  return {
    activeWorkspaceBranchState,
    loadWorkspaceBranches,
    handleOpenBranchMenu,
    handleSelectBranch,
    handleToggleWorktree,
    handleCreateBranch,
    handleDeleteBranch,
    prepareSend,
  };
}
