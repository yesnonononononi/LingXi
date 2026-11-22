<script setup lang="ts">
/** 内置浏览器「Show with Agent」弹窗：展示视口截图与选中文本，支持按需勾选截图/HTML 并校验长度后发往 Agent。 */
import {computed, nextTick, ref, watch} from 'vue';
import {t} from '../../i18n';
import LxModal from '../common/LxModal.vue';
import type {ShowWithAgentPayload} from '../../types/projectPagePreview';
import {
  MAX_CHAT_INPUT_CHARS,
  MAX_SHOW_WITH_AGENT_HTML_CHARS,
  sanitizePageHtml,
  validateShowWithAgentHtml,
} from '../../utils/htmlSanitizer';
import {composeMessageWithDocuments, createPastedDocument, type PastedDocument} from '../../utils/pastedDocument';
import type {ChatInputPageContext} from '../../types/chatInputCommands';
import {composePageContextPrompt} from '../../utils/pageContextPrompt';

export interface ShowWithAgentSubmitData {
  text: string;
  requirementText: string;
  pageContext: ChatInputPageContext;
  files: File[];
  htmlDocument: PastedDocument | null;
}

const props = defineProps<{
  open: boolean;
  payload: ShowWithAgentPayload | null;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'send', data: ShowWithAgentSubmitData): void;
  (e: 'insert', data: ShowWithAgentSubmitData): void;
}>();

const requirement = ref('');
const textareaRef = ref<HTMLTextAreaElement | null>(null);
const imageSrc = ref('');
const includeImage = ref(true);
const includeHtml = ref(false);
const validationError = ref('');

const cleanedHtml = computed(() => sanitizePageHtml(props.payload?.html ?? ''));
const hasHtml = computed(() => cleanedHtml.value.length > 0);
const htmlValidation = computed(() => validateShowWithAgentHtml(cleanedHtml.value));
const htmlTooltip = computed(() =>
  t('projectPagePreview.showWithAgentHtmlHint', { limit: MAX_SHOW_WITH_AGENT_HTML_CHARS }),
);

watch(() => [props.open, props.payload], () => {
  if (props.open && props.payload) {
    requirement.value = '';
    validationError.value = '';
    includeImage.value = true;
    includeHtml.value = cleanedHtml.value.length > 0;
    if (imageSrc.value) {
      URL.revokeObjectURL(imageSrc.value);
      imageSrc.value = '';
    }
    const blob = new Blob([props.payload.imageBuffer], { type: 'image/png' });
    imageSrc.value = URL.createObjectURL(blob);
    void nextTick(() => {
      textareaRef.value?.focus();
    });
  } else {
    if (imageSrc.value) {
      URL.revokeObjectURL(imageSrc.value);
      imageSrc.value = '';
    }
  }
}, { immediate: true });

watch([includeImage, includeHtml, requirement], () => {
  if (validationError.value) validationError.value = '';
});

const pageTitle = computed(() => {
  if (!props.payload) return '';
  return props.payload.title?.trim() || props.payload.url || '';
});

const buildPageContext = (): ChatInputPageContext => ({
  title: pageTitle.value,
  url: props.payload?.url ?? '',
  selectionText: props.payload?.selectionText?.trim() || undefined,
});

const buildPrompt = (): string => {
  if (!props.payload) return requirement.value.trim();
  return composePageContextPrompt(buildPageContext(), requirement.value);
};

const createImageFile = (): File | null => {
  if (!props.payload) return null;
  const blob = new Blob([props.payload.imageBuffer], { type: 'image/png' });
  return new File([blob], `page-preview-${Date.now()}.png`, { type: 'image/png' });
};

