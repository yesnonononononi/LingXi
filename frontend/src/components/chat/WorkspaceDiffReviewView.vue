<script setup lang="ts">
/**
 * 工作区 Diff 审查页：预览面板内的独立标签页（工具栏「审查」卡片入口）。
 *
 * <p>复用公共组件 {@link DiffReviewWorkbench} 承担双栏布局、纯主题画布底色、
 * Shiki 双侧着色与合并/50-50分栏渲染；本组件只专注 Git 分支状态、基线切换、
 * 文件筛选、暂存/丢弃与提交工作流。</p>
 */
import {computed, onBeforeUnmount, ref, toRef, watch} from 'vue';
import {t} from '../../i18n';
import {isOk} from '../../utils/api';
import {formatDateTime, parseTimestamp} from '../../utils/time';
import {GitAPI} from '../../services/git';
import type {FilePreviewOpenRequest} from '../../types/filePreview';
import {
  useBranchGitChanges,
  type BranchCommitMode,
  type BranchGitFileRow,
} from '../../composables/useBranchGitChanges';
import DiffReviewWorkbench, {type DiffViewLayoutMode} from './DiffReviewWorkbench.vue';
import LxMarqueeText from '../common/LxMarqueeText.vue';
import LxSkeleton from '../common/LxSkeleton.vue';

const props = withDefaults(defineProps<{
  workspaceDir?: string | null;
  sessionId?: string | number | null;
  isDark?: boolean;
}>(), {
  workspaceDir: null,
  sessionId: null,
  isDark: false,
});

const emit = defineEmits<{
  (e: 'openFile', request: FilePreviewOpenRequest): void;
}>();

const workspaceDirRef = toRef(props, 'workspaceDir');
const git = useBranchGitChanges(workspaceDirRef);

const searchQuery = ref('');
const selectedKey = ref('');
const diffMode = ref<DiffViewLayoutMode>('unified');
const confirmingDiscardPath = ref<string | null>(null);
const commitMessage = ref('');
const amendCommit = ref(false);
const commitMenuOpen = ref(false);
const commitMenuRef = ref<HTMLElement | null>(null);
const compareMenuOpen = ref(false);
const compareMenuRef = ref<HTMLElement | null>(null);

const diffLoading = ref(false);
const diffError = ref('');
const diffBinary = ref(false);
const diffTruncated = ref(false);
const patchText = ref('');
let diffSeq = 0;

/** 左侧过滤后的文件列表（仅在更改 / 已暂存或对比上游模式下展示）。 */
const listRows = computed<BranchGitFileRow[]>(() => {
  const base = git.isCompareBaseMode.value
    ? git.unstagedRows.value
    : (git.activeTab.value === 'staged' ? git.stagedRows.value : git.unstagedRows.value);
  const q = searchQuery.value.trim().toLowerCase();
  if (!q) return base;
  return base.filter(row => row.name.toLowerCase().includes(q) || row.path.toLowerCase().includes(q));
});

const allSelectableRows = computed<BranchGitFileRow[]>(() => {
  if (git.isCompareBaseMode.value) return git.unstagedRows.value;
  if (git.activeTab.value === 'staged') return git.stagedRows.value;
  if (git.activeTab.value === 'unstaged') return git.unstagedRows.value;
  return git.stagedRows.value.length ? git.stagedRows.value : git.unstagedRows.value;
});

const rowKey = (row: BranchGitFileRow): string => `${git.compareRef.value}:${row.scope}:${row.path}`;

const selectedRow = computed<BranchGitFileRow | null>(() => {
  const pool = allSelectableRows.value;
  if (!pool.length) return null;
  const hit = pool.find(row => rowKey(row) === selectedKey.value);
  return hit ?? pool[0] ?? null;
});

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

const rowStatusTag = (row: BranchGitFileRow): string => {
  if (row.conflicted) return t('chat.changeList.statusConflicted');
  if (row.untracked) return t('chat.changeList.statusUntracked');
  if (row.created) return t('turnFileChanges.created');
  if (row.deleted) return t('chat.changeList.statusDeleted');
  return '';
};

