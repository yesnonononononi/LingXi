<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import {getCachedMermaidSvg, renderMermaid} from '../../utils/mermaid';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {t} from '../../i18n';
import LxModal from '../common/LxModal.vue';

const props = defineProps<{ source: string; complete: boolean; isDark: boolean }>();
const svg = ref('');
const failed = ref(false);
const zoomOpen = ref(false);
const { copy, isCopied } = useCopyFeedback();

const MIN_ZOOM = 0.1;
const MAX_ZOOM = 8;
const STEP_FACTOR = 1.25;
const WHEEL_FACTOR = 1.15;
const PAN_THRESHOLD = 4;

const lightboxBodyRef = ref<HTMLDivElement | null>(null);
const isFit = ref(true);
const zoom = ref(1);
const naturalWidth = ref(0);
const isPanning = ref(false);

let suppressNextContextMenu = false;
let suppressTimer: ReturnType<typeof setTimeout> | null = null;
let cleanupPanListeners: (() => void) | null = null;

const clamp = (value: number, min: number, max: number): number => Math.min(max, Math.max(min, value));

const zoomLabel = computed(() => (isFit.value ? t('filePreview.zoomFit') : `${Math.round(zoom.value * 100)}%`));

const clearSuppressTimer = () => {
  if (suppressTimer !== null) {
    clearTimeout(suppressTimer);
    suppressTimer = null;
  }
};

const getSvgEl = (): SVGSVGElement | null => lightboxBodyRef.value?.querySelector('svg') ?? null;

const measureNaturalWidth = (): number => {
  const svgEl = getSvgEl();
  if (!svgEl) return 0;
  const vb = svgEl.viewBox?.baseVal;
  if (vb && vb.width > 0) return vb.width;
  const rect = svgEl.getBoundingClientRect();
  return rect.width > 0 ? rect.width : 0;
};

const syncSvgSize = () => {
  const svgEl = getSvgEl();
  if (!svgEl) return;
  if (isFit.value) {
    svgEl.style.width = '';
    svgEl.style.maxWidth = '';
    svgEl.style.height = '';
    svgEl.style.maxHeight = '';
    return;
  }
  const baseWidth = naturalWidth.value || measureNaturalWidth() || 1;
  svgEl.style.width = `${Math.max(1, Math.round(baseWidth * zoom.value))}px`;
  svgEl.style.maxWidth = 'none';
  svgEl.style.height = 'auto';
  svgEl.style.maxHeight = 'none';
};

const resetZoom = () => {
  isFit.value = true;
  zoom.value = 1;
  void nextTick(() => {
    naturalWidth.value = measureNaturalWidth();
    syncSvgSize();
    const vp = lightboxBodyRef.value;
    if (vp) {
      vp.scrollLeft = 0;
      vp.scrollTop = 0;
    }
  });
};

const applyZoom = (nextZoom: number, anchor?: { clientX: number; clientY: number }) => {
  if (!naturalWidth.value) {
    naturalWidth.value = measureNaturalWidth();
  }
  const clamped = clamp(nextZoom, MIN_ZOOM, MAX_ZOOM);
  const wasFit = isFit.value;
  if (!wasFit && Math.abs(clamped - zoom.value) < 1e-6) return;

  const vp = lightboxBodyRef.value;
  if (!vp) {
    zoom.value = clamped;
    isFit.value = false;
    return;
  }

  const rect = vp.getBoundingClientRect();
  const offsetX = anchor ? anchor.clientX - rect.left : rect.width / 2;
  const offsetY = anchor ? anchor.clientY - rect.top : rect.height / 2;
  const ratioX = wasFit ? 0.5 : (vp.scrollLeft + offsetX) / Math.max(1, vp.scrollWidth);
  const ratioY = wasFit ? 0.5 : (vp.scrollTop + offsetY) / Math.max(1, vp.scrollHeight);

  zoom.value = clamped;
  isFit.value = false;
  syncSvgSize();

  void nextTick(() => {
    vp.scrollLeft = Math.max(0, ratioX * vp.scrollWidth - offsetX);
    vp.scrollTop = Math.max(0, ratioY * vp.scrollHeight - offsetY);
  });
};

const zoomIn = () => applyZoom(zoom.value * STEP_FACTOR);
const zoomOut = () => applyZoom(zoom.value / STEP_FACTOR);

const onWheel = (event: WheelEvent) => {
  if (!event.ctrlKey && !event.metaKey) return;
  event.preventDefault();
  if (event.deltaY === 0) return;
  const factor = event.deltaY < 0 ? WHEEL_FACTOR : 1 / WHEEL_FACTOR;
  applyZoom(zoom.value * factor, { clientX: event.clientX, clientY: event.clientY });
};

