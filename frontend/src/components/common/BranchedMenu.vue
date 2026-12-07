<script setup lang="ts">
import {
  CursorPointer01Icon,
  Download04Icon,
  Layers01Icon,
  Notification03Icon,
  PaintBoardIcon,
  Rocket01Icon,
  Settings02Icon,
  TextFontIcon
} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import {type Component, computed, type CSSProperties, onMounted, onUnmounted, ref, watch} from 'vue';

export interface BranchedMenuChild {
  value: string;
  label: string;
  icon?: IconArray | Component;
  raw?: any;
  children?: BranchedMenuChild[];
  expanded?: boolean;
  ownerSessionId?: string;
}

export interface BranchedMenuItem {
  label: string;
  value?: string;
  children?: BranchedMenuChild[];
  raw?: any;
}

export interface BranchedMenuProps {
  items?: BranchedMenuItem[];
  defaultOpen?: number | number[];
  defaultActive?: string;
  active?: string;
  openIndices?: number[];
  color?: string;
  accentColor?: string;
  lineColor?: string;
  width?: number;
  rowHeight?: number;
  indent?: number;
  trunk?: number;
  radius?: number;
  lineWidth?: number;
  fontSize?: number;
  drawDuration?: number;
  foldDuration?: number;
  className?: string;
}

const DEFAULT_ITEMS: BranchedMenuItem[] = [
  {
    label: 'Getting started',
    children: [
      { value: 'install', label: 'Installation', icon: Download04Icon as IconArray },
      { value: 'quick', label: 'Quick start', icon: Rocket01Icon as IconArray },
      { value: 'config', label: 'Configuration', icon: Settings02Icon as IconArray },
      { value: 'theming', label: 'Theming', icon: PaintBoardIcon as IconArray }
    ]
  },
  {
    label: 'Components',
    children: [
      { value: 'buttons', label: 'Buttons', icon: CursorPointer01Icon as IconArray },
      { value: 'typography', label: 'Typography', icon: TextFontIcon as IconArray },
      { value: 'overlays', label: 'Overlays', icon: Layers01Icon as IconArray },
      { value: 'toasts', label: 'Toasts', icon: Notification03Icon as IconArray }
    ]
  }
];

const PAD = 6;
const MARK = 16;

const toSet = (open: number | number[]) => new Set(Array.isArray(open) ? open : open >= 0 ? [open] : []);

const props = withDefaults(defineProps<BranchedMenuProps>(), {
  items: undefined,
  defaultOpen: 0,
  defaultActive: '',
  active: undefined,
  openIndices: undefined,
  color: undefined,
  accentColor: undefined,
  lineColor: undefined,
  width: 240,
  rowHeight: 36,
  indent: 40,
  trunk: 14,
  radius: 10,
  lineWidth: 1.2,
  fontSize: 14,
  drawDuration: 400,
  foldDuration: 300,
  className: ''
});

const emit = defineEmits<{
  select: [value: string, item: BranchedMenuChild | BranchedMenuItem];
  toggle: [index: number, open: boolean];
  toggleChild: [value: string, open: boolean];
  'update:active': [value: string];
}>();

const menuItems = computed(() => props.items ?? DEFAULT_ITEMS);
interface MenuRow {
  item: BranchedMenuChild;
  depth: number;
  parent: number | null;
}
const sectionRows = computed(() => menuItems.value.map(section => {
  const rows: MenuRow[] = [];
  const append = (items: BranchedMenuChild[], depth: number, parent: number | null) => {
    for (const item of items) {
      const index = rows.length;
      rows.push({item, depth, parent});
      if (item.expanded !== false) append(item.children ?? [], depth + 1, index);
    }
  };
  append(section.children ?? [], 0, null);
  return rows;
}));
const open = ref<Set<number>>(toSet(props.openIndices ?? props.defaultOpen));
const active = ref(
  props.active ??
    (props.defaultActive ||
      (menuItems.value.find((it, i) => it.children && toSet(props.defaultOpen).has(i))?.children?.[0]?.value ?? ''))
);

