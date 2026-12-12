<script setup lang="ts">
/**
 * 通用骨架屏占位组件。
 *
 * <p>统一承载各面板与列表在首屏或切换加载期间的骨架占位，避免业务页面各自拼写
 * shimmer 关键帧或结构不统一的占位块。所有纯装饰条带均标记 `aria-hidden="true"`，
 * 需要向辅助技术提供简短说明时通过 `label` 渲染屏幕阅读器可见文案。</p>
 */

import {computed} from 'vue';

export type LxSkeletonVariant =
  | 'lines'
  | 'cards'
  | 'list'
  | 'chat'
  | 'code'
  | 'tree'
  | 'form'
  | 'settings'
  | 'grid';

const props = withDefaults(defineProps<{
  /** 骨架布局形态，匹配目标区域真实结构。 */
  variant?: LxSkeletonVariant;
  /** 重复项数量；未传入时按 variant 取默认行数/卡片数。 */
  rows?: number;
  /** 紧凑模式：用于窄抽屉、翻页条与下拉子菜单。 */
  compact?: boolean;
  /** 可选无障碍状态文案；非空时附带屏幕阅读器可读文本与 status 语义。 */
  label?: string;
}>(), {
  variant: 'lines',
  compact: false,
  label: '',
});

const DEFAULT_ROWS: Record<LxSkeletonVariant, number> = {
  chat: 2,
  cards: 3,
  list: 4,
  grid: 4,
  code: 8,
  tree: 7,
  form: 2,
  settings: 2,
  lines: 3,
};

const CODE_WIDTHS = ['62%', '84%', '48%', '76%', '35%', '90%', '58%', '70%'] as const;
const TREE_DEPTHS = [0, 1, 1, 2, 1, 0, 1] as const;
const TREE_WIDTHS = ['42%', '56%', '68%', '52%', '46%', '38%', '64%'] as const;
const LINE_WIDTHS = ['w-full', 'w-11/12', 'w-3/5', 'w-5/6', 'w-2/3'] as const;

const count = computed(() => {
  const fallback = DEFAULT_ROWS[props.variant];
  if (typeof props.rows !== 'number' || !Number.isFinite(props.rows) || props.rows < 1) {
    return fallback;
  }
  return Math.floor(props.rows);
});
</script>

