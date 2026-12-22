<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import type {ImageReviewDraftItem, NormalizedRect} from '../../types/chatInputSchema';
import LxInput from '../common/LxInput.vue';
import ImageViewport from '../common/ImageViewport.vue';

const props = defineProps<{
  open: boolean;
  imageSrc: string;
  imageName: string;
  initialItems: ImageReviewDraftItem[];
  maxComments: number;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'save', items: ImageReviewDraftItem[]): void;
}>();

const ZOOM_STEPS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2] as const;
const ZOOM_WHEEL_STEP = 0.1;
const DRAG_THRESHOLD = 8;
const POPOVER_WIDTH = 268;
const POPOVER_HEIGHT = 180;
const POPOVER_GAP = 10;
const POPOVER_EDGE_PAD = 8;

const sidebarCollapsed = ref(false);
const viewportTick = ref(0);
const items = ref<ImageReviewDraftItem[]>([]);
const selectedId = ref<string | null>(null);
const editingId = ref<string | null>(null);
const pendingItem = ref<ImageReviewDraftItem | null>(null);
const draftCommentText = ref('');

const imageViewportRef = ref<InstanceType<typeof ImageViewport> | null>(null);
const textareaRef = ref<InstanceType<typeof LxInput> | null>(null);

const zoom = computed<number>(() => imageViewportRef.value?.zoomPercent ?? 100);
const isPanning = computed<boolean>(() => imageViewportRef.value?.isPanning ?? false);
const baseSize = computed<{width: number; height: number} | null>(() => imageViewportRef.value?.baseSize ?? null);
const viewportRef = computed<HTMLElement | null>(() => imageViewportRef.value?.viewportEl ?? null);
const stageRef = computed<HTMLElement | null>(() => imageViewportRef.value?.stageEl ?? null);
const imgRef = computed<HTMLImageElement | null>(() => imageViewportRef.value?.imgEl ?? null);

/** 拖拽画框时的临时可视化归一化选区 */
const drawingRect = ref<NormalizedRect | null>(null);

const pad2 = (n: number): string => String(n).padStart(2, '0');
const clamp = (v: number, min: number, max: number): number => Math.min(max, Math.max(min, v));
const uid = (): string => `ir_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 7)}`;

const canAddMore = computed(() => items.value.length < props.maxComments);

const renderedItems = computed(() =>
  pendingItem.value ? [...items.value, pendingItem.value] : items.value,
);

const activePopoverItem = computed<ImageReviewDraftItem | null>(() => {
  if (pendingItem.value) return pendingItem.value;
  if (!editingId.value) return null;
  return items.value.find(item => item.id === editingId.value) ?? null;
});

const activePopoverIndex = computed(() => {
  if (pendingItem.value) return items.value.length + 1;
  if (!editingId.value) return 0;
  return items.value.findIndex(item => item.id === editingId.value) + 1;
});

watch(
  () => props.open,
  opened => {
    if (!opened) return;
    items.value = props.initialItems.map(item => ({
      ...item,
      rect: {...item.rect},
    }));
    selectedId.value = items.value[0]?.id ?? null;
    editingId.value = null;
    pendingItem.value = null;
    draftCommentText.value = '';
    sidebarCollapsed.value = false;
    void nextTick(() => {
      imageViewportRef.value?.resetZoom();
      imageViewportRef.value?.recomputeBaseSize();
    });
  },
  {immediate: true},
);

watch(activePopoverItem, target => {
  if (!target) return;
  draftCommentText.value = target.comment;
  void nextTick(() => {
    textareaRef.value?.focus();
  });
});

