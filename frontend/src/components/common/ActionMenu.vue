<script setup lang="ts">
/**
 * 通用「更多操作」菜单：一个触发按钮 + 一列动作。
 *
 * <p>为什么不是 LxSelect：下拉选择器的语义是「在值里挑一个」，role 是 combobox/listbox；
 * 这里是「执行一个动作」，得是 menu/menuitem，读屏与键盘预期完全不同。</p>
 *
 * <p>三个必须做对的地方：① 浮层挂进最近的 `dialog` —— 设置页是模态框，`showModal()` 的元素在
 * 浏览器顶层，挂 body 的菜单会被整个盖住；② 面板按实测尺寸夹进视口并右对齐到按钮，
 * 窗口边缘不会露头；③ 关闭后焦点回到触发按钮，键盘用户不会掉到页面开头。</p>
 */
import {computed, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import type {ActionMenuItem} from './actionMenu';
import {correctMenuPosition, resolveMenuPosition} from './actionMenuPosition';
import {resolveViewportSize} from '../../utils/viewport';

const props = defineProps<{
  readonly items: readonly ActionMenuItem[];
  /** 触发按钮的可读名称（图标按钮必须有）。 */
  readonly label: string;
  readonly triggerClass?: string;
  /**
   * 触发器形态：`icon` 是 28×28 的图标热区，`text` 交给插槽里的文字自己撑开（标题栏菜单条用）。
   */
  readonly triggerVariant?: 'icon' | 'text';
  /**
   * 触发器尺寸：`md`（缺省）是独立热区，`sm` 是 16×16 的行内热区 ——
   * 侧栏会话行里它要和同一行的置顶图标等宽等宽，28px 会把行撑高。
   */
  readonly triggerSize?: 'md' | 'sm';
  /**
   * 面板相对触发器的横向落点：`end` 右对齐（图标按钮在行尾时的默认），
   * `start` 左对齐（标题栏里的页签，面板要顺着文字往右铺）。
   */
  readonly align?: 'start' | 'end';
}>();

const triggerRef = ref<HTMLButtonElement | null>(null);
const panelRef = ref<HTMLElement | null>(null);
const open = ref(false);
const activeIndex = ref(-1);
const position = ref({top: 0, left: 0});
const mountTarget = ref<HTMLElement | string>('body');

function enabledIndexes(): number[] {
  return props.items.map((item, index) => (item.disabled ? -1 : index)).filter(index => index >= 0);
}

/** 面板宽高取决于文案，必须渲染后实测再夹取，不能估。 */
function syncPosition(): void {
  const trigger = triggerRef.value;
  const panel = panelRef.value;
  if (!trigger || !panel) return;
  const anchor = trigger.getBoundingClientRect();
  const rect = panel.getBoundingClientRect();
  position.value = resolveMenuPosition({
    anchor: {left: anchor.left, right: anchor.right, bottom: anchor.bottom},
    box: {width: rect.width, height: rect.height},
    viewport: resolveViewportSize(),
    align: props.align === 'start' ? 'start' : 'end',
  });
}

/**
 * 落位并校正一轮。
 *
 * <p>面板 `position: fixed`，但祖先一旦带 `backdrop-filter`（设置弹窗的 `backdrop-blur-2xl`
 * 只在暗色分支挂），fixed 的包含块就变成那个祖先，算出来的视口坐标被当成局部坐标用，
 * 菜单整体飘到右边去。偏量是常量，量一次实际位置补回去即可，不必关心祖先是谁。</p>
 */
async function settlePosition(): Promise<void> {
  syncPosition();
  await nextTick();
  const panel = panelRef.value;
  if (!panel) return;
  const painted = panel.getBoundingClientRect();
  const corrected = correctMenuPosition(position.value, {left: painted.left, top: painted.top});
  if (corrected !== position.value) position.value = corrected;
}

async function openMenu(): Promise<void> {
  if (open.value) return;
  // 模态框在顶层/独立层叠上下文里：菜单必须挂进同一个容器才盖得住、点得到
  mountTarget.value = triggerRef.value?.closest('dialog, [role="dialog"]') ?? 'body';
  const enabled = enabledIndexes();
  activeIndex.value = enabled.length > 0 ? enabled[0] : -1;
  open.value = true;
  await nextTick();
  await settlePosition();
  const target = panelRef.value?.querySelector<HTMLElement>('[data-active="true"]') ?? panelRef.value;
  target?.focus();
}

function closeMenu(restoreFocus = true): void {
  if (!open.value) return;
  open.value = false;
  activeIndex.value = -1;
  if (restoreFocus) triggerRef.value?.focus();
}

async function runItem(item: ActionMenuItem): Promise<void> {
  if (item.disabled) return;
  closeMenu();
  await item.onSelect();
}

function moveActive(step: number): void {
  const enabled = enabledIndexes();
  if (enabled.length === 0) return;
  const current = enabled.indexOf(activeIndex.value);
  const next = current < 0 ? (step > 0 ? 0 : enabled.length - 1) : (current + step + enabled.length) % enabled.length;
  activeIndex.value = enabled[next];
  void nextTick(() => panelRef.value?.querySelector<HTMLElement>('[data-active="true"]')?.focus());
}

function onPanelKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    closeMenu();
    return;
  }
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault();
    moveActive(event.key === 'ArrowDown' ? 1 : -1);
    return;
  }
  if (event.key === 'Tab') {
    closeMenu(false);
  }
}

