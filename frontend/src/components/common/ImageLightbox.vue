<script setup lang="ts">
import {computed, nextTick, ref, watch} from 'vue';
import {t} from '../../i18n';
import {IMAGE_MENU_NAME_ATTR, IMAGE_MENU_SRC_ATTR, IMAGE_MENU_TARGET_ATTR} from '../../utils/contextMenu';
import ImageViewport from './ImageViewport.vue';

/**
 * 图片放大预览对话框 —— 全站唯一实现。
 *
 * <p>为什么必须只有这一份：原生 `<dialog>` + `showModal()` 自带焦点陷阱、Esc 关闭，且关闭时
 * 浏览器会把焦点还给触发元素；各写一份迟早走偏。消息气泡（`MessageImage`）与输入区附件 chip
 * 都指到这里，不要再手写第二套遮罩/关闭逻辑。</p>
 *
 * <p>真实尺寸缩放与右键拖动复用通用 `ImageViewport`；右键菜单仍由全站唯一的 `common/ContextMenu.vue`
 * 接管——原地右键松开时放行 `contextmenu` 弹出「复制图片 / 保存图片」，右键拖动超过阈值时自动抑制菜单。</p>
 */

const props = withDefaults(defineProps<{
  /** 是否显示（受控）：本组件只发 `close`，状态始终由宿主持有。 */
  open: boolean;
  /** 大图地址；关闭后宿主可继续保留，dialog 元素因此不重建（焦点回收要靠它）。 */
  src: string;
  /** 可读名称（文件名或图片说明）：只用于对话框 `aria-label` 与右键菜单的默认文件名，界面上不展示。 */
  name: string;
  /** 追加在 dialog 元素上的类名，供既有样式钩子沿用时使用。 */
  dialogClass?: string;
  /** dialog 的 `data-testid`；缺省不渲染该属性。 */
  testId?: string | null;
}>(), {
  dialogClass: '',
  testId: null,
});

const emit = defineEmits<{(event: 'close'): void}>();

const dialogRef = ref<HTMLDialogElement | null>(null);
const viewportRef = ref<InstanceType<typeof ImageViewport> | null>(null);

/**
 * 大图上的右键菜单落点属性。
 *
 * <p>值直接从 props 取：右键那一刻菜单要拿的就是当前这张图的地址与名称，
 * 复制/保存都按它来，不再回头问宿主。</p>
 */
const imageMenuAttrs = computed<Record<string, string>>(() => ({
  [IMAGE_MENU_TARGET_ATTR]: '',
  [IMAGE_MENU_SRC_ATTR]: props.src,
  [IMAGE_MENU_NAME_ATTR]: props.name,
}));

const zoomLabel = computed<string>(() => {
  const vp = viewportRef.value;
  if (!vp || vp.isFit) return t('filePreview.zoomFit');
  return `${vp.zoomPercent}%`;
});

const zoomOut = (): void => viewportRef.value?.zoomOut();
const zoomIn = (): void => viewportRef.value?.zoomIn();
const resetZoom = (): void => viewportRef.value?.resetZoom();

/** 请求关闭：只发意图，受控状态归宿主。 */
const requestClose = (): void => {
  emit('close');
};

/**
 * 把 `open` 同步到原生 dialog。
 *
 * <p>没有 `showModal` 的环境（组件测试的内存渲染器没有 UA）直接跳过：那里宿主状态就是事实，
 * 强行调用只会抛 TypeError。</p>
 */
const syncDialog = (open: boolean): void => {
  const dialog = dialogRef.value;
  if (!dialog) return;
  if (open) {
    if (!dialog.open && typeof dialog.showModal === 'function') {
      dialog.showModal();
    }
    return;
  }
  if (dialog.open) {
    dialog.close();
  }
};

watch(() => props.open, async (open: boolean) => {
  // 首帧元素还没挂上（immediate），等一次渲染再同步。
  await nextTick();
  syncDialog(open);
  if (open) {
    viewportRef.value?.resetZoom();
  }
}, {immediate: true});

/**
 * Esc 关闭。
 *
 * <p>原生 modal 在 Esc 时会派 `cancel`（模板里也接了同一条路径），但内存渲染器没有 UA 行为，
 * 显式处理同一意图才能让「Esc 一定能关」被守护。`stopPropagation` 防止冒泡去关掉外层浮层。</p>
 */
const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key !== 'Escape') return;
  event.preventDefault();
  event.stopPropagation();
  requestClose();
};
</script>

