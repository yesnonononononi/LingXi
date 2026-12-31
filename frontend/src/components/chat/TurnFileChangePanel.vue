<script setup lang="ts">
/**
 * 改动清单浮动面板：支持在「本轮改动」与「当前分支」间切换。
 *
 * <p><b>本轮改动</b>：口径与对话末尾的「本轮改动」卡片一致，数据来自后端汇总
 * （{@code TurnFileEditSummaryService#summarize}），执行途中与收尾均可按需回查。</p>
 *
 * <p><b>当前分支</b>：工作区为 Git 仓库时开放，按「更改 / 已暂存」二级 Tab 展示工作区
 * 与暂存区的增删行数，支持点行在右侧预览面板查看 Git Diff、单文件/全量暂存与取消暂存、
 * 丢弃工作区更改及提交（含 Amend）。非 Git 工作区自动隐藏该视图。</p>
 */
import {computed, inject, onBeforeUnmount, ref, toRef, watch} from 'vue';
import {t} from '../../i18n';
import {isOk} from '../../utils/api';
import {formatDateTime, parseTimestamp} from '../../utils/time';
import {ApiError, describeKind} from '../../services/interceptor';
import {TurnFileChangeAPI} from '../../services/turnFileChanges';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import type {TurnFileChangeVO} from '../../types/block';
import {
  buildTurnFileChangeRows,
  toReviewFiles,
  turnFileChangeTotals,
  type TurnFileChangeRow,
} from '../../utils/turnFileChanges';
import {useBranchGitChanges, type BranchCommitMode, type BranchGitFileRow} from '../../composables/useBranchGitChanges';
import LxMarqueeText from '../common/LxMarqueeText.vue';
import LxSelect from '../common/LxSelect.vue';
import LxSkeleton from '../common/LxSkeleton.vue';

type PanelScope = 'turn' | 'branch';

const props = withDefaults(defineProps<{
  /** 是否展开（`v-model:open`）。 */
  open: boolean;
  /** 要看的轮次（末轮）；缺失时本轮视图只给一行提示，不发请求。 */
  turnId?: string | null;
  /** 所属会话：点行打开差异视图时带上。 */
  sessionId?: string | number | null;
  /** 当前工作区本地目录：存在且为 Git 仓库时启用「当前分支」视图。 */
  workspaceDir?: string | null;
  /** 该轮已落盘的文件编辑次数：执行中每多一次编辑就变，用来触发回查。 */
  editRevision?: number;
  /** 该轮是否仍在执行：只作回查信号（收尾时再查一次），不渲染。 */
  executing?: boolean;
}>(), {
  workspaceDir: null,
});

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  /** Git 提交成功后通知宿主按需同步分支头部状态。 */
  (e: 'committed'): void;
}>();

/** 清单原始数据（后端汇总）；空数组即本轮尚无文件改动。 */
const items = ref<TurnFileChangeVO[]>([]);
/** 是否正在请求本轮清单。 */
const loading = ref(false);
/** 本轮清单请求失败的用户可见文案；空串表示无错误。 */
const errorMessage = ref('');
/** 竞态令牌：只有最后一次请求的响应会被采用。 */
let requestSeq = 0;

/** 一级作用域：工作区为 Git 仓库时可在「本轮改动 / 当前分支」间切换。 */
const activeScope = ref<PanelScope>('turn');
/** 行内丢弃二次确认的目标文件路径。 */
const confirmingDiscardPath = ref<string | null>(null);
/** 提交信息与 Amend 标记。 */
const commitMessage = ref('');
const amendCommit = ref(false);
/** Fetch 目标远端（空串代表全部远端 --all）与清理已删除分支标记。 */
const selectedRemote = ref('');
const pruneRemote = ref(false);
/** 提交分裂按钮的展开菜单状态与外部点击检测容器。 */
const commitMenuOpen = ref(false);
const commitMenuRef = ref<HTMLElement | null>(null);
/** 对比基线切换菜单状态与外部点击检测容器。 */
const compareMenuOpen = ref(false);
const compareMenuRef = ref<HTMLElement | null>(null);
/** 切换对比基线（HEAD ↔ upstream）期间展示列表骨架，避免旧基线行短暂滞留。 */
const switchingCompare = ref(false);

const workspaceDirRef = toRef(props, 'workspaceDir');
const git = useBranchGitChanges(workspaceDirRef);

/** 首次点开改动清单且工作区 Git 状态尚在探测中：直接铺骨架占位，避免加载完后高度二次跳变。 */
const isInitialGitProbe = computed<boolean>(() =>
  Boolean(props.workspaceDir?.trim()) && git.status.value === null && git.loading.value
);

/** 轮次 ID 是否可用。 */
const canLoad = computed<boolean>(() => {
  const id = props.turnId;
  return id !== null && id !== undefined && String(id).trim() !== '';
});

const rows = computed<TurnFileChangeRow[]>(() => buildTurnFileChangeRows(items.value));
const totals = computed(() => turnFileChangeTotals(rows.value));
const reviewFiles = computed(() => toReviewFiles(rows.value));

const isBranchScope = computed<boolean>(() => git.isRepo.value && activeScope.value === 'branch');

const headerTotals = computed(() => (isBranchScope.value ? git.totals.value : totals.value));
const hasHeaderTotals = computed<boolean>(() =>
  isBranchScope.value ? git.totalEntryCount.value > 0 : rows.value.length > 0
);

const canCommit = computed<boolean>(() => {
  if (git.busy.value) return false;
  if (amendCommit.value) return Boolean(git.latestCommit.value);
  return git.totalEntryCount.value > 0;
});

const canStageOnly = computed<boolean>(() => !git.busy.value && git.unstagedRows.value.length > 0);
const canCommitStagedOnly = computed<boolean>(() => {
  if (git.busy.value) return false;
  if (amendCommit.value) return Boolean(git.latestCommit.value);
  return git.stagedRows.value.length > 0;
});

/** 可推送：本地存在领先上游的提交，且不处于分离头或写操作中。 */
const canPush = computed<boolean>(() => {
  const s = git.status.value;
  if (!s?.isRepo || s.detached || git.busy.value || git.pushing.value) return false;
  return Boolean(s.upstream) && s.ahead > 0;
});

const defaultCommitMode = computed<BranchCommitMode>(() =>
  git.stagedRows.value.length > 0 ? 'staged' : 'all'
);

const commitButtonLabel = computed<string>(() => {
  const stagedCount = git.stagedRows.value.length;
  const totalCount = git.totalEntryCount.value;
  if (amendCommit.value) {
    return t('chat.changeList.amendCommitBtn', {count: String(stagedCount || totalCount)});
  }
  if (stagedCount > 0) {
    return t('chat.changeList.commitStagedBtn', {count: String(stagedCount)});
  }
  return t('chat.changeList.stageAndCommitBtn', {count: String(totalCount)});
});

const aheadTooltip = computed<string>(() => {
  const ahead = git.status.value?.ahead ?? 0;
  if (ahead <= 0) return '';
  const upstream = git.status.value?.upstream;
  return upstream
    ? t('chat.changeList.aheadOfUpstream', {upstream, count: String(ahead)})
    : t('chat.changeList.aheadNoUpstream', {count: String(ahead)});
});

