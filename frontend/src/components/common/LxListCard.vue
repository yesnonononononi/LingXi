<script setup lang="ts">
import {computed} from 'vue';

/**
 * 设置页列表卡片外壳：外框 + 头部插槽 + 内容插槽 + 操作条插槽。
 *
 * 存在的理由：AgentsTab / TeamsTab / ModelsTab / PluginsTab 各自抄了一遍
 * `rounded-2xl border ... transition-all` 的外框样式，想统一一下卡片底色或 hover 边框
 * 得改多处，还容易漏。
 *
 * 分区契约（也是「条目别乱飞」的根因修复）：
 * - `#header`：标题行，只放名称与状态，`flex-wrap` 换行只发生在同类元素之间；
 * - 默认插槽：描述 / 端点 / 元信息，按调用方自己的节奏排；
 * - `#actions`：操作条，**独立成行右对齐**（带分隔线）。操作数 ≥3 的卡片必须用它，
 *   别把按钮塞回标题行 —— 那正是窄容器里徽标与按钮互相挤压变形的来源。
 *
 * 不猜业务样式：外框配色只有「普通 / 高亮（选中）」两档，其余由调用方给内容。
 * 明暗差异一律交给 `dark:` 变体 + 主题令牌，**不再收 `isDark` prop**。
 */
const props = withDefaults(
  defineProps<{
    /** 高亮态：用于多选列表里的「已勾选」卡片 */
    highlight?: boolean;
    /** 根元素标签，保留语义化（如 ul 下的 li、分组卡片的 section） */
    as?: 'div' | 'section' | 'li';
    /** 贴边模式：去掉默认内边距并裁剪圆角，适用于内部自带全宽分隔线的分组卡片（如 ModelsTab） */
    flush?: boolean;
  }>(),
  {highlight: false, as: 'div', flush: false}
);

// 普通态卡片与弹窗底色同源（亮白 / 暗黑），靠 1px 描边 + 投影拉开层次：
// 旧写法用 canvas-subtle/surface-hover 压在弹窗底上，整列卡片发灰、像被蒙了一层。
const surfaceClass = computed(() =>
  props.highlight
    ? 'bg-lx-accent-soft/60 border-lx-accent shadow-lx-1 dark:bg-lx-info/[0.08] dark:border-lx-info/50 dark:shadow-lx-glow-accent'
    : 'bg-lx-surface border-lx-border shadow-lx-1 hover:border-lx-border-strong hover:shadow-lx-2 dark:bg-lx-canvas dark:border-lx-border-subtle dark:hover:border-lx-border-strong dark:shadow-lx-2'
);
</script>

<template>
  <component
    :is="as"
    class="rounded-2xl border transition-all"
    :class="[flush ? 'overflow-hidden' : 'px-4 py-3.5', surfaceClass]"
  >
    <slot name="header" />
    <slot />
    <div
      v-if="$slots.actions"
      data-lx-card-actions
      class="mt-3 flex flex-wrap items-center justify-end gap-1 border-t pt-2.5 border-lx-border dark:border-lx-border-subtle"
    >
      <slot name="actions" />
    </div>
  </component>
</template>
