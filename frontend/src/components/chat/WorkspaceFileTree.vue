<script setup lang="ts">
import {computed, inject} from 'vue';
import {useWorkspaceFileTree, type FileTreeRow} from '../../composables/useWorkspaceFileTree';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {useI18n} from '../../i18n';
import {useContextMenu} from '../../composables/useContextMenu';
import {resolveLocalFileMenuItems} from '../../utils/contextMenu';
import {resolveBackendOrigin} from '../../utils/apiConfig';
import LxSkeleton from '../common/LxSkeleton.vue';
import LxInput from '../common/LxInput.vue';

/**
 * 预览面板右侧的工作区目录树。
 *
 * <p>打开动作走宿主注入的 `FILE_PREVIEW_KEY`（ChatView 的包装入口）—— 树只负责「选」，
 * 文件内容、行定位、差异档位全部复用普通文件标签，不在这里复制一套渲染。</p>
 */
const props = defineProps<{
  sessionId?: string | number | null;
  /** 当前已选定的项目工作目录：新会话尚未落库 sessionId 时用于按需绑定草稿会话。 */
  workspaceDir?: string | null;
  /** 为当前工作区按需绑定持久化草稿会话。 */
  ensureSession?: () => Promise<string | null | undefined>;
  /** 当前激活文件在工作区内的相对路径，用来在树里高亮。 */
  activePath?: string;
}>();

const emit = defineEmits<{
  (e: 'toggleTree'): void;
}>();

const { t } = useI18n();
const openFilePreview = inject(FILE_PREVIEW_KEY, null);
const { openCommandMenu } = useContextMenu();

const sessionId = (): string => String(props.sessionId ?? '');
const {rows, keyword, isSearching, searching, searchTruncated, searchPartial, rootLoading, rootError, rootCapped, isEmpty, toggleDir, loadMore}
  = useWorkspaceFileTree(sessionId, {
    workspaceDir: () => props.workspaceDir ?? null,
    ensureSession: props.ensureSession,
  });

const indentOf = (depth: number): string => `${8 + depth * 14}px`;

/** 高亮用相对路径：树里的 path 就是相对工作区的正斜杠写法。 */
const activePath = computed<string>(() => (props.activePath ?? '').replace(/\\/g, '/'));

const treeHint = computed<string>(() => {
  if (searching.value) return t('fileBrowser.searching');
  if (isSearching.value && rows.value.length === 0) return t('fileBrowser.noMatch');
  return '';
});

const openFile = (path: string): void => {
  if (!openFilePreview) return;
  openFilePreview({sessionId: props.sessionId ?? undefined, path});
};

const revealTreeRow = async (path: string): Promise<void> => {
  const bridge = window.desktopAPI?.revealFile;
  const sid = sessionId();
  if (!bridge || !sid || !path) return;
  try {
    await bridge({
      sessionId: sid,
      baseUrl: resolveBackendOrigin(),
      path,
    });
  } catch (err) {
    console.error('在文件管理器中打开失败:', err);
  }
};

const handleRowContextMenu = (event: MouseEvent, row: FileTreeRow): void => {
  if (row.placeholder || row.more || !row.path) return;
  event.preventDefault();
  event.stopPropagation();
  openCommandMenu(event, resolveLocalFileMenuItems(), {
    revealLocalFile: () => void revealTreeRow(row.path),
  });
};
</script>

<template>
  <aside class="workspace-file-tree" :aria-label="t('fileBrowser.treeAria')">
    <div class="tree-head">
      <!-- 收展按钮在筛选框外侧：不占输入框的点击区域，也不会被 pill 圆角视觉上吞掉 -->
      <button
        type="button"
        class="tree-collapse"
        data-testid="file-tree-collapse"
        :title="t('fileBrowser.hideTree')"
        :aria-label="t('fileBrowser.hideTree')"
        @click="emit('toggleTree')"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
          <path stroke-linecap="round" d="M4 6v12" />
          <path stroke-linecap="round" stroke-linejoin="round" d="m9.5 8.5 3.5 3.5-3.5 3.5" />
          <path stroke-linecap="round" stroke-linejoin="round" d="m14.5 8.5 3.5 3.5-3.5 3.5" />
        </svg>
      </button>
      <div class="tree-filter">
        <svg class="tree-filter-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path stroke-linecap="round" d="m20 20-3.5-3.5" />
        </svg>
        <LxInput
          v-model="keyword"
          type="search"
          data-testid="file-browser-filter"
          autocomplete="off"
          spellcheck="false"
          variant="plain"
          :placeholder="t('fileBrowser.filterPlaceholder')"
          :label="t('fileBrowser.filterPlaceholder')"
        />
      </div>
    </div>

    <div class="tree-scroll">
      <p v-if="rootError" class="tree-notice is-error" role="alert">{{ rootError }}</p>
      <LxSkeleton v-else-if="rootLoading" variant="tree" :rows="8" :label="t('fileBrowser.loading')" />
      <p v-else-if="isEmpty" class="tree-notice">{{ t('fileBrowser.emptyWorkspace') }}</p>
      <p v-else-if="treeHint" class="tree-notice">{{ treeHint }}</p>

      <template v-if="!rootError && !rootLoading">
        <button
          v-for="row in rows"
          :key="row.path"
          type="button"
          class="tree-row"
          :class="{ 'is-dir': row.dir, 'is-placeholder': row.placeholder, 'is-more': row.more, 'is-active': !row.more && row.path === activePath }"
          :style="{ paddingLeft: indentOf(row.depth) }"
          :data-path="row.path"
          :aria-expanded="row.dir ? row.expanded : undefined"
          :disabled="row.placeholder"
          :title="row.more ? row.name : row.path"
          @click="row.more ? loadMore(row.parentPath) : (row.dir ? toggleDir(row.path) : openFile(row.path))"
          @contextmenu="handleRowContextMenu($event, row)"
        >
          <svg v-if="row.dir" class="tree-chevron" :class="{ 'is-open': row.expanded }" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="m9 6 6 6-6 6" />
          </svg>
          <span v-else-if="row.more" class="tree-chevron" aria-hidden="true"></span>
          <span v-else class="tree-chevron-spacer" aria-hidden="true"></span>
          <svg v-if="row.dir" class="tree-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 7.5A1.5 1.5 0 0 1 5 6h4l1.5 2h8A1.5 1.5 0 0 1 20 9.5v8A1.5 1.5 0 0 1 18.5 19H5a1.5 1.5 0 0 1-1.5-1.5z" />
          </svg>
          <svg v-else-if="!row.placeholder && !row.more" class="tree-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M14 3H7a1.5 1.5 0 0 0-1.5 1.5v15A1.5 1.5 0 0 0 7 21h10a1.5 1.5 0 0 0 1.5-1.5V7.5zM14 3v4.5h4.5" />
          </svg>
          <span class="tree-name">{{ row.name }}</span>
          <span v-if="row.more && row.remain" class="tree-count" :title="t('fileBrowser.loadMoreHint', { count: row.remain })">{{ row.remain }}</span>
          <span v-if="row.loading" class="tree-loading" aria-hidden="true"></span>
        </button>
      </template>
    </div>

    <p v-if="searchPartial" class="tree-truncated">{{ t('fileBrowser.searchPartial') }}</p>
    <p v-else-if="rootCapped || searchTruncated" class="tree-truncated">{{ t('fileBrowser.capped') }}</p>
  </aside>
