<script setup lang="ts">
import {computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import type {HtmlPreviewErrorCode} from '../../utils/htmlPreviewBlock';
import {LOCAL_FILE_ACTION_LABEL_KEY, runLocalFileAction} from '../../utils/localFileActions';
import type {LocalFileActionId} from '../../utils/localFileActions';
import {createLocalId} from '../../utils/ids';
import {t} from '../../i18n';
import {toast} from '../../composables/useToast';
import ActionMenu from '../common/ActionMenu.vue';
import type {ActionMenuItem} from '../common/actionMenu';
import LxModal from '../common/LxModal.vue';

const props = defineProps<{
  source: string;
  complete: boolean;
  path: string;
  title: string;
  height: number;
  errorCode?: HtmlPreviewErrorCode;
  isDark: boolean;
  streaming: boolean;
}>();

const openFilePreview = inject(FILE_PREVIEW_KEY, null);

const rootEl = ref<HTMLElement | null>(null);
const iframeEl = ref<HTMLIFrameElement | null>(null);
const modalIframeEl = ref<HTMLIFrameElement | null>(null);
const hasEnteredViewport = ref(typeof IntersectionObserver === 'undefined');
const loading = ref(false);
const htmlContent = ref('');
const mountedSrcdoc = ref<string | undefined>(undefined);
const modalSrcdoc = ref<string | undefined>(undefined);
const errorMessage = ref('');
const zoomOpen = ref(false);
const reloadTick = ref(0);
const renderSeq = ref(0);

let observer: IntersectionObserver | null = null;

const displayTitle = computed(() => props.title || t('markdown.htmlPreview'));

const specErrorText = computed(() => {
  switch (props.errorCode) {
    case 'missing_path':
      return t('markdown.htmlPreviewMissingPath');
    case 'invalid_path':
      return t('markdown.htmlPreviewInvalidPath');
    case 'unsupported_ext':
      return t('markdown.htmlPreviewUnsupportedExt');
    default:
      return '';
  }
});

const isWaitingForStream = computed(() => props.streaming || !props.complete);
const canOpenSource = computed(() => !isWaitingForStream.value && Boolean(openFilePreview && props.path));
const canShowMenu = computed(() => !isWaitingForStream.value && Boolean(props.path));
const canRefresh = computed(() => !isWaitingForStream.value && !props.errorCode && Boolean(props.path));

/**
 * 宿主侧兜底：等 iframe 完成首次布局并拥有非零宽高后再赋 srcdoc，
 * 避免页面内联脚本在 0×0 视口下同步执行 resize/canvas 初始化导致画布空白。
 */
function scheduleSrcdocWhenLaidOut(
  getEl: () => HTMLIFrameElement | null,
  html: string,
  apply: (value: string) => void,
): () => void {
  let cancelled = false;
  let rafId = 0;
  let ro: ResizeObserver | null = null;

  const stop = () => {
    cancelled = true;
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
    ro?.disconnect();
    ro = null;
  };

  const commitIfReady = (): boolean => {
    if (cancelled) return true;
    const el = getEl();
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width > 0 && rect.height > 0) {
      apply(html);
      stop();
      return true;
    }
    return false;
  };

  void nextTick(() => {
    if (cancelled) return;
    rafId = requestAnimationFrame(() => {
      rafId = 0;
      if (commitIfReady()) return;
      const el = getEl();
      if (!el) return;
      if (typeof ResizeObserver !== 'undefined') {
        ro = new ResizeObserver(() => {
          commitIfReady();
        });
        ro.observe(el);
      } else {
        apply(html);
        stop();
      }
    });
  });

  return stop;
}

onMounted(() => {
  if (hasEnteredViewport.value || !rootEl.value) return;
  observer = new IntersectionObserver(
    entries => {
      if (entries.some(entry => entry.isIntersecting)) {
        hasEnteredViewport.value = true;
        observer?.disconnect();
        observer = null;
      }
    },
    { rootMargin: '200px 0px' },
  );
  observer.observe(rootEl.value);
});

