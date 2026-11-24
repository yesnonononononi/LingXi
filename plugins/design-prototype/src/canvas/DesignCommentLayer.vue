<script setup lang="ts">
import {computed, ref} from 'vue';
import type {DesignCommentItem} from './useDesignComments';

const props = defineProps<{
  comments: DesignCommentItem[];
  selectedLabel: string;
  selectedSelector: string;
  commentMode: boolean;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'toggleMode'): void;
  (e: 'addComment', text: string): void;
  (e: 'focusSelector', selector: string): void;
  (e: 'toggleResolve', id: string): void;
  (e: 'removeComment', id: string): void;
  (e: 'resolveAll'): void;
  (e: 'submitAll'): void;
}>();

const draft = ref('');
const unresolvedCount = computed(() => props.comments.filter(c => !c.resolved).length);

const handleAdd = (): void => {
  const clean = draft.value.trim();
  if (!clean || !props.selectedSelector) return;
  emit('addComment', clean);
  draft.value = '';
};
</script>

<template>
  <aside :class="[$style.designSideDrawer]" aria-label="画布评论">
    <header :class="[$style.drawerHeader]">
      <div :class="[$style.drawerTitle]">
        <span>元素评论</span>
        <span :class="[$style.drawerCount]">{{ unresolvedCount }}/{{ comments.length }}</span>
      </div>
      <div :class="[$style.headerActions]">
        <button
          type="button"
          :class="[$style.modeChip, { [$style.isOn]: commentMode }]"
         
          title="快捷键 C：点击画布元素快速定位评论"
          @click="emit('toggleMode')"
        >
          {{ commentMode ? '批注中 (C)' : '批注模式 (C)' }}
        </button>
        <button type="button" :class="[$style.drawerCloseBtn]" title="关闭" @click="emit('close')">✕</button>
      </div>
    </header>

    <div :class="[$style.commentComposer]">
      <div v-if="selectedSelector" :class="[$style.composerTarget]" :title="selectedSelector">
        目标：&lt;{{ selectedLabel }}&gt;
      </div>
      <div v-else :class="[$style.composerHint]">
        点击画布内任意元素（或按 C 开启批注模式）以锚定评论
      </div>
      <div :class="[$style.composerRow]">
        <input
          v-model="draft"
          type="text"
          :class="[$style.composerInput]"
          :disabled="!selectedSelector"
          placeholder="输入对当前元素的修改意见…"
          @keydown.enter.prevent="handleAdd"
        />
        <button
          type="button"
          :class="[$style.composerAddBtn]"
          :disabled="!selectedSelector || !draft.trim()"
          @click="handleAdd"
        >
          添加
        </button>
      </div>
    </div>

    <div v-if="comments.length === 0" :class="[$style.drawerEmpty]">
      还没有评论。可以在多个元素上分别留批注，最后点下方「全部交给 AI」一次改完。
    </div>

    <div v-else :class="[$style.drawerList]">
      <div
        v-for="(item, idx) in comments"
        :key="item.id"
        :class="[$style.commentCard, { [$style.isResolved]: item.resolved }]"
       
        @click="emit('focusSelector', item.selector)"
      >
        <div :class="[$style.commentCardHead]">
          <span :class="[$style.commentPin]">#{{ idx + 1 }}</span>
          <span :class="[$style.commentTarget]" :title="item.selector">&lt;{{ item.elementLabel }}&gt;</span>
          <div :class="[$style.commentCardOps]" @click.stop>
            <button
              type="button"
              :class="[$style.opBtn]"
              :title="item.resolved ? '标为未解决' : '标为已解决'"
              @click="emit('toggleResolve', item.id)"
            >
              {{ item.resolved ? '↺' : '✓' }}
            </button>
            <button
              type="button"
              :class="[$style.opBtn, $style.isDanger]"
              title="删除评论"
              @click="emit('removeComment', item.id)"
            >
              ✕
            </button>
          </div>
        </div>
        <div :class="[$style.commentText]">{{ item.text }}</div>
      </div>
    </div>

    <footer v-if="comments.length > 0" :class="[$style.drawerFooter]">
      <button
        type="button"
        :class="[$style.drawerMiniBtn]"
        :disabled="unresolvedCount === 0"
        @click="emit('resolveAll')"
      >
        全部标为已解决
      </button>
      <button
        type="button"
        :class="[$style.drawerMiniBtn, $style.isPrimary]"
        :disabled="unresolvedCount === 0"
        @click="emit('submitAll')"
      >
        全部交给 AI ({{ unresolvedCount }})
      </button>
    </footer>
  </aside>
