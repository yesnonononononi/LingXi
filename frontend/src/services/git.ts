import http from './interceptor';
import type {Result} from './types';

/** 一条工作区变更（对应后端 GitChange）。 */
export interface GitChange {
  path: string;
  originalPath?: string | null;
  indexStatus: string;
  worktreeStatus: string;
  staged: boolean;
  unstaged: boolean;
  untracked: boolean;
  conflicted: boolean;
  stagedAdditions?: number;
  stagedDeletions?: number;
  unstagedAdditions?: number;
  unstagedDeletions?: number;
  lastModifiedAt?: number | null;
}

/** 工作区状态快照（对应后端 GitStatus）。 */
export interface GitStatus {
  isRepo: boolean;
  repoRoot?: string | null;
  branch?: string | null;
  headOid?: string | null;
  detached: boolean;
  upstream?: string | null;
  ahead: number;
  behind: number;
  hasConflicts: boolean;
  entries: GitChange[];
}

/** 单文件差异（对应后端 GitDiff）。 */
export interface GitDiff {
  path: string;
  scope: string;
  binary: boolean;
  truncated: boolean;
  additions: number;
  deletions: number;
  patch?: string | null;
}

/** 创建提交的结果（对应后端 GitCommit）。 */
export interface GitCommit {
  sha: string;
  shortSha: string;
  summary: string;
  branch?: string | null;
}

/** 分支条目（对应后端 GitBranch）。 */
export interface GitBranch {
  name: string;
  remote: boolean;
  current: boolean;
  headOid: string;
  upstream?: string | null;
  ahead: number;
  behind: number;
}

/** 分支列表视图（对应后端 GitBranchListVO）。 */
export interface GitBranchListVO {
  current?: string | null;
  items: GitBranch[];
}

/** 工作树条目（对应后端 GitWorktree）。 */
export interface GitWorktree {
  path: string;
  head: string;
  branch?: string | null;
  detached: boolean;
  bare: boolean;
  isMain: boolean;
  locked: boolean;
  lockReason?: string | null;
  prunable: boolean;
  pruneReason?: string | null;
}

/** 工作树列表视图（对应后端 GitWorktreeListVO）。 */
export interface GitWorktreeListVO {
  items: GitWorktree[];
}

/** 提交历史条目（对应后端 GitLogEntry）。 */
export interface GitLogEntry {
  sha: string;
  shortSha: string;
  subject: string;
  authorName: string;
  authorEmail: string;
  committedAt: string;
}

/** 分页提交历史（对应后端 GitLogPageVO）。 */
export interface GitLogPageVO {
  items: GitLogEntry[];
  hasMore: boolean;
}

/** 单次提交中的文件变更摘要（对应后端 GitCommitFile）。 */
export interface GitCommitFile {
  path: string;
  status: string;
  additions: number;
  deletions: number;
}

/** 单次提交详情（对应后端 GitCommitDetail）。 */
export interface GitCommitDetail {
  sha: string;
  shortSha: string;
  subject: string;
  body: string;
  authorName: string;
  authorEmail: string;
  committedAt: string;
  parents: string[];
  files: GitCommitFile[];
}

/** Stash 条目（对应后端 GitStash）。 */
export interface GitStash {
  ref: string;
  message: string;
  oid: string;
}

/** Stash 列表视图（对应后端 GitStashListVO）。 */
export interface GitStashListVO {
  items: GitStash[];
}

/** 远端条目（对应后端 GitRemote）。 */
export interface GitRemote {
  name: string;
  fetchUrl: string;
  pushUrl: string;
}

/** 远端同步结果（对应后端 GitSyncResult）。 */
export interface GitSyncResult {
  remote?: string | null;
  branch?: string | null;
  output: string;
}

export interface GitDiffQuery {
  cwd: string;
  filePath: string;
  scope?: 'unstaged' | 'staged' | 'all';
  contextLines?: number;
  baseRef?: string;
}

export interface GitPathsCommand {
  cwd: string;
  paths?: string[];
  all?: boolean;
}

export interface GitDiscardCommand {
  cwd: string;
  paths: string[];
  mode: 'tracked' | 'untracked';
}

export interface GitCommitCommand {
  cwd: string;
  message: string;
  amend?: boolean;
}

export interface GitBranchSwitchCommand {
  cwd: string;
  name: string;
  create?: boolean;
  startPoint?: string | null;
}

export interface GitBranchDeleteCommand {
  cwd: string;
  name: string;
  force?: boolean;
}

/** 创建工作树；落点目录由后端按 Git 设置的工作树根目录生成，请求不带目录。 */
export interface GitWorktreeAddCommand {
  cwd: string;
  branch: string;
  createBranch?: boolean;
  startPoint?: string | null;
}

export interface GitWorktreeRemoveCommand {
  cwd: string;
  targetPath: string;
  /** true=越过 git 的保护性拒绝（未提交改动、锁定） */
  force?: boolean;
  /** true=连同 cwd 指向该工作树的会话一起删除（用户确认后的选择） */
  deleteSessions?: boolean;
}

/** 扫描工作树关联会话的请求（移除前问用户要不要一并删除）。 */
export interface GitWorktreeSessionsQuery {
  cwd: string;
  targetPath: string;
}

/** 工作树关联会话摘要（id 是雪花字符串，不做数值转换）。 */
export interface GitWorktreeSessionRef {
  id: string;
  title: string;
}

/** 工作树关联会话清单（对应后端 GitWorktreeSessionsVO）。 */
export interface GitWorktreeSessionsVO {
  items: GitWorktreeSessionRef[];
}

export interface GitLogQuery {
  cwd: string;
  limit?: number;
  skip?: number;
  filePath?: string;
  ref?: string;
}

