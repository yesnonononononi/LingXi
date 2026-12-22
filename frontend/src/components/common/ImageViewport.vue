<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, ref, watch, type CSSProperties} from 'vue';

/**
 * 通用图片视口组件 —— 全站唯一真实尺寸缩放与右键拖动实现。
 *
 * <p>为什么抽成底层视口而不是合并弹窗外壳：灯箱（`ImageLightbox`）、右侧文件预览
 * （`FilePreviewPanel`）与图片批注工作台（`ImageReviewWorkbenchModal`）的外层容器
 * 职责各不相同，但中间的图片缩放与平移核心完全一致：</p>
 * <ul>
 *   <li><b>真实布局尺寸缩放</b>：直接调整 `width / height`，绝不用 CSS `transform: scale()`，
 *       保证放大后高清渲染、滚动条范围精确，且叠加层（如批注框、气泡）不被等比放大失真。</li>
 *   <li><b>指针锚定缩放</b>：`Ctrl/⌘ + 滚轮` 以鼠标落点为锚点回填滚动量，按钮缩放以视口中心为锚点。</li>
 *   <li><b>右键拖动平移</b>：带 4px 移动阈值——原地右键松开时放行 `contextmenu`（保留复制/保存菜单），
 *       拖动超过阈值才吃掉紧随其后的 `contextmenu`。</li>
 * </ul>
 */

export type ImageViewportZoomMode = 'natural' | 'fit-relative';

const props = withDefaults(defineProps<{
  /** 图片地址。 */
  src: string;
  /** 图片替代文本。 */
  alt?: string;
  /**
   * 缩放基准模式：
   * - `natural`：`isFit=true` 时自适应视口，缩放后按 `naturalWidth * zoom` 像素宽渲染；
   * - `fit-relative`：`zoom=1`（100%）为适配视口的基准尺寸，按 `baseSize * zoom` 渲染。
   */
  zoomMode?: ImageViewportZoomMode;
  /** 最小缩放比例（如 0.1 = 10%，0.5 = 50%）。 */
  minZoom?: number;
  /** 最大缩放比例（如 8 = 800%，2 = 200%）。 */
  maxZoom?: number;
  /** 按钮缩放离散档位（可选，设置后 `zoomIn/zoomOut` 沿档位步进）。 */
  zoomSteps?: readonly number[];
  /** `Ctrl/⌘ + 滚轮` 的线性步长（设置后按加减步进，否则按 `wheelFactor` 乘法步进）。 */
  wheelStep?: number;
  /** `Ctrl/⌘ + 滚轮` 的乘法系数（默认 1.15）。 */
  wheelFactor?: number;
  /** 按钮缩放的乘法系数（未传 `zoomSteps` 时生效，默认 1.25）。 */
  stepFactor?: number;
  /** 是否开启双击在「适应窗口 / 100%」间切换。 */
  dblclickToggle?: boolean;
  /** `fit-relative` 模式下计算基准适配尺寸时预留的内边距总和（px）。 */
  fitPadding?: number;
  /** 是否始终屏蔽右键菜单（如批注工作台不需要浏览器/全局右键菜单）。 */
  blockContextMenu?: boolean;
  /** `<img>` 的 crossorigin 属性（如离线 Canvas 裁剪需要 `'anonymous'`）。 */
  crossorigin?: '' | 'anonymous' | 'use-credentials';
  /** 透传给内置 `<img>` 的类名。 */
  imageClass?: string;
  /** 透传给 stage 容器的类名。 */
  stageClass?: string;
  /** 透传给滚动视口容器的类名。 */
  viewportClass?: string;
  /** 透传给内置 `<img>` 的额外属性（例如右键菜单落点属性）。 */
  imgAttrs?: Record<string, string>;
}>(), {
  alt: '',
  zoomMode: 'natural',
  minZoom: 0.1,
  maxZoom: 8,
  wheelFactor: 1.15,
  stepFactor: 1.25,
  dblclickToggle: false,
  fitPadding: 48,
  blockContextMenu: false,
  crossorigin: undefined,
  imageClass: '',
  stageClass: '',
  viewportClass: '',
  imgAttrs: undefined,
});

