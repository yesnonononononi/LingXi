<script setup lang="ts">
/**
 * 全站唯一的右键菜单。
 *
 * <p>既负责监听（document 上的 contextmenu）也负责渲染（Teleport 浮层），
 * 因为这两件事必须成对存在：少一个监听就少一个菜单，多一份监听就会弹出两份。
 * 规则与状态见 {@link ../../utils/contextMenu} 与 {@link ../../composables/useContextMenu}。</p>
 *
 * <p>浮层默认挂到 body；落点在模态 dialog 内时改挂进那个 dialog（见 {@link mountTarget}），
 * 否则 body 里的节点随文档一起被 `showModal()` 判定为 inert —— 看得见也点不到。</p>
 *
 * <p>但它**同时必须是 top layer 的 popover**（`popover="manual"` + `showPopover()`）。只挂进 dialog
 * 不够：dialog 自己带了 `overflow: auto` / `transform`，`position: fixed` 的子节点会被当成它的局部坐标
 * 并被它的边界裁掉 —— 图片预览那种小对话框上右键，菜单只露一半就是这个原因。进了 top layer 之后
 * 坐标重新按视口解释，也就不会再被任何祖先裁切。</p>
 *
 * <p>三个不能动的细节：① 菜单本身用 `pointerdown.prevent` 吞掉按下，否则输入框失焦、
 * 粘贴会落空；② 先检查 `event.defaultPrevented` 让 Monaco 等自带菜单的区域先声明主权，
 * 其余落点一律 `preventDefault` 禁用浏览器原生右键菜单（无可用命令时不弹空菜单）；
 * ③ 坐标必须实测后夹取，右键点在屏幕右下角时菜单不会跑到视口外。</p>
 */
import {computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch} from 'vue';
import {t} from '../../i18n';
import {useContextMenu} from '../../composables/useContextMenu';
import {useAnchoredMenu} from '../../composables/useAnchoredMenu';

const {state, openTextMenu, closeTextMenu, runMenuCommand} = useContextMenu();

/** 菜单打开时的高亮项下标（-1 表示没有高亮）。 */
const activeIndex = ref(-1);
/** 当前展开二级菜单的一级项下标（-1 表示未展开）。 */
const openSubmenuIndex = ref(-1);
/** 二级菜单内当前高亮的子项下标（-1 表示未高亮）。 */
const activeSubIndex = ref(-1);
/** 二级菜单是否因贴近视口右侧而向左翻转展开。 */
const submenuFlipLeft = ref(false);

const items = computed(() => state.items);

/**
 * 浮层挂载容器：落在模态 dialog 里的右键挂进那个 dialog。
 *
 * <p>`dialog.showModal()` 的元素在浏览器顶层（top layer），挂在 body 的浮层会被它整个盖住 ——
 * 菜单看得见与否是次要的，关键是点不到。默认仍是 body，文本菜单行为逐字节不变。</p>
 */
const mountTarget = computed<string | HTMLElement>(() => state.mountTarget ?? 'body');

/** 菜单打开时高亮第一项；菜单里只有可用命令，所以恒为 0（空菜单不会打开）。 */
const initialActiveIndex = (): number => (items.value.length ? 0 : -1);

const SUBMENU_MIN_WIDTH = 136;

const menuRef = useTemplateRef<HTMLElement>('menuRef');
const {position, settlePosition} = useAnchoredMenu({
  menuRef,
  anchor: () => ({x: state.x, y: state.y}),
  onClose: closeTextMenu,
  // 二级菜单靠右展开，右侧放不下就翻到左侧：判据用夹取后的落点，不是原始右键坐标
  onClamped: measured => {
    submenuFlipLeft.value = measured.position.x + measured.width + SUBMENU_MIN_WIDTH + 8 > measured.viewport.width;
  },
});

/**
 * 把浮层送进 top layer。
 *
 * <p>必须早于测量：还没 `showPopover()` 的 popover 元素是 `display: none`，量出来的宽高全是 0，
 * 夹取坐标就会按 0 尺寸算，菜单反而贴到屏幕边上。</p>
 */
const showMenuPopover = (): void => {
  const element = menuRef.value;
  if (!element || element.matches(':popover-open')) {
    return;
  }
  element.showPopover();
};