onBeforeUnmount(() => {
  observer?.disconnect();
  observer = null;
});

watch(
  [
    () => props.streaming,
    () => props.complete,
    () => props.path,
    () => props.errorCode,
    hasEnteredViewport,
    reloadTick,
  ],
  async ([streaming, complete, path, errorCode, visible], _prev, onCleanup) => {
    let current = true;
    onCleanup(() => { current = false; });

    if (streaming || !complete || errorCode || !path) {
      loading.value = false;
      htmlContent.value = '';
      mountedSrcdoc.value = undefined;
      modalSrcdoc.value = undefined;
      errorMessage.value = '';
      zoomOpen.value = false;
      return;
    }

    if (!visible) return;

    const previewFile = window.desktopAPI?.previewFile;
    if (!previewFile) {
      loading.value = false;
      htmlContent.value = '';
      mountedSrcdoc.value = undefined;
      errorMessage.value = t('markdown.htmlPreviewUnavailable');
      return;
    }

    loading.value = true;
    errorMessage.value = '';
    try {
      const result = await previewFile({
        path,
        watchKey: createLocalId('html-preview'),
        watch: false,
      });
      if (!current) return;
      if (!result.ok) {
        htmlContent.value = '';
        mountedSrcdoc.value = undefined;
        errorMessage.value = t('markdown.htmlPreviewLoadFailed', { error: result.error });
        return;
      }
      if (result.data.kind !== 'text') {
        htmlContent.value = '';
        mountedSrcdoc.value = undefined;
        errorMessage.value = t('markdown.htmlPreviewUnsupportedExt');
        return;
      }
      if (result.data.truncated) {
        htmlContent.value = '';
        mountedSrcdoc.value = undefined;
        errorMessage.value = t('markdown.htmlPreviewTruncated');
        return;
      }
      htmlContent.value = result.data.content;
      mountedSrcdoc.value = undefined;
      renderSeq.value++;
    } catch (err) {
      if (!current) return;
      htmlContent.value = '';
      mountedSrcdoc.value = undefined;
      const message = err instanceof Error ? err.message : String(err);
      errorMessage.value = t('markdown.htmlPreviewLoadFailed', { error: message });
    } finally {
      if (current) loading.value = false;
    }
  },
  { immediate: true },
);

watch(
  [htmlContent, iframeEl, renderSeq],
  ([html], _prev, onCleanup) => {
    if (!html) {
      mountedSrcdoc.value = undefined;
      return;
    }
    const cancel = scheduleSrcdocWhenLaidOut(
      () => iframeEl.value,
      html,
      value => { mountedSrcdoc.value = value; },
    );
    onCleanup(cancel);
  },
  { immediate: true },
);

watch(
  [zoomOpen, htmlContent, modalIframeEl],
  ([open, html], _prev, onCleanup) => {
    if (!open || !html) {
      modalSrcdoc.value = undefined;
      return;
    }
    const cancel = scheduleSrcdocWhenLaidOut(
      () => modalIframeEl.value,
      html,
      value => { modalSrcdoc.value = value; },
    );
    onCleanup(cancel);
  },
  { immediate: true },
);

const refreshPreview = () => {
  if (!canRefresh.value || loading.value) return;
  reloadTick.value++;
};

const openSourceInPanel = () => {
  if (!openFilePreview || !props.path) return;
  openFilePreview({ path: props.path });
};

/**
 * 头部菜单里的本地文件动作：执行体与右键菜单同源（{@link runLocalFileAction}），这里只补 toast 反馈。
 *
 * @param id 动作 id
 * @param successKey 成功文案键；省略表示该动作不做成功提示
 */
const runLocalFileMenuAction = async (id: LocalFileActionId, successKey?: string): Promise<void> => {
  const done = await runLocalFileAction(id, props.path);
  if (!successKey) return;
  toast(done ? t(successKey) : t('markdown.htmlPreviewCopyFailed'), done ? 'success' : 'danger');
};

