/**
 * 当前分支 Git 改动清单状态与操作：读取工作区状态与增删统计、暂存/取消暂存、丢弃更改、提交与推送。
 *
 * <p>与「本轮改动」的边界：本 composable 只关心当前工作区所在 Git 仓库的分支状态，
 * 所有写操作都复用后端 {@code GitRepositoryService} 返回的最新 {@link GitStatus}，
 * 前端不自行推算暂存或冲突态。</p>
 */
import {computed, ref, type Ref} from 'vue';
import {GitAPI, type GitChange, type GitLogEntry, type GitRemote, type GitStatus} from '../services/git';
import {ApiError, describeKind} from '../services/interceptor';
import {isOk} from '../utils/api';
import {toast} from './useToast';
import {t} from '../i18n';
import type {FilePreviewReviewFile} from '../types/filePreview';

export type BranchFileScope = 'unstaged' | 'staged';
export type BranchChangeTab = BranchFileScope | 'commit' | 'fetch';
export type BranchCommitMode = 'staged' | 'all';

export interface BranchGitFileRow {
  /** 相对仓库根的 POSIX 路径（作为 Git 操作入参）。 */
  path: string;
  /** 拼好仓库根的绝对路径（交给文件预览面板读盘与定位）。 */
  absolutePath: string;
  /** 文件名主干（不含扩展名）。 */
  stem: string;
  /** 扩展名（含前导点；无扩展名时为空串）。 */
  ext: string;
  /** 完整文件名。 */
  name: string;
  /** 相对仓库根的所在目录（根目录为空串）。 */
  dir: string;
  plusLines: number;
  minusLines: number;
  staged: boolean;
  untracked: boolean;
  created: boolean;
  deleted: boolean;
  conflicted: boolean;
  /** 工作区最后修改时间戳（毫秒）；已删除或超限降级时为 null。 */
  lastModifiedAt: number | null;
  /** 本行所处的二级页签：决定点行打开 Diff 时的 scope。 */
  scope: BranchFileScope;
}

function splitPathParts(filePath: string): {
  name: string;
  dir: string;
  stem: string;
  ext: string;
} {
  const normalized = filePath.replace(/\\/g, '/');
  const cut = normalized.lastIndexOf('/');
  const name = cut < 0 ? normalized : normalized.slice(cut + 1);
  const dir = cut < 0 ? '' : normalized.slice(0, cut);
  const dot = name.lastIndexOf('.');
  if (dot <= 0) {
    return {name, dir, stem: name, ext: ''};
  }
  return {name, dir, stem: name.slice(0, dot), ext: name.slice(dot)};
}

function joinRepoPath(repoRoot: string | null | undefined, relativePath: string): string {
  const cleanRel = relativePath.replace(/\\/g, '/').replace(/^\/+/, '');
  if (!repoRoot) return cleanRel;
  const cleanRoot = repoRoot.replace(/\\/g, '/').replace(/\/+$/, '');
  return `${cleanRoot}/${cleanRel}`;
}

function extractError(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    return error.rawMessage || describeKind(error.kind);
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}

function toBranchRow(entry: GitChange, scope: BranchFileScope, repoRoot?: string | null): BranchGitFileRow {
  const parts = splitPathParts(entry.path);
  const statusChar = scope === 'staged' ? entry.indexStatus : entry.worktreeStatus;
  return {
    path: entry.path,
    absolutePath: joinRepoPath(repoRoot, entry.path),
    stem: parts.stem,
    ext: parts.ext,
    name: parts.name,
    dir: parts.dir,
    plusLines: scope === 'staged' ? (entry.stagedAdditions ?? 0) : (entry.unstagedAdditions ?? 0),
    minusLines: scope === 'staged' ? (entry.stagedDeletions ?? 0) : (entry.unstagedDeletions ?? 0),
    staged: scope === 'staged',
    untracked: entry.untracked,
    created: statusChar === 'A',
    deleted: statusChar === 'D',
    conflicted: entry.conflicted,
    lastModifiedAt: entry.lastModifiedAt ?? null,
    scope,
  };
}

/** 按工作区最后修改时间倒序排列（最新改动置顶）；无时间戳条目排后并按路径稳定排序。 */
function sortByModifiedDesc(rows: BranchGitFileRow[]): BranchGitFileRow[] {
  return [...rows].sort((a, b) => {
    const ta = a.lastModifiedAt ?? -1;
    const tb = b.lastModifiedAt ?? -1;
    if (ta !== tb) return tb - ta;
    return a.path.localeCompare(b.path);
  });
}

