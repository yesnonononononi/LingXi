<script setup lang="ts">
/**
 * 输入区「当前分支」上拉框。
 *
 * <p>展示当前项目的本地分支列表、新建分支入口与底部「在新工作树中工作」选项；数据一律由宿主
 * 通过 props 注入，选中/新建/删除只向宿主 emit 意图，不在此组件内直接发起请求。</p>
 *
 * <p>已被其他工作树检出的分支置灰不可切换，右侧提示图标 hover 后说明检出位置（git 不允许同一
 * 分支在两个工作树同时检出）。</p>
 *
 * <p>材质与阴影与同排「会话权限」「+」上拉框共用统一浮层材质，确保明暗主题与
 * 主题插件下视觉一致。</p>
 */
import {computed, nextTick, ref} from 'vue';
import {Cancel01Icon, Delete02Icon, PlusSignIcon, Tick02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import ActionMenu from '../common/ActionMenu.vue';
import type {ActionMenuItem} from '../common/actionMenu';
import LxSkeleton from '../common/LxSkeleton.vue';
import LxTooltip from '../common/LxTooltip.vue';
import {toast} from '../../composables/useToast';
import type {CheckedOutBranchWorktree, RemoveBranchWorktreeRequest} from '../../types/chat';
import {MUTED} from '../../utils/promptBarStyles';
import {t} from '../../i18n';

const props = defineProps<{
  isDark?: boolean;
  /** 所属项目名（展示在顶部文件夹图标旁） */
  projectName?: string;
  /** 当前选中的本地分支名 */
  currentBranch?: string | null;
  /** 本地分支列表 */
  branches?: readonly string[];
  /** 已被其他工作树检出的分支 → 检出该分支的工作树信息；这些分支在当前工作区不可切换、不可直接删分支 */
  checkedOutBranches?: Readonly<Record<string, CheckedOutBranchWorktree>>;
  /** 是否已选择「在新工作树中工作」 */
  useWorktree?: boolean;
  /** 工作树模式下选定或新建的待建分支名 */
  pendingBranch?: string | null;
  /** 本地分支是否加载中 */
  loading?: boolean;
  /** 正在执行删除分支或移除工作树的分支名 */
  deletingBranch?: string | null;
}>();

const emit = defineEmits<{
  (e: 'selectBranch', branch: string): void;
  (e: 'toggleWorktree'): void;
  (e: 'createBranch', name: string): void;
  (e: 'deleteBranch', branch: string): void;
  (e: 'removeWorktree', request: RemoveBranchWorktreeRequest): void;
}>();

const localBranches = computed<readonly string[]>(() => props.branches ?? []);
const isAnyDeleting = computed<boolean>(() => Boolean(props.deletingBranch));
const isDeletingBranch = (branch: string): boolean =>
  Boolean(props.deletingBranch) && props.deletingBranch === branch;
const deletingBranchTip = (branch: string): string =>
  checkedOutWorktree(branch)
    ? t('chat.input.branchWorktreeRemovingTip', {branch})
    : t('chat.input.branchDeletingTip', {branch});

/** 检出该分支的工作树信息；空值表示未被其他工作树检出。 */
const checkedOutWorktree = (branch: string): CheckedOutBranchWorktree | null =>
  props.checkedOutBranches?.[branch] ?? null;

/** 检出该分支的工作树目录；空串表示未被其他工作树检出。 */
const checkedOutPath = (branch: string): string => checkedOutWorktree(branch)?.path ?? '';

/** 复制文本到剪贴板并轻提示；剪贴板被拒时只打日志，用户可重试。 */
const copyText = async (text: string, copiedMessage: string): Promise<void> => {
  try {
    await navigator.clipboard.writeText(text);
    toast(copiedMessage);
  } catch (err) {
    console.error('复制到剪贴板失败:', err);
  }
};

/** 已被其他工作树检出的分支行操作菜单：复制（分支名 / 工作树路径）、删除（仅工作树 / 分支及其工作树）。 */
const worktreeMenuItems = (branch: string, worktree: CheckedOutBranchWorktree): ActionMenuItem[] => [
  {
    key: 'copy',
    label: t('chat.input.branchWorktreeCopy'),
    children: [
      {
        key: 'copy-branch',
        label: t('chat.input.branchWorktreeCopyBranch'),
        onSelect: () => copyText(branch, t('chat.input.branchWorktreeCopiedBranch')),
      },
      {
        key: 'copy-worktree-path',
        label: t('chat.input.branchWorktreeCopyPath'),
        onSelect: () => copyText(worktree.path, t('chat.input.branchWorktreeCopiedPath')),
      },
    ],
  },
  {
    key: 'delete',
    label: t('chat.input.branchWorktreeDelete'),
    hint: worktree.isMain ? t('chat.input.branchWorktreeMainProtected') : undefined,
    disabled: worktree.isMain || isAnyDeleting.value,
    separatorBefore: true,
    children: [
      {
        key: 'delete-worktree-only',
        label: t('chat.input.branchWorktreeDeleteOnly'),
        onSelect: () => emit('removeWorktree', { branch, path: worktree.path, deleteBranch: false }),
      },
      {
        key: 'delete-worktree-and-branch',
        label: t('chat.input.branchWorktreeDeleteWithBranch'),
        onSelect: () => emit('removeWorktree', { branch, path: worktree.path, deleteBranch: true }),
      },
    ],
  },
];

/** 工作树模式下，当前分支与已检出分支都不可选（git 不允许同分支双检出）。 */
const isBranchDisabled = (branch: string): boolean =>
  Boolean(checkedOutPath(branch))
  || (props.useWorktree === true && Boolean(props.currentBranch) && props.currentBranch === branch);

const disabledBranchTip = (branch: string): string => {
  const path = checkedOutPath(branch);
  if (path) return t('chat.input.branchCheckedOutTip', {path});
  return t('chat.input.branchCurrentCheckedOutTip');
};

const isBranchSelected = (branch: string): boolean => {
  if (props.useWorktree) {
    return Boolean(props.pendingBranch) && props.pendingBranch === branch;
  }
  return Boolean(props.currentBranch) && props.currentBranch === branch;
};

/** 待新建的分支（尚未在 git 里创建、不在本地分支列表里）单独在列表顶部展示勾选态。 */
const pendingNewBranch = computed<string | null>(() => {
  if (!props.useWorktree || !props.pendingBranch) return null;
  return localBranches.value.includes(props.pendingBranch) ? null : props.pendingBranch;
});

/** 当前分支与已检出分支都不能删：git 不允许删除正在被工作树检出的分支。 */
const canDeleteBranch = (branch: string): boolean =>
  branch !== props.currentBranch && !checkedOutPath(branch);

const branchRowTone = (branch: string): string => {
  if (isBranchDisabled(branch) || isDeletingBranch(branch)) return 'text-lx-muted';
  return isBranchSelected(branch)
    ? 'text-lx-primary font-medium'
    : 'text-lx-primary/80 hover:text-lx-primary';
};

/** 新建分支：菜单内联输入，确认后把分支名交给宿主创建。 */
const creating = ref(false);
const newBranchName = ref('');
const createInput = ref<HTMLInputElement | null>(null);

const startCreate = async (): Promise<void> => {
  creating.value = true;
  newBranchName.value = '';
  await nextTick();
  createInput.value?.focus();
};

const cancelCreate = (): void => {
  creating.value = false;
  newBranchName.value = '';
};

const submitCreate = (): void => {
  const name = newBranchName.value.trim();
  if (!name) return;
  creating.value = false;
  newBranchName.value = '';
  emit('createBranch', name);
};
</script>

<template>
  <SlotOutlet name="conversation.input.popoverShell" kind="hoc" entry-key="branch" :owner="{ kind: 'branch' }">
    <div class="bottom-full mb-2 z-50 absolute left-0">
      <div
        data-slot="chat-input-branch-menu"
        data-testid="chat-branch-menu"
        class="w-[268px] rounded-[14px] border lx-material-popover origin-bottom overflow-hidden [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both] motion-reduce:[animation:none]"
        :class="isDark !== false ? 'border-transparent text-lx-secondary' : 'border-lx-border text-lx-primary-soft'"
        role="menu"
        :aria-label="t('chat.input.branchSelectTip')"
      >
        <div class="p-1.5">
          <!-- 项目名标题行 -->
          <div
            v-if="projectName"
            data-testid="chat-branch-project"
            class="flex items-center gap-2 px-2 pt-1 pb-1.5 select-none"
          >
            <svg
              class="w-3.5 h-3.5 shrink-0"
              :class="MUTED"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
            </svg>
            <span class="truncate text-lx-fs-md font-medium" :class="MUTED">{{ projectName }}</span>
          </div>

          <!-- 本地分支列表 -->
          <div class="max-h-[188px] overflow-y-auto scrollbar-thin space-y-0.5">
            <LxSkeleton
              v-if="loading"
              variant="list"
              :rows="3"
              compact
              :label="t('chat.input.branchLoading')"
            />

            <div
              v-else-if="localBranches.length === 0 && !pendingNewBranch"
              data-testid="chat-branch-empty"
              class="px-2 py-2 text-lx-fs-md select-none"
              :class="MUTED"
            >
              {{ t('chat.input.branchEmpty') }}
            </div>

            <template v-else>
              <!-- 工作树模式下待新建的分支（尚未落盘到 git，单独置顶展示勾选态） -->
              <div
                v-if="pendingNewBranch"
                class="flex items-center justify-between gap-2 px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] text-lx-primary font-medium"
                data-testid="chat-branch-pending-new"
              >
                <span class="flex items-center gap-2 min-w-0 flex-1">
                  <svg
                    class="w-3.5 h-3.5 shrink-0 text-lx-primary"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.9"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                    aria-hidden="true"
                  >
                    <circle cx="6" cy="6" r="2.2" />
                    <circle cx="18" cy="6" r="2.2" />
                    <circle cx="6" cy="18" r="2.2" />
                    <path d="M6 8.2v7.6" />
                    <path d="M18 8.2a6 6 0 0 1-6 6H6" />
                  </svg>
                  <span class="truncate">{{ pendingNewBranch }}</span>
                  <span class="shrink-0 rounded px-1 py-0.5 text-lx-fs-xs leading-none bg-lx-primary/10 text-lx-primary/80">
                    {{ t('chat.input.branchWorktreePendingNew') }}
                  </span>
                </span>
                <HugeiconsIcon
                  :icon="Tick02Icon as IconArray"
                  :size="13"
                  :stroke-width="2.5"
                  class="shrink-0 text-lx-primary"
                />
              </div>

              <div
                v-for="branch in localBranches"
                :key="branch"
                class="group flex items-center gap-0.5 rounded-lg transition-colors"
                :class="isBranchDisabled(branch) || isDeletingBranch(branch) ? '' : 'hover:bg-lx-primary/8'"
              >
                <button
                  type="button"
                  data-testid="chat-branch-option"
                  :data-branch="branch"
                  class="flex items-center justify-between gap-2 min-w-0 flex-1 px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] text-left bg-transparent border-0 outline-none transition-colors"
                  :class="[
                    branchRowTone(branch),
                    isDeletingBranch(branch)
                      ? 'cursor-wait'
                      : (isBranchDisabled(branch) ? 'cursor-not-allowed' : 'cursor-pointer'),
                  ]"
                  :aria-checked="isBranchSelected(branch)"
                  :aria-disabled="isBranchDisabled(branch) || isDeletingBranch(branch) ? 'true' : undefined"
                  :aria-busy="isDeletingBranch(branch) ? 'true' : undefined"
                  :title="isBranchDisabled(branch) ? undefined : branch"
                  role="menuitemradio"
                  @mousedown.prevent
                  @click="!isBranchDisabled(branch) && !isDeletingBranch(branch) && emit('selectBranch', branch)"
                >
                  <span class="flex items-center gap-2 min-w-0 flex-1">
                    <svg
                      class="w-3.5 h-3.5 shrink-0"
                      :class="isBranchSelected(branch) ? 'text-lx-primary' : MUTED"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="1.9"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                      aria-hidden="true"
                    >
                      <circle cx="6" cy="6" r="2.2" />
                      <circle cx="18" cy="6" r="2.2" />
                      <circle cx="6" cy="18" r="2.2" />
                      <path d="M6 8.2v7.6" />
                      <path d="M18 8.2a6 6 0 0 1-6 6H6" />
                    </svg>
                    <span class="truncate">{{ branch }}</span>
                  </span>
                  <!-- 已检出（或工作树模式下的当前分支）：右侧图标 hover 说明不可选原因 -->
                  <span v-if="isBranchDisabled(branch)" class="flex shrink-0 items-center">
                    <LxTooltip :title="disabledBranchTip(branch)">
                      <span class="inline-flex h-4 w-4 cursor-help items-center justify-center" :class="MUTED">
                        <svg
                          class="h-3.5 w-3.5"
                          viewBox="0 0 24 24"
                          fill="none"
                          stroke="currentColor"
                          stroke-width="1.8"
                          stroke-linecap="round"
                          stroke-linejoin="round"
                          aria-hidden="true"
                        >
                          <circle cx="12" cy="12" r="9" />
                          <path d="M12 16v-4m0-4h.01" />
                        </svg>
                      </span>
                    </LxTooltip>
                  </span>
                  <HugeiconsIcon
                    v-else-if="isBranchSelected(branch)"
                    :icon="Tick02Icon as IconArray"
                    :size="13"
                    :stroke-width="2.5"
                    class="shrink-0 text-lx-primary"
                  />
                </button>
                <!-- 正在删除该分支或移除其工作树：行尾常驻旋转加载态，替代操作入口 -->
                <span
                  v-if="isDeletingBranch(branch)"
                  data-testid="chat-branch-deleting"
                  class="grid h-6 w-6 shrink-0 mr-1 place-items-center text-lx-primary/60"
                  role="status"
                  :aria-label="deletingBranchTip(branch)"
                  :title="deletingBranchTip(branch)"
                >
                  <svg
                    class="h-3.5 w-3.5 animate-spin motion-reduce:animate-none"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    aria-hidden="true"
                  >
                    <circle cx="12" cy="12" r="9" stroke-width="2" stroke-opacity="0.25" />
                    <path d="M21 12a9 9 0 0 0-9-9" stroke-width="2" stroke-linecap="round" />
                  </svg>
                </span>
                <!-- 已被其他工作树检出的分支：右侧提供「复制 / 删除」二级操作菜单 -->
                <span
                  v-else-if="checkedOutWorktree(branch)"
                  class="inline-flex shrink-0 items-center mr-1"
                  data-testid="chat-branch-worktree-actions"
                  @mousedown.prevent
                  @click.stop
                >
                  <ActionMenu
                    :items="worktreeMenuItems(branch, checkedOutWorktree(branch)!)"
                    :label="t('chat.input.branchWorktreeActions')"
                    trigger-size="sm"
                    align="start"
                  />
                </span>
                <button
                  v-else-if="canDeleteBranch(branch)"
                  type="button"
                  data-testid="chat-branch-delete"
                  class="grid h-6 w-6 shrink-0 mr-1 place-items-center rounded-md border-0 bg-transparent text-lx-primary/60 opacity-0 outline-none cursor-pointer transition-all hover:bg-lx-primary/10 hover:text-lx-primary group-hover:opacity-100 focus-visible:opacity-100 disabled:cursor-not-allowed disabled:opacity-40"
                  :disabled="isAnyDeleting"
                  :aria-label="t('chat.input.branchDeleteTip', {branch})"
                  :title="t('chat.input.branchDeleteTip', {branch})"
                  @mousedown.prevent
                  @click.stop="!isAnyDeleting && emit('deleteBranch', branch)"
                >
                  <HugeiconsIcon :icon="Delete02Icon as IconArray" :size="13" :stroke-width="1.8" />
                </button>
              </div>
            </template>
          </div>

          <!-- 新建分支：内联输入，确认后交给宿主创建并刷新列表 -->
          <div class="mt-0.5">
            <div v-if="creating" class="flex items-center gap-1 px-2 py-1">
              <input
                ref="createInput"
                v-model="newBranchName"
                data-testid="chat-branch-create-input"
                type="text"
                name="new-branch"
                autocomplete="off"
                spellcheck="false"
                class="h-7 min-w-0 flex-1 rounded-md border border-lx-border-subtle bg-transparent px-2 text-lx-fs-md text-lx-primary outline-none focus-visible:border-lx-accent"
                :placeholder="t('chat.input.branchCreatePlaceholder')"
                :aria-label="t('chat.input.branchCreate')"
                @keydown.enter.prevent="submitCreate"
                @keydown.esc.stop.prevent="cancelCreate"
              />
              <button
                type="button"
                data-testid="chat-branch-create-confirm"
                class="grid h-7 w-7 shrink-0 place-items-center rounded-md border-0 bg-transparent text-lx-primary/70 outline-none cursor-pointer transition-colors hover:bg-lx-primary/8 hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-45"
                :aria-label="t('chat.input.branchCreateConfirm')"
                :title="t('chat.input.branchCreateConfirm')"
                :disabled="!newBranchName.trim()"
                @mousedown.prevent
                @click="submitCreate"
              >
                <HugeiconsIcon :icon="Tick02Icon as IconArray" :size="13" :stroke-width="2.5" />
              </button>
              <button
                type="button"
                data-testid="chat-branch-create-cancel"
                class="grid h-7 w-7 shrink-0 place-items-center rounded-md border-0 bg-transparent outline-none cursor-pointer transition-colors hover:bg-lx-primary/8"
                :class="MUTED"
                :aria-label="t('chat.input.branchCreateCancel')"
                :title="t('chat.input.branchCreateCancel')"
                @mousedown.prevent
                @click="cancelCreate"
              >
                <HugeiconsIcon :icon="Cancel01Icon as IconArray" :size="13" :stroke-width="2" />
              </button>
            </div>
            <button
              v-else
              type="button"
              data-testid="chat-branch-create"
              class="flex items-center gap-2 w-full px-2 py-1.5 rounded-lg text-lx-fs-lg leading-[18px] text-left bg-transparent border-0 outline-none cursor-pointer transition-colors text-lx-primary/80 hover:text-lx-primary hover:bg-lx-primary/8"
              @mousedown.prevent
              @click="startCreate"
            >
              <HugeiconsIcon :icon="PlusSignIcon as IconArray" :size="13" :stroke-width="2" class="shrink-0" />
              <span class="truncate">{{ t('chat.input.branchCreate') }}</span>
            </button>
          </div>
        </div>

        <!-- 底部动作：在新工作树中工作 -->
        <div class="border-t border-lx-border-subtle p-1.5">
          <button
            type="button"
            data-testid="chat-branch-worktree"
            class="flex items-center gap-2.5 w-full px-2 py-1.5 rounded-lg text-left bg-transparent border-0 outline-none cursor-pointer transition-colors hover:bg-lx-primary/8"
            :aria-checked="useWorktree === true"
            role="menuitemradio"
            @mousedown.prevent
            @click="emit('toggleWorktree')"
          >
            <svg
              class="w-[15px] h-[15px] shrink-0"
              :class="useWorktree ? 'text-lx-primary' : 'text-lx-primary/70'"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.9"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M12 20v-7" />
              <path d="M12 13c0-3.5-2.5-5.5-6-7" />
              <path d="M12 13c0-3.5 2.5-5.5 6-7" />
              <path d="M9.2 5.2L6 6l.8 3.2" />
              <path d="M14.8 5.2L18 6l-.8 3.2" />
            </svg>
            <span class="flex-1 min-w-0">
              <span class="block truncate text-lx-fs-lg leading-[18px] font-medium text-lx-primary">
                {{ t('chat.input.branchWorktreeTitle') }}
              </span>
              <span class="block text-lx-fs-xs leading-snug mt-0.5" :class="MUTED">
                {{ t('chat.input.branchWorktreeDesc') }}
              </span>
            </span>
            <HugeiconsIcon
              v-if="useWorktree"
              :icon="Tick02Icon as IconArray"
              :size="13"
              :stroke-width="2.5"
              class="shrink-0 text-lx-primary"
            />
          </button>
        </div>
      </div>
    </div>
  </SlotOutlet>
</template>