/** 推送按钮悬停文案：超行时说明未推送提交数，无上游时说明不可推送原因。 */
const pushTitle = computed<string>(() => {
  if (aheadTooltip.value) return aheadTooltip.value;
  const s = git.status.value;
  if (s?.isRepo && !s.detached && !s.upstream) return t('chat.changeList.pushNoUpstream');
  return t('chat.changeList.pushTitle');
});

const formatRelativeTime = (value: unknown): string => {
  const ts = parseTimestamp(value);
  if (ts === null) return '';
  const elapsed = Math.max(0, Date.now() - ts);
  if (elapsed < 60_000) return t('chat.changeList.timeJustNow');
  if (elapsed < 3_600_000) return t('chat.changeList.timeMinutesAgo', {count: String(Math.floor(elapsed / 60_000))});
  if (elapsed < 86_400_000) return t('chat.changeList.timeHoursAgo', {count: String(Math.floor(elapsed / 3_600_000))});
  const days = Math.floor(elapsed / 86_400_000);
  if (days < 30) return t('chat.changeList.timeDaysAgo', {count: String(days)});
  if (days < 365) return t('chat.changeList.timeMonthsAgo', {count: String(Math.floor(days / 30))});
  return t('chat.changeList.timeYearsAgo', {count: String(Math.floor(days / 365))});
};

const latestCommitAge = computed<string>(() => formatRelativeTime(git.latestCommit.value?.committedAt));

const latestCommitTimeTitle = computed<string>(() => formatDateTime(git.latestCommit.value?.committedAt));

const remoteOptions = computed(() => [
  {value: '', label: t('chat.changeList.fetchAllRemotes')},
  ...git.remotes.value.map(remote => ({
    value: remote.name,
    label: remote.name,
    description: remote.fetchUrl || remote.pushUrl,
  })),
]);

const selectedRemoteUrl = computed<string>(() => {
  if (!selectedRemote.value) return '';
  const found = git.remotes.value.find(item => item.name === selectedRemote.value);
  return found?.fetchUrl || found?.pushUrl || '';
});

const lastFetchedLabel = computed<string>(() => {
  if (!git.lastFetchedAt.value) return '';
  return t('chat.changeList.fetchLastAt', {time: formatRelativeTime(git.lastFetchedAt.value)});
});

/**
 * 分支列表右侧三列（相对时间 / +行 / -行）的统一列宽：
 * 网格容器自身挂 font-mono text-lx-fs-sm 让 ch 与数字同字号；
 * +N 右对齐、-M 左对齐共享中缝，既严格垂直对齐又避免短数字间出现大段空白。
 */
const branchRowMetaLayout = computed(() => {
  const list = git.activeRows.value;
  let hasAge = false;
  let maxPlusLen = 1;
  let maxMinusLen = 1;
  for (const row of list) {
    if (row.lastModifiedAt != null) hasAge = true;
    const pLen = String(row.plusLines).length;
    const mLen = String(row.minusLines).length;
    if (pLen > maxPlusLen) maxPlusLen = pLen;
    if (mLen > maxMinusLen) maxMinusLen = mLen;
  }
  const plusTrack = `${Math.min(maxPlusLen, 4) + 1}ch`;
  const minusTrack = `${Math.min(maxMinusLen, 4) + 1}ch`;
  return {
    hasAge,
    gridStyle: {
      gridTemplateColumns: hasAge
        ? `42px ${plusTrack} ${minusTrack}`
        : `${plusTrack} ${minusTrack}`,
    },
  };
});

const openFilePreview = inject(FILE_PREVIEW_KEY, null);

/** 读取本轮净改动；失败只挂提示，已展示的上一份数据不抹掉。 */
const load = async (): Promise<void> => {
  const turnId = props.turnId;
  if (!turnId) return;
  const seq = ++requestSeq;
  loading.value = true;
  errorMessage.value = '';
  try {
    const res = await TurnFileChangeAPI.summary(turnId);
    if (seq !== requestSeq) return;
    if (!isOk(res?.code)) {
      errorMessage.value = describeKind('business');
      return;
    }
    items.value = res.data ?? [];
  } catch (error) {
    if (seq !== requestSeq) return;
    errorMessage.value = error instanceof ApiError
      ? describeKind(error.kind)
      : t('chat.changeList.loadFailed');
  } finally {
    if (seq === requestSeq) loading.value = false;
  }
};

const close = (): void => {
  confirmingDiscardPath.value = null;
  commitMenuOpen.value = false;
  compareMenuOpen.value = false;
  emit('update:open', false);
};

/** 点本轮改动行打开编辑记录差异。 */
const openDiff = (row: TurnFileChangeRow): void => {
  if (!row.edit) return;
  openFilePreview?.({
    sessionId: props.sessionId ?? undefined,
    path: row.filePath,
    edit: row.edit,
    review: {files: reviewFiles.value},
  });
};

/** 点当前分支行在右侧预览面板打开 Git 差异。 */
const openGitDiff = (row: BranchGitFileRow): void => {
  const cwd = props.workspaceDir?.trim();
  if (!cwd) return;
  const baseRef = git.isCompareBaseMode.value ? git.compareRef.value : undefined;
  openFilePreview?.({
    sessionId: props.sessionId ?? undefined,
    path: row.absolutePath,
    gitDiff: {
      cwd,
      filePath: row.path,
      scope: baseRef ? 'all' : row.scope,
      ...(baseRef ? {baseRef} : {}),
      revision: git.revision.value,
    },
    review: {files: git.toGitReviewFiles(git.activeRows.value)},
  });
};

const rowTooltip = (row: BranchGitFileRow): string => {
  const timeText = formatDateTime(row.lastModifiedAt);
  return timeText ? `${row.path} · ${timeText}` : row.path;
};

const handleSelectCompareRef = async (refName: string): Promise<void> => {
  compareMenuOpen.value = false;
  confirmingDiscardPath.value = null;
  commitMenuOpen.value = false;
  if (refName === git.compareRef.value) return;
  switchingCompare.value = true;
  try {
    await git.setCompareRef(refName);
  } finally {
    switchingCompare.value = false;
  }
};

const rowStatusTag = (row: BranchGitFileRow): string => {
  if (row.conflicted) return t('chat.changeList.statusConflicted');
  if (row.untracked) return t('chat.changeList.statusUntracked');
  if (row.created) return t('turnFileChanges.created');
  if (row.deleted) return t('chat.changeList.statusDeleted');
  return '';
};

const handleAmendChange = (checked: boolean): void => {
  amendCommit.value = checked;
  if (checked && !commitMessage.value.trim() && git.latestCommit.value?.subject) {
    commitMessage.value = git.latestCommit.value.subject;
  }
};

const handleCommit = async (mode: BranchCommitMode = defaultCommitMode.value): Promise<void> => {
  commitMenuOpen.value = false;
  if (mode === 'staged' ? !canCommitStagedOnly.value : !canCommit.value) return;
  const ok = await git.commit(commitMessage.value, amendCommit.value, mode);
  if (ok) {
    commitMessage.value = '';
    amendCommit.value = false;
    confirmingDiscardPath.value = null;
    emit('committed');
  }
};

