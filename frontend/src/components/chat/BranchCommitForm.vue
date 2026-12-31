<script setup lang="ts">
/**
 * 分支提交表单：提交信息输入、Amend、Push 与提交分裂按钮。
 *
 * <p>宿主共享同一个 {@link useBranchGitChanges} 实例；提交草稿与菜单状态由本组件自持，
 * 提交成功向外抛 {@code committed}，供宿主清理自身状态。</p>
 */
import {computed, onBeforeUnmount, ref, watch} from 'vue';
import {t} from '../../i18n';
import type {BranchCommitMode, BranchGitChanges} from '../../composables/useBranchGitChanges';

const props = defineProps<{
  /** 宿主共享的分支改动状态与操作。 */
  git: BranchGitChanges;
}>();

const emit = defineEmits<{
  /** 提交成功后抛出，供宿主同步自身状态。 */
  (e: 'committed'): void;
}>();

/** 提交信息与 Amend 标记：草稿由宿主持有，关面板或切换作用域后输入不丢。 */
const commitMessage = defineModel<string>('commitMessage', {required: true});
const amendCommit = defineModel<boolean>('amendCommit', {required: true});
/** 提交分裂按钮的展开菜单状态与外部点击检测容器。 */
const commitMenuOpen = ref(false);
const commitMenuRef = ref<HTMLElement | null>(null);

const canCommit = computed<boolean>(() => {
  if (props.git.busy.value) return false;
  if (amendCommit.value) return Boolean(props.git.latestCommit.value);
  return props.git.totalEntryCount.value > 0;
});

const canStageOnly = computed<boolean>(() => !props.git.busy.value && props.git.unstagedRows.value.length > 0);

const canCommitStagedOnly = computed<boolean>(() => {
  if (props.git.busy.value) return false;
  if (amendCommit.value) return Boolean(props.git.latestCommit.value);
  return props.git.stagedRows.value.length > 0;
});

const defaultCommitMode = computed<BranchCommitMode>(() =>
  props.git.stagedRows.value.length > 0 ? 'staged' : 'all'
);

const commitButtonLabel = computed<string>(() => {
  const stagedCount = props.git.stagedRows.value.length;
  const totalCount = props.git.totalEntryCount.value;
  if (amendCommit.value) {
    return t('chat.changeList.amendCommitBtn', {count: String(stagedCount || totalCount)});
  }
  if (stagedCount > 0) {
    return t('chat.changeList.commitStagedBtn', {count: String(stagedCount)});
  }
  return t('chat.changeList.stageAndCommitBtn', {count: String(totalCount)});
});

/** 可推送：本地存在领先上游的提交，且不处于分离头或写操作中。 */
const canPush = computed<boolean>(() => {
  const s = props.git.status.value;
  if (!s?.isRepo || s.detached || props.git.busy.value || props.git.pushing.value) return false;
  return Boolean(s.upstream) && s.ahead > 0;
});

/** 推送按钮悬停文案：有未推送提交时说明数量，无上游时说明不可推送原因。 */
const pushTitle = computed<string>(() => {
  const s = props.git.status.value;
  if (!s?.isRepo) return t('chat.changeList.pushTitle');
  if (s.detached || !s.upstream) return t('chat.changeList.pushNoUpstream');
  if (s.ahead > 0) {
    return t('chat.changeList.aheadOfUpstream', {upstream: s.upstream, count: String(s.ahead)});
  }
  return t('chat.changeList.pushTitle');
});

const handleAmendChange = (checked: boolean): void => {
  amendCommit.value = checked;
  if (checked && !commitMessage.value.trim() && props.git.latestCommit.value?.subject) {
    commitMessage.value = props.git.latestCommit.value.subject;
  }
};

const handleCommit = async (mode: BranchCommitMode = defaultCommitMode.value): Promise<void> => {
  commitMenuOpen.value = false;
  if (mode === 'staged' ? !canCommitStagedOnly.value : !canCommit.value) return;
  const ok = await props.git.commit(commitMessage.value, amendCommit.value, mode);
  if (!ok) return;
  commitMessage.value = '';
  amendCommit.value = false;
  emit('committed');
};

const handleStageOnly = async (): Promise<void> => {
  commitMenuOpen.value = false;
  if (!canStageOnly.value) return;
  await props.git.stageAll();
};

const handlePush = async (): Promise<void> => {
  if (!canPush.value) return;
  await props.git.push();
};

const handleCommitKeydown = (event: KeyboardEvent): void => {
  if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
    event.preventDefault();
    void handleCommit();
  }
};

const handleDocumentPointerDown = (event: PointerEvent): void => {
  const target = event.target as Node | null;
  if (commitMenuOpen.value && !(target && commitMenuRef.value?.contains(target))) {
    commitMenuOpen.value = false;
  }
};

const handleDocumentKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && commitMenuOpen.value) {
    commitMenuOpen.value = false;
  }
};

watch(commitMenuOpen, (open) => {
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
</script>

<template>
  <div class="flex min-h-0 flex-1 flex-col p-2.5">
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
</template>