export interface GitStashPushCommand {
  cwd: string;
  message?: string;
  includeUntracked?: boolean;
}

export interface GitStashApplyCommand {
  cwd: string;
  ref: string;
  pop?: boolean;
}

export interface GitStashDropCommand {
  cwd: string;
  ref: string;
}

export interface GitFetchCommand {
  cwd: string;
  remote?: string | null;
  prune?: boolean;
}

export interface GitPullCommand {
  cwd: string;
  remote?: string | null;
  branch?: string | null;
}

export interface GitPushCommand {
  cwd: string;
  remote?: string | null;
  branch?: string | null;
  setUpstream?: boolean;
}

/**
 * Git 仓库与版本控制后端 API（对应后端 Git*Controller）。
 */
export class GitAPI {
  static status(cwd: string, baseRef?: string): Promise<Result<GitStatus>> {
    return http.get<any, Result<GitStatus>>('/git/status', {
      params: baseRef ? {cwd, baseRef} : {cwd},
    });
  }

  static diff(query: GitDiffQuery): Promise<Result<GitDiff>> {
    return http.get<any, Result<GitDiff>>('/git/diff', {params: query});
  }

  static stage(command: GitPathsCommand): Promise<Result<GitStatus>> {
    return http.post<any, Result<GitStatus>>('/git/stage', command);
  }

  static unstage(command: GitPathsCommand): Promise<Result<GitStatus>> {
    return http.post<any, Result<GitStatus>>('/git/unstage', command);
  }

  static discard(command: GitDiscardCommand): Promise<Result<GitStatus>> {
    return http.post<any, Result<GitStatus>>('/git/discard', command);
  }

  static commit(command: GitCommitCommand): Promise<Result<GitCommit>> {
    return http.post<any, Result<GitCommit>>('/git/commit', command);
  }

  static listBranches(cwd: string, includeRemote = true): Promise<Result<GitBranchListVO>> {
    return http.get<any, Result<GitBranchListVO>>('/git/branches', {
      params: {cwd, includeRemote},
    });
  }

  static switchBranch(command: GitBranchSwitchCommand): Promise<Result<GitStatus>> {
    return http.post<any, Result<GitStatus>>('/git/branches/switch', command);
  }

  static deleteBranch(command: GitBranchDeleteCommand): Promise<Result<GitBranchListVO>> {
    return http.post<any, Result<GitBranchListVO>>('/git/branches/delete', command);
  }

  static listWorktrees(cwd: string): Promise<Result<GitWorktreeListVO>> {
    return http.get<any, Result<GitWorktreeListVO>>('/git/worktrees', {params: {cwd}});
  }

  static addWorktree(command: GitWorktreeAddCommand): Promise<Result<GitWorktree>> {
    return http.post<any, Result<GitWorktree>>('/git/worktrees', command);
  }

  static worktreeSessions(query: GitWorktreeSessionsQuery): Promise<Result<GitWorktreeSessionsVO>> {
    return http.post<any, Result<GitWorktreeSessionsVO>>('/git/worktrees/sessions', query);
  }

  static removeWorktree(command: GitWorktreeRemoveCommand): Promise<Result<GitWorktreeListVO>> {
    return http.post<any, Result<GitWorktreeListVO>>('/git/worktrees/remove', command);
  }

  static pruneWorktrees(cwd: string): Promise<Result<GitWorktreeListVO>> {
    return http.post<any, Result<GitWorktreeListVO>>('/git/worktrees/prune', {cwd});
  }

  static log(query: GitLogQuery): Promise<Result<GitLogPageVO>> {
    return http.get<any, Result<GitLogPageVO>>('/git/log', {params: query});
  }

  static commitDetail(sha: string, cwd: string): Promise<Result<GitCommitDetail>> {
    return http.get<any, Result<GitCommitDetail>>(`/git/commits/${encodeURIComponent(sha)}`, {
      params: {cwd},
    });
  }

  static commitDiff(sha: string, cwd: string, filePath: string): Promise<Result<GitDiff>> {
    return http.get<any, Result<GitDiff>>(`/git/commits/${encodeURIComponent(sha)}/diff`, {
      params: {cwd, filePath},
    });
  }

  static listStashes(cwd: string): Promise<Result<GitStashListVO>> {
    return http.get<any, Result<GitStashListVO>>('/git/stashes', {params: {cwd}});
  }

  static pushStash(command: GitStashPushCommand): Promise<Result<GitStashListVO>> {
    return http.post<any, Result<GitStashListVO>>('/git/stashes', command);
  }

  static applyStash(command: GitStashApplyCommand): Promise<Result<GitStashListVO>> {
    return http.post<any, Result<GitStashListVO>>('/git/stashes/apply', command);
  }

  static dropStash(command: GitStashDropCommand): Promise<Result<GitStashListVO>> {
    return http.post<any, Result<GitStashListVO>>('/git/stashes/drop', command);
  }

  static listRemotes(cwd: string): Promise<Result<GitRemote[]>> {
    return http.get<any, Result<GitRemote[]>>('/git/remotes', {params: {cwd}});
  }

  static fetch(command: GitFetchCommand): Promise<Result<GitSyncResult>> {
    return http.post<any, Result<GitSyncResult>>('/git/fetch', command);
  }

  static pull(command: GitPullCommand): Promise<Result<GitSyncResult>> {
    return http.post<any, Result<GitSyncResult>>('/git/pull', command);
  }

  static push(command: GitPushCommand): Promise<Result<GitSyncResult>> {
    return http.post<any, Result<GitSyncResult>>('/git/push', command);
  }
}