/** 使用离线 canvas 从原图按归一化坐标裁剪高清晰 PNG。 */
const renderCropFromImage = (rect: NormalizedRect): Promise<{dataUrl: string; blob?: Blob}> => {
  const img = imgRef.value;
  if (!img || !img.naturalWidth || !img.naturalHeight) {
    return Promise.resolve({dataUrl: ''});
  }
  const W = img.naturalWidth;
  const H = img.naturalHeight;
  const sx = clamp(Math.round(rect.x * W), 0, Math.max(0, W - 1));
  const sy = clamp(Math.round(rect.y * H), 0, Math.max(0, H - 1));
  const sw = clamp(Math.round(rect.w * W), 1, W - sx);
  const sh = clamp(Math.round(rect.h * H), 1, H - sy);

  const canvas = document.createElement('canvas');
  canvas.width = sw;
  canvas.height = sh;
  const ctx = canvas.getContext('2d');
  if (!ctx) return Promise.resolve({dataUrl: ''});
  try {
    ctx.drawImage(img, sx, sy, sw, sh, 0, 0, sw, sh);
    const dataUrl = canvas.toDataURL('image/png');
    return new Promise(resolve => {
      canvas.toBlob(blob => resolve({dataUrl, blob: blob ?? undefined}), 'image/png');
    });
  } catch {
    return Promise.resolve({dataUrl: ''});
  }
};

const zoomOut = () => imageViewportRef.value?.zoomOut();
const zoomIn = () => imageViewportRef.value?.zoomIn();

const clearAll = () => {
  items.value = [];
  selectedId.value = null;
  editingId.value = null;
  pendingItem.value = null;
};

const removeItem = (id: string) => {
  items.value = items.value.filter(item => item.id !== id);
  if (selectedId.value === id) selectedId.value = items.value[0]?.id ?? null;
  if (editingId.value === id) editingId.value = null;
};

const savePopoverComment = async () => {
  const text = draftCommentText.value.trim();
  if (!text) return;
  const target = activePopoverItem.value;
  if (!target) return;

  const {dataUrl, blob} = await renderCropFromImage(target.rect);
  if (pendingItem.value && pendingItem.value.id === target.id) {
    const created: ImageReviewDraftItem = {
      ...target,
      comment: text,
      cropDataUrl: dataUrl || target.cropDataUrl,
      cropBlob: blob ?? target.cropBlob,
    };
    items.value = [...items.value, created];
    selectedId.value = created.id;
    pendingItem.value = null;
  } else {
    items.value = items.value.map(item =>
      item.id === target.id
        ? {
            ...item,
            comment: text,
            cropDataUrl: dataUrl || item.cropDataUrl,
            cropBlob: blob ?? item.cropBlob,
          }
        : item,
    );
    editingId.value = null;
  }
};

const cancelPopover = () => {
  pendingItem.value = null;
  editingId.value = null;
};

const deleteFromPopover = () => {
  if (pendingItem.value) {
    pendingItem.value = null;
    return;
  }
  if (editingId.value) {
    removeItem(editingId.value);
  }
};

const onTextareaKeydown = (e: KeyboardEvent) => {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault();
    void savePopoverComment();
  } else if (e.key === 'Escape') {
    e.stopPropagation();
    cancelPopover();
  }
};

/** 在画布空白处拖拽框选新区域（仅自由框选，单击不生成原点方裁） */
const onCanvasMouseDown = (e: MouseEvent) => {
  if (e.button !== 0 || !canAddMore.value) return;
  const img = imgRef.value;
  if (!img) return;
  const bounds = img.getBoundingClientRect();
  if (!bounds.width || !bounds.height) return;

  const startClientX = e.clientX;
  const startClientY = e.clientY;
  const startX = clamp((e.clientX - bounds.left) / bounds.width, 0, 1);
  const startY = clamp((e.clientY - bounds.top) / bounds.height, 0, 1);
  let isDrag = false;

  const onMove = (ev: MouseEvent) => {
    const dist = Math.hypot(ev.clientX - startClientX, ev.clientY - startClientY);
    if (!isDrag && dist >= DRAG_THRESHOLD) isDrag = true;
    if (!isDrag) return;
    const curX = clamp((ev.clientX - bounds.left) / bounds.width, 0, 1);
    const curY = clamp((ev.clientY - bounds.top) / bounds.height, 0, 1);
    drawingRect.value = {
      x: Math.min(startX, curX),
      y: Math.min(startY, curY),
      w: Math.max(0.015, Math.abs(curX - startX)),
      h: Math.max(0.015, Math.abs(curY - startY)),
    };
  };

  const onUp = () => {
    window.removeEventListener('mousemove', onMove);
    window.removeEventListener('mouseup', onUp);
    const createdRect = drawingRect.value;
    drawingRect.value = null;
    if (!isDrag || !createdRect) return;
    const id = uid();
    pendingItem.value = {
      id,
      rect: createdRect,
      comment: '',
      cropDataUrl: '',
    };
    selectedId.value = id;
    editingId.value = null;
  };

  window.addEventListener('mousemove', onMove);
  window.addEventListener('mouseup', onUp);
};