const selectRow = (row: BranchGitFileRow): void => {
  selectedKey.value = rowKey(row);
};

const loadSelectedDiff = async (): Promise<void> => {
  const row = selectedRow.value;
  const cwd = props.workspaceDir?.trim();
  const seq = ++diffSeq;
  if (!row || !cwd) {
    diffLoading.value = false;
    diffError.value = '';
    diffBinary.value = false;
    diffTruncated.value = false;
    patchText.value = '';
    return;
  }
  diffLoading.value = true;
  diffError.value = '';
  diffBinary.value = false;
  diffTruncated.value = false;
  try {
    const baseRef = git.isCompareBaseMode.value ? git.compareRef.value : undefined;
    const res = await GitAPI.diff({
      cwd,
      filePath: row.path,
      scope: baseRef ? 'all' : row.scope,
      contextLines: 5,
      ...(baseRef ? {baseRef} : {}),
    });
    if (seq !== diffSeq) return;
    if (!isOk(res?.code) || !res.data) {
      diffError.value = t('filePreview.diffUnavailable');
      patchText.value = '';
      return;
    }
    diffBinary.value = Boolean(res.data.binary);
    diffTruncated.value = Boolean(res.data.truncated);
    patchText.value = res.data.binary ? '' : (res.data.patch ?? '');
  } catch {
    if (seq !== diffSeq) return;
    diffError.value = t('filePreview.diffUnavailable');
    patchText.value = '';
  } finally {
    if (seq === diffSeq) diffLoading.value = false;
  }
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
  }
};

const handleStageOnly = async (): Promise<void> => {
  commitMenuOpen.value = false;
  if (!canStageOnly.value) return;
  await git.stageAll();
};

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

const handleSelectCompareRef = async (refName: string): Promise<void> => {
  compareMenuOpen.value = false;
  confirmingDiscardPath.value = null;
  commitMenuOpen.value = false;
  await git.setCompareRef(refName);
};