const emit = defineEmits<{
  (e: 'load', payload: {naturalWidth: number; naturalHeight: number}): void;
  (e: 'error'): void;
  (e: 'zoom-change', payload: {zoom: number; isFit: boolean}): void;
  (e: 'stage-mousedown', event: MouseEvent): void;
  (e: 'viewport-change'): void;
}>();

const PAN_THRESHOLD = 4;

const viewportEl = ref<HTMLDivElement | null>(null);
const stageEl = ref<HTMLDivElement | null>(null);
const imgEl = ref<HTMLImageElement | null>(null);

const naturalWidth = ref(0);
const naturalHeight = ref(0);
const hasError = ref(false);
const isFit = ref(props.zoomMode === 'natural');
const zoom = ref(1);
const baseSize = ref<{width: number; height: number} | null>(null);
const isPanning = ref(false);

let suppressNextContextMenu = false;
let suppressTimer: ReturnType<typeof setTimeout> | null = null;
let cleanupPanListeners: (() => void) | null = null;

const clamp = (v: number, min: number, max: number): number => Math.min(max, Math.max(min, v));

const zoomPercent = computed(() => Math.round(zoom.value * 100));

const clearSuppressTimer = () => {
  if (suppressTimer !== null) {
    clearTimeout(suppressTimer);
    suppressTimer = null;
  }
};

const resolveImageElement = (): HTMLImageElement | null => {
  if (imgEl.value) return imgEl.value;
  return stageEl.value?.querySelector('img') ?? null;
};

/** 计算 `fit-relative` 模式下 100% 对应的基准适配尺寸。 */
const recomputeBaseSize = () => {
  if (props.zoomMode !== 'fit-relative') return;
  const img = resolveImageElement();
  const vp = viewportEl.value;
  const nw = naturalWidth.value || img?.naturalWidth || 0;
  const nh = naturalHeight.value || img?.naturalHeight || 0;
  if (!nw || !nh || !vp) return;
  const availW = Math.max(160, vp.clientWidth - props.fitPadding);
  const availH = Math.max(160, vp.clientHeight - props.fitPadding);
  const fitScale = Math.min(availW / nw, availH / nh, 1);
  baseSize.value = {
    width: Math.max(1, Math.round(nw * fitScale)),
    height: Math.max(1, Math.round(nh * fitScale)),
  };
};

const stageStyle = computed<CSSProperties>(() => {
  if (props.zoomMode === 'fit-relative') {
    if (!baseSize.value) return {};
    return {
      width: `${Math.max(1, Math.round(baseSize.value.width * zoom.value))}px`,
      height: `${Math.max(1, Math.round(baseSize.value.height * zoom.value))}px`,
    };
  }
  return {};
});

const imageStyle = computed<CSSProperties>(() => {
  if (props.zoomMode === 'fit-relative') {
    if (!baseSize.value) return {};
    return {
      width: '100%',
      height: '100%',
      maxWidth: 'none',
      maxHeight: 'none',
    };
  }
  if (isFit.value) return {};
  return {
    width: `${Math.max(1, Math.round((naturalWidth.value || 1) * zoom.value))}px`,
    height: 'auto',
    maxWidth: 'none',
    maxHeight: 'none',
  };
});

const resetZoom = () => {
  isFit.value = props.zoomMode === 'natural';
  zoom.value = 1;
  emit('zoom-change', {zoom: zoom.value, isFit: isFit.value});
  void nextTick(() => {
    const vp = viewportEl.value;
    if (vp) {
      vp.scrollLeft = 0;
      vp.scrollTop = 0;
    }
    emit('viewport-change');
  });
};

