import {computed, ref, watch, type ComputedRef, type Ref} from 'vue';
import {useConfirm} from '../../composables/useConfirm';
import type {ToastType} from '../../composables/useToast';
import {GitAPI, type GitWorktree, type GitWorktreeSessionRef} from '../../services/git';
import {ApiError} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import type {
  CheckedOutBranchWorktree,
  RemoveBranchWorktreeRequest,
  WorkspaceBranchState,
  WorkspaceVO,
} from '../../types/chat';

/** 待建工作树意图：用户开启「在新工作树中工作」并选定/新建分支后暂存，首次发送时随命令下发。 */
export interface PendingWorktreeIntent {
  name: string;
  create: boolean;
}

/**
 * 发送前置钩子返回：proceed=false 时中止本次发送；
 * worktree 非空时把它随本轮命令下发给服务端，commit 在受理成功后清掉本地的待建意图。
 */
export type BeforeSendPrepareResult =
  | {
      proceed: true;
      worktree?: { branch: string; createBranch: boolean };
      commit?: () => void;
    }
  | { proceed: false };

export interface WorkspaceBranchOptions {
  /** 当前激活项目（未绑定项目时输入区不展示分支控件） */
  activeWorkspace: ComputedRef<WorkspaceVO | null>;
  /** 顶部项目展示名 */
  projectName: ComputedRef<string>;
  /** 当前会话的实际物理工作目录（无会话时回落项目目录） */
  activeWorkspaceDir: ComputedRef<string | null>;
  /** 轻提示回调 */
  toast: (message: string, tone?: ToastType) => void;
  /** 连带删掉的会话 id：侧栏列表、分屏面板与当前会话由外层收口，本 hook 不理会话列表 */
  onSessionsPurged?: (ids: readonly string[]) => void | Promise<void>;
}

/**
 * 已被检出分支的归属表：分支 → 检出它的工作树信息（路径与是否为主工作树）。
 *
 * <p>当前分支（本工作区自己的检出）不进表：普通模式下它以当前分支的勾选态表达，
 * 工作树模式下再由菜单组件将其与表内分支一并置灰不可选。</p>
 */
const collectCheckedOutBranches = (
  worktrees: readonly GitWorktree[],
  currentBranch: string | null,
): Record<string, CheckedOutBranchWorktree> => {
  const map: Record<string, CheckedOutBranchWorktree> = {};
  for (const worktree of worktrees) {
    if (!worktree.branch || worktree.branch === currentBranch) continue;
    map[worktree.branch] = { path: worktree.path, isMain: worktree.isMain };
  }
  return map;
};

/**
 * 后端固定以 {@code LC_ALL=C} 调用 git：据此识别「用户二次确认后可用 --force 越过」的保护性拒绝。
 *
 * <p>两类：工作树含未提交改动、工作树被锁定（强制路径上后端会先解锁）。</p>
 */
const isWorktreeForceableError = (reason: string): boolean =>
  /contains modified or untracked files|locked working tree/i.test(reason);

const isBranchNotMergedError = (reason: string): boolean =>
  /not fully merged|git branch -D/i.test(reason);

/** 删除本地分支的结果；失败原因交给调用方，由它决定怎么把「工作树已删」与「分支没删成」一起说清。 */
type BranchDeleteOutcome =
  | { status: 'deleted' }
  | { status: 'kept' }
  | { status: 'failed'; reason: string };

/** 工作树关联会话的扫描结果：失败即中止，不拿「没扫到」冒充「没有受影响会话」。 */
type WorktreeSessionsScan =
  | { ok: true; items: readonly GitWorktreeSessionRef[] }
  | { ok: false; reason: string };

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
 * 主工作树检出保持不动；直到用户首次发送消息时，由 {@link prepareSend} 把意图交给发送链路，
 * 服务端在受理事务里建出工作树并把会话的 cwd 迁到新目录。</p>
 */