// 响应受控 active
watch(
  () => props.active,
  (val) => {
    if (val !== undefined && val !== active.value) {
      active.value = val;
    }
  }
);

// 响应受控 openIndices
watch(
  () => props.openIndices,
  (val) => {
    if (val !== undefined) {
      open.value = toSet(val);
    }
  }
);

const navRef = ref<HTMLElement | null>(null);
const markerRef = ref<HTMLSpanElement | null>(null);
const heads = ref<(HTMLButtonElement | null)[]>([]);
let resizeObserver: ResizeObserver | null = null;

const containsActive = (item: BranchedMenuChild): boolean => item.value === active.value || !!item.children?.some(containsActive);
const activeSection = computed(() => menuItems.value.findIndex(section => section.children?.some(containsActive)));
const markerShown = computed(() => activeSection.value >= 0 && open.value.has(activeSection.value));

const place = (glide: boolean) => {
  const m = markerRef.value;
  const el = heads.value[activeSection.value];
  if (!m) return;
  const on = markerShown.value && Boolean(el);
  if (!glide) m.style.transition = 'none';
  if (on && el) {
    m.style.top = `${el.offsetTop + (el.offsetHeight - MARK) / 2}px`;
  }
  m.toggleAttribute('data-on', Boolean(on));
  if (!glide) {
    void m.offsetHeight;
    m.style.transition = '';
  }
};

const bindMarker = () => {
  resizeObserver?.disconnect();
  place(true);
  let first = true;
  resizeObserver = new ResizeObserver(() => {
    if (first) {
      first = false;
      return;
    }
    place(false);
  });
  if (navRef.value) resizeObserver.observe(navRef.value);
};

onMounted(bindMarker);
onUnmounted(() => resizeObserver?.disconnect());
watch(
  () => [activeSection.value, markerShown.value, menuItems.value, props.fontSize, props.rowHeight],
  bindMarker,
  { flush: 'post' }
);

const select = (value: string, item: BranchedMenuChild | BranchedMenuItem) => {
  active.value = value;
  emit('select', value, item);
  emit('update:active', value);
};

/** 分区是否包含可展开子项；空数组表示无子项的空分区（非叶节点，也不可展开）。 */
const hasChildren = (item: BranchedMenuItem): boolean => Boolean(item.children?.length);

const toggle = (i: number) => {
  const item = menuItems.value[i];
  if (!item || !hasChildren(item)) return;
  const next = new Set(open.value);
  const isOpen = !next.has(i);
  if (isOpen) next.add(i);
  else next.delete(i);
  open.value = next;
  emit('toggle', i, isOpen);
};

const handleHeadClick = (item: BranchedMenuItem, i: number) => {
  // 区分有子项分区（切换展开）、无子项空分区（不展开也不触发叶节点选择）、叶节点（选中）。
  if (item.children) {
    if (item.children.length > 0) toggle(i);
    return;
  }
  select(item.value ?? item.label, item);
};

const r = computed(() => Math.min(props.radius, props.rowHeight / 2 - 2));
const rowY = (k: number) => PAD + k * props.rowHeight + props.rowHeight / 2;
const reach = (row: MenuRow, k: number) => {
  const x = props.trunk + row.depth * props.indent;
  const start = row.parent === null ? 0 : rowY(row.parent) + props.rowHeight / 2;
  return `M ${x} ${start} V ${rowY(k) - r.value} A ${r.value} ${r.value} 0 0 0 ${x + r.value} ${rowY(k)} H ${(row.depth + 1) * props.indent - 8}`;
};
const backgroundBranch = (rows: MenuRow[], row: MenuRow, k: number) => {
  const x = props.trunk + row.depth * props.indent;
  const start = row.parent === null ? 0 : rowY(row.parent) + props.rowHeight / 2;
  // 同级共用一段主干，避免半透明描边叠加后变亮。
  const trunk = rows.slice(k + 1).some(next => next.parent === row.parent) ? '' : `M ${x} ${start} V ${rowY(k) - r.value}`;
  return `${trunk} M ${x} ${rowY(k) - r.value} A ${r.value} ${r.value} 0 0 0 ${x + r.value} ${rowY(k)} H ${(row.depth + 1) * props.indent - 8}`;
};
const length = (row: MenuRow, k: number) => rowY(k) - r.value
  - (row.parent === null ? 0 : rowY(row.parent) + props.rowHeight / 2)
  + (Math.PI * r.value) / 2 + (props.indent - 8 - props.trunk - r.value);