const applyZoom = (nextZoom: number, anchor?: {clientX: number; clientY: number}) => {
  const clamped = clamp(nextZoom, props.minZoom, props.maxZoom);
  const wasFit = isFit.value;
  if (!wasFit && Math.abs(clamped - zoom.value) < 1e-6) return;

  const vp = viewportEl.value;
  if (!vp) {
    zoom.value = clamped;
    isFit.value = false;
    emit('zoom-change', {zoom: zoom.value, isFit: isFit.value});
    return;
  }

  const rect = vp.getBoundingClientRect();
  const offsetX = anchor ? anchor.clientX - rect.left : rect.width / 2;
  const offsetY = anchor ? anchor.clientY - rect.top : rect.height / 2;
  const ratioX = wasFit ? 0.5 : (vp.scrollLeft + offsetX) / Math.max(1, vp.scrollWidth);
  const ratioY = wasFit ? 0.5 : (vp.scrollTop + offsetY) / Math.max(1, vp.scrollHeight);

  zoom.value = clamped;
  isFit.value = false;
  emit('zoom-change', {zoom: zoom.value, isFit: isFit.value});

  void nextTick(() => {
    vp.scrollLeft = Math.max(0, ratioX * vp.scrollWidth - offsetX);
    vp.scrollTop = Math.max(0, ratioY * vp.scrollHeight - offsetY);
    emit('viewport-change');
  });
};

const zoomBy = (factor: number, anchor?: {clientX: number; clientY: number}) => {
  applyZoom(zoom.value * factor, anchor);
};

const zoomIn = (anchor?: {clientX: number; clientY: number}) => {
  if (props.zoomSteps && props.zoomSteps.length > 0) {
    const next = props.zoomSteps.find(step => step > zoom.value + 1e-6);
    if (next !== undefined) applyZoom(next, anchor);
    return;
  }
  zoomBy(props.stepFactor, anchor);
};

const zoomOut = (anchor?: {clientX: number; clientY: number}) => {
  if (props.zoomSteps && props.zoomSteps.length > 0) {
    const prev = [...props.zoomSteps].reverse().find(step => step < zoom.value - 1e-6);
    if (prev !== undefined) applyZoom(prev, anchor);
    return;
  }
  zoomBy(1 / props.stepFactor, anchor);
};

const onWheel = (event: WheelEvent) => {
  if (!event.ctrlKey && !event.metaKey) return;
  event.preventDefault();
  if (event.deltaY === 0) return;
  const anchor = {clientX: event.clientX, clientY: event.clientY};
  if (props.wheelStep !== undefined) {
    const delta = event.deltaY < 0 ? props.wheelStep : -props.wheelStep;
    applyZoom(zoom.value + delta, anchor);
  } else {
    zoomBy(event.deltaY < 0 ? props.wheelFactor : 1 / props.wheelFactor, anchor);
  }
};

const onDblClick = () => {
  if (!props.dblclickToggle) return;
  if (props.zoomMode === 'natural') {
    if (isFit.value) applyZoom(1);
    else resetZoom();
  } else {
    resetZoom();
  }
};

/** 右键按住拖动平移视口：超过阈值才视为拖动并抑制紧随其后的 contextmenu。 */
const onViewportMouseDown = (event: MouseEvent) => {
  if (event.button !== 2) return;
  const vp = viewportEl.value;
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
    if (!moved && Math.abs(dx) < PAN_THRESHOLD && Math.abs(dy) < PAN_THRESHOLD) {
      return;
    }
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
  if (props.blockContextMenu || suppressNextContextMenu) {
    event.preventDefault();
    event.stopPropagation();
    suppressNextContextMenu = false;
    clearSuppressTimer();
  }
};

const handleImageLoad = (event: Event) => {
  const target = event.target as HTMLImageElement | null;
  if (target) {
    imgEl.value = target;
    naturalWidth.value = target.naturalWidth || 0;
    naturalHeight.value = target.naturalHeight || 0;
  }
  hasError.value = false;
  recomputeBaseSize();
  emit('load', {naturalWidth: naturalWidth.value, naturalHeight: naturalHeight.value});
};

