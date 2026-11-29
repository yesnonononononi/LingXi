<script setup lang="ts">
/**
 * 行评论输入框：显示「文件:行号」与该行原文，用户只写要说的话。
 *
 * <p>行原文从面板已有的预览内容里取（同一个字符串），不重新读盘 —— 用户评论的就是他眼前这一行，
 * 至于它是否已经过期，由后端读盘当场判定。</p>
 */
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import {t} from '../../i18n';

const props = defineProps<{
  open: boolean;
  /** 文件名（含扩展名），只用于标题。 */
  name: string;
  /** 行号（1 起）。 */
  line: number;
  /** 该行原文。 */
  code: string;
  /** 已有评论时回填，便于修改。 */
  initial?: string;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'save', text: string): void;
  (e: 'remove'): void;
}>();

const draft = ref('');

// 每次打开都从当前评论重新起稿：残留上一次的文本会让用户以为评论没保存成功。
watch(() => [props.open, props.line, props.initial], () => {
  if (props.open) draft.value = props.initial ?? '';
}, {immediate: true});

const canSave = computed(() => draft.value.trim().length > 0);
const save = (): void => {
  if (!canSave.value) return;
  emit('save', draft.value.trim());
};
</script>

<template>
  <LxModal
    :open="open"
    :aria-label="t('filePreview.lineCommentTitle')"
    overlay-class="z-[100] bg-lx-surface-hover backdrop-blur-xs flex items-center justify-center p-4"
    :panel-class="[
      'flex w-full max-w-lg flex-col overflow-hidden rounded-2xl border shadow-2xl',
      isDark ? 'bg-lx-surface border-lx-border-strong/80 text-lx-primary-soft' : 'bg-lx-surface border-lx-border text-lx-primary'
    ].join(' ')"
    @close="emit('close')"
  >
    <div class="flex items-center gap-2 px-4 py-3 border-b border-lx-border-subtle">
      <span class="text-sm font-semibold truncate">{{ t('filePreview.lineCommentTitle') }}</span>
      <span class="text-xs text-lx-faint dark:text-lx-muted truncate">{{ name }}:{{ line }}</span>
    </div>

    <div class="px-4 pt-3">
      <pre class="line-comment-code" data-testid="line-comment-code">{{ code.trim() }}</pre>
      <textarea
        v-model="draft"
        data-testid="line-comment-input"
        class="line-comment-input"
        rows="4"
        :placeholder="t('filePreview.lineCommentPlaceholder')"
        :aria-label="t('filePreview.lineCommentPlaceholder')"
      ></textarea>
    </div>

    <div class="flex items-center justify-end gap-2 px-4 py-3">
      <!-- 已有评论才给删除：清空输入框保存的语义是「不改」，不是「删掉」 -->
      <button
        v-if="initial"
        type="button"
        class="line-comment-btn is-danger"
        data-testid="line-comment-remove"
        @click="emit('remove')"
      >{{ t('filePreview.lineCommentRemove') }}</button>
      <button type="button" class="line-comment-btn" @click="emit('close')">{{ t('common.cancel') }}</button>
      <button
        type="button"
        class="line-comment-btn is-primary"
        data-testid="line-comment-save"
        :disabled="!canSave"
        @click="save"
      >{{ t('common.confirm') }}</button>
    </div>
  </LxModal>
</template>

<style scoped>
.line-comment-code {
  margin: 0 0 8px;
  padding: 8px 10px;
  max-height: 96px;
  overflow: auto;
  border-radius: 8px;
  border: 1px solid var(--lx-preview-line);
  background: var(--lx-preview-tab);
  font-family: var(--font-lx-code, 'JetBrains Mono', Consolas, monospace);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}
.line-comment-input {
  width: 100%;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--lx-preview-line);
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 13px;
  line-height: 1.6;
  resize: vertical;
}
.line-comment-input:focus {
  outline: 2px solid var(--lx-info);
  outline-offset: 1px;
}
.line-comment-btn {
  padding: 6px 14px;
  border-radius: 8px;
  border: 1px solid var(--lx-preview-line);
  background: transparent;
  color: inherit;
  font-size: 13px;
  cursor: pointer;
}
.line-comment-btn.is-primary {
  border-color: transparent;
  background: var(--lx-info);
  color: #fff;
}
.line-comment-btn.is-danger {
  margin-right: auto;
  color: var(--lx-danger, #e5484d);
}
.line-comment-btn:disabled {
  opacity: .5;
  cursor: default;
}
</style>