/** 拖动已有选区移动 */
const startMoveBox = (e: MouseEvent, item: ImageReviewDraftItem) => {
  if (e.button !== 0) return;
  e.stopPropagation();
  const img = imgRef.value;
  if (!img) return;
  const bounds = img.getBoundingClientRect();
  if (!bounds.width || !bounds.height) return;

  const startClientX = e.clientX;
  const startClientY = e.clientY;
  const origin = {...item.rect};
  let moved = false;

  const onMove = (ev: MouseEvent) => {
    const dx = (ev.clientX - startClientX) / bounds.width;
    const dy = (ev.clientY - startClientY) / bounds.height;
    if (!moved && Math.hypot(ev.clientX - startClientX, ev.clientY - startClientY) >= 4) {
      moved = true;
    }
    if (!moved) return;
    item.rect = {
      x: clamp(origin.x + dx, 0, Math.max(0, 1 - origin.w)),
      y: clamp(origin.y + dy, 0, Math.max(0, 1 - origin.h)),
      w: origin.w,
      h: origin.h,
    };
  };

  const onUp = async () => {
    window.removeEventListener('mousemove', onMove);
    window.removeEventListener('mouseup', onUp);
    if (moved) {
      const {dataUrl, blob} = await renderCropFromImage(item.rect);
      if (dataUrl) {
        item.cropDataUrl = dataUrl;
        item.cropBlob = blob;
      }
    } else {
      selectedId.value = item.id;
      if (!pendingItem.value || pendingItem.value.id !== item.id) {
        editingId.value = item.id;
        pendingItem.value = null;
      }
    }
  };

  window.addEventListener('mousemove', onMove);
  window.addEventListener('mouseup', onUp);
};

/** 拖拽四角缩放已有选区 */
const startResizeBox = (
  e: MouseEvent,
  item: ImageReviewDraftItem,
  corner: 'nw' | 'ne' | 'sw' | 'se',
) => {
  if (e.button !== 0) return;
  e.stopPropagation();
  const img = imgRef.value;
  if (!img) return;
  const bounds = img.getBoundingClientRect();
  if (!bounds.width || !bounds.height) return;

  const startClientX = e.clientX;
  const startClientY = e.clientY;
  const origin = {...item.rect};
  const minSize = 0.02;

  const onMove = (ev: MouseEvent) => {
    const dx = (ev.clientX - startClientX) / bounds.width;
    const dy = (ev.clientY - startClientY) / bounds.height;
    let x1 = origin.x;
    let y1 = origin.y;
    let x2 = origin.x + origin.w;
    let y2 = origin.y + origin.h;

    if (corner.includes('w')) x1 = clamp(origin.x + dx, 0, x2 - minSize);
    if (corner.includes('e')) x2 = clamp(origin.x + origin.w + dx, x1 + minSize, 1);
    if (corner.includes('n')) y1 = clamp(origin.y + dy, 0, y2 - minSize);
    if (corner.includes('s')) y2 = clamp(origin.y + origin.h + dy, y1 + minSize, 1);

    item.rect = {x: x1, y: y1, w: x2 - x1, h: y2 - y1};
  };

  const onUp = async () => {
    window.removeEventListener('mousemove', onMove);
    window.removeEventListener('mouseup', onUp);
    const {dataUrl, blob} = await renderCropFromImage(item.rect);
    if (dataUrl) {
      item.cropDataUrl = dataUrl;
      item.cropBlob = blob;
    }
  };

  window.addEventListener('mousemove', onMove);
  window.addEventListener('mouseup', onUp);
};