const isActivePath = (rows: MenuRow[], index: number): boolean => {
  return containsActive(rows[index]!.item);
};

const isIconData = (icon: IconArray | Component): icon is IconArray => Array.isArray(icon);

/**
 * 根节点内联变量。
 *
 * <p><b>只有几何量常驻内联</b>：宽度、行高、缩进、线宽、动画时长属于组件布局，跟主题无关。</p>
 *
 * <p><b>颜色类变量（`--bm-ink` / `--bm-accent` / `--bm-line`）只在调用方显式传入时才内联</b>。
 * 内联样式优先级高于作者样式表，早前无条件内联导致纯资源扩展包无法用普通选择器换色，
 * 只能靠 `!important` 硬压——那不是能力，是缺陷。默认值下沉到样式表的
 * `nav[data-slot='tree-menu']`，随 `--lx-*` 语义令牌走，主题包按正常优先级即可覆盖。</p>
 */
const navStyle = computed(() => {
  const style: Record<string, string> = {
    '--bm-w': `${props.width}px`,
    '--bm-font': `${props.fontSize}px`,
    '--bm-row': `${props.rowHeight}px`,
    '--bm-indent': `${props.indent}px`,
    '--bm-line-w': String(props.lineWidth),
    '--bm-draw': `${props.drawDuration}ms`,
    '--bm-fold': `${props.foldDuration}ms`,
  };
  if (props.color) style['--bm-ink'] = props.color;
  if (props.accentColor) style['--bm-accent'] = props.accentColor;
  if (props.lineColor) style['--bm-line'] = props.lineColor;
  return style as CSSProperties;
});
</script>

