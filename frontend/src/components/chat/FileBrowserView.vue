<script setup lang="ts">
import {computed, inject} from 'vue';
import {useWorkspaceFileTree} from '../../composables/useWorkspaceFileTree';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {useI18n} from '../../i18n';

/**
 * 工作区文件浏览：左侧空态、右侧目录树（点文件开普通文件标签）。
 *
 * <p>打开动作走宿主注入的 `FILE_PREVIEW_KEY`（也就是 ChatView 的包装入口），
 * 面板自己不拼标签、不直接读盘 —— 一条通路才不会出现两套显隐逻辑。</p>
 */
const props = defineProps<{
  sessionId?: string | number | null;
}>();

const { t } = useI18n();
const openFilePreview = inject(FILE_PREVIEW_KEY, null);

const sessionId = (): string => String(props.sessionId ?? '');
const {rows, keyword, isSearching, searching, searchTruncated, rootLoading, rootError, rootTruncated, isEmpty, toggleDir}
  = useWorkspaceFileTree(sessionId);

const indentOf = (depth: number): string => `${8 + depth * 14}px`;

const treeHint = computed<string>(() => {
  if (searching.value) return t('fileBrowser.searching');
  if (isSearching.value && rows.value.length === 0) return t('fileBrowser.noMatch');
  return '';
});

const openFile = (path: string): void => {
  if (!openFilePreview) return;
  openFilePreview({sessionId: props.sessionId ?? undefined, path});
};
</script>

<template>
  <div class="file-browser">
    <div class="browser-main">
      <div class="browser-empty">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" d="M3.75 9.75h16.5M3.75 9.75V18a1.5 1.5 0 0 0 1.5 1.5h13.5a1.5 1.5 0 0 0 1.5-1.5V9.75m-16.5 0V6a1.5 1.5 0 0 1 1.5-1.5h4.06a1.5 1.5 0 0 1 1.06.44l1.19 1.19a1.5 1.5 0 0 0 1.06.44h5.63a1.5 1.5 0 0 1 1.5 1.5v1.62" />
        </svg>
        <p class="browser-empty-title">{{ t('fileBrowser.emptyTitle') }}</p>
        <p class="browser-empty-desc">{{ t('fileBrowser.emptyHint') }}</p>
      </div>
    </div>

    <aside class="browser-tree" :aria-label="t('fileBrowser.treeAria')">
      <div class="tree-filter">
        <svg class="tree-filter-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path stroke-linecap="round" d="m20 20-3.5-3.5" />
        </svg>
        <input
          v-model="keyword"
          type="search"
          data-testid="file-browser-filter"
          autocomplete="off"
          spellcheck="false"
          :placeholder="t('fileBrowser.filterPlaceholder')"
          :aria-label="t('fileBrowser.filterPlaceholder')"
        />
      </div>

      <div class="tree-scroll">
        <p v-if="rootError" class="tree-notice is-error" role="alert">{{ rootError }}</p>
        <p v-else-if="rootLoading" class="tree-notice">{{ t('fileBrowser.loading') }}</p>
        <p v-else-if="isEmpty" class="tree-notice">{{ t('fileBrowser.emptyWorkspace') }}</p>
        <p v-else-if="treeHint" class="tree-notice">{{ treeHint }}</p>

        <button
          v-for="row in rows"
          :key="row.path"
          type="button"
          class="tree-row"
          :class="{ 'is-dir': row.dir, 'is-placeholder': row.placeholder }"
          :style="{ paddingLeft: indentOf(row.depth) }"
          :data-path="row.path"
          :aria-expanded="row.dir ? row.expanded : undefined"
          :disabled="row.placeholder"
          :title="row.path"
          @click="row.dir ? toggleDir(row.path) : openFile(row.path)"
        >
          <svg v-if="row.dir" class="tree-chevron" :class="{ 'is-open': row.expanded }" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="m9 6 6 6-6 6" />
          </svg>
          <span v-else class="tree-chevron-spacer" aria-hidden="true"></span>
          <svg v-if="row.dir" class="tree-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 7.5A1.5 1.5 0 0 1 5 6h4l1.5 2h8A1.5 1.5 0 0 1 20 9.5v8A1.5 1.5 0 0 1 18.5 19H5a1.5 1.5 0 0 1-1.5-1.5z" />
          </svg>
          <svg v-else-if="!row.placeholder" class="tree-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M14 3H7a1.5 1.5 0 0 0-1.5 1.5v15A1.5 1.5 0 0 0 7 21h10a1.5 1.5 0 0 0 1.5-1.5V7.5zM14 3v4.5h4.5" />
          </svg>
          <span class="tree-name">{{ row.name }}</span>
          <span v-if="row.loading" class="tree-loading" aria-hidden="true"></span>
        </button>
      </div>

      <p v-if="rootTruncated || searchTruncated" class="tree-truncated">{{ t('fileBrowser.truncated') }}</p>
    </aside>
  </div>
</template>

<style scoped>
.file-browser {
  display: flex;
  flex: 1 1 0%;
  min-height: 0;
  min-width: 0;
}
.browser-main {
  display: grid;
  place-items: center;
  flex: 1 1 0%;
  min-width: 0;
  min-height: 0;
  padding: 32px 24px;
}
.browser-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: var(--file-muted, #71717a);
  text-align: center;
}
.browser-empty > svg {
  width: 42px;
  height: 42px;
}
.browser-empty-title {
  margin: 4px 0 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--file-ink, #18181b);
}
.browser-empty-desc {
  margin: 0;
  font-size: var(--lx-font-size-sm, 12px);
}
.browser-tree {
  display: flex;
  flex-direction: column;
  flex: none;
  /* 树宽随面板走：面板拖到最小 320 时树不能还占 320，否则左侧一点空间都不剩 */
  width: min(320px, 55%);
  min-width: 160px;
  min-height: 0;
  border-left: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #fff);
}
.tree-filter {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 10px 6px;
  padding: 6px 10px;
  border-radius: 9999px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-tab, #f4f4f5);
}
.tree-filter:focus-within {
  border-color: var(--file-focus, #a1a1aa);
}
.tree-filter-icon {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  color: var(--file-muted, #71717a);
}
.tree-filter input {
  flex: 1;
  min-width: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font-size: var(--lx-font-size-md, 13px);
  outline: none;
}
.tree-filter input::placeholder {
  color: var(--file-muted, #71717a);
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
  color: var(--file-ink, #18181b);
  font-size: var(--lx-font-size-md, 13px);
  text-align: left;
  cursor: pointer;
}
.tree-row:hover:not(:disabled) {
  background: var(--file-tab, #f4f4f5);
}
.tree-row.is-placeholder {
  color: var(--file-muted, #71717a);
  font-style: italic;
  cursor: default;
}
.tree-chevron,
.tree-chevron-spacer {
  width: 12px;
  height: 12px;
  flex-shrink: 0;
}
.tree-chevron {
  color: var(--file-muted, #71717a);
  transition: transform 150ms ease;
}
.tree-chevron.is-open {
  transform: rotate(90deg);
}
.tree-icon {
  width: 15px;
  height: 15px;
  flex-shrink: 0;
  color: var(--file-muted, #71717a);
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
  border: 1.5px solid var(--file-line, #e4e4e7);
  border-top-color: var(--file-muted, #71717a);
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
  color: var(--file-muted, #71717a);
  line-height: 1.6;
}
.tree-notice.is-error {
  color: #b91c1c;
}
</style>