const openSelectedSource = (): void => {
  const row = selectedRow.value;
  if (!row || row.deleted) return;
  emit('openFile', {
    sessionId: props.sessionId ?? undefined,
    path: row.absolutePath,
  });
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

watch(workspaceDirRef, (cwd, prev) => {
  if (prev !== undefined && prev !== cwd) {
    selectedKey.value = '';
    searchQuery.value = '';
    confirmingDiscardPath.value = null;
    commitMenuOpen.value = false;
    compareMenuOpen.value = false;
    git.reset();
  }
  if (cwd) {
    void git.refresh();
  }
}, {immediate: true});

watch(
  () => [selectedRow.value ? rowKey(selectedRow.value) : '', git.revision.value] as const,
  () => {
    if (selectedRow.value) {
      selectedKey.value = rowKey(selectedRow.value);
    }
    void loadSelectedDiff();
  },
  {immediate: true},
);
</script>

<template>
  <div class="flex min-h-0 min-w-0 flex-1 flex-col bg-lx-canvas text-lx-primary" data-testid="workspace-diff-review">
    <!-- 无工作区或非 Git 仓库 -->
    <div v-if="!workspaceDir" class="flex flex-1 items-center justify-center p-6 text-lx-fs-md text-lx-muted">
      {{ t('filePreview.reviewNoWorkspace') }}
    </div>
    <div v-else-if="!git.loading.value && git.status.value && !git.isRepo.value" class="flex flex-1 items-center justify-center p-6 text-lx-fs-md text-lx-muted">
      {{ t('filePreview.reviewNotRepo') }}
    </div>

    <!-- 复用公共 DiffReviewWorkbench：左栏文件/提交 + 右栏 Diff（纯白主题底色、严格 50/50 分栏） -->
    <DiffReviewWorkbench
      v-else
      :showSidebar="true"
      :patch="patchText"
      :fileName="selectedRow?.name ?? ''"
      :isDark="isDark"
      :mode="diffMode"
      :loading="diffLoading"
      :error="diffError"
      :binary="diffBinary"
      :truncated="diffTruncated"
      :emptyText="selectedRow ? t('filePreview.noContent') : t('filePreview.reviewSelectFileHint')"
    >
      <template #sidebar>
        <!-- 分支头与基线切换 -->
        <div class="flex h-10 shrink-0 items-center justify-between gap-2 border-b border-lx-border-subtle px-2.5">
          <div class="flex min-w-0 items-center gap-1.5 text-lx-fs-xs leading-none">
            <svg class="h-3.5 w-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <circle cx="6" cy="6" r="3" />
              <circle cx="18" cy="6" r="3" />
              <circle cx="6" cy="18" r="3" />
              <path d="M6 9v6M18 9a6 6 0 0 1-6 6H6" />
            </svg>
            <span class="truncate font-mono text-lx-fs-xs font-medium leading-none text-lx-primary" :title="git.branchLabel.value">
              {{ git.branchLabel.value || 'HEAD' }}
            </span>
            <span
              v-if="(git.status.value?.ahead ?? 0) > 0"
              :title="aheadTooltip"
              class="shrink-0 font-mono text-lx-fs-xs font-semibold leading-none text-lx-diff-add-ink"
            >↑{{ git.status.value?.ahead }}</span>
          </div>

          <div class="flex shrink-0 items-center gap-1">
            <div ref="compareMenuRef" class="relative inline-flex items-center">
              <button
                v-if="git.compareOptions.value.length > 1"
                type="button"
                data-testid="review-compare-trigger"
                :aria-expanded="compareMenuOpen"
                aria-haspopup="menu"
                class="inline-flex h-6 cursor-pointer items-center gap-1 rounded px-1.5 text-lx-fs-xs leading-none transition hover:bg-lx-surface-hover"
                @click="compareMenuOpen = !compareMenuOpen"
              >
                <span class="text-lx-faint">{{ t('chat.changeList.compareLabel') }}</span>
                <span class="max-w-[84px] truncate font-mono font-medium text-lx-secondary">{{ git.compareRef.value }}</span>
                <svg
                  :class="['h-2.5 w-2.5 text-lx-faint transition-transform', compareMenuOpen ? 'rotate-180' : '']"
                  viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M6 9l6 6 6-6" />
                </svg>
              </button>
              <span v-else class="inline-flex items-center gap-1 px-1 text-lx-fs-xs leading-none select-none">
                <span class="text-lx-faint">{{ t('chat.changeList.compareLabel') }}</span>
                <span class="font-mono font-medium text-lx-secondary">HEAD</span>
              </span>

              <div
                v-if="compareMenuOpen"
                role="menu"
                class="absolute top-full right-0 z-40 mt-1 min-w-[186px] rounded-lx-md border border-lx-border bg-lx-popover-surface p-1 text-lx-popover-ink shadow-lx-3"
              >
                <button
                  v-for="refOpt in git.compareOptions.value"
                  :key="refOpt"
                  type="button"
                  role="menuitemradio"
                  :aria-checked="git.compareRef.value === refOpt"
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
                    viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true"
                  >
                    <path stroke-linecap="round" stroke-linejoin="round" d="M5 13l4 4L19 7" />
                  </svg>
                </button>
              </div>
            </div>

            <button
              type="button"
              :disabled="git.loading.value"
              :title="t('common.refresh')"
              :aria-label="t('common.refresh')"
              class="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded text-lx-muted transition hover:bg-lx-surface-hover hover:text-lx-primary disabled:opacity-40"
              @click="git.refresh()"
            >
              <svg :class="['h-3.5 w-3.5', git.loading.value ? 'animate-spin' : '']" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" d="M21 12a9 9 0 1 1-2.64-6.36" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M21 3v6h-6" />
              </svg>
            </button>
          </div>
        </div>

        <!-- 搜索框（列表页签展示） -->
        <div
          v-if="git.isCompareBaseMode.value || git.activeTab.value !== 'commit'"
          class="shrink-0 border-b border-lx-border-subtle px-2.5 py-2"
        >
          <div class="relative flex items-center">
            <svg class="pointer-events-none absolute left-2 h-3.5 w-3.5 text-lx-faint" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <circle cx="11" cy="11" r="7" />
              <path stroke-linecap="round" d="m20 20-3.5-3.5" />
            </svg>
            <input
              v-model="searchQuery"
              type="search"
              :placeholder="t('filePreview.reviewFilterPlaceholder')"
              class="h-7 w-full rounded-lg border border-lx-border bg-lx-field-bg pr-2 pl-7 text-lx-fs-sm text-lx-primary placeholder:text-lx-field-placeholder outline-none focus:border-lx-border-strong focus:outline-none"
            />
          </div>
        </div>

        <!-- 二级 Tab：更改 / 已暂存 / 提交 或 只读基线汇总 -->
        <div class="flex shrink-0 items-center justify-between border-b border-lx-border-subtle px-2.5">
          <div v-if="!git.isCompareBaseMode.value" role="tablist" class="flex items-stretch gap-3">
            <button
              type="button"
              role="tab"
              :aria-selected="git.activeTab.value === 'unstaged'"
              :class="[
                'relative flex cursor-pointer items-center gap-1.5 py-2 text-lx-fs-sm transition',
                git.activeTab.value === 'unstaged'
                  ? 'font-semibold text-lx-primary after:absolute after:inset-x-0 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                  : 'font-medium text-lx-muted hover:text-lx-primary',
              ]"
              @click="git.activeTab.value = 'unstaged'; confirmingDiscardPath = null; commitMenuOpen = false"
            >
              <span>{{ t('chat.changeList.tabUnstaged') }}</span>
              <span class="rounded-full bg-lx-surface-sunken px-1.5 font-mono text-lx-fs-xs leading-[15px] tabular-nums">{{ git.unstagedRows.value.length }}</span>
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="git.activeTab.value === 'staged'"
              :class="[
                'relative flex cursor-pointer items-center gap-1.5 py-2 text-lx-fs-sm transition',
                git.activeTab.value === 'staged'
                  ? 'font-semibold text-lx-primary after:absolute after:inset-x-0 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                  : 'font-medium text-lx-muted hover:text-lx-primary',
              ]"
              @click="git.activeTab.value = 'staged'; confirmingDiscardPath = null; commitMenuOpen = false"
            >
              <span>{{ t('chat.changeList.tabStaged') }}</span>
              <span class="rounded-full bg-lx-surface-sunken px-1.5 font-mono text-lx-fs-xs leading-[15px] tabular-nums">{{ git.stagedRows.value.length }}</span>
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="git.activeTab.value === 'commit'"
              :class="[
                'relative flex cursor-pointer items-center gap-1.5 py-2 text-lx-fs-sm transition',
                git.activeTab.value === 'commit'
                  ? 'font-semibold text-lx-primary after:absolute after:inset-x-0 after:-bottom-px after:h-[2px] after:rounded-t after:bg-lx-accent'
                  : 'font-medium text-lx-muted hover:text-lx-primary',
              ]"
              @click="git.activeTab.value = 'commit'; confirmingDiscardPath = null"
            >
              <span>{{ t('chat.changeList.tabCommit') }}</span>
            </button>
          </div>
          <div v-else class="flex w-full items-center justify-between gap-2 py-2 text-lx-fs-xs text-lx-muted">
            <span class="truncate">{{ t('chat.changeList.compareReadonlyBanner', {ref: git.compareRef.value}) }}</span>
            <span class="shrink-0 rounded-full bg-lx-surface-sunken px-1.5 font-mono text-lx-fs-xs text-lx-secondary tabular-nums">{{ listRows.length }}</span>
          </div>
        </div>

        <!-- 左侧内容：提交表单 Tab -->
        <div
          v-if="!git.isCompareBaseMode.value && git.activeTab.value === 'commit'"
          class="flex min-h-0 flex-1 flex-col gap-2.5 bg-lx-canvas p-2.5"
        >
          <div class="flex min-h-0 flex-1 rounded-lg border border-lx-border bg-lx-field-bg transition-colors focus-within:border-lx-border-strong">
            <textarea
              v-model="commitMessage"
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
                :checked="amendCommit"
                :disabled="!git.latestCommit.value || git.busy.value"
                class="h-3 w-3 accent-lx-accent"
                @change="handleAmendChange(($event.target as HTMLInputElement).checked)"
              />
              <span>{{ t('chat.changeList.amendLast') }}</span>
            </label>
            <div ref="commitMenuRef" class="relative inline-flex">
              <div
                :class="[
                  'inline-flex items-stretch overflow-hidden rounded-lg bg-lx-accent text-lx-on-accent',
                  !canCommit && !canStageOnly ? 'opacity-40' : '',
                ]"
              >
                <button
                  type="button"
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
                  :disabled="git.busy.value || (!canCommit && !canStageOnly)"
                  :aria-expanded="commitMenuOpen"
                  aria-haspopup="menu"
                  :title="t('chat.changeList.commitMenuAria')"
                  :aria-label="t('chat.changeList.commitMenuAria')"
                  class="inline-flex min-h-[26px] w-[24px] cursor-pointer items-center justify-center transition hover:bg-lx-accent-hover disabled:cursor-not-allowed disabled:opacity-50"
                  @click="commitMenuOpen = !commitMenuOpen"
                >
                  <svg :class="['h-3 w-3 transition-transform', commitMenuOpen ? 'rotate-180' : '']" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" d="M6 9l6 6 6-6" />
                  </svg>
                </button>
              </div>
              <div
                v-if="commitMenuOpen"
                role="menu"
                class="absolute right-0 bottom-full z-40 mb-1.5 min-w-[164px] rounded-lx-md border border-lx-border bg-lx-popover-surface p-1 text-lx-popover-ink shadow-lx-3"
              >
                <button
                  type="button"
                  role="menuitem"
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

        <!-- 左侧内容：文件列表 -->
        <div v-else class="min-h-0 flex-1 overflow-y-auto overscroll-contain p-1.5 [scrollbar-gutter:stable]">
          <div
            v-if="git.errorMessage.value"
            class="mb-2 space-y-1.5 rounded-lx-md border border-lx-danger-border bg-lx-danger-soft px-2.5 py-2 text-lx-fs-sm text-lx-danger"
          >
            <p class="leading-relaxed">{{ git.errorMessage.value }}</p>
            <button
              type="button"
              class="rounded-lx-sm border border-lx-danger-border px-2 py-0.5 text-lx-fs-xs font-medium"
              @click="git.refresh()"
            >{{ t('chat.changeList.retry') }}</button>
          </div>

          <div v-if="git.loading.value && !listRows.length" class="p-2">
            <LxSkeleton variant="list" :rows="6" compact :label="t('chat.changeList.loading')" />
          </div>

          <div v-else-if="!listRows.length" class="flex h-full items-center justify-center px-3 text-center text-lx-fs-sm text-lx-muted">
            <span v-if="searchQuery.trim()">{{ t('filePreview.reviewFilterEmpty') }}</span>
            <span v-else-if="git.isCompareBaseMode.value">{{ t('chat.changeList.compareClean', {ref: git.compareRef.value}) }}</span>
            <span v-else-if="git.totalEntryCount.value === 0">{{ t('chat.changeList.branchClean') }}</span>
            <span v-else-if="git.activeTab.value === 'unstaged'">{{ t('chat.changeList.unstagedEmpty') }}</span>
            <span v-else>{{ t('chat.changeList.stagedEmpty') }}</span>
          </div>

          <div v-else class="flex flex-col gap-0.5">
            <div
              v-for="row in listRows"
              :key="rowKey(row)"
              :title="row.path"
              data-testid="review-file-row"
              :class="[
                'group flex h-[40px] w-full shrink-0 cursor-pointer items-center justify-between gap-2 rounded-lg px-2 transition-colors',
                selectedRow && rowKey(selectedRow) === rowKey(row)
                  ? 'bg-lx-surface-selected'
                  : 'hover:bg-lx-surface-hover',
              ]"
              @click="selectRow(row)"
            >
              <div class="flex min-w-0 flex-1 flex-col justify-center">
                <span class="flex min-w-0 items-baseline">
                  <span :class="['truncate text-lx-fs-sm', row.deleted ? 'text-lx-faint line-through' : 'text-lx-primary']">{{ row.stem }}</span>
                  <span v-if="row.ext" :class="['shrink-0 text-lx-fs-sm', row.deleted ? 'text-lx-faint line-through' : 'text-lx-primary']">{{ row.ext }}</span>
                  <span v-if="rowStatusTag(row)" :class="['ml-1 shrink-0 text-lx-fs-2xs', row.conflicted ? 'text-lx-danger' : 'text-lx-muted']">· {{ rowStatusTag(row) }}</span>
                </span>
                <span v-if="row.dir" class="truncate text-lx-fs-2xs text-lx-faint">{{ row.dir }}</span>
              </div>

              <span class="inline-flex h-[22px] shrink-0 items-center justify-end" @click.stop>
                <span
                  :class="[
                    'inline-flex h-[22px] items-center gap-1 font-mono text-lx-fs-xs leading-none tabular-nums select-none',
                    git.isCompareBaseMode.value
                      ? ''
                      : (confirmingDiscardPath === row.path ? 'hidden' : 'group-hover:hidden group-focus-within:hidden'),
                  ]"
                >
                  <span class="text-lx-diff-add-ink">+{{ row.plusLines }}</span>
                  <span class="text-lx-diff-del-ink">-{{ row.minusLines }}</span>
                </span>

                <template v-if="!git.isCompareBaseMode.value">
                  <span
                    v-if="confirmingDiscardPath === row.path"
                    class="inline-flex h-[22px] items-center gap-1 rounded-md border border-lx-danger-border bg-lx-danger-soft px-1.5 text-lx-fs-xs text-lx-danger"
                  >
                    <button
                      type="button"
                      :disabled="git.busy.value"
                      class="cursor-pointer rounded bg-lx-danger px-1.5 py-0.5 text-lx-fs-2xs leading-none font-semibold text-white"
                      @click="handleConfirmDiscard(row)"
                    >{{ t('common.confirm') }}</button>
                    <button
                      type="button"
                      class="cursor-pointer rounded px-1 py-0.5 text-lx-fs-2xs leading-none text-lx-secondary"
                      @click="confirmingDiscardPath = null"
                    >{{ t('common.cancel') }}</button>
                  </span>
                  <span v-else class="hidden items-center gap-0.5 group-hover:inline-flex group-focus-within:inline-flex">
                    <button
                      v-if="row.scope === 'unstaged'"
                      type="button"
                      :disabled="git.busy.value"
                      :title="t('chat.changeList.discardFile')"
                      :aria-label="t('chat.changeList.discardFile')"
                      class="inline-flex h-[22px] w-[22px] cursor-pointer items-center justify-center rounded-md text-lx-muted transition hover:bg-lx-danger-soft hover:text-lx-danger"
                      @click="confirmingDiscardPath = row.path"
                    >
                      <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                        <path stroke-linecap="round" stroke-linejoin="round" d="M9 14L4 9l5-5" />
                        <path stroke-linecap="round" d="M20 20v-7a4 4 0 0 0-4-4H4" />
                      </svg>
                    </button>
                    <button
                      type="button"
                      :disabled="git.busy.value"
                      :title="row.staged ? t('chat.changeList.unstageFile') : t('chat.changeList.stageFile')"
                      :aria-label="row.staged ? t('chat.changeList.unstageFile') : t('chat.changeList.stageFile')"
                      class="inline-flex h-[22px] w-[22px] cursor-pointer items-center justify-center rounded-md text-lx-muted transition hover:bg-lx-surface-active hover:text-lx-primary"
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

        <!-- 左栏底行：最近一条提交 + 跑马灯 -->
        <div
          v-if="git.latestCommit.value"
          class="flex shrink-0 items-center justify-between gap-2 border-t border-lx-border-subtle bg-lx-canvas px-2.5 py-1.5 text-lx-fs-xs text-lx-muted"
        >
          <span class="flex min-w-0 flex-1 items-center gap-1.5">
            <span class="shrink-0 rounded bg-lx-surface-sunken px-1 py-0.5 font-mono text-lx-fs-2xs text-lx-secondary">
              {{ git.latestCommit.value.shortSha }}
            </span>
            <LxMarqueeText :text="git.latestCommit.value.subject" :title="git.latestCommit.value.subject" />
          </span>
          <span
            v-if="latestCommitAge"
            :title="latestCommitTimeTitle"
            class="shrink-0 text-lx-fs-2xs text-lx-faint select-none"
          >{{ latestCommitAge }}</span>
        </div>
      </template>

      <template #header>
        <header
          v-if="selectedRow"
          class="flex h-10 shrink-0 items-center justify-between gap-2 border-b border-lx-border-subtle bg-lx-canvas px-3"
        >
          <div class="flex min-w-0 items-center gap-2">
            <span class="truncate font-mono text-lx-fs-sm text-lx-primary" :title="selectedRow.path">
              <span v-if="selectedRow.dir" class="text-lx-muted">{{ selectedRow.dir }}/</span><strong>{{ selectedRow.name }}</strong>
            </span>
            <span class="inline-flex shrink-0 items-center gap-1 font-mono text-lx-fs-xs tabular-nums">
              <span class="text-lx-diff-add-ink">+{{ selectedRow.plusLines }}</span>
              <span class="text-lx-diff-del-ink">-{{ selectedRow.minusLines }}</span>
            </span>
          </div>

          <div class="flex shrink-0 items-center gap-1.5">
            <div role="group" :aria-label="t('filePreview.diffViews')" class="inline-flex rounded-md border border-lx-border bg-lx-canvas p-0.5">
              <button
                type="button"
                data-testid="review-diff-unified"
                :aria-pressed="diffMode === 'unified'"
                :class="[
                  'cursor-pointer rounded px-2 py-0.5 text-lx-fs-xs font-medium transition',
                  diffMode === 'unified' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary',
                ]"
                @click="diffMode = 'unified'"
              >{{ t('filePreview.reviewDiffUnified') }}</button>
              <button
                type="button"
                data-testid="review-diff-split"
                :aria-pressed="diffMode === 'split'"
                :class="[
                  'cursor-pointer rounded px-2 py-0.5 text-lx-fs-xs font-medium transition',
                  diffMode === 'split' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary',
                ]"
                @click="diffMode = 'split'"
              >{{ t('filePreview.reviewDiffSplit') }}</button>
            </div>

            <button
              v-if="!git.isCompareBaseMode.value"
              type="button"
              :disabled="git.busy.value"
              class="cursor-pointer rounded-md border border-lx-border bg-lx-canvas px-2 py-1 text-lx-fs-xs font-medium text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary disabled:opacity-40"
              @click="selectedRow.staged ? git.unstageFile(selectedRow.path) : git.stageFile(selectedRow.path)"
            >{{ selectedRow.staged ? t('chat.changeList.unstageFile') : t('chat.changeList.stageFile') }}</button>

            <button
              v-if="!selectedRow.deleted"
              type="button"
              class="cursor-pointer rounded-md border border-lx-border bg-lx-canvas px-2 py-1 text-lx-fs-xs font-medium text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary"
              @click="openSelectedSource"
            >{{ t('filePreview.reviewOpenFile') }}</button>
          </div>
        </header>
      </template>
    </DiffReviewWorkbench>
  </div>
</template>