function onDocumentPointerDown(event: PointerEvent): void {
  const target = event.target as Node | null;
  if (!target) return;
  if (panelRef.value?.contains(target) || triggerRef.value?.contains(target)) return;
  closeMenu(false);
}

/** 视口尺寸变了要重新落位；同样要走校正，否则窗口一 resize 又漂回祖先坐标系。 */
function onViewportResize(): void {
  void settlePosition();
}

watch(open, value => {
  if (value) {
    document.addEventListener('pointerdown', onDocumentPointerDown, true);
    window.addEventListener('resize', onViewportResize);
    return;
  }
  document.removeEventListener('pointerdown', onDocumentPointerDown, true);
  window.removeEventListener('resize', onViewportResize);
});

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown, true);
  window.removeEventListener('resize', onViewportResize);
});

const triggerClasses = computed(() => props.triggerClass ?? '');
const triggerVariants = computed(() => (props.triggerVariant === 'text' ? 'action-menu__trigger--text' : ''));
const triggerSizes = computed(() => (props.triggerSize === 'sm' ? 'action-menu__trigger--sm' : ''));
</script>

<template>
  <div class="action-menu">
    <button
      ref="triggerRef"
      type="button"
      :class="['action-menu__trigger', triggerVariants, triggerSizes, triggerClasses]"
      :aria-label="label"
      :title="label"
      aria-haspopup="menu"
      :aria-expanded="open"
      data-testid="action-menu-trigger"
      @click="open ? closeMenu() : openMenu()"
      @keydown.down.prevent="openMenu"
    >
      <slot name="trigger">
        <svg viewBox="0 0 1024 1024" aria-hidden="true" width="16" height="16">
          <path d="M188.2 507.2m-91.5 0a91.5 91.5 0 1 0 183 0 91.5 91.5 0 1 0-183 0Z" fill="currentColor" />
          <path d="M516.2 507.2m-91.5 0a91.5 91.5 0 1 0 183 0 91.5 91.5 0 1 0-183 0Z" fill="currentColor" />
          <path d="M836.5 507.2m-91.5 0a91.5 91.5 0 1 0 183 0 91.5 91.5 0 1 0-183 0Z" fill="currentColor" />
        </svg>
      </slot>
    </button>

    <Teleport :to="mountTarget">
      <div
        v-if="open"
        ref="panelRef"
        class="action-menu__panel lx-material-popover"
        role="menu"
        :aria-label="label"
        tabindex="-1"
        :style="{top: `${position.top}px`, left: `${position.left}px`}"
        @keydown="onPanelKeydown"
      >
        <button
          v-for="(item, index) in items"
          :key="item.key"
          type="button"
          role="menuitem"
          :class="['action-menu__item', {'is-disabled': item.disabled, 'has-separator': item.separatorBefore}]"
          :disabled="item.disabled"
          :data-active="index === activeIndex"
          :data-testid="`action-menu-${item.key}`"
          @click="runItem(item)"
          @mouseenter="activeIndex = index"
        >
          <span>{{ item.label }}</span>
          <span v-if="item.hint" class="action-menu__hint">{{ item.hint }}</span>
        </button>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.action-menu {
  position: relative;
  display: inline-flex;
}
.action-menu__trigger {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 1.75rem;
  height: 1.75rem;
  padding: 0;
  border: 0;
  color: var(--lx-text-secondary);
  background: transparent;
  cursor: pointer;
  transition: background-color 150ms ease, color 150ms ease;
}
.action-menu__trigger:hover { background: var(--lx-surface-hover); color: var(--lx-text-primary); }
.action-menu__trigger:focus-visible { outline: 2px solid var(--lx-accent); outline-offset: 1px; }
.action-menu__trigger[aria-expanded='true'] { background: var(--lx-surface-hover); color: var(--lx-text-primary); }
/* 文字触发器：宽度交给文案，高度仍压在同一行高里（标题栏条带只有 36px） */
.action-menu__trigger--text {
  width: auto;
  height: 1.5rem;
  padding: 0 0.5rem;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
}
/* 行内紧凑热区：与侧栏行里的置顶按钮同尺寸（16px 热区 / 12px 图标） */
.action-menu__trigger--sm {
  width: 1rem;
  height: 1rem;
  border-radius: 4px;
}
.action-menu__trigger--sm svg {
  width: 0.75rem;
  height: 0.75rem;
}
.action-menu__panel {
  position: fixed;
  z-index: 1000;
  display: flex;
  flex-direction: column;
  min-width: 10.5rem;
  padding: 0.25rem;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface-elevated);
  box-shadow: 0 10px 24px rgb(0 0 0 / 0.16);
  outline: none;
}
.action-menu__item {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 0.375rem 0.625rem;
  border: 0;
  border-radius: var(--lx-radius-sm, 6px);
  background: transparent;
  color: var(--lx-text-primary);
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}
.action-menu__item:hover,
.action-menu__item[data-active='true'] {
  background: var(--lx-surface-hover);
  outline: none;
}
.action-menu__item.is-disabled {
  color: var(--lx-text-tertiary);
  cursor: not-allowed;
}
/* 分隔线用边框画：独立 separator 元素会被读屏当成一个可聚焦前的空节点，还会被上下键扫到 */
.action-menu__item.has-separator {
  margin-top: 0.25rem;
  padding-top: 0.5rem;
  border-top: 1px solid var(--lx-border-subtle);
}
.action-menu__hint {
  font-size: 11px;
  color: var(--lx-text-tertiary);
}
</style>