<template>
  <nav
    ref="navRef"
    data-slot="tree-menu"
    class="before:top-2 before:bottom-0 before:left-0 before:absolute relative flex flex-col pl-3.5 before:rounded-[1px] w-full max-w-[min(var(--bm-w),100%)] before:content-[''] leading-[1.2] [color:var(--bm-ink)] [font-family:inherit] [font-size:var(--bm-font)] before:[background:linear-gradient(to_bottom,var(--bm-line)_0%,var(--bm-line)_55%,transparent_100%)]"
    :class="className"
    :style="navStyle"
  >
    <span
      ref="markerRef"
      class="-top-px left-0 z-[1] absolute opacity-0 data-[on]:opacity-100 rounded-[1px] w-0.5 h-4 [background:var(--bm-accent)] shadow-[0_0_6px_var(--bm-accent)] [transition:top_220ms_cubic-bezier(0.23,1,0.32,1),opacity_150ms_ease] motion-reduce:[transition:opacity_150ms_ease]"
      aria-hidden="true"
    />
    <div
      v-for="(item, i) in menuItems"
      :key="item.value ?? item.label"
      data-slot="tree-section"
      class="group/section flex flex-col w-full"
      :data-open="hasChildren(item) && open.has(i) ? '' : undefined"
    >
      <button
        :ref="el => { heads[i] = el as HTMLButtonElement | null; }"
        type="button"
        class="group/head flex items-center justify-between w-full bg-transparent m-0 py-[6px] px-1.5 rounded-lg border-0 outline-none font-medium text-left [color:var(--bm-muted)] [font-family:inherit] [font-size:calc(var(--bm-font)+1px)] [-webkit-tap-highlight-color:transparent] [transition:color_200ms_ease,background-color_150ms_ease] group-data-[open]/section:[color:var(--bm-ink)] data-[active]:[color:var(--bm-ink)] hover:[color:var(--bm-ink)] hover:bg-lx-surface-hover"
        :class="item.children && !item.children.length ? 'cursor-default' : 'cursor-pointer'"
        :aria-expanded="hasChildren(item) ? open.has(i) : undefined"
        :aria-current="!item.children && (item.value ?? item.label) === active ? 'true' : undefined"
        :data-active="!item.children && (item.value ?? item.label) === active ? '' : undefined"
        @click="handleHeadClick(item, i)"
      >
        <div class="flex items-center gap-2 min-w-0 flex-1 truncate">
          <slot name="header-prefix" :item="item" :index="i" :isOpen="hasChildren(item) && open.has(i)" />
          <slot name="header-label" :item="item" :index="i" :isOpen="hasChildren(item) && open.has(i)">
            <span class="truncate">{{ item.label }}</span>
          </slot>
        </div>
        <div class="flex items-center gap-1 shrink-0 ml-1" @click.stop>
          <slot name="header-actions" :item="item" :index="i" :isOpen="hasChildren(item) && open.has(i)" />
        </div>
      </button>

      <div
        v-if="hasChildren(item)"
        class="grid motion-reduce:transition-none [grid-template-rows:0fr] group-data-[open]/section:[grid-template-rows:1fr] [transition:grid-template-rows_var(--bm-fold)_cubic-bezier(0.23,1,0.32,1)]"
      >
        <div class="min-h-0 overflow-hidden w-full">
          <div
            class="box-border relative py-1.5 w-full overflow-hidden motion-reduce:transition-none [transition:height_var(--bm-fold)_cubic-bezier(0.23,1,0.32,1)]"
            :style="{ height: `${PAD * 2 + sectionRows[i]!.length * rowHeight}px` }"
          >
            <svg
              class="top-0 left-0 absolute opacity-0 group-data-[open]/section:opacity-100 overflow-visible pointer-events-none [transition:opacity_200ms_ease] group-data-[open]/section:[transition:opacity_250ms_ease_100ms]"
              :width="indent * (1 + Math.max(0, ...sectionRows[i]!.map(row => row.depth)))"
              :height="PAD * 2 + sectionRows[i]!.length * rowHeight"
              aria-hidden="true"
            >
              <path
                v-for="(row, k) in sectionRows[i]"
                :key="`line-${row.item.value}`"
                class="fill-none [stroke-linecap:round] [stroke-linejoin:round] [stroke-width:var(--bm-line-w)] [stroke:var(--bm-line)]"
                :d="backgroundBranch(sectionRows[i]!, row, k)"
              />
              <path
                v-for="(row, k) in sectionRows[i]"
                :key="`reach-${row.item.value}`"
                class="fill-none motion-reduce:transition-none [stroke-linecap:round] [stroke-linejoin:round] [stroke-width:var(--bm-line-w)] [stroke:var(--bm-accent)] [transition:stroke-dashoffset_var(--bm-draw)_cubic-bezier(0.23,1,0.32,1)]"
                :class="isActivePath(sectionRows[i]!, k) ? 'branched-menu-active-glow' : undefined"
                :d="reach(row, k)"
                :style="{
                  strokeDasharray: length(row, k),
                  strokeDashoffset: isActivePath(sectionRows[i]!, k) ? 0 : length(row, k)
                }"
              />
            </svg>
            <TransitionGroup tag="div" name="bm-row-move">
              <div
                v-for="{item: kid, depth} in sectionRows[i]"
                :key="kid.value"
                data-slot="tree-row"
                class="group/kid relative flex items-center w-full"
                :data-depth="depth"
              >
                <button v-if="kid.children?.length" type="button" data-testid="toggle-sub-sessions"
                  class="absolute z-10 flex h-5 w-[15px] items-center justify-center rounded hover:bg-lx-surface-hover cursor-pointer"
                  :style="{ left: `${(depth + 1) * indent}px` }" :aria-label="kid.label"
                  :aria-expanded="kid.expanded !== false"
                  @click.stop="emit('toggleChild', kid.value, kid.expanded === false)">
                  <svg class="h-3 w-3 transition-transform duration-200 motion-reduce:transition-none" :class="kid.expanded !== false ? 'rotate-90' : ''" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="m9 5 7 7-7 7" /></svg>
                </button>
                <button
                  type="button"
                  class="box-border flex items-center gap-2 bg-transparent m-0 py-0 pr-1.5 rounded-md border-0 outline-none w-full data-[active]:font-medium text-left cursor-pointer [height:var(--bm-row)] [padding-left:var(--bm-indent)] [color:var(--bm-muted)] [font-family:inherit] [-webkit-tap-highlight-color:transparent] [transition:color_200ms_ease,background-color_150ms_ease] hover:[color:var(--bm-ink)] hover:bg-lx-surface-hover data-[active]:[color:var(--bm-accent)]"
                  :aria-current="kid.value === active ? 'true' : undefined"
                  :data-active="kid.value === active ? '' : undefined"
                  :style="{ paddingLeft: `${(depth + 1) * indent}px` }"
                  :tabindex="open.has(i) ? 0 : -1"
                  @click="select(kid.value, kid)"
                >
                  <span v-if="kid.icon" class="inline-flex flex-none opacity-70 group-data-[active]/kid:opacity-100" :style="kid.children?.length ? {visibility: 'hidden'} : undefined"
                    :class="kid.value === active ? 'branched-menu-active-glow' : undefined" aria-hidden="true">
                    <HugeiconsIcon v-if="isIconData(kid.icon)" :icon="kid.icon" :size="15" :stroke-width="1.8" />
                    <component :is="kid.icon" v-else />
                  </span>
                  <slot name="item-label" :item="kid" :section="item" :active="kid.value === active">
                    <span class="whitespace-nowrap truncate flex-1"
                      :class="kid.value === active ? 'branched-menu-active-glow' : undefined">{{ kid.label }}</span>
                  </slot>
                  <div class="shrink-0 flex items-center ml-auto" @click.stop>
                    <slot name="item-actions" :item="kid" :section="item" :active="kid.value === active" />
                  </div>
                </button>
              </div>
            </TransitionGroup>
          </div>
        </div>
      </div>
    </div>
  </nav>
