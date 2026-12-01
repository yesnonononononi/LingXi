<script setup lang="ts">
/**
 * 代码行右键菜单。
 *
 * <p>行号语境下只有三件事：给这一行写/改评论、复制这一行原文、复制能跳回这一行的链接。
 * 面板本身仍是只读预览，菜单不提供任何改盘动作。</p>
 *
 * <p>不复用全站 {@code common/ContextMenu.vue}：那套是「落点探测 + 文本/图片命令」，只在可编辑元素
 * 与图片上开菜单；行菜单锚在面板内、带行号语义，硬塞进去只会让它的探测逻辑多一条与文本无关的分支。
 * 行上的 contextmenu 由 {@code prevent.stop} 吞掉，全局监听看不到这次右键 —— 与标签菜单同一套互斥口径。</p>
 */
import {computed, nextTick, onBeforeUnmount, onMounted, ref} from 'vue';
import {t} from '../../i18n';
import {clampMenuPosition} from '../../utils/contextMenu';
import type {LineCommentRange} from '../../types/lineReview';

const props = defineProps<{
  /** 右键落点（屏幕坐标）。 */
  x: number;
  y: number;
  isDark: boolean;
  /** 被右键的行号（1 起）。 */
  line: number;
  /** 本次右键命中的行区间（无选区时为单行）。 */
  range: LineCommentRange;
  /** 右键时选中的原文；空串表示只右键了某一行。 */
  selectionText: string;
  /** 该行或该区间是否已有评论：决定第一项的文案是「评论」还是「修改评论」。 */
  hasComment: boolean;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'editComment', payload: { line: number; range: LineCommentRange }): void;
  (e: 'copyLine', line: number): void;
  (e: 'copyLink', line: number): void;
  (e: 'askAi', payload: { line: number; range: LineCommentRange; selectionText: string }): void;
}>();

const menuRef = ref<HTMLElement | null>(null);
const position = ref({x: props.x, y: props.y});

/** 实测尺寸后才夹取：菜单高度取决于语言，靠估算会在屏幕右下角露头。 */
const syncPosition = (): void => {
  const element = menuRef.value;
  if (!element) return;
  const rect = element.getBoundingClientRect();
  position.value = clampMenuPosition(
    {x: props.x, y: props.y},
    {width: rect.width, height: rect.height},
    {width: window.innerWidth, height: window.innerHeight},
  );
};

const handlePointerDown = (event: PointerEvent): void => {
  const element = menuRef.value;
  if (element && event.target instanceof Node && element.contains(event.target)) return;
  emit('close');
};

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape') {
    event.stopPropagation();
    emit('close');
  }
};

const editLabel = computed(() => {
  const base = props.hasComment ? t('filePreview.lineMenuEdit') : t('filePreview.lineMenuAdd');
  return props.range.start === props.range.end ? base : `${base} (${props.range.start}-${props.range.end})`;
});

onMounted(async () => {
  await nextTick();
  syncPosition();
  // 捕获阶段：面板内的按钮点击也会先关菜单，不必让每行自己 emit close
  window.addEventListener('pointerdown', handlePointerDown, true);
  window.addEventListener('keydown', handleKeydown, true);
  window.addEventListener('resize', syncPosition);
});

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', handlePointerDown, true);
  window.removeEventListener('keydown', handleKeydown, true);
  window.removeEventListener('resize', syncPosition);
});
</script>

<template>
  <Teleport to="body">
    <div
      ref="menuRef"
      class="code-line-menu lx-material-popover"
      :class="{ 'is-dark': isDark }"
      :style="{ left: `${position.x}px`, top: `${position.y}px` }"
      role="menu"
      :aria-label="t('filePreview.lineMenuAria', { line })"
    >
      <button type="button" role="menuitem" class="code-line-menu-item" @click="emit('editComment', {line, range})">
        {{ editLabel }}
      </button>
      <button type="button" role="menuitem" class="code-line-menu-item" @click="emit('copyLine', line)">
        {{ t('filePreview.lineMenuCopyLine') }}
      </button>
      <button type="button" role="menuitem" class="code-line-menu-item" @click="emit('copyLink', line)">
        {{ t('filePreview.lineMenuCopyLink') }}
      </button>
      <!-- 放最后：前三项的用户习惯不动，新入口不抢位置 -->
      <button
        type="button"
        role="menuitem"
        class="code-line-menu-item"
        data-testid="line-menu-ask-ai"
        @click="emit('askAi', {line, range, selectionText})"
      >
        {{ t('filePreview.lineMenuAskAi') }}
      </button>
    </div>
  </Teleport>
</template>

<style scoped>
/*
 * 固定定位 + 自身材质：菜单挂在 body 上，必须自己带层级与材质类（见 tests/popoverMaterial.test.cjs）。
 * 配色取面板令牌（--lx-preview-*），与标签条同源。
 */
.code-line-menu {
  position: fixed;
  z-index: 1000;
  min-width: 168px;
  max-width: 260px;
  padding: 4px;
  border-radius: 12px;
  border: 1px solid var(--lx-preview-line);
  color: var(--lx-preview-ink-hover);
  font-size: var(--lx-font-size-md);
}
.code-line-menu-item {
  display: flex;
  align-items: center;
  width: 100%;
  gap: 8px;
  padding: 6px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.code-line-menu-item:hover:not(:disabled) {
  background: var(--lx-preview-tab);
}
</style>
