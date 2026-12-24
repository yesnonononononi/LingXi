<script setup lang="ts">
/**
 * 活动热力图的 SVG 网格。
 *
 * <p><b>为什么是 SVG 而不是 div grid</b>：一年最多 378 个格子，div 方案要么每格挂监听（378 个），
 * 要么依赖 CSS grid 的自动换行——而「按周成列、按星期成行」这种双向约束在 grid 里要写一堆
 * `grid-auto-flow: column` 的补丁。SVG 用绝对坐标一次成型，hit-test 交给一个事件委托。</p>
 *
 * <p><b>年首/年尾补位格</b>：{@link buildHeatmapLayout} 会生成属于上一年/下一年的格子，它们
 * 不属于查询范围。这里直接<b>不渲染</b>——不是给 level 0。给 0 会让用户以为自己那几天零活动。</p>
 */

import {computed, nextTick, ref} from 'vue';
import {t, useI18n} from '../../i18n';
import type {HeatmapCell, HeatmapGranularity, HeatmapLayout, HeatmapWeekStart} from '../../utils/activityHeatmap';
import {resolveHeatmapLevel, resolveWeekBounds} from '../../utils/activityHeatmap';
import {formatCompactCount} from '../../utils/tokenUsageFormat';

const props = withDefaults(defineProps<{
  layout: HeatmapLayout;
  /**
   * 日期 → 当前档位下的取值（单日 / 整列合计 / 年初至今累计）。
   *
   * <p>为什么是「取值」而不是「当天用量」：三档的差别只在于每个格子读什么数，
   * 分档与配色逻辑一模一样。让网格自己按档位再算一遍合计，就会出现
   * 「颜色按 A 算、浮层按 B 算」的分叉。</p>
   */
  values: ReadonlyMap<string, number>;
  thresholds: readonly number[];
  /** 当前档位，只影响浮层措辞（单日 / 周区间 / 年初至今）。 */
  granularity: HeatmapGranularity;
  /** 周起始日：影响左侧周一/三/五行号对齐。 */
  weekStartsOn?: HeatmapWeekStart;
}>(), {
  weekStartsOn: 'SUNDAY',
});

/** 单元格边长、间距与圆角（对齐 GitHub 的 10/2/2 视觉节奏）。 */
const CELL = 10;
const GAP = 2;
const RADIUS = 2;
const PITCH = CELL + GAP;
/** 左侧星期标签列宽。 */
const LABEL_WIDTH = 26;
/** 顶部月份标签行高。 */
const MONTH_ROW = 14;
const WEEKDAY_LABEL_SIZE = 9;

const {locale} = useI18n();

/** 只保留属于本年的格子：补位格渲染成 0 会被读成「那天没活动」。 */
const visibleCells = computed<HeatmapCell[]>(() => {
  const cells: HeatmapCell[] = [];
  for (const week of props.layout.weeks) {
    for (const cell of week) {
      if (cell.inYear) {
        cells.push(cell);
      }
    }
  }
  return cells;
});

const svgWidth = computed(() => LABEL_WIDTH + props.layout.columnCount * PITCH - GAP);
const svgHeight = computed(() => MONTH_ROW + 7 * PITCH - GAP);

const cellX = (column: number): number => LABEL_WIDTH + column * PITCH;
const cellY = (row: number): number => MONTH_ROW + row * PITCH;

/** 星期标签只标周一/三/五：7 行全标会在 10px 的行距里挤成一团。 */
const weekdayLabels = computed(() => {
  const offset = props.weekStartsOn === 'MONDAY' ? 0 : 1;
  return [
    {row: 0 + offset, text: t('activity.weekdayMon')},
    {row: 2 + offset, text: t('activity.weekdayWed')},
    {row: 4 + offset, text: t('activity.weekdayFri')},
  ];
});

const monthFormatter = computed(() => new Intl.DateTimeFormat(locale.value, {month: 'short'}));

const monthLabels = computed(() => props.layout.months.map((label) => ({
  column: label.column,
  // 年份取 2024（闰年）以保证 2 月存在；只取月份名，年份本身不参与展示。
  text: monthFormatter.value.format(new Date(Date.UTC(2024, label.month - 1, 1))),
  month: label.month,
})));

/**
 * 档位 → 令牌类。颜色一律走 `--lx-heat-*` 生成的工具类，组件里不出现任何色值。
 */
const LEVEL_CLASS: readonly string[] = [
  'fill-lx-heat-empty',
  'fill-lx-heat-low',
  'fill-lx-heat-mid',
  'fill-lx-heat-high',
  'fill-lx-heat-max',
];

const cellClass = (cell: HeatmapCell): string => {
  const value = props.values.get(cell.day);
  const level = resolveHeatmapLevel(value ?? 0, props.thresholds);
  return LEVEL_CLASS[level] as string;
};

interface TooltipState {
  visible: boolean;
  left: number;
  top: number;
  text: string;
}

const tooltip = ref<TooltipState>({visible: false, left: 0, top: 0, text: ''});
/** 浮层节点：贴到视口右/下边界时要按它的实际宽度夹住，否则会被裁掉。 */
const tooltipEl = ref<HTMLElement | null>(null);