<template>
  <Teleport to="body">
    <dialog
      ref="dialogRef"
      class="lx-image-lightbox"
      :class="dialogClass"
      :data-testid="testId"
      :data-open="open ? '' : undefined"
      :aria-label="t('chat.message.previewImage', {path: name})"
      @close="requestClose"
      @cancel.prevent="requestClose"
      @click.self="requestClose"
      @keydown="handleKeydown"
    >
      <div class="lx-image-lightbox__toolbar">
        <button
          type="button"
          autofocus
          class="lx-image-lightbox__close"
          :aria-label="t('common.close')"
          :title="t('common.close')"
          @click.stop="requestClose"
        >×</button>
        <div class="lx-image-lightbox__zoom" role="group" :aria-label="t('filePreview.imageZoom')">
          <button
            type="button"
            class="lx-image-lightbox__zoom-btn"
            :title="t('filePreview.zoomOut')"
            :aria-label="t('filePreview.zoomOut')"
            @click.stop="zoomOut"
          >−</button>
          <button
            type="button"
            class="lx-image-lightbox__zoom-label"
            :title="t('filePreview.zoomFitHint')"
            @click.stop="resetZoom"
          >{{ zoomLabel }}</button>
          <button
            type="button"
            class="lx-image-lightbox__zoom-btn"
            :title="t('filePreview.zoomIn')"
            :aria-label="t('filePreview.zoomIn')"
            @click.stop="zoomIn"
          >+</button>
        </div>
      </div>
      <ImageViewport
        v-if="open"
        ref="viewportRef"
        class="lx-image-lightbox__viewport"
        :src="src"
        :alt="name"
        zoom-mode="natural"
        :min-zoom="0.1"
        :max-zoom="8"
        dblclick-toggle
      >
        <template #image="{imageStyle, onLoad, onError}">
          <img
            class="lx-image-lightbox__image"
            :src="src"
            :alt="name"
            :style="imageStyle"
            decoding="async"
            draggable="false"
            v-bind="imageMenuAttrs"
            @load="onLoad"
            @error="onError"
          />
        </template>
      </ImageViewport>
    </dialog>
  </Teleport>
</template>

<style scoped>
/* 尺寸/圆角/配色只走语义令牌：换肤时这里不需要再改一次。 */
.lx-image-lightbox {
  margin: auto;
  padding: 1rem;
  width: fit-content;
  max-width: 94vw;
  max-height: 94vh;
  border: 1px solid var(--lx-border-default);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface-elevated);
  box-shadow: var(--lx-shadow-3);
  color: var(--lx-text-secondary);
}

.lx-image-lightbox[open] {
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.lx-image-lightbox::backdrop {
  background: var(--lx-overlay);
}

.lx-image-lightbox__toolbar {
  flex: none;
  display: flex;
  flex-direction: row-reverse;
  align-items: center;
  justify-content: flex-start;
  gap: 0.75rem;
  margin-bottom: 0.75rem;
}

.lx-image-lightbox__zoom {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-sm);
  background: var(--lx-surface);
}

.lx-image-lightbox__zoom-btn,
.lx-image-lightbox__zoom-label {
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

.lx-image-lightbox__zoom-btn {
  width: 1.625rem;
  font-size: 0.95rem;
}

.lx-image-lightbox__zoom-label {
  min-width: 3.25rem;
  padding: 0 0.375rem;
  font-variant-numeric: tabular-nums;
}

.lx-image-lightbox__zoom-btn:hover,
.lx-image-lightbox__zoom-label:hover {
  background: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}

.lx-image-lightbox__close {
  flex-shrink: 0;
  width: 2rem;
  height: 2rem;
  border: 0;
  border-radius: var(--lx-radius-sm);
  background: transparent;
  color: inherit;
  font-size: 1.5rem;
  line-height: 1;
  cursor: pointer;
  transition: background-color 120ms ease;
}

.lx-image-lightbox__close:hover {
  background: var(--lx-surface-hover);
}

.lx-image-lightbox__close:focus-visible,
.lx-image-lightbox__zoom-btn:focus-visible,
.lx-image-lightbox__zoom-label:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: 2px;
}

.lx-image-lightbox__viewport {
  flex: 1 1 auto;
  min-width: 0;
  min-height: 0;
  max-height: 78vh;
}

.lx-image-lightbox__image {
  display: block;
  flex: none;
  max-width: 100%;
  max-height: 78vh;
  margin: auto;
  object-fit: contain;
}

/* 过渡动画只在用户没有要求「减少动态效果」时生效。 */
@media (prefers-reduced-motion: no-preference) {
  .lx-image-lightbox[open] {
    animation: lx-image-lightbox-in 160ms cubic-bezier(0.23, 1, 0.32, 1) both;
  }
}

@keyframes lx-image-lightbox-in {
  from {
    opacity: 0;
    transform: scale(0.98);
  }
  to {
    opacity: 1;
    transform: scale(1);
  }
}
</style>