const handleImageError = () => {
  hasError.value = true;
  emit('error');
};

watch(() => props.src, () => {
  hasError.value = false;
  naturalWidth.value = 0;
  naturalHeight.value = 0;
  baseSize.value = null;
  isPanning.value = false;
  resetZoom();
});

onBeforeUnmount(() => {
  cleanupPanListeners?.();
  cleanupPanListeners = null;
  clearSuppressTimer();
});

defineExpose({
  zoom,
  zoomPercent,
  isFit,
  isPanning,
  naturalWidth,
  naturalHeight,
  baseSize,
  hasError,
  viewportEl,
  stageEl,
  imgEl,
  zoomIn,
  zoomOut,
  zoomBy,
  applyZoom,
  resetZoom,
  recomputeBaseSize,
});
</script>

<template>
  <div class="lx-image-viewport-root" @wheel="onWheel">
    <div
      ref="viewportEl"
      class="lx-image-viewport"
      :class="[
        viewportClass,
        {
          'is-zoomed': !isFit,
          'is-panning': isPanning,
        },
      ]"
      @mousedown="onViewportMouseDown"
      @contextmenu="onContextMenu"
      @dblclick="onDblClick"
    >
      <slot v-if="hasError && $slots.error" name="error" />
      <div
        v-else
        ref="stageEl"
        class="lx-image-viewport__stage"
        :class="[
          stageClass,
          {
            'is-fit': isFit,
            'is-panning': isPanning,
          },
        ]"
        :style="stageStyle"
        @mousedown="emit('stage-mousedown', $event)"
      >
        <slot
          name="image"
          :src="src"
          :alt="alt"
          :image-style="imageStyle"
          :is-fit="isFit"
          :on-load="handleImageLoad"
          :on-error="handleImageError"
        >
          <img
            ref="imgEl"
            class="lx-image-viewport__img"
            :class="imageClass"
            :src="src"
            :alt="alt"
            :crossorigin="crossorigin"
            :style="imageStyle"
            decoding="async"
            draggable="false"
            v-bind="imgAttrs"
            @load="handleImageLoad"
            @error="handleImageError"
          />
        </slot>
        <slot
          name="overlay"
          :zoom="zoom"
          :zoom-percent="zoomPercent"
          :is-fit="isFit"
          :is-panning="isPanning"
          :base-size="baseSize"
        />
      </div>
    </div>
    <slot
      name="toolbar"
      :zoom="zoom"
      :zoom-percent="zoomPercent"
      :is-fit="isFit"
      :zoom-in="zoomIn"
      :zoom-out="zoomOut"
      :reset-zoom="resetZoom"
    />
  </div>
</template>

<style scoped>
.lx-image-viewport-root {
  position: relative;
  display: flex;
  flex: 1 1 auto;
  min-width: 0;
  min-height: 0;
  width: 100%;
  height: 100%;
}

/*
 * 容器始终使用 flex-start，居中交给 stage 的 margin: auto：
 * 内容小于视口时自动居中，大于视口时 auto 归零，从左上起排且能滚到四角。
 */
.lx-image-viewport {
  flex: 1 1 auto;
  min-width: 0;
  min-height: 0;
  display: flex;
  align-items: flex-start;
  justify-content: flex-start;
  overflow: auto;
  box-sizing: border-box;
  user-select: none;
}

.lx-image-viewport.is-panning,
.lx-image-viewport.is-panning * {
  cursor: grabbing !important;
}

.lx-image-viewport__stage {
  position: relative;
  flex: none;
  margin: auto;
  line-height: 0;
}

.lx-image-viewport__stage.is-fit {
  display: flex;
  align-items: center;
  justify-content: center;
  max-width: 100%;
  max-height: 100%;
}

.lx-image-viewport__img {
  display: block;
  flex: none;
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
}
</style>