const resolveHtmlDocTitle = (): string => {
  const title = pageTitle.value.replace(/[\\/:*?"<>|]/g, '_').slice(0, 40).trim();
  return title ? `${title}.html` : 'page.html';
};

const buildSubmitData = (): ShowWithAgentSubmitData | null => {
  if (!props.payload) return null;

  if (!includeImage.value && !includeHtml.value && !requirement.value.trim()) {
    validationError.value = t('projectPagePreview.showWithAgentEmptyContent');
    return null;
  }

  if (includeHtml.value && !htmlValidation.value.valid) {
    validationError.value = t('projectPagePreview.showWithAgentHtmlTooLong', {
      count: htmlValidation.value.charCount,
      limit: htmlValidation.value.limit,
    });
    return null;
  }

  const files: File[] = [];
  if (includeImage.value) {
    const file = createImageFile();
    if (file) files.push(file);
  }

  const htmlDocument = includeHtml.value && cleanedHtml.value
    ? createPastedDocument(cleanedHtml.value, { title: resolveHtmlDocTitle() })
    : null;

  const text = buildPrompt();
  if (htmlDocument) {
    const composed = composeMessageWithDocuments(text, [htmlDocument]);
    if (composed.length > MAX_CHAT_INPUT_CHARS) {
      validationError.value = t('projectPagePreview.showWithAgentHtmlTooLong', {
        count: composed.length,
        limit: MAX_CHAT_INPUT_CHARS,
      });
      return null;
    }
  }

  const pageContext = buildPageContext();
  const requirementText = requirement.value.trim();
  return { text, requirementText, pageContext, files, htmlDocument };
};

const handleSend = () => {
  const data = buildSubmitData();
  if (!data) return;
  emit('send', data);
};

const handleInsert = () => {
  const data = buildSubmitData();
  if (!data) return;
  emit('insert', data);
};

const handleKeydown = (event: KeyboardEvent) => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    handleSend();
  }
};
</script>