const headerMenuItems = computed<ActionMenuItem[]>(() => {
  const copyItem = (id: LocalFileActionId, successKey: string): ActionMenuItem => ({
    key: id,
    label: t(LOCAL_FILE_ACTION_LABEL_KEY[id]),
    onSelect: () => runLocalFileMenuAction(id, successKey),
  });
  const items: ActionMenuItem[] = [];
  if (canOpenSource.value) {
    items.push({
      key: 'viewSource',
      label: t('markdown.htmlPreviewOpenFile'),
      onSelect: openSourceInPanel,
    });
  }
  items.push(
    {
      key: 'copy',
      label: t('markdown.copy'),
      children: [
        copyItem('copyLocalFilePath', 'markdown.htmlPreviewPathCopied'),
        copyItem('copyLocalFileName', 'markdown.htmlPreviewFileNameCopied'),
      ],
    },
    {
      key: 'revealLocalFile',
      label: t(LOCAL_FILE_ACTION_LABEL_KEY.revealLocalFile),
      onSelect: () => runLocalFileMenuAction('revealLocalFile'),
    },
  );
  return items;
});
</script>

<template>
  <section
    ref="rootEl"
    class="content-block html-preview-block overflow-hidden"
    data-slot="html-preview-block"
  >
    <div
      class="flex items-center justify-between gap-2 px-3 py-1.5 border-b border-lx-border bg-lx-surface-muted/40 text-xs"
      data-slot="html-preview-header"
    >
      <div class="flex items-center gap-1.5 min-w-0">
        <svg
          class="w-3.5 h-3.5 shrink-0 text-lx-tertiary"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
          aria-hidden="true"
        >
          <rect x="3" y="4" width="18" height="16" rx="2" />
          <path d="M3 9h18" />
        </svg>
        <span class="truncate font-medium text-lx-secondary" :title="props.path || displayTitle">
          {{ displayTitle }}
        </span>
      </div>

      <div class="flex items-center gap-1 shrink-0">
        <button
          v-if="canRefresh"
          type="button"
          class="inline-flex items-center justify-center h-6 w-6 rounded text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
          :title="t('markdown.htmlPreviewRefresh')"
          :aria-label="t('markdown.htmlPreviewRefresh')"
          :disabled="loading"
          @click.stop="refreshPreview"
        >
          <svg
            class="w-3.5 h-3.5"
            :class="{ 'animate-spin': loading }"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M21 12a9 9 0 1 1-2.64-6.36" />
            <path d="M21 3v6h-6" />
          </svg>
        </button>

        <span v-if="canShowMenu" class="inline-flex items-center" @click.stop>
          <ActionMenu
            :items="headerMenuItems"
            :label="t('markdown.htmlPreviewActions')"
            align="end"
            trigger-class="!h-6 !w-6 !rounded !text-lx-tertiary hover:!text-lx-primary hover:!bg-lx-surface-hover transition-colors"
          >
            <template #trigger>
              <svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                <circle cx="12" cy="5" r="1.75" />
                <circle cx="12" cy="12" r="1.75" />
                <circle cx="12" cy="19" r="1.75" />
              </svg>
            </template>
          </ActionMenu>
        </span>

        <button
          v-if="htmlContent && !isWaitingForStream"
          type="button"
          class="inline-flex items-center justify-center h-6 w-6 rounded text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
          :title="t('markdown.htmlPreviewZoom')"
          :aria-label="t('markdown.htmlPreviewZoom')"
          @click.stop="zoomOpen = true"
        >
          <svg
            class="w-3.5 h-3.5"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M15 3h6v6" />
            <path d="M9 21H3v-6" />
            <path d="M21 3l-7 7" />
            <path d="M3 21l7-7" />
          </svg>
        </button>
      </div>
    </div>

    <div
      v-if="isWaitingForStream"
      class="lx-skeleton block w-full !rounded-none"
      :style="{ height: `${props.height}px` }"
      role="status"
      aria-busy="true"
      data-slot="html-preview-shimmer"
    >
      <span class="sr-only">{{ t('markdown.htmlPreviewStreaming') }}</span>
    </div>

    <template v-else-if="specErrorText">
      <p class="m-0 px-3.5 pt-3 text-xs text-lx-tertiary" role="status">{{ specErrorText }}</p>
      <pre><code>{{ props.source }}</code></pre>
    </template>

    <div
      v-else-if="(loading && !htmlContent) || !hasEnteredViewport"
      class="lx-skeleton block w-full !rounded-none"
      :style="{ height: `${props.height}px` }"
      role="status"
      aria-busy="true"
      data-slot="html-preview-shimmer"
    >
      <span class="sr-only">{{ t('markdown.htmlPreviewLoading') }}</span>
    </div>

    <div v-else-if="errorMessage && !htmlContent" class="flex items-center justify-between gap-3 px-3.5 py-3 text-xs text-lx-tertiary" role="status">
      <span class="min-w-0 break-all">{{ errorMessage }}</span>
      <button
        type="button"
        class="shrink-0 px-2.5 py-1 rounded border border-lx-border text-lx-secondary hover:bg-lx-surface-hover transition-colors cursor-pointer"
        @click.stop="refreshPreview"
      >
        {{ t('markdown.htmlPreviewRetry') }}
      </button>
    </div>

    <div v-else-if="htmlContent" class="relative w-full" :style="{ height: `${props.height}px` }">
      <div
        v-if="!mountedSrcdoc"
        class="lx-skeleton absolute inset-0 !rounded-none"
        aria-hidden="true"
      />
      <iframe
        ref="iframeEl"
        class="block w-full h-full border-0 bg-white"
        sandbox="allow-scripts"
        referrerpolicy="no-referrer"
        :title="displayTitle"
        :srcdoc="mountedSrcdoc"
        data-slot="html-preview-iframe"
      />
    </div>

    <LxModal
      :open="zoomOpen && Boolean(htmlContent)"
      :aria-label="displayTitle"
      transition-name="lx-modal"
      overlay-class="z-50 bg-lx-surface-hover backdrop-blur-sm"
      :panel-class="isDark
        ? 'w-[92vw] max-w-[92vw] h-[88vh] flex flex-col rounded-xl border border-lx-border-strong/70 bg-lx-surface text-lx-secondary p-2 shadow-2xl'
        : 'w-[92vw] max-w-[92vw] h-[88vh] flex flex-col rounded-xl border border-lx-border bg-lx-surface text-lx-primary-soft p-2 shadow-2xl'"
      @close="zoomOpen = false"
    >
      <div class="flex items-center gap-2 h-6 mb-1 shrink-0">
        <span class="min-w-0 flex-1 truncate text-xs text-lx-secondary">{{ displayTitle }}</span>
        <button
          v-if="canOpenSource"
          type="button"
          class="shrink-0 h-6 px-2 rounded text-xs text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
          @click.stop="openSourceInPanel(); zoomOpen = false"
        >
          {{ t('markdown.htmlPreviewOpenFile') }}
        </button>
        <button
          type="button"
          class="flex h-6 w-6 items-center justify-center rounded text-base leading-none text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover cursor-pointer transition-colors"
          :aria-label="t('common.close')"
          :title="t('common.close')"
          @click.stop="zoomOpen = false"
        >×</button>
      </div>
      <div class="relative flex-1 min-h-0 overflow-hidden rounded-lg border border-lx-border">
        <div
          v-if="!modalSrcdoc"
          class="lx-skeleton absolute inset-0 !rounded-none"
          aria-hidden="true"
        />
        <iframe
          ref="modalIframeEl"
          class="block w-full h-full border-0 bg-white"
          sandbox="allow-scripts"
          referrerpolicy="no-referrer"
          :title="displayTitle"
          :srcdoc="modalSrcdoc"
        />
      </div>
    </LxModal>
  </section>
</template>