/** 把浮层夹回视口内（调用前浮层已渲染，offsetWidth 有效）。 */
const clampTooltipIntoViewport = (left: number, top: number): void => {
  const el = tooltipEl.value;
  if (!el) return;
  const maxLeft = Math.max(8, window.innerWidth - el.offsetWidth - 8);
  const maxTop = Math.max(8, window.innerHeight - el.offsetHeight - 8);
  tooltip.value = {...tooltip.value,
    left: Math.min(Math.max(8, left), maxLeft),
    top: Math.min(Math.max(8, top), maxTop),
  };
};

/** 年初那天：累计档的区间起点。用排布结果取，避免拿前端时钟拼一个年份。 */
const yearStartDay = computed(() => resolveWeekBounds(props.layout, 0)?.first ?? '');

/**
 * 浮层措辞按档位切换。
 *
 * <p>「每周」必须给出周首尾日：格子上没有任何文字，「这 6 千万是哪一周的」只能靠浮层回答。
 * 「累计总量」要给区间起点，否则用户会把它当成那一周的用量。</p>
 */
const buildTooltipText = (day: string, column: string | undefined, tokens: number): string => {
  const count = formatCompactCount(tokens, locale.value);
  const parsedColumn = column === undefined ? Number.NaN : Number(column);
  const bounds = Number.isInteger(parsedColumn) ? resolveWeekBounds(props.layout, parsedColumn) : null;
  if (props.granularity === 'week' && bounds) {
    return t('activity.tooltipWeek', {from: bounds.first, to: bounds.last, count});
  }
  if (props.granularity === 'cumulative' && bounds) {
    return t('activity.tooltipCumulative', {from: yearStartDay.value, to: bounds.last, count});
  }
  return t('activity.tooltip', {date: day, count});
};

/**
 * 事件委托：整个网格只挂一个 mouseover。
 *
 * <p>用 mouseover 而不是 mousemove，避免鼠标每动一像素就重算一次 DOM；
 * 从 `<rect>` 移到 `<svg>` 空白处时 target 没有 data-day，直接收起浮层。</p>
 */
const handleMouseOver = (event: MouseEvent): void => {
  const target = event.target as SVGRectElement | null;
  const day = target?.dataset?.day;
  if (!day) {
    tooltip.value.visible = false;
    return;
  }
  // 索引里没有 → 这天确实 0 用量；tooltip 仍要显示原始数值，不能只显示档位。
  const tokens = props.values.get(day) ?? 0;
  const left = event.clientX + 12;
  const top = event.clientY - 30;
  tooltip.value = {
    visible: true,
    left,
    top,
    // 数值走紧凑记法：一天的用量动辄七位数，原始数字会把浮层撑成一条横幅。
    text: buildTooltipText(day, target?.dataset?.column, tokens),
  };
  // 浮层尺寸只有渲染后才知道，下一拍再夹一次：11月12月的格子贴着右边界。
  void nextTick(() => clampTooltipIntoViewport(left, top));
};

const hideTooltip = (): void => {
  tooltip.value.visible = false;
};
</script>

<template>
  <div class="relative">
    <svg
      :width="svgWidth"
      :height="svgHeight"
      :viewBox="`0 0 ${svgWidth} ${svgHeight}`"
      role="img"
      :aria-label="t('activity.title')"
      data-role="activity-heatmap-grid"
      @mouseover="handleMouseOver"
      @mouseleave="hideTooltip"
    >
      <g class="fill-lx-faint" :font-size="WEEKDAY_LABEL_SIZE">
        <text
          v-for="label in weekdayLabels"
          :key="label.row"
          :x="0"
          :y="cellY(label.row) + CELL"
          data-role="activity-weekday-label"
        >{{ label.text }}</text>
      </g>

      <g class="fill-lx-faint" :font-size="WEEKDAY_LABEL_SIZE">
        <text
          v-for="label in monthLabels"
          :key="label.month"
          :x="cellX(label.column)"
          :y="MONTH_ROW - 4"
          data-role="activity-month-label"
        >{{ label.text }}</text>
      </g>

      <rect
        v-for="cell in visibleCells"
        :key="cell.day"
        :x="cellX(cell.column)"
        :y="cellY(cell.row)"
        :width="CELL"
        :height="CELL"
        :rx="RADIUS"
        :class="cellClass(cell)"
        :data-day="cell.day"
        :data-column="cell.column"
        data-role="activity-cell"
      />
    </svg>

    <Teleport to="body">
      <div
        v-if="tooltip.visible"
        ref="tooltipEl"
        class="pointer-events-none fixed z-50 rounded-md border border-lx-border bg-lx-surface-elevated px-2 py-1 text-lx-fs-sm text-lx-primary shadow-lg"
        :style="{left: `${tooltip.left}px`, top: `${tooltip.top}px`}"
        data-role="activity-tooltip"
      >{{ tooltip.text }}</div>
    </Teleport>
  </div>
</template>
