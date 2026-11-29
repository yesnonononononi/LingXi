<script setup lang="ts">
/**
 * 行评论输入框：显示「文件:区间」与该区间原文，用户只写要说的话。
 *
 * <p><b>区间可以在框里改</b>：「这块删掉」这类要求以块为单位，用户右键落在哪一行只是
 * 锚点。给两个行号输入比另造一套拖选交互直接得多，也能让他在提交前看清到底圈了哪几行。</p>
 *
 * <p>行原文从面板已有的预览内容里取（同一个字符串），不重新读盘 —— 用户评论的就是他眼前
 * 这一段，至于它是否已经过期，由后端读盘当场判定。</p>
 */
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import {t} from '../../i18n';
import type {LineCommentRange} from '../../types/lineReview';

const props = defineProps<{
  open: boolean;
  /** 文件名（含扩展名），只用于标题。 */
  name: string;
  /** 打开时的初始区间。 */
  range: LineCommentRange;
  /** 整个文件的各行原文：区间预览与上下界校验都按它算。 */
  lines: string[];
  /** 已有评论时回填，便于修改。 */
  initial?: string;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'save', payload: { range: LineCommentRange; comment: string }): void;
  (e: 'remove'): void;
}>();

const draft = ref('');
const start = ref(1);
const end = ref(1);

const lineCount = computed(() => props.lines.length);
/** 区间合法才允许保存：越界与反序都在这里挡住，不让用户拿一个注定被拒的请求去试。 */
const rangeValid = computed(() => start.value >= 1 && end.value >= start.value && end.value <= lineCount.value);
const canSave = computed(() => draft.value.trim().length > 0 && rangeValid.value);
const codeText = computed(() => (rangeValid.value
  ? props.lines.slice(start.value - 1, end.value).join('\n')
  : ''));
const rangeLabel = computed(() => `${props.name}:${start.value}${end.value === start.value ? '' : `-${end.value}`}`);

// 每次打开都从当前评论重新起稿：残留上一次的文本会让用户以为评论没保存成功。
watch(() => [props.open, props.range, props.initial], () => {
  if (!props.open) return;
  draft.value = props.initial ?? '';
  start.value = props.range.start;
  end.value = props.range.end;
}, {immediate: true});

/** 输入框里回车的数字可能是空的、0、超出文件末尾：一律夹回合法区间。 */
const normalize = (): void => {
  const total = lineCount.value || 1;
  start.value = Math.min(Math.max(1, Math.round(start.value) || 1), total);
  end.value = Math.min(Math.max(1, Math.round(end.value) || 1), total);
};

const save = (): void => {
  if (!canSave.value) return;
  emit('save', {range: {start: start.value, end: end.value}, comment: draft.value.trim()});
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
      <span class="text-xs text-lx-faint dark:text-lx-muted truncate">{{ rangeLabel }}</span>
    </div>

    <div class="px-4 pt-3">
      <div class="line-comment-range">
        <label class="line-comment-range-field">
          <span>{{ t('filePreview.lineCommentFrom') }}</span>
          <input
            v-model.number="start"
            type="number"
            min="1"
            :max="lineCount"
            data-testid="line-comment-start"
            @change="normalize"
            @blur="normalize"
          />
        </label>
        <label class="line-comment-range-field">
          <span>{{ t('filePreview.lineCommentTo') }}</span>
          <input
            v-model.number="end"
            type="number"
            min="1"
            :max="lineCount"
            data-testid="line-comment-end"
            @change="normalize"
            @blur="normalize"
          />
        </label>
      </div>
      <pre v-if="rangeValid" class="line-comment-code" data-testid="line-comment-code">{{ codeText.trim() }}</pre>
      <p v-else class="line-comment-range-error" data-testid="line-comment-range-error" role="alert">
        {{ t('filePreview.lineCommentRangeInvalid', {count: lineCount}) }}
      </p>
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
.line-comment-range {
  display: flex;
  gap: 12px;
  margin-bottom: 8px;
}
.line-comment-range-field {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--lx-text-tertiary, inherit);
}
.line-comment-range-field input {
  width: 64px;
  padding: 4px 6px;
  border-radius: 6px;
  border: 1px solid var(--lx-preview-line);
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 12px;
}
.line-comment-range-field input:focus {
  outline: 2px solid var(--lx-info);
  outline-offset: 1px;
}
.line-comment-range-error {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--lx-danger, #e5484d);
}
.line-comment-code {
  margin: 0 0 8px;
  padding: 8px 10px;
  max-height: 160px;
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
