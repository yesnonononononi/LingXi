<script setup lang="ts">
/**
 * 代码区行内联评论卡片：直接嵌在目标行区间末行正下方。
 *
 * <p>无标题栏与手动行号输入，布局收敛为自适应高度的评论文本域 + 底部操作按钮；
 * 支持 Esc 取消（阻止冒泡以免误关外层预览面板）与 IME 安全的 Enter 提交。</p>
 */
import {computed, nextTick, ref, useId, watch} from 'vue';
import {t} from '../../i18n';
import LxInput from './LxInput.vue';
import type {LineCommentRange} from '../../types/lineReview';

const props = defineProps<{
  range: LineCommentRange;
  /** 已有评论原文：非空代表处于编辑已有评论态。 */
  initial?: string;
}>();

const emit = defineEmits<{
  (e: 'save', comment: string): void;
  (e: 'remove'): void;
  (e: 'cancel'): void;
}>();

const inputId = useId();
const formRef = ref<HTMLFormElement | null>(null);
const textareaRef = ref<InstanceType<typeof LxInput> | null>(null);
const draft = ref('');

const isEditingExisting = computed(() => Boolean(props.initial));
const canSave = computed(() => draft.value.trim().length > 0);
const submitLabel = computed(() => (
  isEditingExisting.value ? t('filePreview.lineCommentSave') : t('filePreview.lineCommentAdd')
));

watch(() => [props.range.start, props.range.end, props.initial], async () => {
  draft.value = props.initial ?? '';
  await nextTick();
  const textarea = textareaRef.value?.inputEl ?? null;
  if (!textarea) return;
  textarea.focus();
  textarea.scrollIntoView({block: 'nearest'});
}, {immediate: true});

const submit = (): void => {
  if (!canSave.value) return;
  emit('save', draft.value.trim());
};

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation();
    emit('cancel');
    return;
  }
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault();
    if (event.isComposing || event.keyCode === 229) return;
    if (canSave.value) formRef.value?.requestSubmit();
  }
};
</script>

<template>
  <div
    class="code-inline-comment-slot"
    data-testid="inline-line-comment"
    @contextmenu.stop
  >
    <form ref="formRef" class="inline-comment-card" @submit.prevent="submit">
      <label :for="inputId" class="sr-only">{{ t('filePreview.lineCommentTitle') }}</label>
      <LxInput
        :id="inputId"
        ref="textareaRef"
        v-model="draft"
        data-testid="line-comment-input"
        variant="plain"
        multiline
        rows="2"
        class="inline-comment-input"
        :placeholder="t('filePreview.lineCommentPlaceholder')"
        @keydown="handleKeydown"
      />
      <div class="inline-comment-actions">
        <div class="inline-comment-left">
          <button
            type="button"
            class="inline-comment-btn"
            data-testid="line-comment-cancel"
            @click="emit('cancel')"
          >{{ t('common.cancel') }}</button>
          <button
            v-if="isEditingExisting"
            type="button"
            class="inline-comment-btn is-danger"
            data-testid="line-comment-remove"
            @click="emit('remove')"
          >{{ t('filePreview.lineCommentRemove') }}</button>
        </div>
        <button
          type="submit"
          class="inline-comment-btn is-primary"
          data-testid="line-comment-save"
          :disabled="!canSave"
        >{{ submitLabel }}</button>
      </div>
    </form>
  </div>
</template>

<style scoped>
/* 横向滚动代码时内联卡片始终贴住可视区域宽度，左侧与代码正文左缘对齐 */
.code-inline-comment-slot {
  position: sticky;
  left: 0;
  width: 100%;
  box-sizing: border-box;
  padding: 6px 16px 10px 70px;
  white-space: normal;
}

.inline-comment-card {
  border-radius: 12px;
  border: 1px solid var(--lx-preview-line);
  background: var(--lx-preview-surface);
  box-shadow: 0 2px 8px color-mix(in srgb, var(--lx-preview-ink) 6%, transparent);
  padding: 12px 14px 10px;
  font-family: var(--font-sans, system-ui, -apple-system, sans-serif);
  transition: border-color 150ms ease;
}

.inline-comment-card:focus-within {
  border-color: var(--lx-preview-focus);
}

.inline-comment-input {
  display: block;
  field-sizing: content;
  width: 100%;
  height: auto;
  min-block-size: 2lh;
  max-block-size: 10lh;
  resize: none;
  border: 0;
  padding: 0;
  background: transparent;
  outline: none;
  color: var(--lx-preview-ink-hover);
  font: inherit;
  font-size: 13px;
  line-height: 1.55;
}

.inline-comment-input::placeholder {
  color: var(--lx-preview-muted);
}

.inline-comment-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 10px;
}

.inline-comment-left {
  display: flex;
  align-items: center;
  gap: 6px;
}

.inline-comment-btn {
  border: 0;
  border-radius: 9999px;
  padding: 4px 12px;
  background: color-mix(in srgb, var(--lx-preview-line) 70%, transparent);
  color: var(--lx-preview-ink-hover);
  font: inherit;
  font-size: 12.5px;
  line-height: 1.4;
  cursor: pointer;
  transition: opacity 150ms ease, background-color 150ms ease;
}

.inline-comment-btn:hover:not(:disabled) {
  background: var(--lx-preview-line);
}

.inline-comment-btn:focus-visible {
  outline: 2px solid var(--lx-preview-focus);
  outline-offset: 1px;
}

.inline-comment-btn.is-primary {
  background: var(--lx-preview-ink);
  color: var(--lx-preview-ink-contrast);
  padding: 4px 16px;
  font-weight: 500;
}

.inline-comment-btn.is-primary:hover:not(:disabled) {
  opacity: .88;
}

.inline-comment-btn.is-danger {
  background: transparent;
  color: var(--lx-danger, #e5484d);
}

.inline-comment-btn.is-danger:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lx-danger, #e5484d) 12%, transparent);
}

.inline-comment-btn:disabled {
  opacity: .45;
  cursor: default;
}
</style>