const onSelectSidebarItem = (item: ImageReviewDraftItem) => {
  if (selectedId.value === item.id) {
    editingId.value = item.id;
  } else {
    selectedId.value = item.id;
    editingId.value = null;
  }
  pendingItem.value = null;
};

const handleConfirm = async () => {
  // 确保所有项都生成了最新裁剪图 Blob
  const finalized: ImageReviewDraftItem[] = [];
  for (const item of items.value) {
    if (!item.cropBlob || !item.cropDataUrl) {
      const {dataUrl, blob} = await renderCropFromImage(item.rect);
      finalized.push({...item, cropDataUrl: dataUrl || item.cropDataUrl, cropBlob: blob ?? item.cropBlob});
    } else {
      finalized.push({...item, rect: {...item.rect}});
    }
  }
  emit('save', finalized);
};

watch(sidebarCollapsed, () => {
  void nextTick(() => {
    viewportTick.value += 1;
  });
});

const popoverStyle = computed(() => {
  const target = activePopoverItem.value;
  if (!target) return {};
  void viewportTick.value;
  const factor = zoom.value / 100;
  const stageW = baseSize.value
    ? Math.max(1, Math.round(baseSize.value.width * factor))
    : (stageRef.value?.clientWidth || imgRef.value?.clientWidth || 0);
  const stageH = baseSize.value
    ? Math.max(1, Math.round(baseSize.value.height * factor))
    : (stageRef.value?.clientHeight || imgRef.value?.clientHeight || 0);

  if (!stageW || !stageH) {
    return {
      left: `${Math.min(0.68, target.rect.x + target.rect.w + 0.015) * 100}%`,
      top: `${clamp(target.rect.y, 0.02, 0.65) * 100}%`,
    };
  }

  const boxLeft = target.rect.x * stageW;
  const boxRight = (target.rect.x + target.rect.w) * stageW;
  const boxTop = target.rect.y * stageH;
  const boxBottom = (target.rect.y + target.rect.h) * stageH;

  // 将滚动视口的可视边界映射到画布舞台像素坐标系，兼容放大滚动与缩小居中留白
  let visLeft = 0;
  let visRight = stageW;
  let visTop = 0;
  let visBottom = stageH;
  const vp = viewportRef.value;
  const stage = stageRef.value;
  if (vp && stage) {
    const vpRect = vp.getBoundingClientRect();
    const stageRect = stage.getBoundingClientRect();
    if (vpRect.width > 0 && vpRect.height > 0) {
      visLeft = vpRect.left - stageRect.left;
      visRight = vpRect.right - stageRect.left;
      visTop = vpRect.top - stageRect.top;
      visBottom = vpRect.bottom - stageRect.top;
    }
  }

  const minX = visLeft + POPOVER_EDGE_PAD;
  const maxX = Math.max(minX, visRight - POPOVER_WIDTH - POPOVER_EDGE_PAD);
  const minY = visTop + POPOVER_EDGE_PAD;
  const maxY = Math.max(minY, visBottom - POPOVER_HEIGHT - POPOVER_EDGE_PAD);

  const rightCandidate = boxRight + POPOVER_GAP;
  const leftCandidate = boxLeft - POPOVER_WIDTH - POPOVER_GAP;
  const fitsRight = rightCandidate + POPOVER_WIDTH <= visRight - POPOVER_EDGE_PAD;
  const fitsLeft = leftCandidate >= visLeft + POPOVER_EDGE_PAD;

  let left: number;
  let top: number;
  if (fitsRight) {
    left = rightCandidate;
    top = clamp(boxTop, minY, maxY);
  } else if (fitsLeft) {
    left = leftCandidate;
    top = clamp(boxTop, minY, maxY);
  } else {
    left = clamp(boxLeft, minX, maxX);
    const belowCandidate = boxBottom + POPOVER_GAP;
    const aboveCandidate = boxTop - POPOVER_HEIGHT - POPOVER_GAP;
    if (belowCandidate + POPOVER_HEIGHT <= visBottom - POPOVER_EDGE_PAD) {
      top = belowCandidate;
    } else if (aboveCandidate >= visTop + POPOVER_EDGE_PAD) {
      top = aboveCandidate;
    } else {
      top = clamp(boxTop, minY, maxY);
    }
  }

  return {
    left: `${Math.round(left)}px`,
    top: `${Math.round(top)}px`,
  };
});