<template>
  <div
    data-testid="lx-skeleton"
    :data-skeleton-variant="variant"
    :role="label ? 'status' : undefined"
    aria-busy="true"
  >
    <span v-if="label" class="sr-only">{{ label }}</span>

    <!-- 对话消息流骨架：用户右气泡与助手左块交替，贴合真实聊天列布局 -->
    <div v-if="variant === 'chat'" :class="compact ? 'space-y-3' : 'space-y-5'" aria-hidden="true">
      <template v-if="compact && count === 1">
        <div class="space-y-2 rounded-2xl border border-lx-border-faint bg-lx-surface/60 px-3.5 py-2.5">
          <div class="lx-skeleton h-2.5 w-20" />
          <div class="lx-skeleton h-3 w-4/5" />
          <div class="lx-skeleton h-3 w-1/2" />
        </div>
      </template>
      <template v-else>
        <div v-for="index in count" :key="index" :class="compact ? 'space-y-3' : 'space-y-4'">
          <div class="flex justify-end">
            <div
              :class="[
                'rounded-2xl border border-lx-border-faint bg-lx-surface/70 px-3.5 py-2.5 space-y-2',
                index % 2 === 1 ? (compact ? 'w-3/4' : 'w-[52%]') : (compact ? 'w-3/5' : 'w-[38%]'),
              ]"
            >
              <div class="lx-skeleton h-3 w-full" />
              <div v-if="index % 2 === 1" class="lx-skeleton h-3 w-2/3" />
            </div>
          </div>
          <div class="space-y-2.5">
            <div class="lx-skeleton h-2.5 w-20" />
            <div class="lx-skeleton h-3 w-full" />
            <div class="lx-skeleton h-3 w-11/12" />
            <div class="lx-skeleton h-3 w-3/5" />
          </div>
        </div>
      </template>
    </div>

    <!-- 卡片列表骨架：设置页模型 / Agent / 团队 / MCP / 插件 / 定时任务列表 -->
    <div v-else-if="variant === 'cards'" :class="compact ? 'space-y-2' : 'space-y-3'" aria-hidden="true">
      <div
        v-for="index in count"
        :key="index"
        :class="[
          'rounded-2xl border border-lx-border-subtle bg-lx-surface',
          compact ? 'p-3 space-y-2' : 'p-4 space-y-2.5',
        ]"
      >
        <div class="flex items-center justify-between gap-3">
          <div class="lx-skeleton h-3.5 w-1/3" />
          <div class="lx-skeleton h-4 w-14 rounded-full" />
        </div>
        <div class="lx-skeleton h-2.5 w-full" />
        <div class="lx-skeleton h-2.5 w-2/3" />
      </div>
    </div>

    <!-- 轻量列表行骨架：嵌入已有边框容器或下拉子菜单 -->
    <div
      v-else-if="variant === 'list'"
      :class="compact ? 'space-y-1.5 px-2 py-1.5' : 'space-y-2.5 p-3'"
      aria-hidden="true"
    >
      <div
        v-for="index in count"
        :key="index"
        class="flex items-center justify-between gap-3 rounded-lg py-1"
      >
        <div class="lx-skeleton h-3" :style="{ width: index % 2 === 1 ? '44%' : '34%' }" />
        <div class="lx-skeleton h-2.5" :style="{ width: index % 2 === 1 ? '28%' : '36%' }" />
      </div>
    </div>

    <!-- 网格卡片骨架：两列工具卡片选择器 -->
    <div v-else-if="variant === 'grid'" class="grid grid-cols-1 sm:grid-cols-2 gap-2" aria-hidden="true">
      <div
        v-for="index in count"
        :key="index"
        :class="[
          'rounded-lg border border-lx-border-subtle bg-lx-surface',
          compact ? 'p-1.5 space-y-1.5' : 'p-2.5 space-y-2',
        ]"
      >
        <div class="flex items-center justify-between gap-2">
          <div class="lx-skeleton h-3 w-1/2" />
          <div class="lx-skeleton h-3 w-10" />
        </div>
        <div class="lx-skeleton h-2.5 w-4/5" />
      </div>
    </div>

    <!-- 代码 / 差异 / 终端输出骨架：左侧行号 + 右侧错落代码条 -->
    <div v-else-if="variant === 'code'" class="space-y-2.5 py-2" aria-hidden="true">
      <div v-for="index in count" :key="index" class="flex items-center gap-3">
        <div class="lx-skeleton h-3 w-6 shrink-0" />
        <div
          class="lx-skeleton h-3"
          :style="{ width: CODE_WIDTHS[(index - 1) % CODE_WIDTHS.length] }"
        />
      </div>
    </div>

    <!-- 文件树骨架：按层级缩进模拟目录与文件行 -->
    <div v-else-if="variant === 'tree'" class="space-y-2 px-3 py-2" aria-hidden="true">
      <div
        v-for="index in count"
        :key="index"
        class="flex items-center gap-2 py-0.5"
        :style="{ paddingLeft: `${TREE_DEPTHS[(index - 1) % TREE_DEPTHS.length] * 14}px` }"
      >
        <div class="lx-skeleton h-3.5 w-3.5 shrink-0" />
        <div
          class="lx-skeleton h-3"
          :style="{ width: TREE_WIDTHS[(index - 1) % TREE_WIDTHS.length] }"
        />
      </div>
    </div>

    <!-- 表单配置骨架：模拟带标题、输入框与规则行的分组卡片 -->
    <div v-else-if="variant === 'form'" class="space-y-3" aria-hidden="true">
      <div
        v-for="index in count"
        :key="index"
        class="rounded-2xl border border-lx-border-subtle bg-lx-surface p-4 space-y-2.5"
      >
        <div class="lx-skeleton h-3 w-28" />
        <div v-if="index === 1" class="space-y-2">
          <div class="lx-skeleton h-2.5 w-full" />
          <div class="lx-skeleton h-2.5 w-4/5" />
        </div>
        <div v-else class="space-y-2.5">
          <div class="lx-skeleton h-8 w-full" />
          <div v-for="row in 3" :key="row" class="lx-skeleton h-6 w-full" />
        </div>
      </div>
    </div>

    <!-- 设置页面板骨架：顶部标签栏 + 标题分隔的配置组，贴合 tab 化后的真实结构 -->
    <div v-else-if="variant === 'settings'" class="space-y-5" aria-hidden="true">
      <div class="flex items-center justify-between gap-3 border-b border-lx-border-faint pb-2">
        <div class="flex items-center gap-1">
          <div class="lx-skeleton h-6 w-20 rounded-lg" />
          <div class="lx-skeleton h-6 w-14 rounded-lg" />
          <div class="lx-skeleton h-6 w-12 rounded-lg" />
        </div>
        <div class="lx-skeleton h-6 w-16 rounded-lg" />
      </div>
      <div v-for="index in count" :key="index" class="space-y-3">
        <div class="lx-skeleton h-3 w-24" />
        <div class="lx-skeleton h-2.5 w-2/3" />
        <div v-for="row in 2" :key="row" class="flex items-center justify-between gap-4">
          <div class="lx-skeleton h-3 w-2/5" />
          <div class="lx-skeleton h-8 w-52 shrink-0" />
        </div>
      </div>
    </div>

    <!-- 默认文本行骨架 -->
    <div v-else class="space-y-2" aria-hidden="true">
      <div
        v-for="index in count"
        :key="index"
        :class="['lx-skeleton h-3', LINE_WIDTHS[(index - 1) % LINE_WIDTHS.length]]"
      />
    </div>
  </div>
</template>