watch(
  () => [state.open, state.x, state.y] as const,
  async ([open]) => {
    openSubmenuIndex.value = -1;
    activeSubIndex.value = -1;
    if (!open) {
      return;
    }
    position.value = {x: state.x, y: state.y};
    activeIndex.value = initialActiveIndex();
    await nextTick();
    showMenuPopover();
    await settlePosition();
  },
  {immediate: true}
);

/** 打开菜单；落点无可用命令时一并禁用浏览器原生右键菜单，避免露出刷新/打印/检查等网页项。 */
const handleContextMenu = (event: MouseEvent): void => {
  // 自带菜单的组件（Monaco、代码预览）会先 preventDefault，这里让位，不叠两层菜单
  if (event.defaultPrevented) {
    return;
  }
  event.preventDefault();
  if (!openTextMenu(event)) {
    closeTextMenu();
  }
};

/** 滚轮/失焦都关闭：只响应用户主动滚轮或触控板手势，避免流式渲染、布局变化或程序吸底触发的 scroll 反复隐藏菜单。 */
const handleDismiss = (): void => {
  if (state.open) {
    closeTextMenu();
  }
};

const handleItemMouseEnter = (index: number): void => {
  activeIndex.value = index;
  const item = items.value[index];
  if (item?.children?.length) {
    openSubmenuIndex.value = index;
    activeSubIndex.value = -1;
  } else {
    openSubmenuIndex.value = -1;
    activeSubIndex.value = -1;
  }
};

const handleItemClick = (index: number): void => {
  const item = items.value[index];
  if (!item) return;
  if (item.children?.length) {
    openSubmenuIndex.value = index;
    activeSubIndex.value = 0;
    return;
  }
  runMenuCommand(item.command);
};

const moveActive = (step: number): void => {
  const openItem = openSubmenuIndex.value >= 0 ? items.value[openSubmenuIndex.value] : null;
  if (openItem?.children?.length && activeSubIndex.value >= 0) {
    const subCount = openItem.children.length;
    activeSubIndex.value = (activeSubIndex.value + step + subCount) % subCount;
    return;
  }
  const count = items.value.length;
  if (!count) {
    return;
  }
  activeIndex.value = (activeIndex.value + step + count) % count;
  openSubmenuIndex.value = -1;
  activeSubIndex.value = -1;
};

/**
 * 菜单打开期间接管键盘。
 *
 * <p>必须挂在**捕获阶段**并阻断传播：菜单打开时焦点仍留在原输入框里（否则粘贴落空），
 * 而聊天输入框的 Enter 会直接发送消息 —— 不拦的话「按回车确认菜单项」会顺带把消息发出去。</p>
 */
const handleKeydown = (event: KeyboardEvent): void => {
  if (!state.open) {
    return;
  }
  // Esc 由 useAnchoredMenu 接管（它在 window 捕获阶段 stopPropagation，事件到不了本监听）
  if (event.key === 'ArrowRight') {
    const item = items.value[activeIndex.value];
    if (item?.children?.length) {
      event.preventDefault();
      event.stopPropagation();
      openSubmenuIndex.value = activeIndex.value;
      activeSubIndex.value = 0;
    }
    return;
  }
  if (event.key === 'ArrowLeft') {
    if (openSubmenuIndex.value >= 0) {
      event.preventDefault();
      event.stopPropagation();
      openSubmenuIndex.value = -1;
      activeSubIndex.value = -1;
    }
    return;
  }
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault();
    event.stopPropagation();
    moveActive(event.key === 'ArrowDown' ? 1 : -1);
    return;
  }
  if (event.key === 'Enter') {
    const openItem = openSubmenuIndex.value >= 0 ? items.value[openSubmenuIndex.value] : null;
    if (openItem?.children?.length && activeSubIndex.value >= 0) {
      const subItem = openItem.children[activeSubIndex.value];
      if (!subItem) return;
      event.preventDefault();
      event.stopPropagation();
      runMenuCommand(subItem.command);
      return;
    }
    const item = items.value[activeIndex.value];
    if (!item) {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
    handleItemClick(activeIndex.value);
  }
};