const onGlobalKeydown = (e: KeyboardEvent) => {
  if (!props.open) return;
  if (e.key === 'Escape') {
    if (activePopoverItem.value) {
      cancelPopover();
    } else {
      emit('close');
    }
  }
};

const onWindowResize = () => {
  if (!props.open) return;
  viewportTick.value += 1;
};

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeydown);
  window.addEventListener('resize', onWindowResize);
});
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGlobalKeydown);
  window.removeEventListener('resize', onWindowResize);
});
</script>

<template>
  <Teleport to="body">
    <div
      v-if="open"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/55 p-4 sm:p-6"
      role="dialog"
      aria-modal="true"
      aria-label="图片截取评论工作台"
      data-testid="image-review-workbench-modal"
      @click.self="emit('close')"
    >
      <div class="flex flex-col w-full max-w-[1200px] h-[min(86vh,780px)] rounded-xl border border-lx-border bg-lx-surface text-lx-primary shadow-2xl overflow-hidden">
        <!-- 56px 工作台顶栏：左文件名 | 右清空、完成 -->
        <header class="flex-none h-14 px-5 border-b border-lx-border-subtle bg-lx-surface flex items-center justify-between gap-4">
          <div class="flex items-center gap-2 min-w-0">
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" class="text-lx-muted flex-none" aria-hidden="true">
              <rect x="3" y="3" width="18" height="18" rx="2" />
              <circle cx="8.5" cy="8.5" r="1.5" />
              <path d="m21 15-5-5L5 21" />
            </svg>
            <span class="text-sm font-medium truncate">{{ imageName || '图片标注' }}</span>
          </div>

          <div class="flex items-center gap-2 flex-none">
            <button
              type="button"
              class="h-8 px-2.5 rounded-lg border border-lx-border-subtle bg-transparent text-xs text-lx-secondary hover:text-lx-primary hover:bg-lx-primary/5 inline-flex items-center gap-1.5 transition cursor-pointer"
              :title="sidebarCollapsed ? '展开评论列表' : '收起评论列表'"
              :aria-label="sidebarCollapsed ? '展开评论列表' : '收起评论列表'"
              :aria-expanded="!sidebarCollapsed"
              data-testid="image-review-sidebar-toggle"
              @click="sidebarCollapsed = !sidebarCollapsed"
            >
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <rect x="3" y="3" width="18" height="18" rx="2" />
                <path d="M15 3v18" />
              </svg>
              <span v-if="sidebarCollapsed && items.length > 0" class="tabular-nums">{{ items.length }}</span>
            </button>
            <button
              type="button"
              class="h-8 px-3 rounded-lg border border-lx-border-subtle bg-transparent text-xs text-lx-secondary hover:text-lx-primary hover:bg-lx-primary/5 disabled:opacity-40 disabled:cursor-not-allowed transition cursor-pointer"
              :disabled="items.length === 0"
              @click="clearAll"
            >
              清空
            </button>
            <button
              type="button"
              class="h-8 px-3.5 rounded-lg border border-transparent bg-lx-accent text-lx-on-accent text-xs font-medium hover:opacity-90 transition cursor-pointer"
              @click="handleConfirm"
            >
              完成
            </button>
          </div>
        </header>

        <!-- 主工作台两栏：左侧画布 + 右侧 332px 评论列表 -->
        <div
          class="flex-1 min-h-0 grid grid-cols-1"
          :class="sidebarCollapsed ? '' : 'lg:grid-cols-[minmax(0,1fr)_332px]'"
        >
          <!-- 左侧画布区 + 左下角悬浮缩放（真实尺寸缩放与右键拖动复用通用 ImageViewport） -->
          <div class="relative min-w-0 min-h-0 flex bg-lx-surface-sunken">
            <ImageViewport
              ref="imageViewportRef"
              :src="imageSrc"
              :alt="imageName"
              zoom-mode="fit-relative"
              :min-zoom="ZOOM_STEPS[0]"
              :max-zoom="ZOOM_STEPS[ZOOM_STEPS.length - 1]"
              :zoom-steps="ZOOM_STEPS"
              :wheel-step="ZOOM_WHEEL_STEP"
              :fit-padding="48"
              block-context-menu
              crossorigin="anonymous"
              viewport-class="p-6"
              :stage-class="`border border-lx-border bg-lx-surface shadow-md ${isPanning ? 'cursor-grabbing' : canAddMore ? 'cursor-crosshair' : 'cursor-default'}`"
              :image-class="baseSize ? 'block w-full h-full pointer-events-none' : 'block max-w-full max-h-[calc(86vh-140px)] w-auto h-auto pointer-events-none'"
              @stage-mousedown="onCanvasMouseDown"
              @viewport-change="viewportTick += 1"
            >
              <template #overlay>
                <!-- 选区叠加层 -->
                <div class="absolute inset-0">
                  <!-- 正在拖拽中的虚线框 -->
                  <div
                    v-if="drawingRect"
                    class="absolute border border-dashed border-lx-accent bg-lx-accent/10 pointer-events-none z-20"
                    :style="{
                      left: `${drawingRect.x * 100}%`,
                      top: `${drawingRect.y * 100}%`,
                      width: `${drawingRect.w * 100}%`,
                      height: `${drawingRect.h * 100}%`,
                    }"
                  />

                  <!-- 已有 / 待保存选区 -->
                  <div
                    v-for="(item, idx) in renderedItems"
                    :key="item.id"
                    class="absolute cursor-move"
                    :class="
                      item.id === selectedId || item.id === editingId || item.id === pendingItem?.id
                        ? 'border-2 border-lx-accent bg-lx-accent/12 z-10'
                        : 'border border-lx-accent/80 bg-lx-accent/6 z-0'
                    "
                    :style="{
                      left: `${item.rect.x * 100}%`,
                      top: `${item.rect.y * 100}%`,
                      width: `${item.rect.w * 100}%`,
                      height: `${item.rect.h * 100}%`,
                    }"
                    @mousedown="startMoveBox($event, item)"
                  >
                    <span
                      class="absolute left-0 px-1.5 py-0.5 text-[11px] leading-none font-semibold tabular-nums rounded-sm bg-lx-accent text-lx-on-accent pointer-events-none"
                      :class="item.rect.y < 0.06 ? 'top-0' : '-top-5'"
                    >
                      {{ pad2(idx + 1) }}
                    </span>

                    <!-- 选中态四角缩放手柄 -->
                    <template v-if="item.id === selectedId || item.id === editingId || item.id === pendingItem?.id">
                      <span
                        class="absolute -left-1 -top-1 w-2 h-2 bg-lx-surface border border-lx-accent cursor-nwse-resize"
                        @mousedown="startResizeBox($event, item, 'nw')"
                      />
                      <span
                        class="absolute -right-1 -top-1 w-2 h-2 bg-lx-surface border border-lx-accent cursor-nesw-resize"
                        @mousedown="startResizeBox($event, item, 'ne')"
                      />
                      <span
                        class="absolute -left-1 -bottom-1 w-2 h-2 bg-lx-surface border border-lx-accent cursor-nesw-resize"
                        @mousedown="startResizeBox($event, item, 'sw')"
                      />
                      <span
                        class="absolute -right-1 -bottom-1 w-2 h-2 bg-lx-surface border border-lx-accent cursor-nwse-resize"
                        @mousedown="startResizeBox($event, item, 'se')"
                      />
                    </template>
                  </div>

                  <!-- 行内评论浮层 -->
                  <div
                    v-if="activePopoverItem"
                    class="absolute z-30 w-[268px] rounded-lg border border-lx-border bg-lx-surface p-2.5 shadow-xl flex flex-col gap-2 cursor-default"
                    :style="popoverStyle"
                    @mousedown.stop
                  >
                    <div class="flex items-center justify-between text-xs">
                      <span class="inline-flex items-center justify-center h-[18px] min-w-[24px] px-1 rounded bg-lx-accent text-lx-on-accent text-[11px] font-semibold tabular-nums">
                        {{ pad2(activePopoverIndex) }}
                      </span>
                      <span class="text-lx-muted">{{ pendingItem ? '添加评论' : '编辑评论' }}</span>
                    </div>
                    <LxInput
                      ref="textareaRef"
                      v-model="draftCommentText"
                      multiline
                      size="sm"
                      rows="3"
                      placeholder="输入评论内容（Enter 保存，Shift+Enter 换行）"
                      class="w-full resize-none leading-relaxed"
                      @keydown="onTextareaKeydown"
                    />
                    <div class="flex items-center justify-between gap-2">
                      <button
                        v-if="!pendingItem"
                        type="button"
                        class="text-xs text-lx-danger hover:underline bg-transparent border-0 p-0 cursor-pointer"
                        @click="deleteFromPopover"
                      >
                        删除
                      </button>
                      <span v-else />
                      <div class="flex items-center gap-1.5">
                        <button
                          type="button"
                          class="h-6 px-2.5 rounded border border-lx-border-subtle bg-transparent text-xs text-lx-secondary hover:text-lx-primary cursor-pointer"
                          @click="cancelPopover"
                        >
                          取消
                        </button>
                        <button
                          type="button"
                          class="h-6 px-2.5 rounded border border-transparent bg-lx-accent text-lx-on-accent text-xs font-medium disabled:opacity-40 cursor-pointer"
                          :disabled="!draftCommentText.trim()"
                          @click="savePopoverComment"
                        >
                          保存
                        </button>
                      </div>
                    </div>
                  </div>
                </div>
              </template>
            </ImageViewport>

            <!-- 左下角悬浮缩放控件 -->
            <div
              class="absolute left-4 bottom-4 z-20 inline-flex items-center h-8 px-1 rounded-lg border border-lx-border-subtle bg-lx-surface shadow-md"
              aria-label="画布缩放"
            >
              <button
                type="button"
                class="w-6 h-6 rounded grid place-items-center text-sm text-lx-secondary hover:text-lx-primary hover:bg-lx-primary/8 disabled:opacity-35 bg-transparent border-0 cursor-pointer"
                aria-label="缩小画布"
                :disabled="zoom <= Math.round(ZOOM_STEPS[0] * 100)"
                @click="zoomOut"
              >
                −
              </button>
              <span class="min-w-[42px] text-center text-xs tabular-nums text-lx-primary">{{ zoom }}%</span>
              <button
                type="button"
                class="w-6 h-6 rounded grid place-items-center text-sm text-lx-secondary hover:text-lx-primary hover:bg-lx-primary/8 disabled:opacity-35 bg-transparent border-0 cursor-pointer"
                aria-label="放大画布"
                :disabled="zoom >= Math.round(ZOOM_STEPS[ZOOM_STEPS.length - 1] * 100)"
                @click="zoomIn"
              >
                +
              </button>
            </div>
          </div>

          <!-- 右侧 332px 评论列表侧栏 -->
          <aside
            v-if="!sidebarCollapsed"
            class="border-t lg:border-t-0 lg:border-l border-lx-border-subtle bg-lx-surface flex flex-col justify-between min-h-0"
          >
            <div class="flex-1 min-h-0 flex flex-col">
              <div class="flex-none px-[18px] py-3 border-b border-lx-border-subtle flex items-center justify-between gap-2">
                <h2 class="m-0 text-[13.5px] font-semibold tracking-tight text-lx-primary">评论列表</h2>
                <span
                  class="px-2 py-0.5 rounded-md bg-lx-primary/6 text-[11px] tabular-nums"
                  :class="items.length >= maxComments ? 'text-lx-danger font-semibold' : 'text-lx-muted'"
                >
                  {{ items.length }} / {{ maxComments }}
                </span>
              </div>

              <div class="flex-1 min-h-0 overflow-y-auto divide-y divide-lx-border-subtle">
                <div
                  v-if="items.length === 0"
                  class="px-[18px] py-8 text-center text-xs text-lx-muted leading-relaxed"
                >
                  暂无批注，请在左侧图片上拖拽框选区域<br />
                  每条评论占 1 张裁剪图槽位，最多 {{ maxComments }} 条
                </div>

                <article
                  v-for="(item, idx) in items"
                  :key="item.id"
                  class="px-[18px] py-[11px] flex flex-col gap-[7px] cursor-pointer transition-colors"
                  :class="selectedId === item.id ? 'bg-lx-primary/7' : 'hover:bg-lx-primary/4'"
                  @click="onSelectSidebarItem(item)"
                >
                  <div class="flex items-center justify-between gap-2">
                    <span
                      class="inline-flex items-center justify-center h-[17px] min-w-[22px] px-1 rounded text-[10.5px] font-semibold tabular-nums"
                      :class="
                        selectedId === item.id
                          ? 'bg-lx-accent text-lx-on-accent'
                          : 'bg-lx-primary/10 text-lx-primary'
                      "
                    >
                      {{ pad2(idx + 1) }}
                    </span>
                    <button
                      type="button"
                      class="w-5 h-5 rounded grid place-items-center text-sm leading-none text-lx-muted hover:text-lx-primary hover:bg-lx-primary/8 bg-transparent border-0 cursor-pointer"
                      :title="`移除批注 ${pad2(idx + 1)}`"
                      @click.stop="removeItem(item.id)"
                    >
                      ×
                    </button>
                  </div>

                  <div class="flex items-start justify-between gap-2.5">
                    <p class="m-0 flex-1 min-w-0 text-xs leading-[1.45] text-lx-primary whitespace-pre-wrap break-words">
                      {{ item.comment }}
                    </p>
                    <div
                      v-if="item.cropDataUrl"
                      class="w-16 h-11 rounded-[5px] overflow-hidden border border-lx-border-subtle bg-lx-surface-sunken flex-none"
                    >
                      <img
                        :src="item.cropDataUrl"
                        :alt="`批注 ${pad2(idx + 1)} 裁剪预览`"
                        class="block w-full h-full object-cover"
                      />
                    </div>
                  </div>
                </article>
              </div>
            </div>

            <footer class="flex-none px-[18px] py-3 border-t border-lx-border-subtle bg-lx-surface">
              <button
                type="button"
                class="w-full h-[34px] rounded-lg border border-transparent bg-lx-accent text-lx-on-accent text-[13px] font-medium inline-flex items-center justify-center gap-1.5 hover:opacity-90 transition cursor-pointer"
                @click="handleConfirm"
              >
                完成标注
              </button>
            </footer>
          </aside>
        </div>
      </div>
    </div>
  </Teleport>
</template>