</template>

<style scoped>
.workspace-file-tree {
  display: flex;
  flex-direction: column;
  flex: none;
  /* 树宽随面板走：面板最小 320，固定 320 会把代码区挤没 */
  width: min(320px, 45%);
  min-width: 150px;
  min-height: 0;
  border-left: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
}
.tree-head {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 10px 10px 6px;
}
.tree-filter {
  display: flex;
  flex: 1 1 auto;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 4px 10px;
  border-radius: 9999px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-tab, var(--lx-surface-sunken));
}
/* 收展按钮在筛选框外侧：任何标签页下都能一键收起，不必先点开某个文件 */
.tree-collapse {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
}
.tree-collapse:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}
.tree-collapse svg {
  width: 15px;
  height: 15px;
}
.tree-filter:focus-within {
  border-color: var(--file-focus, var(--lx-text-faint));
}
.tree-filter-icon {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  color: var(--file-muted, var(--lx-text-muted));
}
.tree-filter input {
  flex: 1;
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font-size: var(--lx-font-size-md, 13px);
  outline: none;
}
.tree-filter input::placeholder {
  color: var(--file-muted, var(--lx-text-muted));
}
.tree-scroll {
  flex: 1 1 0%;
  min-height: 0;
  overflow-y: auto;
  padding: 0 6px 10px;
}
.tree-row {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  min-width: 0;
  padding: 4px 8px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-md, 13px);
  text-align: left;
  cursor: pointer;
}
.tree-row:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
}
.tree-row.is-active {
  background: var(--file-tab, var(--lx-surface-sunken));
  font-weight: 600;
}
.tree-row.is-placeholder {
  color: var(--file-muted, var(--lx-text-muted));
  font-style: italic;
  cursor: default;
}
/* 「显示更多」不是文件也不是目录：弱化成一条动作提示，别让人误点成打开某文件 */
.tree-row.is-more {
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-sm, 12px);
}
.tree-row.is-more .tree-name {
  text-decoration: underline;
  text-underline-offset: 2px;
}
/* 剩余条数用徽标而不是塞进文案：树只有 150px 宽时「还有 250 项」会被省略号吃掉 */
.tree-count {
  flex-shrink: 0;
  min-width: 18px;
  padding: 0 5px;
  border-radius: 9999px;
  background: var(--file-tab-strong, var(--lx-border-subtle));
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-xs, 11px);
  font-variant-numeric: tabular-nums;
  text-align: center;
}
.tree-chevron,
.tree-chevron-spacer {
  width: 12px;
  height: 12px;
  flex-shrink: 0;
}
.tree-chevron {
  color: var(--file-muted, var(--lx-text-muted));
  transition: transform 150ms ease;
}
.tree-chevron.is-open {
  transform: rotate(90deg);
}
.tree-icon {
  width: 15px;
  height: 15px;
  flex-shrink: 0;
  color: var(--file-muted, var(--lx-text-muted));
}
.tree-row.is-dir .tree-name {
  font-weight: 600;
}
.tree-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tree-loading {
  width: 10px;
  height: 10px;
  flex-shrink: 0;
  border-radius: 9999px;
  border: 1.5px solid var(--file-line, var(--lx-border-subtle));
  border-top-color: var(--file-muted, var(--lx-text-muted));
  animation: tree-spin 700ms linear infinite;
}
@keyframes tree-spin {
  to { transform: rotate(360deg); }
}
.tree-notice,
.tree-truncated {
  margin: 6px 4px;
  padding: 0 6px;
  font-size: var(--lx-font-size-sm, 12px);
  color: var(--file-muted, var(--lx-text-muted));
  line-height: 1.6;
}
.tree-notice.is-error {
  color: var(--lx-diff-del-ink);
}
</style>