const onDblClick = () => {
  if (isFit.value) applyZoom(1);
  else resetZoom();
};

const onViewportMouseDown = (event: MouseEvent) => {
  if (event.button !== 2) return;
  const vp = lightboxBodyRef.value;
  if (!vp) return;

  cleanupPanListeners?.();

  const startX = event.clientX;
  const startY = event.clientY;
  const startScrollLeft = vp.scrollLeft;
  const startScrollTop = vp.scrollTop;
  let moved = false;

  const onMove = (ev: MouseEvent) => {
    const dx = ev.clientX - startX;
    const dy = ev.clientY - startY;
    if (!moved && Math.abs(dx) < PAN_THRESHOLD && Math.abs(dy) < PAN_THRESHOLD) return;
    if (!moved) {
      moved = true;
      isPanning.value = true;
    }
    vp.scrollLeft = startScrollLeft - dx;
    vp.scrollTop = startScrollTop - dy;
  };

  const onUp = () => {
    cleanupPanListeners?.();
    cleanupPanListeners = null;
    if (moved) {
      isPanning.value = false;
      suppressNextContextMenu = true;
      clearSuppressTimer();
      suppressTimer = setTimeout(() => {
        suppressNextContextMenu = false;
        suppressTimer = null;
      }, 150);
    }
  };

  window.addEventListener('mousemove', onMove);
  window.addEventListener('mouseup', onUp);
  window.addEventListener('blur', onUp);
  cleanupPanListeners = () => {
    window.removeEventListener('mousemove', onMove);
    window.removeEventListener('mouseup', onUp);
    window.removeEventListener('blur', onUp);
  };
};

const onContextMenu = (event: MouseEvent) => {
  if (suppressNextContextMenu) {
    event.preventDefault();
    event.stopPropagation();
    suppressNextContextMenu = false;
    clearSuppressTimer();
  }
};

watch(zoomOpen, (open) => {
  if (open) {
    naturalWidth.value = 0;
    resetZoom();
  } else {
    cleanupPanListeners?.();
    cleanupPanListeners = null;
    isPanning.value = false;
  }
});

onBeforeUnmount(() => {
  cleanupPanListeners?.();
  cleanupPanListeners = null;
  clearSuppressTimer();
});

watch(() => [props.source, props.complete, props.isDark] as const, async ([source, complete, dark], _previous, onCleanup) => {
  let current = true;
  onCleanup(() => { current = false; });
  failed.value = false;
  zoomOpen.value = false;
  if (!complete) {
    svg.value = '';
    return;
  }
  const cached = getCachedMermaidSvg(source, dark);
  if (cached) {
    svg.value = cached;
    return;
  }
  svg.value = '';
  try {
    const result = await renderMermaid(source, dark);
    // 内容变化、主题切换和卸载后，旧请求都不再拥有写入权。
    if (current) svg.value = result;
  } catch {
    if (current) failed.value = true;
  }
}, { immediate: true });
</script>

