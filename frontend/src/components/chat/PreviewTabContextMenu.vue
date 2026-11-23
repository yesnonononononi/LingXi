<script setup lang="ts">
/**
 * 预览标签的右键菜单：宿主渲染内置四项，插件经 `preview.tab.contextMenu`（list）往来加行。
 *
 * <p>为什么不用全局 {@code ContextMenu}：那套是「落点探测 + 文本/图片命令」，只在可编辑元素与
 * 图片上开菜单，锚点也是屏幕坐标的一次性快照；标签菜单锚在面板内、要带插件插槽，硬塞进去会让
 * 探测逻辑多一条与文本无关的分支。两套菜单互斥：标签上的 contextmenu 由本组件
 * `prevent.stop`，全局监听看不到这次右键。</p>
 */
import {computed, nextTick, onBeforeUnmount, onMounted, ref} from 'vue';
import {t} from '../../i18n';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {PreviewPanelTabMenuOwner} from '../../extensions';
import type {UnifiedPreviewTab} from '../../types/previewPanel';
import {clampMenuPosition} from '../../utils/contextMenu';

const props = defineProps<{
  /** 右键落点（屏幕坐标）。 */
  x: number;
  y: number;
  isDark: boolean;
  tab: UnifiedPreviewTab;
  tabs: readonly UnifiedPreviewTab[];
  sessionId: string | number | null;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'closeTab', tab: UnifiedPreviewTab): void;
  (e: 'closeOthers', tab: UnifiedPreviewTab): void;
  (e: 'closeAll'): void;
  (e: 'copyPath', tab: UnifiedPreviewTab): void;
}>();

const menuRef = ref<HTMLElement | null>(null);
const position = ref({x: props.x, y: props.y});

/** 只有文件/页面标签有可复制的地址，设计原型与计划书没有。 */
const canCopyPath = computed(() => props.tab.kind === 'file' || props.tab.kind === 'page');

const menuActions: PreviewPanelTabMenuOwner['actions'] = {
  closeTab: tab => emit('closeTab', tab),
  closeOthers: tab => emit('closeOthers', tab),
  closeAll: () => emit('closeAll'),
  copyPath: tab => emit('copyPath', tab),
  closeMenu: () => emit('close'),
};

const slotOwner = computed<PreviewPanelTabMenuOwner>(() => ({
  isDark: props.isDark,
  tab: props.tab,
  tabs: props.tabs,
  sessionId: props.sessionId,
  actions: menuActions,
}));

/** 实测尺寸后才夹取：菜单高度取决于语言与插件加了几行。 */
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
      class="preview-tab-menu lx-material-popover"
      :class="{ 'is-dark': isDark }"
      :style="{ left: `${position.x}px`, top: `${position.y}px` }"
      role="menu"
      :aria-label="t('filePreview.tabMenuAria', { name: tab.title })"
    >
      <button type="button" role="menuitem" class="preview-tab-menu-item" @click="emit('closeTab', tab)">
        {{ t('filePreview.tabMenuClose') }}
      </button>
      <button
        type="button"
        role="menuitem"
        class="preview-tab-menu-item"
        :disabled="tabs.length <= 1"
        @click="emit('closeOthers', tab)"
      >{{ t('filePreview.tabMenuCloseOthers') }}</button>
      <button type="button" role="menuitem" class="preview-tab-menu-item" @click="emit('closeAll')">
        {{ t('filePreview.tabMenuCloseAll') }}
      </button>
      <button
        v-if="canCopyPath"
        type="button"
        role="menuitem"
        class="preview-tab-menu-item"
        @click="emit('copyPath', tab)"
      >{{ t('filePreview.tabMenuCopyPath') }}</button>
      <!-- 插件行：宿主只管容器语义，行本身（role=menuitem / 禁用 / 图标）由插件给出 -->
      <SlotOutlet name="preview.tab.contextMenu" kind="list" :owner="slotOwner" />
    </div>
  </Teleport>
</template>

<style scoped>
/*
 * 固定定位 + 自身材质：菜单挂在 body 上，必须自己带层级与材质类（见 tests/popoverMaterial.test.cjs）。
 * 配色取面板令牌（--lx-preview-*），与标签条同源。
 */
.preview-tab-menu {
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
.preview-tab-menu-item {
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
.preview-tab-menu-item:hover:not(:disabled) {
  background: var(--lx-preview-tab);
}
.preview-tab-menu-item:disabled {
  color: var(--lx-preview-muted);
  cursor: default;
  opacity: 0.6;
}
</style>