const handleStageOnly = async (): Promise<void> => {
  commitMenuOpen.value = false;
  if (!canStageOnly.value) return;
  await git.stageAll();
};

const openFetchTab = (): void => {
  git.activeTab.value = 'fetch';
  confirmingDiscardPath.value = null;
  commitMenuOpen.value = false;
  void git.loadRemotes();
};

const handleFetch = async (): Promise<void> => {
  await git.fetchRemote({remote: selectedRemote.value || null, prune: pruneRemote.value});
};

const handlePush = async (): Promise<void> => {
  if (!canPush.value) return;
  await git.push();
};

const handleDocumentPointerDown = (event: PointerEvent): void => {
  const target = event.target as Node | null;
  if (commitMenuOpen.value && !(target && commitMenuRef.value?.contains(target))) {
    commitMenuOpen.value = false;
  }
  if (compareMenuOpen.value && !(target && compareMenuRef.value?.contains(target))) {
    compareMenuOpen.value = false;
  }
};

const handleDocumentKeydown = (event: KeyboardEvent): void => {
  if (event.key !== 'Escape') return;
  if (commitMenuOpen.value) commitMenuOpen.value = false;
  if (compareMenuOpen.value) compareMenuOpen.value = false;
};

const anyDropdownOpen = computed<boolean>(() => commitMenuOpen.value || compareMenuOpen.value);

watch(anyDropdownOpen, (open) => {
  if (open) {
    document.addEventListener('pointerdown', handleDocumentPointerDown);
    document.addEventListener('keydown', handleDocumentKeydown);
  } else {
    document.removeEventListener('pointerdown', handleDocumentPointerDown);
    document.removeEventListener('keydown', handleDocumentKeydown);
  }
});

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', handleDocumentPointerDown);
  document.removeEventListener('keydown', handleDocumentKeydown);
});

const handleCommitKeydown = (event: KeyboardEvent): void => {
  if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
    event.preventDefault();
    void handleCommit();
  }
};

const handleConfirmDiscard = async (row: BranchGitFileRow): Promise<void> => {
  const ok = await git.discardFile(row);
  if (ok && confirmingDiscardPath.value === row.path) {
    confirmingDiscardPath.value = null;
  }
};

/** 切工作区时重置分支状态与内联确认，避免上一个仓库的状态短暂残留。 */
watch(workspaceDirRef, (cwd, prev) => {
  if (prev !== undefined && prev !== cwd) {
    confirmingDiscardPath.value = null;
    commitMenuOpen.value = false;
    compareMenuOpen.value = false;
    commitMessage.value = '';
    amendCommit.value = false;
    selectedRemote.value = '';
    pruneRemote.value = false;
    git.reset();
  }
  if (props.open && cwd) {
    void git.refresh();
  }
});

/** 仓库不可用时自动退回「本轮改动」。 */
watch(() => git.isRepo.value, (repo) => {
  if (!repo && activeScope.value === 'branch') {
    activeScope.value = 'turn';
  }
});

// 展开着才查数据；轮次切换先清空再按需重拉，避免上一条轮的清单留在新轮头上。
watch(
  () => [props.open, props.turnId, props.editRevision, props.executing] as const,
  ([open, turnId], previous) => {
    if (previous !== undefined && previous[1] !== turnId) {
      requestSeq++;
      loading.value = false;
      items.value = [];
      errorMessage.value = '';
    }
    if (!open) {
      confirmingDiscardPath.value = null;
      commitMenuOpen.value = false;
      compareMenuOpen.value = false;
      return;
    }
    if (turnId) {
      void load();
    } else {
      items.value = [];
      errorMessage.value = '';
    }
    if (props.workspaceDir) {
      void git.refresh();
    }
  },
  {immediate: true},
);
</script>