export function useWorkspaceBranch(options: WorkspaceBranchOptions) {
  const {activeWorkspace, projectName, activeWorkspaceDir, toast} = options;
  const {confirm, busy} = useConfirm();

  const workspaceIsGitRepo = ref(false);
  const localWorkspaceBranches = ref<string[]>([]);
  const selectedWorkspaceBranch = ref<string | null>(null);
  const useWorkspaceWorktree = ref(false);
  const pendingWorktree: Ref<PendingWorktreeIntent | null> = ref(null);
  const checkedOutBranches = ref<Record<string, CheckedOutBranchWorktree>>({});
  const workspaceBranchesLoading = ref(false);
  /** 当前正在删除分支或移除工作树的目标：谁置位 —— 删除/移除入口；谁清除 —— finally。串行防重入并驱动行内 loading。 */
  const deletingTarget = ref<{ cwd: string; branch: string } | null>(null);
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
      deletingBranch: deletingTarget.value?.cwd === activeWorkspaceDir.value
        ? deletingTarget.value.branch
        : null,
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
        const path = checkedOutBranches.value[trimmed]?.path;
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

  /** 扫出 cwd 指向该工作树的会话；扫不到不是「没有受影响会话」，而是本次操作中止。 */
  const tryAffectedWorktreeSessions = async (
    cwd: string,
    targetPath: string,
  ): Promise<WorktreeSessionsScan> => {
    try {
      const res = await GitAPI.worktreeSessions({ cwd, targetPath });
      if (isOk(res.code) && res.data) return { ok: true, items: res.data.items };
      return { ok: false, reason: res.errMsg || t('chat.input.branchWorktreeSessionsScanFailed') };
    } catch (err: unknown) {
      return { ok: false, reason: extractGitError(err, t('chat.input.branchWorktreeSessionsScanFailed')) };
    }
  };

  /**
   * 重拉分支视图，前提是「当前会话的工作目录还是它」。
   *
   * <p>移除流程跨多次 await，中途用户可能已切到另一个工作区：那时候拿旧 cwd 的列表去覆盖
   * 新工作区的视图，就是把 A 仓库的分支列表挂到 B 仓库下面（seq 守卫拦不住 —— 这一发反而是最新的一发）。</p>
   */
  const reloadIfSameWorkspace = async (cwd: string): Promise<void> => {
    if (activeWorkspaceDir.value !== cwd) return;
    await loadWorkspaceBranches(cwd, { silent: true });
  };

  /** 在进行中弹窗保护下执行耗时异步操作：谁打开 —— 进入本函数；谁关闭 —— finally，避免阻塞遮罩残留或误关后续确认框。 */
  const runWithBusy = async <T>(
    busyOptions: { title?: string; content: string },
    task: () => Promise<T>,
  ): Promise<T> => {
    const closeBusy = busy(busyOptions);
    try {
      return await task();
    } finally {
      closeBusy();
    }
  };

  const tryRemoveWorktree = async (
    cwd: string,
    targetPath: string,
    force: boolean,
    deleteSessions: boolean,
  ): Promise<{ ok: true } | { ok: false; reason: string }> => {
    try {
      const res = await GitAPI.removeWorktree({ cwd, targetPath, force, deleteSessions });
      if (isOk(res.code)) return { ok: true };
      return { ok: false, reason: res.errMsg || t('chat.input.branchRemoveWorktreeFailed') };
    } catch (err: unknown) {
      return { ok: false, reason: extractGitError(err, t('chat.input.branchRemoveWorktreeFailed')) };
    }
  };

  const tryDeleteBranch = async (
    cwd: string,
    branch: string,
    force: boolean,
  ): Promise<{ ok: true; branches: string[] } | { ok: false; reason: string }> => {
    try {
      const res = await GitAPI.deleteBranch({ cwd, name: branch, force });
      if (isOk(res.code) && res.data) {
        return {
          ok: true,
          branches: res.data.items.filter(item => !item.remote).map(item => item.name),
        };
      }
      return { ok: false, reason: res.errMsg || t('chat.input.branchDeleteFailed') };
    } catch (err: unknown) {
      return { ok: false, reason: extractGitError(err, t('chat.input.branchDeleteFailed')) };
    }
  };

  /** 分支列表只往当前工作区的视图上写：分支删除同样跨多次 await，中途切了工作区就不再落笔。 */
  const applyDeletedBranchList = (cwd: string, branch: string, branches: string[]): void => {
    if (activeWorkspaceDir.value !== cwd) return;
    localWorkspaceBranches.value = branches;
    if (pendingWorktree.value?.name === branch) {
      pendingWorktree.value = null;
    }
  };

  /** 删除本地分支：默认安全删除（-d），若因未合并被拒则二次确认后走强删（-D）。 */
  const deleteBranchWithConfirm = async (
    cwd: string,
    branch: string,
    afterWorktreeRemoved: boolean,
    initialResult?: { ok: true; branches: string[] } | { ok: false; reason: string },
  ): Promise<BranchDeleteOutcome> => {
    const safeResult = initialResult ?? await tryDeleteBranch(cwd, branch, false);
    if (safeResult.ok) {
      applyDeletedBranchList(cwd, branch, safeResult.branches);
      return { status: 'deleted' };
    }
    if (!isBranchNotMergedError(safeResult.reason)) {
      return { status: 'failed', reason: safeResult.reason };
    }
    const forceConfirmed = await confirm({
      title: t('chat.input.branchForceDeleteTitle'),
      content: t(
        afterWorktreeRemoved
          ? 'chat.input.branchForceDeleteAfterWorktreeContent'
          : 'chat.input.branchForceDeleteContent',
        { branch, reason: safeResult.reason },
      ),
      warning: t('chat.input.branchForceDeleteWarning'),
      type: 'danger',
      confirmText: t('chat.input.branchForceDeleteAction'),
    });
    if (!forceConfirmed) {
      return { status: 'kept' };
    }
    const forceResult = await runWithBusy(
      {
        title: t('chat.input.branchDeletingTitle'),
        content: t('chat.input.branchDeletingContent', { branch }),
      },
      () => tryDeleteBranch(cwd, branch, true),
    );
    if (forceResult.ok) {
      applyDeletedBranchList(cwd, branch, forceResult.branches);
      return { status: 'deleted' };
    }
    return { status: 'failed', reason: forceResult.reason };
  };

  /** 删除分支：分支列表以删除后的服务端回执为准，不在本地推算。 */
  const handleDeleteBranch = async (branch: string): Promise<void> => {
    const cwd = activeWorkspaceDir.value;
    if (!cwd || deletingTarget.value) return;
    deletingTarget.value = { cwd, branch };
    try {
      const outcome = await deleteBranchWithConfirm(cwd, branch, false);
      if (outcome.status === 'failed') {
        toast(outcome.reason, 'danger');
      }
    } finally {
      deletingTarget.value = null;
    }
  };

  /**
   * 移除工作树（可选连同删除本地分支与 cwd 指向它的会话）：
   * 1) 先扫出 cwd 指向该工作树的会话并问清「会话怎么办」—— 这一步怎么退都不产生副作用；
   * 2) 再展示完整工作树路径做销毁确认，文案写明会话的处理结果，取消即中止整次移除；
   * 3) 优先走安全移除，被 git 拒绝（未提交改动 / 锁定）则二次确认后强制移除；
   * 4) 若需要连同删除分支，再走安全删分支并在未合并时提供二次强制确认。
   *
   * <p>销毁确认必须压在最后：弹窗被 Esc 或遮罩关掉等于取消，不得顺带把工作树删掉。</p>
   */
  const handleRemoveWorktree = async (request: RemoveBranchWorktreeRequest): Promise<void> => {
    const cwd = activeWorkspaceDir.value;
    if (!cwd || deletingTarget.value) return;
    const {branch, path, deleteBranch} = request;
    deletingTarget.value = { cwd, branch };
    try {
      const scan = await tryAffectedWorktreeSessions(cwd, path);
      if (!scan.ok) {
        toast(scan.reason, 'danger');
        return;
      }
      const deleteSessions = scan.items.length > 0 && await confirm({
        title: t('chat.input.branchWorktreeSessionsTitle'),
        content: t('chat.input.branchWorktreeSessionsContent', {
          sessions: scan.items.map(item => `· ${item.title}`).join('\n'),
        }),
        warning: t('chat.input.branchWorktreeSessionsWarning'),
        type: 'danger',
        confirmText: t('chat.input.branchWorktreeSessionsDeleteAction'),
        cancelText: t('chat.input.branchWorktreeSessionsKeepAction'),
      });

      // 会话的处理结果摆进销毁确认：上一问只是回答问题，这一问才是不可撤销的那一下。
      const sessionNote = scan.items.length === 0
        ? ''
        : `\n${t(
          deleteSessions
            ? 'chat.input.branchWorktreeSessionsIncluded'
            : 'chat.input.branchWorktreeSessionsKept',
          {count: scan.items.length},
        )}`;
      const confirmed = await confirm(
        deleteBranch
          ? {
              title: t('chat.input.branchWorktreeRemoveWithBranchConfirmTitle'),
              content: t('chat.input.branchWorktreeRemoveWithBranchConfirmContent', { branch, path }) + sessionNote,
              warning: t('chat.input.branchWorktreeRemoveWithBranchConfirmWarning', { branch }),
              type: 'danger',
              confirmText: t('chat.input.branchWorktreeRemoveWithBranchConfirmAction'),
            }
          : {
              title: t('chat.input.branchWorktreeRemoveConfirmTitle'),
              content: t('chat.input.branchWorktreeRemoveConfirmContent', { branch, path }) + sessionNote,
              type: 'warning',
              confirmText: t('chat.input.branchWorktreeRemoveConfirmAction'),
            },
      );
      if (!confirmed) return;

      const busyOptions = deleteBranch
        ? {
            title: t('chat.input.branchWorktreeRemovingWithBranchTitle'),
            content: t('chat.input.branchWorktreeRemovingWithBranchContent', { branch }),
          }
        : {
            title: t('chat.input.branchWorktreeRemovingTitle'),
            content: t('chat.input.branchWorktreeRemovingContent', { branch }),
          };

      type RemoveAndSyncResult =
        | { ok: true; branchDeleteResult?: { ok: true; branches: string[] } | { ok: false; reason: string } }
        | { ok: false; reason: string; forceable: boolean };

      const removeAndSync = (force: boolean): Promise<RemoveAndSyncResult> =>
        runWithBusy(busyOptions, async () => {
          const removeResult = await tryRemoveWorktree(cwd, path, force, deleteSessions);
          if (!removeResult.ok) {
            const forceable = !force && isWorktreeForceableError(removeResult.reason);
            if (!forceable) {
              // 请求失败不等于盘上无变化：先按服务端实况刷一次视图，再向外报原因。
              await reloadIfSameWorkspace(cwd);
            }
            return { ok: false, reason: removeResult.reason, forceable };
          }
          if (deleteSessions) {
            await options.onSessionsPurged?.(scan.items.map(item => item.id));
          }
          // 工作树已移除：先同步一次视图，后续分支删除失败或用户取消时界面仍反映真实状态。
          await reloadIfSameWorkspace(cwd);
          if (!deleteBranch) {
            return { ok: true };
          }
          const branchDeleteResult = await tryDeleteBranch(cwd, branch, false);
          return { ok: true, branchDeleteResult };
        });

      let stepResult = await removeAndSync(false);
      if (!stepResult.ok) {
        if (!stepResult.forceable) {
          toast(stepResult.reason, 'danger');
          return;
        }
        const forceRemoveConfirmed = await confirm({
          title: t('chat.input.branchWorktreeForceRemoveTitle'),
          content: t('chat.input.branchWorktreeForceRemoveContent', { path, reason: stepResult.reason }),
          warning: t('chat.input.branchWorktreeForceRemoveWarning'),
          type: 'danger',
          confirmText: t('chat.input.branchWorktreeForceRemoveAction'),
        });
        if (!forceRemoveConfirmed) return;

        stepResult = await removeAndSync(true);
        if (!stepResult.ok) {
          toast(stepResult.reason, 'danger');
          return;
        }
      }

      if (!deleteBranch) {
        toast(t('chat.input.branchWorktreeRemoved'), 'success');
        return;
      }
      const outcome = await deleteBranchWithConfirm(cwd, branch, true, stepResult.branchDeleteResult);
      if (outcome.status === 'deleted') {
        toast(t('chat.input.branchWorktreeRemovedWithBranch', { branch }), 'success');
      } else if (outcome.status === 'kept') {
        toast(t('chat.input.branchWorktreeRemovedBranchKept', { branch }), 'info');
      } else {
        toast(t('chat.input.branchWorktreeRemovedBranchDeleteFailed', { branch, reason: outcome.reason }), 'danger');
      }
    } finally {
      deletingTarget.value = null;
    }
  };

  /** 受理成功后的交接：工作树已建、会话 cwd 已迁过去，本地的待建意图到此用完。 */
  const handleWorktreeCommitted = (): void => {
    useWorkspaceWorktree.value = false;
    pendingWorktree.value = null;
  };

  /**
   * 发送前置钩子：只做本地意图校验，并把待建意图交给发送链路。
   *
   * <p><b>这里不创建工作树</b>：建树在服务端的受理事务里完成，才能与草稿转正、
   * 执行登记同生共死—— 前端先建的话，后续任何一次拒绝都会在盘上留下一个孤儿工作树。</p>
   *
   * <p>未开开关直接放行；已开开关但未选/新建分支时提示并中止发送；
   * 此时不清空本地意图，受理失败后用户可以直接重试或取消勾选。</p>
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
    return {
      proceed: true,
      worktree: { branch: intent.name, createBranch: intent.create },
      commit: handleWorktreeCommitted,
    };
  };

  return {
    activeWorkspaceBranchState,
    loadWorkspaceBranches,
    handleOpenBranchMenu,
    handleSelectBranch,
    handleToggleWorktree,
    handleCreateBranch,
    handleDeleteBranch,
    handleRemoveWorktree,
    prepareSend,
  };
}