onMounted(() => {
  document.addEventListener('contextmenu', handleContextMenu);
  document.addEventListener('keydown', handleKeydown, true);
  window.addEventListener('blur', handleDismiss);
  window.addEventListener('wheel', handleDismiss, {capture: true, passive: true});
});

onBeforeUnmount(() => {
  document.removeEventListener('contextmenu', handleContextMenu);
  document.removeEventListener('keydown', handleKeydown, true);
  window.removeEventListener('blur', handleDismiss);
  window.removeEventListener('wheel', handleDismiss, {capture: true});
});

/**
 * 菜单项配色。
 *
 * <p>一律用语义令牌（`lx-*`），不写死 zinc/black —— 换主题包时菜单跟着走，
 * 也不用在中英文之外再维护一套明暗分支。</p>
 */
const itemClass = (active: boolean): string[] => [
  'w-full px-3 py-1.5 rounded-lx-sm text-left text-xs leading-[18px] transition-colors select-none border-0 cursor-pointer text-lx-secondary flex items-center justify-between gap-3 whitespace-nowrap',
  active ? 'bg-lx-surface-selected' : 'bg-transparent',
];
</script>

<template>
  <Teleport :to="mountTarget">
    <div
      v-if="state.open"
      ref="menuRef"
      role="menu"
      aria-orientation="vertical"
      data-slot="context-menu"
      popover="manual"
      class="lx-context-menu fixed z-[1000] flex flex-col gap-0.5 min-w-[8.5rem] rounded-lx-md border p-1 lx-material-popover border-lx-border-strong dark:border-transparent overflow-visible"
      :style="{left: position.x + 'px', top: position.y + 'px'}"
      @pointerdown.prevent
      @contextmenu.prevent
    >
      <div
        v-for="(item, index) in items"
        :key="item.command"
        class="relative"
        @mouseenter="handleItemMouseEnter(index)"
      >
        <button
          type="button"
          role="menuitem"
          :aria-haspopup="item.children?.length ? 'menu' : undefined"
          :aria-expanded="item.children?.length ? openSubmenuIndex === index : undefined"
          :data-command="item.command"
          :class="itemClass(index === activeIndex)"
          @click="handleItemClick(index)"
        >
          <span>{{ t(`contextMenu.${item.command}`) }}</span>
          <svg
            v-if="item.children?.length"
            viewBox="0 0 16 16"
            fill="none"
            class="h-3.5 w-3.5 shrink-0 text-lx-muted"
            aria-hidden="true"
          >
            <path
              d="M6 3.5L10.5 8L6 12.5"
              stroke="currentColor"
              stroke-width="1.5"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </button>

        <!-- 二级子菜单（默认靠右展开，贴近视口右侧时自动向左翻转） -->
        <div
          v-if="item.children?.length && openSubmenuIndex === index"
          role="menu"
          aria-orientation="vertical"
          data-slot="context-submenu"
          :class="[
            'absolute -top-1 z-[1001] flex flex-col gap-0.5 min-w-[7.5rem] rounded-lx-md border p-1 lx-material-popover border-lx-border-strong dark:border-transparent',
            submenuFlipLeft ? 'right-[calc(100%+4px)]' : 'left-[calc(100%+4px)]',
          ]"
        >
          <!-- 跨越 4px 间隙的隐形悬停桥，避免鼠标移入子菜单瞬间误关 -->
          <span
            aria-hidden="true"
            :class="[
              'absolute top-0 bottom-0 w-2',
              submenuFlipLeft ? '-right-2' : '-left-2',
            ]"
          />
          <button
            v-for="(sub, subIndex) in item.children"
            :key="sub.command"
            type="button"
            role="menuitem"
            :data-command="sub.command"
            :class="itemClass(subIndex === activeSubIndex)"
            @mouseenter="activeSubIndex = subIndex"
            @click.stop="runMenuCommand(sub.command)"
          >{{ t(`contextMenu.${sub.command}`) }}</button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
/*
 * popover 的 UA 默认样式是「inset: 0 + margin: auto」——那是把浮层居中用的，
 * 会把下面 left/top 的内联坐标顶掉。这里让位，位置只由 left/top 决定。
 */
.lx-context-menu {
  inset: auto;
  margin: 0;
}
</style>