<template>
  <LxModal
    :open="open"
    :closeOnBackdrop="true"
    :closeOnEsc="true"
    overlayClass="bg-lx-surface-hover backdrop-blur-xs z-50 transition-opacity duration-200"
    panelClass="w-full max-w-lg bg-lx-surface dark:bg-lx-panel-surface border border-lx-border rounded-2xl shadow-2xl p-5 text-lx-primary flex flex-col gap-4 max-h-[90vh] overflow-y-auto"
    :ariaLabel="t('projectPagePreview.showWithAgentModalTitle')"
    @close="emit('close')"
  >
    <div class="flex items-center justify-between gap-3">
      <div class="flex items-center gap-2 min-w-0">
        <div class="min-w-0">
          <h3 class="text-sm font-semibold truncate">{{ t('projectPagePreview.showWithAgentModalTitle') }}</h3>
          <p class="text-xs text-lx-faint dark:text-lx-muted truncate">{{ pageTitle }}</p>
        </div>
      </div>
      <button
        type="button"
        class="text-lx-muted hover:text-lx-secondary dark:hover:text-lx-secondary p-1 rounded-md transition-colors"
        :aria-label="t('common.close')"
        @click="emit('close')"
      >
        <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M18 6 6 18M6 6l12 12"/></svg>
      </button>
    </div>

    <div class="flex items-start gap-3 p-2.5 rounded-xl bg-lx-canvas-subtle dark:bg-lx-surface/60 border border-lx-border/70 dark:border-lx-border-strong/70">
      <div v-if="imageSrc" class="w-24 h-16 rounded-lg overflow-hidden shrink-0 border border-lx-border dark:border-lx-border-strong bg-lx-surface-active dark:bg-lx-surface-elevated">
        <img :src="imageSrc" alt="页面截图" class="w-full h-full object-cover" />
      </div>
      <div class="min-w-0 flex-1 text-xs space-y-1">
        <div class="font-medium text-lx-primary-soft dark:text-lx-secondary truncate">{{ pageTitle }}</div>
        <div class="text-lx-muted dark:text-lx-faint truncate font-mono text-[11px]">{{ payload?.url }}</div>
        <div v-if="payload?.selectionText" class="mt-1 px-2 py-1 rounded bg-lx-surface-active/70 dark:bg-lx-surface-elevated border-l-2 text-lx-secondary dark:text-lx-tertiary text-[11px] line-clamp-2">
          {{ payload.selectionText }}
        </div>
      </div>
    </div>

    <div class="space-y-1.5">
      <div class="text-xs font-medium text-lx-secondary dark:text-lx-tertiary">
        {{ t('projectPagePreview.showWithAgentAttachmentsLabel') }}
      </div>
      <div class="flex flex-wrap items-center gap-4 text-xs">
        <label class="inline-flex items-center gap-1.5 cursor-pointer select-none">
          <input v-model="includeImage" type="checkbox" class="cursor-pointer" />
          <span>{{ t('projectPagePreview.showWithAgentIncludeImage') }}</span>
        </label>

        <div class="inline-flex items-center gap-1.5">
          <label class="inline-flex items-center gap-1.5 select-none" :class="hasHtml ? 'cursor-pointer' : 'opacity-50 cursor-not-allowed'">
            <input v-model="includeHtml" type="checkbox" :disabled="!hasHtml" class="cursor-pointer disabled:cursor-not-allowed" />
            <span>{{ t('projectPagePreview.showWithAgentIncludeHtml') }}</span>
            <span v-if="hasHtml" class="text-[11px] text-lx-muted dark:text-lx-faint">
              ({{ htmlValidation.charCount.toLocaleString() }} / {{ htmlValidation.limit.toLocaleString() }})
            </span>
          </label>
          <span
            class="relative group inline-flex items-center justify-center w-4 h-4 rounded-full text-[11px] font-bold border border-lx-warning/60 text-lx-warning dark:text-lx-warning cursor-help select-none"
            :title="htmlTooltip"
            :aria-label="htmlTooltip"
          >
            !
            <span
              class="pointer-events-none hidden group-hover:block absolute left-1/2 -translate-x-1/2 bottom-full mb-1.5 w-56 p-2 rounded-lg text-[11px] font-normal leading-snug text-lx-primary bg-lx-surface shadow-lg z-20"
            >
              {{ htmlTooltip }}
            </span>
          </span>
        </div>
      </div>

      <p
        v-if="includeHtml && !htmlValidation.valid"
        class="text-[11px] text-lx-danger dark:text-lx-danger"
      >
        {{ t('projectPagePreview.showWithAgentHtmlTooLong', { count: htmlValidation.charCount, limit: htmlValidation.limit }) }}
      </p>
      <p
        v-else-if="validationError"
        class="text-[11px] text-lx-danger dark:text-lx-danger"
      >
        {{ validationError }}
      </p>
    </div>

    <div class="space-y-1.5">
      <label for="show-with-agent-requirement" class="block text-xs font-medium text-lx-secondary dark:text-lx-tertiary">
        {{ t('projectPagePreview.showWithAgentRequirementLabel') }}
      </label>
      <textarea
        id="show-with-agent-requirement"
        ref="textareaRef"
        v-model="requirement"
        class="w-full h-24 p-2.5 text-xs rounded-xl bg-lx-canvas-subtle dark:bg-lx-surface border border-lx-border-strong dark:border-lx-border-strong focus:outline-none resize-none placeholder:text-lx-muted dark:placeholder:text-lx-faint text-lx-primary dark:text-lx-primary-soft"
        :placeholder="t('projectPagePreview.showWithAgentPromptPlaceholder')"
        @keydown="handleKeydown"
      ></textarea>
      <div class="text-[11px] text-lx-muted dark:text-lx-faint text-right">
        {{ t('projectPagePreview.showWithAgentShortcutHint') }}
      </div>
    </div>

    <div class="flex items-center justify-between gap-2 pt-1 border-t border-lx-border-faint dark:border-lx-border-strong">
      <button
        type="button"
        class="px-3 py-1.5 text-xs font-medium rounded-lg text-lx-tertiary dark:text-lx-muted hover:text-lx-primary dark:hover:text-lx-primary-soft hover:bg-lx-surface-sunken dark:hover:bg-lx-surface-elevated border border-transparent transition-colors"
        @click="handleInsert"
      >
        {{ t('projectPagePreview.showWithAgentInsert') }}
      </button>
      <div class="flex items-center gap-2">
        <button
          type="button"
          class="px-3 py-1.5 text-xs font-medium rounded-lg text-lx-tertiary dark:text-lx-muted cursor-pointer hover:bg-lx-surface-sunken dark:hover:bg-lx-surface-elevated border border-lx-border dark:border-lx-border-strong transition-colors"
          @click="emit('close')"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          class="px-4 py-1.5 text-xs font-medium rounded-lg text-lx-on-accent bg-lx-accent cursor-pointer hover:bg-lx-accent-hover shadow-sm transition-colors"
          @click="handleSend"
        >
          {{ t('projectPagePreview.showWithAgentSend') }}
        </button>
      </div>
    </div>
  </LxModal>
</template>