</template>

<style module>
.design-side-drawer {
  width: 288px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  border-left: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-text, var(--lx-text-primary));
  height: 100%;
  overflow: hidden;
}

.drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
}

.drawer-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
}

.drawer-count {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-muted, var(--lx-text-muted));
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 6px;
}

.mode-chip {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-tab, var(--lx-surface-sunken));
  color: inherit;
  cursor: pointer;
}

.mode-chip.is-on {
  border-color: var(--file-accent, var(--lx-accent));
  background: var(--file-accent, var(--lx-accent));
  color: var(--lx-text-on-accent);
}

.drawer-close-btn {
  border: none;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  font-size: 13px;
  padding: 2px 6px;
  border-radius: 4px;
}

.comment-composer {
  padding: 10px 12px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.composer-target {
  font-size: 11px;
  font-weight: 600;
  color: var(--file-accent, var(--lx-accent));
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.composer-hint {
  font-size: 11px;
  color: var(--file-muted, var(--lx-text-muted));
}

.composer-row {
  display: flex;
  gap: 6px;
}

.composer-input {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  padding: 5px 8px;
  border-radius: 6px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-tab, var(--lx-canvas-subtle));
  color: inherit;
}

.composer-add-btn {
  font-size: 11px;
  font-weight: 600;
  padding: 5px 10px;
  border-radius: 6px;
  border: none;
  background: var(--file-accent, var(--lx-accent));
  color: var(--lx-text-on-accent);
  cursor: pointer;
}

.composer-add-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.drawer-empty {
  padding: 24px 16px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--file-muted, var(--lx-text-muted));
  text-align: center;
}

.drawer-list {
  flex: 1;
  overflow-y: auto;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.comment-card {
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  padding: 8px 10px;
  background: var(--file-tab, var(--lx-canvas-subtle));
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.comment-card:hover {
  border-color: var(--file-accent, var(--lx-accent));
}

.comment-card.is-resolved {
  opacity: 0.55;
}

.comment-card-head {
  display: flex;
  align-items: center;
  gap: 6px;
}

.comment-pin {
  font-size: 10px;
  font-weight: 700;
  padding: 1px 5px;
  border-radius: 999px;
  background: var(--file-accent, var(--lx-accent));
  color: var(--lx-text-on-accent);
}

.comment-target {
  flex: 1;
  min-width: 0;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.comment-card-ops {
  display: flex;
  gap: 2px;
}

.op-btn {
  border: none;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  font-size: 11px;
  padding: 2px 5px;
  border-radius: 4px;
}

.op-btn:hover {
  background: var(--file-bg, var(--lx-surface));
  color: inherit;
}

.op-btn.is-danger:hover {
  color: var(--lx-danger);
}

.comment-text {
  font-size: 12px;
  line-height: 1.45;
  word-break: break-word;
}

.drawer-footer {
  padding: 10px 12px;
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
  display: flex;
  gap: 6px;
}

.drawer-mini-btn {
  flex: 1;
  font-size: 11px;
  padding: 6px 8px;
  border-radius: 6px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
  color: inherit;
  cursor: pointer;
}

.drawer-mini-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.drawer-mini-btn.is-primary {
  background: var(--file-accent, var(--lx-accent));
  border-color: var(--file-accent, var(--lx-accent));
  color: var(--lx-text-on-accent);
  font-weight: 600;
}
</style>