<template>
  <Transition name="change-list-slide">
    <aside
      v-if="open"
      data-testid="file-change-panel"
      data-slot="file-change-panel"
      role="region"
      :aria-label="t('chat.changeList.title')"
      class="absolute right-4 top-12 z-30 flex max-h-[min(82vh,calc(100%-4rem))] w-[400px] max-w-[calc(100%-2rem)] flex-col overflow-hidden rounded-lx-lg border border-lx-border bg-lx-surface-elevated shadow-lx-3 backdrop-blur-lx-panel"
    >
      <!-- 头部：标题 + 当前作用域总量 + 收起 -->
      <header class="flex shrink-0 items-center justify-between gap-2 border-b border-lx-border-subtle px-3 py-2">
        <h3 class="flex min-w-0 items-center gap-1.5 text-lx-fs-md font-semibold text-lx-primary">
          <svg class="h-3.5 w-3.5 shrink-0 text-lx-muted" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 3h8l4 4v14H6z" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M14 3v4h4M9.5 12h5M9.5 16h3" />
          </svg>
          <span class="shrink-0">{{ t('chat.changeList.title') }}</span>
          <span
            v-if="hasHeaderTotals"
            data-testid="file-change-panel-totals"
            class="inline-flex items-center gap-1 font-mono text-lx-fs-sm font-medium leading-none tabular-nums select-none"
          >
            <span class="text-lx-diff-add-ink">+{{ headerTotals.plusLines }}</span>
            <span class="text-lx-diff-del-ink">-{{ headerTotals.minusLines }}</span>
          </span>
        </h3>
        <button
          type="button"
          data-testid="file-change-panel-collapse"
          :title="t('chat.changeList.collapse')"
          :aria-label="t('chat.changeList.collapse')"
          class="rounded-lx-sm p-1 text-lx-muted transition hover:bg-lx-surface-hover hover:text-lx-primary focus-visible:outline focus-visible:outline-1 focus-visible:outline-lx-border-focus"
          @click="close"
        >
          <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
          </svg>
        </button>
      </header>

      <!-- 首次点开面板且正在探测工作区 Git 仓库：先铺与真实结构同高的骨架屏，加载完平滑落位不跳动 -->
      <template v-if="isInitialGitProbe">
        <div class="shrink-0 border-b border-lx-border-subtle px-2.5 py-2" aria-hidden="true">
          <div class="grid grid-cols-2 gap-1 rounded-lg border border-lx-border-subtle bg-lx-surface-sunken p-0.5">
            <div class="lx-skeleton h-6 rounded-md" />
            <div class="lx-skeleton h-6 rounded-md" />
          </div>
        </div>
        <div
          data-testid="file-change-panel-loading"
          role="status"
          aria-busy="true"
          class="flex h-[360px] shrink-0 flex-col overflow-hidden"
        >
          <span class="sr-only">{{ t('chat.changeList.loading') }}</span>
          <div class="flex h-[28px] shrink-0 items-center justify-between gap-2 px-3 pt-1" aria-hidden="true">
            <div class="lx-skeleton h-3 w-24" />
            <div class="lx-skeleton h-3 w-16" />
          </div>
          <div class="grid shrink-0 grid-cols-4 place-items-center border-b border-lx-border-subtle px-2.5 py-2" aria-hidden="true">
            <div class="lx-skeleton h-3 w-12" />
            <div class="lx-skeleton h-3 w-12" />
            <div class="lx-skeleton h-3 w-10" />
            <div class="lx-skeleton h-3 w-10" />
          </div>
          <div class="min-h-0 flex-1 overflow-hidden px-1 py-1">
            <LxSkeleton variant="list" :rows="8" compact />
          </div>
          <div class="flex shrink-0 items-center justify-between gap-2 border-t border-lx-border-subtle bg-lx-canvas px-2.5 py-2" aria-hidden="true">
            <div class="lx-skeleton h-3 w-3/4" />
            <div class="lx-skeleton h-2.5 w-10" />
          </div>
        </div>
      </template>

      <template v-else>
      <!-- 一级作用域切换：仅当当前工作区是 Git 仓库时显示 -->
      <div
        v-if="git.isRepo.value"
        class="shrink-0 border-b border-lx-border-subtle px-2.5 py-2"
      >
        <div
          role="group"
          :aria-label="t('chat.changeList.scopeAria')"
          class="grid grid-cols-2 gap-0.5 rounded-lg border border-lx-border-subtle bg-lx-surface-sunken p-0.5"
        >
          <button
            type="button"
            data-testid="change-list-scope-turn"
            :aria-pressed="!isBranchScope"
            :class="[
              'flex min-h-[24px] cursor-pointer items-center justify-center gap-1.5 rounded-md px-2 text-lx-fs-sm font-medium transition',
              !isBranchScope
                ? 'bg-lx-surface-elevated text-lx-primary shadow-lx-1'
                : 'text-lx-muted hover:text-lx-primary',
            ]"
            @click="activeScope = 'turn'"
          >
            <span>{{ t('chat.changeList.scopeTurn') }}</span>
            <span class="rounded-full bg-lx-surface-active px-1.5 font-mono text-lx-fs-xs leading-[15px] text-lx-secondary tabular-nums">{{ rows.length }}</span>
          </button>
          <button
            type="button"
            data-testid="change-list-scope-branch"
            :aria-pressed="isBranchScope"
            :class="[
              'flex min-h-[24px] cursor-pointer items-center justify-center gap-1.5 rounded-md px-2 text-lx-fs-sm font-medium transition',
              isBranchScope
                ? 'bg-lx-surface-elevated text-lx-primary shadow-lx-1'
                : 'text-lx-muted hover:text-lx-primary',
            ]"
            @click="activeScope = 'branch'"
          >
            <span>{{ t('chat.changeList.scopeBranch') }}</span>
            <span class="rounded-full bg-lx-surface-active px-1.5 font-mono text-lx-fs-xs leading-[15px] text-lx-secondary tabular-nums">{{ git.totalEntryCount.value }}</span>
          </button>
        </div>
      </div>

      <!-- 主内容区：Git 仓库下两个一级作用域共用同一固定高度（360px），切「本轮改动 / 当前分支」外框零跳动 -->
      <div :class="['flex shrink-0 flex-col overflow-hidden', git.isRepo.value ? 'h-[360px]' : 'h-[240px]']">
      <!-- 分支元信息行：当前分支名 + 「对比(灰色小字) 基线切换」，左右等高同字号同基线对齐 -->
      <div
        v-if="isBranchScope"
        class="flex h-[28px] shrink-0 items-center justify-between gap-2 px-3 pt-1 text-lx-fs-xs leading-none text-lx-muted"
      >
          <span class="flex h-full min-w-0 items-center gap-1" :title="git.branchLabel.value">
            <svg class="h-3 w-3 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <circle cx="6" cy="6" r="3" />
              <circle cx="18" cy="6" r="3" />
              <circle cx="6" cy="18" r="3" />
              <path d="M6 9v6M18 9a6 6 0 0 1-6 6H6" />
            </svg>
            <span class="truncate font-mono text-lx-fs-xs font-medium leading-none text-lx-secondary">{{ git.branchLabel.value }}</span>
            <span
              v-if="(git.status.value?.ahead ?? 0) > 0"
              :title="aheadTooltip"
              class="shrink-0 font-mono text-lx-fs-xs font-semibold leading-none text-lx-diff-add-ink"
            >
              ↑{{ git.status.value?.ahead }}
            </span>
          </span>
          <div ref="compareMenuRef" class="relative inline-flex h-full shrink-0 items-center">
            <button
              v-if="git.compareOptions.value.length > 1"
              type="button"
              data-testid="change-list-compare-trigger"
              :aria-expanded="compareMenuOpen"
              aria-haspopup="menu"
              :aria-label="t('chat.changeList.compareRefAria')"
              class="inline-flex h-full cursor-pointer items-center gap-1 rounded px-1 leading-none transition hover:bg-lx-surface-hover"
              @click="compareMenuOpen = !compareMenuOpen"
            >
              <span class="text-lx-fs-xs leading-none text-lx-faint">{{ t('chat.changeList.compareLabel') }}</span>
              <span class="max-w-[110px] truncate font-mono text-lx-fs-xs font-medium leading-none text-lx-secondary">{{ git.compareRef.value }}</span>
              <svg
                :class="['h-2.5 w-2.5 shrink-0 text-lx-faint transition-transform', compareMenuOpen ? 'rotate-180' : '']"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2.2"
                aria-hidden="true"
              >
                <path stroke-linecap="round" stroke-linejoin="round" d="M6 9l6 6 6-6" />
              </svg>
            </button>
            <span v-else class="inline-flex h-full items-center gap-1 leading-none select-none">
              <span class="text-lx-fs-xs leading-none text-lx-faint">{{ t('chat.changeList.compareLabel') }}</span>
              <span class="font-mono text-lx-fs-xs font-medium leading-none text-lx-secondary">HEAD</span>
            </span>

            <div
              v-if="compareMenuOpen"
              role="menu"
              data-testid="change-list-compare-menu"
              class="absolute top-full right-0 z-40 mt-1 min-w-[186px] rounded-lx-md border border-lx-border lx-material-popover p-1"
            >
              <button
                v-for="refOpt in git.compareOptions.value"
                :key="refOpt"
                type="button"
                role="menuitemradio"
                :aria-checked="git.compareRef.value === refOpt"
                :data-testid="`change-list-compare-opt-${refOpt}`"
                class="flex w-full cursor-pointer items-center justify-between gap-2 rounded-lg px-2 py-1.5 text-left transition hover:bg-lx-surface-hover"
                @click="handleSelectCompareRef(refOpt)"
              >
                <span class="min-w-0">
                  <span class="block truncate font-mono text-lx-fs-sm font-medium text-lx-primary">{{ refOpt }}</span>
                  <span class="block text-lx-fs-2xs text-lx-muted">
                    {{ refOpt === 'HEAD' ? t('chat.changeList.compareHeadDesc') : t('chat.changeList.compareUpstreamDesc') }}
                  </span>
                </span>
                <svg
                  v-if="git.compareRef.value === refOpt"
                  class="h-3.5 w-3.5 shrink-0 text-lx-primary"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2.2"
                  aria-hidden="true"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M5 13l4 4L19 7" />
                </svg>
              </button>
            </div>
          </div>
      </div>

      <!-- 二级 Tab 栏（对比 HEAD 时展示更改 / 已暂存 / 提交；对比上游基线时为只读汇总条） -->
      <div
        v-if="isBranchScope"
        class="flex shrink-0 items-center justify-between border-b border-lx-border-subtle px-2.5"
      >
        <div
          v-if="!git.isCompareBaseMode.value"
          role="tablist"
          :aria-label="t('chat.changeList.branchTabAria')"
          class="grid w-full grid-cols-4"
        >
          <button
            type="button"
            role="tab"
            data-testid="change-list-tab-unstaged"
            :aria-selected="git.activeTab.value === 'unstaged'"
            :class="[
              'relative flex cursor-pointer items-center justify-center gap-1.5 py-1.5 text-lx-fs-sm transition',
              git.activeTab.value === 'unstaged'
                ? 'font-semibold text-lx-primary after:absolute after:inset-x-2 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                : 'font-medium text-lx-muted hover:text-lx-primary',
            ]"
            @click="git.activeTab.value = 'unstaged'; confirmingDiscardPath = null; commitMenuOpen = false"
          >
            <span>{{ t('chat.changeList.tabUnstaged') }}</span>
            <span class="rounded-full bg-lx-surface-sunken px-1.5 font-mono text-lx-fs-xs leading-[15px] tabular-nums">
              {{ git.unstagedRows.value.length }}
            </span>
          </button>
          <button
            type="button"
            role="tab"
            data-testid="change-list-tab-staged"
            :aria-selected="git.activeTab.value === 'staged'"
            :class="[
              'relative flex cursor-pointer items-center justify-center gap-1.5 py-1.5 text-lx-fs-sm transition',
              git.activeTab.value === 'staged'
                ? 'font-semibold text-lx-primary after:absolute after:inset-x-2 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                : 'font-medium text-lx-muted hover:text-lx-primary',
            ]"
            @click="git.activeTab.value = 'staged'; confirmingDiscardPath = null; commitMenuOpen = false"
          >
            <span>{{ t('chat.changeList.tabStaged') }}</span>
            <span class="rounded-full bg-lx-surface-sunken px-1.5 font-mono text-lx-fs-xs leading-[15px] tabular-nums">
              {{ git.stagedRows.value.length }}
            </span>
          </button>
          <button
            type="button"
            role="tab"
            data-testid="change-list-tab-commit"
            :aria-selected="git.activeTab.value === 'commit'"
            :class="[
              'relative flex cursor-pointer items-center justify-center gap-1.5 py-1.5 text-lx-fs-sm transition',
              git.activeTab.value === 'commit'
                ? 'font-semibold text-lx-primary after:absolute after:inset-x-2 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                : 'font-medium text-lx-muted hover:text-lx-primary',
            ]"
            @click="git.activeTab.value = 'commit'; confirmingDiscardPath = null"
          >
            <span>{{ t('chat.changeList.tabCommit') }}</span>
          </button>
          <button
            type="button"
            role="tab"
            data-testid="change-list-tab-fetch"
            :aria-selected="git.activeTab.value === 'fetch'"
            :class="[
              'relative flex cursor-pointer items-center justify-center gap-1.5 py-1.5 text-lx-fs-sm transition',
              git.activeTab.value === 'fetch'
                ? 'font-semibold text-lx-primary after:absolute after:inset-x-2 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                : 'font-medium text-lx-muted hover:text-lx-primary',
            ]"
            @click="openFetchTab"
          >
            <span>{{ t('chat.changeList.tabFetch') }}</span>
          </button>
        </div>
        <div
          v-else
          data-testid="change-list-compare-banner"
          class="flex w-full items-center justify-between gap-2 py-1.5 text-lx-fs-xs text-lx-muted"
        >
          <span class="truncate">{{ t('chat.changeList.compareReadonlyBanner', {ref: git.compareRef.value}) }}</span>
          <span class="shrink-0 rounded-full bg-lx-surface-sunken px-1.5 font-mono text-lx-fs-xs leading-[15px] text-lx-secondary tabular-nums">
            {{ git.activeRows.value.length }}
          </span>
        </div>
      </div>

      <!-- ================= 视图 1：当前分支（固定高度内容区：更改 / 已暂存 / 提交） ================= -->
      <template v-if="isBranchScope">
        <!-- 二级 Tab 3：提交表单（独立页签，与列表共用固定高度避免切换跳动） -->
        <div
          v-if="!git.isCompareBaseMode.value && git.activeTab.value === 'commit'"
          role="tabpanel"
          data-testid="file-change-panel-commit-body"
          class="flex min-h-0 flex-1 flex-col gap-2 bg-lx-canvas-subtle p-2.5"
        >
          <div class="flex min-h-0 flex-1 rounded-lg border border-lx-border bg-lx-field-bg transition-colors focus-within:border-lx-border-strong">
            <textarea
              v-model="commitMessage"
              data-testid="change-list-commit-input"
              :placeholder="t('chat.changeList.commitPlaceholder')"
              class="block h-full w-full resize-none border-0 bg-transparent px-2.5 py-2 text-lx-fs-sm leading-relaxed text-lx-primary placeholder:text-lx-field-placeholder outline-none focus:outline-none focus-visible:outline-none"
              @keydown="handleCommitKeydown"
            />
          </div>
          <div class="flex shrink-0 items-center justify-between gap-2">
            <label
              :class="[
                'inline-flex items-center gap-1.5 text-lx-fs-xs select-none',
                git.latestCommit.value ? 'cursor-pointer text-lx-muted' : 'cursor-not-allowed text-lx-faint opacity-50',
              ]"
            >
              <input
                type="checkbox"
                data-testid="change-list-amend-checkbox"
                :checked="amendCommit"
                :disabled="!git.latestCommit.value || git.busy.value"
                class="h-3 w-3 accent-lx-accent"
                @change="handleAmendChange(($event.target as HTMLInputElement).checked)"
              />
              <span>{{ t('chat.changeList.amendLast') }}</span>
            </label>
            <div class="flex items-center gap-1.5">
              <button
                type="button"
                data-testid="change-list-push-btn"
                :disabled="!canPush"
                :title="pushTitle"
                class="inline-flex min-h-[26px] cursor-pointer items-center justify-center gap-1 rounded-lg border border-lx-border bg-lx-surface-elevated px-2 text-lx-fs-xs font-medium text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-40"
                @click="handlePush"
              >
                <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M12 19V5" />
                  <path stroke-linecap="round" stroke-linejoin="round" d="M5 12l7-7 7 7" />
                </svg>
                <span>{{ git.pushing.value ? t('chat.changeList.pushingBtn') : t('chat.changeList.pushBtn') }}</span>
              </button>
              <div ref="commitMenuRef" class="relative inline-flex">
                <div
                  :class="[
                    'inline-flex items-stretch overflow-hidden rounded-lg bg-lx-accent text-lx-on-accent',
                    !canCommit && !canStageOnly ? 'opacity-40' : '',
                  ]"
                >
                  <button
                    type="button"
                    data-testid="change-list-commit-btn"
                    :disabled="!canCommit"
                    class="inline-flex min-h-[26px] cursor-pointer items-center justify-center gap-1 pl-2.5 pr-2 text-lx-fs-xs font-semibold transition hover:bg-lx-accent-hover disabled:cursor-not-allowed disabled:opacity-50"
                    @click="handleCommit()"
                  >
                    <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" aria-hidden="true">
                      <path stroke-linecap="round" stroke-linejoin="round" d="M5 13l4 4L19 7" />
                    </svg>
                    <span>{{ commitButtonLabel }}</span>
                  </button>
                  <span class="my-1 w-px bg-lx-on-accent/25" aria-hidden="true" />
                  <button
                    type="button"
                    data-testid="change-list-commit-menu-trigger"
                    :disabled="git.busy.value || (!canCommit && !canStageOnly)"
                    :aria-expanded="commitMenuOpen"
                    aria-haspopup="menu"
                    :title="t('chat.changeList.commitMenuAria')"
                    :aria-label="t('chat.changeList.commitMenuAria')"
                    class="inline-flex min-h-[26px] w-[24px] cursor-pointer items-center justify-center transition hover:bg-lx-accent-hover disabled:cursor-not-allowed disabled:opacity-50"
                    @click="commitMenuOpen = !commitMenuOpen"
                  >
                    <svg
                      :class="['h-3 w-3 transition-transform', commitMenuOpen ? 'rotate-180' : '']"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="2.2"
                      aria-hidden="true"
                    >
                      <path stroke-linecap="round" stroke-linejoin="round" d="M6 9l6 6 6-6" />
                    </svg>
                  </button>
                </div>

                <!-- 上拉动作菜单：在提交页签内向上展开，避免被底部边界裁切 -->
                <div
                  v-if="commitMenuOpen"
                  role="menu"
                  data-testid="change-list-commit-menu"
                  class="absolute right-0 bottom-full z-40 mb-1.5 min-w-[164px] rounded-lx-md border border-lx-border lx-material-popover p-1"
                >
                  <button
                    type="button"
                    role="menuitem"
                    data-testid="change-list-menu-stage-only"
                    :disabled="!canStageOnly"
                    class="flex w-full cursor-pointer items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-lx-fs-sm text-lx-primary transition hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
                    @click="handleStageOnly"
                  >
                    <span>{{ t('chat.changeList.menuStageOnly') }}</span>
                    <span class="font-mono text-lx-fs-xs text-lx-muted tabular-nums">{{ git.unstagedRows.value.length }}</span>
                  </button>
                  <button
                    type="button"
                    role="menuitem"
                    data-testid="change-list-menu-commit-staged"
                    :disabled="!canCommitStagedOnly"
                    class="flex w-full cursor-pointer items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-lx-fs-sm text-lx-primary transition hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
                    @click="handleCommit('staged')"
                  >
                    <span>{{ t('chat.changeList.menuCommitStaged') }}</span>
                    <span class="font-mono text-lx-fs-xs text-lx-muted tabular-nums">{{ git.stagedRows.value.length }}</span>
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- 二级 Tab 4：Fetch 远端拉取面板 -->
        <div
          v-else-if="!git.isCompareBaseMode.value && git.activeTab.value === 'fetch'"
          role="tabpanel"
          data-testid="file-change-panel-fetch-body"
          class="flex min-h-0 flex-1 flex-col gap-2.5 bg-lx-canvas-subtle p-2.5"
        >
          <div class="space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <span class="shrink-0 text-lx-fs-xs font-medium text-lx-muted">{{ t('chat.changeList.fetchRemoteLabel') }}</span>
              <div class="min-w-0 flex-1">
                <LxSelect
                  v-model="selectedRemote"
                  :options="remoteOptions"
                  variant="settings"
                  size="sm"
                  :disabled="git.fetching.value || git.remotesLoading.value"
                  :label="t('chat.changeList.fetchRemoteLabel')"
                  data-testid="change-list-fetch-remote-select"
                />
              </div>
            </div>
            <p v-if="selectedRemoteUrl" class="truncate pl-9 font-mono text-lx-fs-2xs text-lx-faint" :title="selectedRemoteUrl">
              {{ selectedRemoteUrl }}
            </p>
            <p v-else-if="git.remotesLoaded.value && !git.remotes.value.length" class="pl-9 text-lx-fs-2xs text-lx-muted">
              {{ t('chat.changeList.fetchNoRemotes') }}
            </p>
          </div>

          <div class="flex shrink-0 items-center justify-between gap-2">
            <label class="inline-flex cursor-pointer items-center gap-1.5 text-lx-fs-xs text-lx-muted select-none">
              <input
                v-model="pruneRemote"
                type="checkbox"
                data-testid="change-list-fetch-prune"
                :disabled="git.fetching.value"
                class="h-3 w-3 accent-lx-accent"
              />
              <span>{{ t('chat.changeList.fetchPrune') }}</span>
            </label>
            <button
              type="button"
              data-testid="change-list-fetch-btn"
              :disabled="git.fetching.value"
              class="inline-flex min-h-[26px] shrink-0 cursor-pointer items-center justify-center gap-1.5 rounded-lg bg-lx-accent px-3 text-lx-fs-xs font-semibold text-lx-on-accent transition hover:bg-lx-accent-hover disabled:cursor-not-allowed disabled:opacity-50"
              @click="handleFetch"
            >
              <svg
                :class="['h-3 w-3', git.fetching.value ? 'animate-spin' : '']"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2.2"
                aria-hidden="true"
              >
                <path stroke-linecap="round" stroke-linejoin="round" d="M4 4v5h5M20 20v-5h-5" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M20.49 9A9 9 0 0 0 5.64 5.64L4 9m16 6-1.64 3.36A9 9 0 0 1 3.51 15" />
              </svg>
              <span>{{ git.fetching.value ? t('chat.changeList.fetchingBtn') : t('chat.changeList.fetchBtn') }}</span>
            </button>
          </div>

          <div class="flex min-h-0 flex-1 flex-col overflow-hidden rounded-lg border border-lx-border bg-lx-field-bg">
            <div
              v-if="git.fetchError.value"
              data-testid="change-list-fetch-error"
              class="min-h-0 flex-1 overflow-y-auto px-2.5 py-2 text-lx-fs-xs leading-relaxed text-lx-danger"
            >
              {{ git.fetchError.value }}
            </div>
            <pre
              v-else-if="git.fetchOutput.value"
              data-testid="change-list-fetch-output"
              class="m-0 min-h-0 flex-1 overflow-y-auto whitespace-pre-wrap break-all px-2.5 py-2 font-mono text-lx-fs-2xs leading-relaxed text-lx-secondary"
            >{{ git.fetchOutput.value }}</pre>
            <div
              v-else-if="git.lastFetchedAt.value"
              data-testid="change-list-fetch-empty-output"
              class="flex min-h-0 flex-1 flex-col items-center justify-center gap-1 px-3 text-center text-lx-fs-xs text-lx-muted"
            >
              <span>{{ t('chat.changeList.fetchNoOutput') }}</span>
              <span v-if="lastFetchedLabel" class="text-lx-fs-2xs text-lx-faint">{{ lastFetchedLabel }}</span>
            </div>
            <div
              v-else
              class="flex min-h-0 flex-1 items-center justify-center px-3 text-center text-lx-fs-xs leading-relaxed text-lx-muted"
            >
              {{ t('chat.changeList.fetchIdleHint') }}
            </div>
          </div>
        </div>

        <!-- 二级 Tab 1 / 2：更改与已暂存文件列表（固定高度滚动框） -->
        <div
          v-else
          role="tabpanel"
          data-testid="file-change-panel-branch-body"
          class="min-h-0 flex-1 overflow-y-auto overscroll-contain px-1.5 py-1.5 [scrollbar-gutter:stable]"
        >
          <div
            v-if="git.errorMessage.value"
            data-testid="file-change-panel-git-error"
            class="mb-2 space-y-1.5 rounded-lx-md border border-lx-danger-border bg-lx-danger-soft px-2.5 py-2 text-lx-fs-sm text-lx-danger"
          >
            <p class="leading-relaxed">{{ git.errorMessage.value }}</p>
            <button
              type="button"
              :disabled="git.loading.value"
              class="rounded-lx-sm border border-lx-danger-border px-2 py-0.5 text-lx-fs-xs font-medium transition hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
              @click="git.refresh()"
            >{{ t('chat.changeList.retry') }}</button>
          </div>

          <div
            v-if="switchingCompare || (git.loading.value && !git.totalEntryCount.value)"
            data-testid="file-change-panel-branch-loading"
            class="py-0.5"
          >
            <LxSkeleton variant="list" :rows="6" compact :label="t('chat.changeList.loading')" />
          </div>

          <div
            v-else-if="!git.activeRows.value.length"
            data-testid="file-change-panel-branch-empty"
            class="flex h-full flex-col items-center justify-center gap-2 px-2 text-center text-lx-fs-sm text-lx-muted"
          >
            <template v-if="git.isCompareBaseMode.value">
              <span>{{ t('chat.changeList.compareClean', {ref: git.compareRef.value}) }}</span>
            </template>
            <template v-else-if="git.totalEntryCount.value === 0">
              <span>{{ t('chat.changeList.branchClean') }}</span>
            </template>
            <template v-else-if="git.activeTab.value === 'unstaged'">
              <span>{{ t('chat.changeList.unstagedEmpty') }}</span>
              <button
                type="button"
                class="cursor-pointer rounded-md border border-lx-border px-2 py-0.5 text-lx-fs-xs font-medium text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary"
                @click="git.activeTab.value = 'staged'"
              >{{ t('chat.changeList.jumpToStaged', {count: String(git.stagedRows.value.length)}) }}</button>
            </template>
            <template v-else>
              <span>{{ t('chat.changeList.stagedEmpty') }}</span>
              <button
                type="button"
                class="cursor-pointer rounded-md border border-lx-border px-2 py-0.5 text-lx-fs-xs font-medium text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary"
                @click="git.activeTab.value = 'unstaged'"
              >{{ t('chat.changeList.jumpToUnstaged', {count: String(git.unstagedRows.value.length)}) }}</button>
            </template>
          </div>

          <div v-else class="flex flex-col gap-0.5">
            <div
              v-for="row in git.activeRows.value"
              :key="`${git.compareRef.value}:${row.scope}:${row.path}`"
              :title="rowTooltip(row)"
              data-testid="branch-change-row"
              :class="[
                'group flex h-[30px] w-full shrink-0 cursor-pointer items-center justify-between gap-2 rounded-lg px-2 transition-colors hover:bg-lx-surface-hover',
                confirmingDiscardPath === row.path ? 'bg-lx-surface-hover' : '',
              ]"
              @click="openGitDiff(row)"
            >
              <!-- 纯文件名左对齐（无左侧图标），保留后缀截断 -->
              <span class="flex min-w-0 flex-1 items-baseline">
                <span
                  :class="[
                    'truncate text-lx-fs-sm font-normal',
                    row.deleted ? 'text-lx-faint line-through' : 'text-lx-primary',
                  ]"
                >{{ row.stem }}</span>
                <span
                  v-if="row.ext"
                  :class="[
                    'shrink-0 text-lx-fs-sm font-normal',
                    row.deleted ? 'text-lx-faint line-through' : 'text-lx-primary',
                  ]"
                >{{ row.ext }}</span>
                <span
                  v-if="rowStatusTag(row)"
                  :class="[
                    'ml-1.5 shrink-0 text-lx-fs-xs',
                    row.conflicted ? 'text-lx-danger' : 'text-lx-muted',
                  ]"
                >· {{ rowStatusTag(row) }}</span>
              </span>

              <!-- 右侧固定高度槽位：三列（时间右对齐 / +行右对齐 / -行左对齐）紧凑贴合；对比 HEAD 时悬停切操作按钮 -->
              <span class="inline-flex h-[22px] shrink-0 items-center justify-end" @click.stop>
                <span
                  :style="branchRowMetaLayout.gridStyle"
                  :class="[
                    'h-[22px] items-center gap-x-1 font-mono text-lx-fs-sm leading-none select-none',
                    git.isCompareBaseMode.value
                      ? 'grid'
                      : (confirmingDiscardPath === row.path ? 'hidden' : 'grid group-hover:hidden group-focus-within:hidden'),
                  ]"
                >
                  <span
                    v-if="branchRowMetaLayout.hasAge"
                    data-testid="branch-change-row-age"
                    class="whitespace-nowrap text-right font-sans text-lx-fs-2xs text-lx-faint tabular-nums"
                  >{{ formatRelativeTime(row.lastModifiedAt) }}</span>
                  <span class="text-right text-lx-diff-add-ink tabular-nums">+{{ row.plusLines }}</span>
                  <span class="text-left text-lx-diff-del-ink tabular-nums">-{{ row.minusLines }}</span>
                </span>

                <template v-if="!git.isCompareBaseMode.value">
                  <span
                    v-if="confirmingDiscardPath === row.path"
                    class="inline-flex h-[22px] items-center gap-1 rounded-md border border-lx-danger-border bg-lx-danger-soft px-1.5 text-lx-fs-xs text-lx-danger"
                  >
                    <span>{{ t('chat.changeList.discardConfirm') }}</span>
                    <button
                      type="button"
                      data-testid="branch-discard-confirm"
                      :disabled="git.busy.value"
                      class="cursor-pointer rounded bg-lx-danger px-1.5 py-0.5 text-lx-fs-xs leading-none font-semibold text-white disabled:opacity-40"
                      @click="handleConfirmDiscard(row)"
                    >{{ t('common.confirm') }}</button>
                    <button
                      type="button"
                      class="cursor-pointer rounded px-1 py-0.5 text-lx-fs-xs leading-none text-lx-secondary hover:text-lx-primary"
                      @click="confirmingDiscardPath = null"
                    >{{ t('common.cancel') }}</button>
                  </span>

                  <span
                    v-else
                    class="hidden items-center gap-0.5 group-hover:inline-flex group-focus-within:inline-flex"
                  >
                    <button
                      v-if="row.scope === 'unstaged'"
                      type="button"
                      data-testid="branch-row-discard"
                      :disabled="git.busy.value"
                      :title="t('chat.changeList.discardFile')"
                      :aria-label="t('chat.changeList.discardFile')"
                      class="inline-flex h-[22px] w-[22px] cursor-pointer items-center justify-center rounded-md text-lx-muted transition hover:bg-lx-danger-soft hover:text-lx-danger disabled:opacity-40"
                      @click="confirmingDiscardPath = row.path"
                    >
                      <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                        <path stroke-linecap="round" stroke-linejoin="round" d="M9 14L4 9l5-5" />
                        <path stroke-linecap="round" d="M20 20v-7a4 4 0 0 0-4-4H4" />
                      </svg>
                    </button>
                    <button
                      type="button"
                      :data-testid="row.staged ? 'branch-row-unstage' : 'branch-row-stage'"
                      :disabled="git.busy.value"
                      :title="row.staged ? t('chat.changeList.unstageFile') : t('chat.changeList.stageFile')"
                      :aria-label="row.staged ? t('chat.changeList.unstageFile') : t('chat.changeList.stageFile')"
                      class="inline-flex h-[22px] w-[22px] cursor-pointer items-center justify-center rounded-md text-lx-muted transition hover:bg-lx-surface-active hover:text-lx-primary disabled:opacity-40"
                      @click="row.staged ? git.unstageFile(row.path) : git.stageFile(row.path)"
                    >
                      <svg v-if="row.staged" class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
                        <path stroke-linecap="round" d="M5 12h14" />
                      </svg>
                      <svg v-else class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
                        <path stroke-linecap="round" d="M12 5v14M5 12h14" />
                      </svg>
                    </button>
                  </span>
                </template>
              </span>
            </div>
          </div>
        </div>

        <!-- 最近一条提交：标题接入现有 LxMarqueeText，悬停溢出时平滑跑马灯滚动 -->
        <div
          v-if="git.latestCommit.value"
          data-testid="change-list-latest-commit"
          class="flex shrink-0 items-center justify-between gap-2 border-t border-lx-border-subtle bg-lx-canvas px-2.5 py-1.5 text-lx-fs-xs text-lx-muted"
        >
          <span class="flex min-w-0 flex-1 items-center gap-1.5">
            <span class="shrink-0 rounded bg-lx-surface-sunken px-1 py-0.5 font-mono text-lx-fs-2xs text-lx-secondary">
              {{ git.latestCommit.value.shortSha }}
            </span>
            <LxMarqueeText
              :text="git.latestCommit.value.subject"
              :title="git.latestCommit.value.subject"
            />
          </span>
          <span
            v-if="latestCommitAge"
            data-testid="change-list-latest-commit-age"
            :title="latestCommitTimeTitle"
            class="shrink-0 text-lx-fs-2xs text-lx-faint select-none"
          >
            {{ latestCommitAge }}
          </span>
        </div>
      </template>

      <!-- ================= 视图 2：本轮改动（与当前分支一致的固定高度滚动框，无内容居中） ================= -->
      <div
        v-else
        data-testid="file-change-panel-body"
        class="flex min-h-0 flex-1 flex-col overflow-y-auto overscroll-contain px-1.5 py-1.5 [scrollbar-gutter:stable]"
      >
        <div
          v-if="errorMessage"
          data-testid="file-change-panel-error"
          class="mb-2 shrink-0 space-y-2 rounded-lx-md border border-lx-danger-border bg-lx-danger-soft px-2.5 py-2 text-lx-fs-sm text-lx-danger"
        >
          <p class="leading-relaxed">{{ errorMessage }}</p>
          <button
            type="button"
            :disabled="loading || !canLoad"
            class="rounded-lx-sm border border-lx-danger-border px-2 py-0.5 text-lx-fs-xs font-medium transition hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
            @click="load()"
          >{{ t('chat.changeList.retry') }}</button>
        </div>

        <p
          v-if="!canLoad"
          data-testid="file-change-panel-no-turn"
          class="flex flex-1 items-center justify-center px-2 text-center text-lx-fs-sm text-lx-muted"
        >
          {{ t('chat.changeList.noTurn') }}
        </p>

        <template v-else>
          <div
            v-if="loading && !rows.length"
            data-testid="file-change-panel-loading"
            class="py-0.5"
          >
            <LxSkeleton variant="list" :rows="6" compact :label="t('chat.changeList.loading')" />
          </div>
          <p
            v-else-if="!rows.length"
            data-testid="file-change-panel-empty"
            class="flex flex-1 items-center justify-center px-2 text-center text-lx-fs-sm text-lx-muted"
          >{{ t('chat.changeList.empty') }}</p>

          <template v-else>
            <div class="flex flex-col gap-0.5">
              <component
                :is="row.edit ? 'button' : 'div'"
                v-for="row in rows"
                :key="row.filePath"
                :type="row.edit ? 'button' : undefined"
                :title="row.filePath"
                :class="[
                  'group flex h-[30px] w-full shrink-0 items-center gap-2 rounded-lg px-2 text-left transition-colors',
                  row.edit
                    ? 'cursor-pointer hover:bg-lx-surface-hover focus-visible:outline focus-visible:outline-1 focus-visible:outline-lx-border-focus'
                    : '',
                ]"
                data-testid="file-change-panel-row"
                @click="openDiff(row)"
              >
                <span class="flex min-w-0 flex-1 items-center gap-1.5">
                  <span
                    :class="['truncate text-lx-fs-sm font-normal transition-colors', row.deleted ? 'text-lx-faint' : 'text-lx-primary']"
                  >
                    {{ row.name }}
                  </span>
                  <span v-if="row.created" data-testid="file-change-panel-row-created" class="shrink-0 text-lx-fs-xs text-lx-muted">· {{ t('turnFileChanges.created') }}</span>
                  <span v-if="row.rolledBack" data-testid="file-change-panel-row-rolled-back" class="shrink-0 text-lx-fs-xs text-lx-muted">· {{ t('turnFileChanges.rolledBack') }}</span>
                </span>
                <span class="inline-flex shrink-0 items-center gap-1 font-mono text-lx-fs-sm tabular-nums leading-none select-none">
                  <span class="text-lx-diff-add-ink">+{{ row.plusLines }}</span>
                  <span class="text-lx-diff-del-ink">-{{ row.minusLines }}</span>
                </span>
              </component>
            </div>
          </template>
        </template>
      </div>
      </div>
      </template>
    </aside>
  </Transition>
</template>

<style scoped>
/* 滑入/滑出：与用量审计面板同一套「右侧推入 + 淡入」，收起后完全不可点 */
.change-list-slide-enter-active,
.change-list-slide-leave-active {
  transition: transform 300ms cubic-bezier(0.16, 1, 0.3, 1), opacity 250ms ease;
}

.change-list-slide-leave-active {
  pointer-events: none;
}

.change-list-slide-enter-from,
.change-list-slide-leave-to {
  transform: translateX(110%);
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .change-list-slide-enter-active,
  .change-list-slide-leave-active {
    transition: none;
  }
}
</style>