</template>

<style scoped>
/* 在省略裁剪之后生成光晕，避免文字阴影被切成矩形灰底。 */
.branched-menu-active-glow {
  filter: drop-shadow(0 0 4px color-mix(in srgb, var(--bm-accent) 45%, transparent));
}
/*
 * 行移动动画（TransitionGroup 的 move 类）：pin 之后会话滑到分组最前。
 *
 * <p>分支连线是 SVG path，按索引现算 `d`，重排时会立刻跳到新位置；行本身滑过去、
 * 线即时到位 —— 有线在画「树」的语汇里反而更清楚「这一行换了位置」，不做补偿动画。</p>
 */
.bm-row-move-move {
  transition: transform 260ms cubic-bezier(0.16, 1, 0.3, 1);
}
@media (prefers-reduced-motion: reduce) {
  .bm-row-move-move {
    transition: none;
  }
}
</style>
<style>
/*
 * 全局样式块：树形菜单的配色默认值。
 *
 * 刻意不放进 <style scoped>：scoped 会给选择器追加 [data-v-*] 属性，把默认值的优先级抬到
 * 跟主题包的普通选择器同一档，作者又得靠 !important 抢回去。这里用最低优先级的
 * `nav[data-slot='tree-menu']` 声明，任何 `[data-slot=...] nav` 形态的主题包选择器都能自然覆盖，
 * 同时不会污染页面上其它 <nav>。
 *
 * 内联样式仍然高于这里：调用方显式传 color / accentColor / lineColor 时，
 * navStyle 会把它写进内联变量，优先级照旧最高。
 */
nav[data-slot='tree-menu'] {
  /* 默认值刻意锚到与原先硬编码值视觉等价的语义令牌，避免主题令牌化顺带改变观感 */
  --bm-ink: var(--lx-text-muted);
  --bm-accent: var(--lx-text-primary);
  --bm-line: var(--lx-border-subtle);
  --bm-muted: color-mix(in srgb, var(--bm-ink) 55%, transparent);
}
</style>