export function useBranchGitChanges(workspaceDir: Ref<string | null | undefined>) {
  const status = ref<GitStatus | null>(null);
  const latestCommit = ref<GitLogEntry | null>(null);
  const remotes = ref<GitRemote[]>([]);
  const remotesLoaded = ref(false);
  const remotesLoading = ref(false);
  const loading = ref(false);
  const busy = ref(false);
  const fetching = ref(false);
  const fetchOutput = ref('');
  const fetchError = ref('');
  const pushing = ref(false);
  const lastFetchedAt = ref<number | null>(null);
  const errorMessage = ref('');
  const activeTab = ref<BranchChangeTab>('unstaged');
  /** 对比基线引用：默认 HEAD，有上游分支时可切换到 upstream（如 origin/main）做只读审阅。 */
  const compareRef = ref<string>('HEAD');
  /** 每次状态更新自增：透传给 FilePreviewGitDiffRef，确保同文件同 scope 刷新补丁。 */
  const revision = ref(0);
  let loadSeq = 0;

  const isRepo = computed<boolean>(() => Boolean(status.value?.isRepo));
  const isCompareBaseMode = computed<boolean>(() => compareRef.value !== 'HEAD');
  const compareOptions = computed<string[]>(() => {
    const upstream = status.value?.upstream?.trim();
    return upstream && upstream !== 'HEAD' ? ['HEAD', upstream] : ['HEAD'];
  });
  const branchLabel = computed<string>(() => {
    const s = status.value;
    if (!s?.isRepo) return '';
    if (s.branch) return s.branch;
    if (s.detached && s.headOid) return s.headOid.slice(0, 7);
    return 'HEAD';
  });

  const unstagedRows = computed<BranchGitFileRow[]>(() => {
    const s = status.value;
    if (!s?.isRepo) return [];
    const mapped = s.entries
      .filter(entry => entry.unstaged || entry.untracked || entry.conflicted)
      .map(entry => toBranchRow(entry, 'unstaged', s.repoRoot));
    return sortByModifiedDesc(mapped);
  });

  const stagedRows = computed<BranchGitFileRow[]>(() => {
    const s = status.value;
    if (!s?.isRepo) return [];
    const mapped = s.entries
      .filter(entry => entry.staged)
      .map(entry => toBranchRow(entry, 'staged', s.repoRoot));
    return sortByModifiedDesc(mapped);
  });

  const activeRows = computed<BranchGitFileRow[]>(() => {
    if (isCompareBaseMode.value) return unstagedRows.value;
    return activeTab.value === 'staged' ? stagedRows.value : unstagedRows.value;
  });

  /** 当前分支所有未提交文件数（同文件既暂存又修改只按一个工作区条目计数）。 */
  const totalEntryCount = computed<number>(() => status.value?.entries.length ?? 0);

  /** 当前分支全部未提交增删行合计（暂存 + 未暂存）。 */
  const totals = computed<{plusLines: number; minusLines: number}>(() => {
    const entries = status.value?.entries ?? [];
    return entries.reduce(
      (acc, entry) => ({
        plusLines: acc.plusLines + (entry.stagedAdditions ?? 0) + (entry.unstagedAdditions ?? 0),
        minusLines: acc.minusLines + (entry.stagedDeletions ?? 0) + (entry.unstagedDeletions ?? 0),
      }),
      {plusLines: 0, minusLines: 0}
    );
  });

  const applyStatus = (next: GitStatus): void => {
    status.value = next;
    revision.value += 1;
  };

  const reset = (): void => {
    loadSeq += 1;
    status.value = null;
    latestCommit.value = null;
    remotes.value = [];
    remotesLoaded.value = false;
    remotesLoading.value = false;
    loading.value = false;
    busy.value = false;
    fetching.value = false;
    fetchOutput.value = '';
    fetchError.value = '';
    pushing.value = false;
    lastFetchedAt.value = null;
    errorMessage.value = '';
    compareRef.value = 'HEAD';
  };

  const loadLatestCommit = async (cwd: string, seq: number): Promise<void> => {
    try {
      const res = await GitAPI.log({cwd, limit: 1, skip: 0});
      if (seq !== loadSeq) return;
      if (isOk(res?.code) && res.data?.items?.length) {
        latestCommit.value = res.data.items[0] ?? null;
      } else {
        latestCommit.value = null;
      }
    } catch {
      // 未创建首次提交的空仓库 git log 返回非零属正常态，清空即可。
      if (seq === loadSeq) latestCommit.value = null;
    }
  };

  const refresh = async (): Promise<void> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd) {
      reset();
      return;
    }
    const seq = ++loadSeq;
    loading.value = true;
    errorMessage.value = '';
    try {
      const requestedBase = compareRef.value !== 'HEAD' ? compareRef.value : undefined;
      const res = await GitAPI.status(cwd, requestedBase);
      if (seq !== loadSeq) return;
      if (!isOk(res?.code) || !res.data) {
        errorMessage.value = res?.errMsg || describeKind('business');
        return;
      }
      applyStatus(res.data);
      if (res.data.isRepo) {
        void loadLatestCommit(cwd, seq);
      } else {
        latestCommit.value = null;
      }
    } catch (error) {
      if (seq !== loadSeq) return;
      errorMessage.value = extractError(error, t('chat.changeList.loadFailed'));
    } finally {
      if (seq === loadSeq) loading.value = false;
    }
  };

  const setCompareRef = async (nextRef: string): Promise<void> => {
    const normalized = nextRef.trim() || 'HEAD';
    if (normalized === compareRef.value) return;
    compareRef.value = normalized;
    await refresh();
  };

  const stageFile = async (filePath: string): Promise<void> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || busy.value) return;
    busy.value = true;
    try {
      const res = await GitAPI.stage({cwd, paths: [filePath]});
      if (isOk(res?.code) && res.data) {
        applyStatus(res.data);
      } else {
        toast(res?.errMsg || t('chat.changeList.stageFailed'), 'danger');
      }
    } catch (error) {
      toast(extractError(error, t('chat.changeList.stageFailed')), 'danger');
    } finally {
      busy.value = false;
    }
  };

  const unstageFile = async (filePath: string): Promise<void> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || busy.value) return;
    busy.value = true;
    try {
      const res = await GitAPI.unstage({cwd, paths: [filePath]});
      if (isOk(res?.code) && res.data) {
        applyStatus(res.data);
      } else {
        toast(res?.errMsg || t('chat.changeList.unstageFailed'), 'danger');
      }
    } catch (error) {
      toast(extractError(error, t('chat.changeList.unstageFailed')), 'danger');
    } finally {
      busy.value = false;
    }
  };

  const stageAll = async (): Promise<boolean> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || busy.value) return false;
    busy.value = true;
    try {
      const res = await GitAPI.stage({cwd, all: true});
      if (isOk(res?.code) && res.data) {
        applyStatus(res.data);
        if (activeTab.value === 'unstaged') {
          activeTab.value = 'staged';
        }
        toast(t('chat.changeList.stageAllSuccess'), 'success');
        return true;
      }
      toast(res?.errMsg || t('chat.changeList.stageFailed'), 'danger');
      return false;
    } catch (error) {
      toast(extractError(error, t('chat.changeList.stageFailed')), 'danger');
      return false;
    } finally {
      busy.value = false;
    }
  };

  const discardFile = async (row: BranchGitFileRow): Promise<boolean> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || busy.value) return false;
    busy.value = true;
    try {
      const mode = row.untracked ? 'untracked' : 'tracked';
      const res = await GitAPI.discard({cwd, paths: [row.path], mode});
      if (isOk(res?.code) && res.data) {
        applyStatus(res.data);
        toast(t('chat.changeList.discardSuccess', {name: row.name}), 'success');
        return true;
      }
      toast(res?.errMsg || t('chat.changeList.discardFailed'), 'danger');
      return false;
    } catch (error) {
      toast(extractError(error, t('chat.changeList.discardFailed')), 'danger');
      return false;
    } finally {
      busy.value = false;
    }
  };

  const commit = async (message: string, amend: boolean, mode: BranchCommitMode = 'all'): Promise<boolean> => {
    const cwd = workspaceDir.value?.trim();
    const trimmed = message.trim();
    if (!cwd || busy.value) return false;
    if (!trimmed) {
      toast(t('chat.changeList.commitMessageRequired'), 'info');
      return false;
    }
    if (mode === 'staged' && !amend && stagedRows.value.length === 0) {
      toast(t('chat.changeList.noStagedToCommit'), 'info');
      return false;
    }
    busy.value = true;
    try {
      // 「暂存并提交」模式下先把未暂存改动全部暂存，再提交。
      if (mode === 'all' && unstagedRows.value.length > 0) {
        const stageRes = await GitAPI.stage({cwd, all: true});
        if (!isOk(stageRes?.code) || !stageRes.data) {
          toast(stageRes?.errMsg || t('chat.changeList.stageFailed'), 'danger');
          return false;
        }
        applyStatus(stageRes.data);
      }
      const res = await GitAPI.commit({cwd, message: trimmed, amend});
      if (!isOk(res?.code) || !res.data) {
        toast(res?.errMsg || t('chat.changeList.commitFailed'), 'danger');
        return false;
      }
      toast(t('chat.changeList.commitSuccess', {sha: res.data.shortSha}), 'success');
      await refresh();
      if (activeTab.value === 'staged' && stagedRows.value.length === 0 && unstagedRows.value.length > 0) {
        activeTab.value = 'unstaged';
      }
      return true;
    } catch (error) {
      toast(extractError(error, t('chat.changeList.commitFailed')), 'danger');
      return false;
    } finally {
      busy.value = false;
    }
  };

  const loadRemotes = async (force = false): Promise<void> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || remotesLoading.value || (remotesLoaded.value && !force)) return;
    const seq = loadSeq;
    remotesLoading.value = true;
    try {
      const res = await GitAPI.listRemotes(cwd);
      if (seq !== loadSeq) return;
      if (isOk(res?.code) && Array.isArray(res.data)) {
        remotes.value = res.data;
        remotesLoaded.value = true;
      }
    } catch {
      // 远端读取失败不阻塞用户直接触发默认 fetch。
    } finally {
      if (seq === loadSeq) remotesLoading.value = false;
    }
  };

  const fetchRemote = async (options?: {remote?: string | null; prune?: boolean}): Promise<boolean> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || fetching.value) return false;
    fetching.value = true;
    fetchError.value = '';
    try {
      const remoteName = options?.remote?.trim() || null;
      const res = await GitAPI.fetch({cwd, remote: remoteName, prune: Boolean(options?.prune)});
      if (!isOk(res?.code) || !res.data) {
        const msg = res?.errMsg || t('chat.changeList.fetchFailed');
        fetchError.value = msg;
        toast(msg, 'danger');
        return false;
      }
      fetchOutput.value = res.data.output?.trim() || '';
      lastFetchedAt.value = Date.now();
      toast(t('chat.changeList.fetchSuccess'), 'success');
      await refresh();
      return true;
    } catch (error) {
      const msg = extractError(error, t('chat.changeList.fetchFailed'));
      fetchError.value = msg;
      toast(msg, 'danger');
      return false;
    } finally {
      fetching.value = false;
    }
  };

  /** 推送当前分支到其上游；失败原因直接透出。 */
  const push = async (): Promise<boolean> => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd || pushing.value) return false;
    pushing.value = true;
    try {
      const res = await GitAPI.push({cwd});
      if (!isOk(res?.code) || !res.data) {
        toast(res?.errMsg || t('chat.changeList.pushFailed'), 'danger');
        return false;
      }
      toast(t('chat.changeList.pushSuccess'), 'success');
      await refresh();
      return true;
    } catch (error) {
      toast(extractError(error, t('chat.changeList.pushFailed')), 'danger');
      return false;
    } finally {
      pushing.value = false;
    }
  };

  /** 将当前列表投影为右侧预览面板的 review 切换列表。 */
  const toGitReviewFiles = (rows: BranchGitFileRow[]): FilePreviewReviewFile[] => {
    const cwd = workspaceDir.value?.trim();
    if (!cwd) return [];
    const baseRef = isCompareBaseMode.value ? compareRef.value : undefined;
    return rows.map(row => ({
      path: row.absolutePath,
      name: row.name,
      dir: row.dir,
      plusLines: row.plusLines,
      minusLines: row.minusLines,
      edits: 1,
      created: row.created || row.untracked,
      deleted: row.deleted,
      edit: null,
      gitDiff: {
        cwd,
        filePath: row.path,
        scope: baseRef ? 'all' : row.scope,
        ...(baseRef ? {baseRef} : {}),
        revision: revision.value,
      },
    }));
  };

  return {
    status,
    latestCommit,
    remotes,
    remotesLoaded,
    remotesLoading,
    loading,
    busy,
    fetching,
    fetchOutput,
    fetchError,
    pushing,
    lastFetchedAt,
    errorMessage,
    activeTab,
    compareRef,
    isCompareBaseMode,
    compareOptions,
    revision,
    isRepo,
    branchLabel,
    unstagedRows,
    stagedRows,
    activeRows,
    totalEntryCount,
    totals,
    reset,
    refresh,
    setCompareRef,
    loadRemotes,
    fetchRemote,
    push,
    stageFile,
    unstageFile,
    stageAll,
    discardFile,
    commit,
    toGitReviewFiles,
  };
}

/** 分支改动状态与操作的实例类型：提交表单组件按此接收宿主共享实例。 */
export type BranchGitChanges = ReturnType<typeof useBranchGitChanges>;
