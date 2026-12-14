<script setup lang="ts">
/**
 * From Uiverse.io by ashif_6672 - https://uiverse.io/ashif_6672/nice-warthog-84
 * MIT License, Copyright (c) ashif_6672 (Ashif)
 */
import {t} from '../../i18n';

export interface DirectoryTreeNode {
  path: string;
  name: string;
  hint?: string;
  expanded: boolean;
  loaded: boolean;
  loading: boolean;
  loadingMore: boolean;
  error: string;
  children: DirectoryTreeNode[];
  hasMore: boolean;
  capped: boolean;
}

defineOptions({
  name: 'RemoteDirectoryTreeNode',
});

defineProps<{
  node: DirectoryTreeNode;
  selectedPath: string;
  isRoot?: boolean;
}>();

const emit = defineEmits<{
  (e: 'toggle', node: DirectoryTreeNode): void;
  (e: 'retry', node: DirectoryTreeNode): void;
  (e: 'loadMore', node: DirectoryTreeNode): void;
}>();
</script>

<template>
  <li class="ws-tree-item" :class="{ 'is-expanded': node.expanded, 'is-root': isRoot }">
    <button
      type="button"
      class="ws-tree-label"
      :class="{ 'is-selected': selectedPath === node.path }"
      :title="node.path"
      @click="emit('toggle', node)"
    >
      <svg
        class="ws-tree-icon ws-tree-folder-closed"
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <path
          d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 2H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2Z"
        />
      </svg>
      <svg
        class="ws-tree-icon ws-tree-folder-open"
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <path
          d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 2H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2Z"
        />
        <path d="M2 10h20" />
      </svg>
      <span class="truncate">{{ node.name }}</span>
      <span v-if="node.hint" class="ws-tree-hint">{{ node.hint }}</span>
    </button>

    <div class="ws-tree-children-wrapper">
      <ul class="ws-tree-children ws-tree-children-list">
        <li v-if="node.loading" class="ws-tree-item ws-tree-status">
          {{ t('chat.workspace.browseLoading') }}
        </li>
        <li v-else-if="node.error" class="ws-tree-item ws-tree-status is-error">
          <span class="truncate" :title="node.error">{{ node.error }}</span>
          <button
            type="button"
            class="ws-tree-retry"
            @click="emit('retry', node)"
          >
            {{ t('chat.workspace.retry') }}
          </button>
        </li>
        <template v-else>
          <RemoteDirectoryTreeNode
            v-for="child in node.children"
            :key="child.path"
            :node="child"
            :selected-path="selectedPath"
            @toggle="emit('toggle', $event)"
            @retry="emit('retry', $event)"
            @load-more="emit('loadMore', $event)"
          />
          <li v-if="node.loaded && node.children.length === 0" class="ws-tree-item ws-tree-status">
            {{ t('chat.workspace.emptyDir') }}
          </li>
          <li v-if="node.hasMore" class="ws-tree-item">
            <button
              type="button"
              class="ws-tree-more"
              :disabled="node.loadingMore"
              @click="emit('loadMore', node)"
            >
              {{ node.loadingMore ? t('chat.workspace.browseLoading') : t('chat.workspace.loadMore') }}
            </button>
          </li>
          <li v-else-if="node.capped" class="ws-tree-item ws-tree-status">
            {{ t('chat.workspace.cappedHint') }}
          </li>
        </template>
      </ul>
    </div>
  </li>
</template>

<style scoped>
/*
 * From Uiverse.io by ashif_6672 - https://uiverse.io/ashif_6672/nice-warthog-84
 * MIT License, Copyright (c) ashif_6672 (Ashif)
 */
.ws-tree-children-list {
  list-style: none;
  padding: 0;
  margin: 0;
  margin-left: 11px;
  padding-left: 11px;
  border-left: 1px solid var(--lx-border-default);
}

.ws-tree-item {
  position: relative;
  margin-top: 4px;
}

.ws-tree-item.is-root:first-child {
  margin-top: 0;
}

.ws-tree-children-list > .ws-tree-item::before {
  content: "";
  position: absolute;
  left: -11px;
  top: 14px;
  width: 11px;
  height: 1px;
  background-color: var(--lx-border-default);
}

.ws-tree-label {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border-radius: 4px;
  cursor: pointer;
  font-size: 14px;
  color: var(--lx-text-primary);
  transition: background-color 0.2s;
  user-select: none;
  height: 28px;
  text-align: left;
  background: transparent;
  border: 0;
}

.ws-tree-label:hover {
  background-color: var(--lx-surface-hover);
}

.ws-tree-label.is-selected {
  background-color: var(--lx-surface-selected);
  color: var(--lx-text-primary);
  font-weight: 500;
}

.ws-tree-icon {
  width: 16px;
  height: 16px;
  color: var(--lx-text-faint);
  flex-shrink: 0;
}

.ws-tree-folder-open {
  display: none;
}

.ws-tree-folder-closed {
  display: block;
}

.ws-tree-item.is-expanded > .ws-tree-label .ws-tree-folder-open {
  display: block;
  color: var(--lx-text-primary);
}

.ws-tree-item.is-expanded > .ws-tree-label .ws-tree-folder-closed {
  display: none;
}

.ws-tree-hint {
  margin-left: auto;
  font-size: 12px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  color: var(--lx-text-faint);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 55%;
}

.ws-tree-children-wrapper {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows 0.3s ease-in-out;
}

.ws-tree-children {
  overflow: hidden;
}

.ws-tree-item.is-expanded > .ws-tree-children-wrapper {
  grid-template-rows: 1fr;
}

.ws-tree-status {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  min-height: 28px;
  font-size: 12px;
  color: var(--lx-text-muted);
}

.ws-tree-status.is-error {
  color: var(--lx-danger);
}

.ws-tree-retry {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 4px;
  border: 1px solid var(--lx-danger-border);
  background: transparent;
  color: var(--lx-danger);
  font-size: 12px;
  cursor: pointer;
  transition: background-color 0.2s;
}

.ws-tree-retry:hover {
  background-color: var(--lx-danger-soft);
}

.ws-tree-more {
  width: 100%;
  display: flex;
  align-items: center;
  padding: 4px 8px;
  height: 28px;
  border-radius: 4px;
  font-size: 12px;
  color: var(--lx-text-tertiary);
  background: transparent;
  border: 0;
  cursor: pointer;
  text-align: left;
  transition: background-color 0.2s, color 0.2s;
}

.ws-tree-more:hover:not(:disabled) {
  background-color: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}

.ws-tree-more:disabled {
  opacity: 0.5;
  cursor: default;
}
</style>