<template>
  <section class="content-block mermaid-block" :class="{ 'mermaid-block--dark': isDark }">
    <div class="block-toolbar block-toolbar--diagram">
      <button
        v-if="svg"
        type="button"
        class="diagram-zoom-btn"
        :title="t('markdown.zoomDiagram')"
        :aria-label="t('markdown.zoomDiagram')"
        @click.stop="zoomOpen = true"
      >
        <svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <circle cx="11" cy="11" r="8" />
          <path d="m21 21-4.35-4.35M11 8v6M8 11h6" />
        </svg>
      </button>
      <button type="button" class="copy-code-btn" :title="t('markdown.copyCode')" @click.stop="copy(source)">
        {{ isCopied ? t('common.copied') : t('markdown.copy') }}
      </button>
    </div>
    <div v-if="svg" class="mermaid-diagram" role="img" :aria-label="t('markdown.diagram')" v-html="svg"></div>
    <template v-else>
      <p v-if="failed" class="mermaid-status" role="status">{{ t('markdown.diagramFailed') }}</p>
      <div v-else-if="complete" class="mermaid-status space-y-2.5 pb-3" role="status" aria-busy="true">
        <span class="sr-only">{{ t('markdown.diagramLoading') }}</span>
        <div class="flex items-center gap-3" aria-hidden="true">
          <div class="lx-skeleton h-7 w-24" />
          <div class="lx-skeleton h-0.5 w-8" />
          <div class="lx-skeleton h-7 w-28" />
        </div>
        <div class="lx-skeleton h-7 w-32" aria-hidden="true" />
      </div>
      <pre><code>{{ source }}</code></pre>
    </template>

    <LxModal
      :open="zoomOpen && Boolean(svg)"
      :aria-label="t('markdown.diagram')"
      transition-name="lx-modal"
      overlay-class="z-50 bg-lx-surface-hover backdrop-blur-sm"
      :panel-class="isDark
        ? 'w-[90vw] max-w-[90vw] max-h-[90vh] flex flex-col rounded-xl border border-lx-border-strong/70 bg-lx-surface text-lx-secondary p-4 shadow-2xl'
        : 'w-[90vw] max-w-[90vw] max-h-[90vh] flex flex-col rounded-xl border border-lx-border bg-lx-surface text-lx-primary-soft p-4 shadow-2xl'"
      @close="zoomOpen = false"
    >
      <div class="flex items-center justify-between gap-4 mb-3 shrink-0">
        <span class="text-sm font-medium opacity-80">{{ t('markdown.diagram') }}</span>
        <div class="flex items-center gap-3">
          <div class="mermaid-lightbox-zoom" role="group" :aria-label="t('filePreview.imageZoom')">
            <button
              type="button"
              class="mermaid-lightbox-zoom-btn"
              :title="t('filePreview.zoomOut')"
              :aria-label="t('filePreview.zoomOut')"
              @click.stop="zoomOut"
            >−</button>
            <button
              type="button"
              class="mermaid-lightbox-zoom-label"
              :title="t('filePreview.zoomFitHint')"
              @click.stop="resetZoom"
            >{{ zoomLabel }}</button>
            <button
              type="button"
              class="mermaid-lightbox-zoom-btn"
              :title="t('filePreview.zoomIn')"
              :aria-label="t('filePreview.zoomIn')"
              @click.stop="zoomIn"
            >+</button>
          </div>
          <button
            type="button"
            class="mermaid-lightbox-close flex h-8 w-8 items-center justify-center rounded-md text-xl leading-none cursor-pointer transition-colors"
            :class="isDark ? 'hover:bg-lx-surface-hover text-lx-tertiary' : 'hover:bg-lx-surface-hover text-lx-tertiary'"
            :aria-label="t('common.close')"
            :title="t('common.close')"
            @click.stop="zoomOpen = false"
          >×</button>
        </div>
      </div>
      <div
        ref="lightboxBodyRef"
        class="mermaid-lightbox-body overflow-auto flex-1"
        :class="{ 'is-zoomed': !isFit, 'is-panning': isPanning }"
        @wheel="onWheel"
        @dblclick="onDblClick"
        @mousedown="onViewportMouseDown"
        @contextmenu="onContextMenu"
      >
        <div class="mermaid-lightbox-stage" :class="{ 'is-fit': isFit }" v-html="svg"></div>
      </div>
    </LxModal>
  </section>
</template>

<style scoped>
.mermaid-lightbox-zoom {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-sm);
  background: var(--lx-surface);
}

.mermaid-lightbox-zoom-btn,
.mermaid-lightbox-zoom-label {
  height: 1.625rem;
  border: 0;
  border-radius: calc(var(--lx-radius-sm) - 2px);
  background: transparent;
  color: inherit;
  font-size: 0.75rem;
  line-height: 1;
  cursor: pointer;
  transition: background-color 120ms ease, color 120ms ease;
}

.mermaid-lightbox-zoom-btn {
  width: 1.625rem;
  font-size: 0.95rem;
}

.mermaid-lightbox-zoom-label {
  min-width: 3.25rem;
  padding: 0 0.375rem;
  font-variant-numeric: tabular-nums;
}

.mermaid-lightbox-zoom-btn:hover,
.mermaid-lightbox-zoom-label:hover {
  background: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}

.mermaid-lightbox-zoom-btn:focus-visible,
.mermaid-lightbox-zoom-label:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: 2px;
}

.mermaid-lightbox-body {
  min-height: 0;
  max-height: 78vh;
  display: flex;
}

.mermaid-lightbox-body.is-panning {
  cursor: grabbing;
  user-select: none;
}

.mermaid-lightbox-stage {
  flex: none;
  margin: auto;
}

.mermaid-lightbox-stage.is-fit {
  width: 100%;
}

.mermaid-lightbox-stage.is-fit :deep(svg) {
  display: block;
  width: 100%;
  max-width: 100% !important;
  height: auto;
  max-height: 78vh;
  margin: 0 auto;
}

.mermaid-lightbox-stage:not(.is-fit) :deep(svg) {
  display: block;
  max-width: none !important;
  max-height: none;
}
</style>
