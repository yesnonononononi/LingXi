<script setup lang="ts">
import {nextTick, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import {t, useI18n} from '../../i18n';
import {
  buildDayUsageIndex,
  buildHeatmapLayout,
  resolveHeatmapLevel,
  resolveHeatmapThresholds,
  type HeatmapWeekStart,
} from '../../utils/activityHeatmap';
import {
  formatCompactCount,
  formatDays,
  formatDuration,
  localIsoDay,
  resolveBreakdownItemLabel,
} from '../../utils/tokenUsageFormat';
import type {DailyTokenUsageVO} from '../../types/dailyTokenUsage';
import type {HeatmapPalette, TokenUsageBreakdownVO, TokenUsageSummaryVO} from '../../types/tokenUsage';

const props = defineProps<{
  open: boolean;
  summary: TokenUsageSummaryVO | null;
  series: DailyTokenUsageVO | null;
  breakdown: TokenUsageBreakdownVO | null;
  weekStartsOn: HeatmapWeekStart;
  palette: HeatmapPalette;
  includeAutomation: boolean;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
}>();

const {locale} = useI18n();
const canvasRef = ref<HTMLCanvasElement | null>(null);

const PALETTE_COLORS: Record<HeatmapPalette, readonly [string, string, string, string, string]> = {
  BLUE: ['#ebedf0', '#b6e3ff', '#54aeff', '#218bff', '#0969da'],
  GREEN: ['#ebedf0', '#bbf7d0', '#4ade80', '#16a34a', '#15803d'],
  GRAY: ['#ebedf0', '#d4d4d8', '#a1a1aa', '#52525b', '#18181b'],
};

function drawRoundedRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
): void {
  ctx.beginPath();
  ctx.roundRect(x, y, w, h, r);
  ctx.closePath();
}

function renderCard(): void {
  const canvas = canvasRef.value;
  if (!canvas) return;
  const width = 1200;
  const height = 630;
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  const activeLocale = locale.value;
  const colors = PALETTE_COLORS[props.palette] ?? PALETTE_COLORS.BLUE;

  // 背景画布
  ctx.fillStyle = '#ffffff';
  ctx.fillRect(0, 0, width, height);

  // 外框卡片
  ctx.strokeStyle = '#e4e4e7';
  ctx.lineWidth = 2;
  drawRoundedRect(ctx, 24, 24, width - 48, height - 48, 20);
  ctx.stroke();

  // 头部标题
  ctx.fillStyle = '#09090b';
  ctx.font = '600 28px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif';
  ctx.fillText('LingXi · Token Activity', 64, 86);

  const year = props.series?.year ?? new Date().getFullYear();
  const scopeLabel = props.includeAutomation
    ? t('settings.profile.cardScopeAll')
    : t('settings.profile.cardScopeManual');
  ctx.fillStyle = '#71717a';
  ctx.font = '400 16px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif';
  ctx.fillText(`${year} · ${scopeLabel}`, 64, 116);

  // 5 格 KPI
  const kpis = [
    {label: t('settings.profile.totalTokens'), value: formatCompactCount(props.summary?.totalTokens ?? 0, activeLocale)},
    {label: t('settings.profile.peakTokens'), value: formatCompactCount(props.summary?.peakDailyTokens ?? 0, activeLocale)},
    {label: t('settings.profile.longestTask'), value: formatDuration(props.summary?.longestTaskMillis ?? 0, activeLocale)},
    {label: t('settings.profile.longestStreak'), value: formatDays(props.summary?.longestStreakDays ?? 0, activeLocale)},
    {label: t('settings.profile.currentStreak'), value: formatDays(props.summary?.currentStreakDays ?? 0, activeLocale)},
  ];

  const kpiX = 64;
  const kpiY = 148;
  const kpiW = width - 128;
  const kpiH = 96;
  ctx.fillStyle = '#fafafa';
  drawRoundedRect(ctx, kpiX, kpiY, kpiW, kpiH, 14);
  ctx.fill();
  ctx.strokeStyle = '#e4e4e7';
  ctx.lineWidth = 1.5;
  ctx.stroke();

  const colW = kpiW / kpis.length;
  kpis.forEach((kpi, idx) => {
    const cx = kpiX + idx * colW + colW / 2;
    if (idx > 0) {
      ctx.beginPath();
      ctx.moveTo(kpiX + idx * colW, kpiY + 22);
      ctx.lineTo(kpiX + idx * colW, kpiY + kpiH - 22);
      ctx.strokeStyle = '#e4e4e7';
      ctx.lineWidth = 1;
      ctx.stroke();
    }
    ctx.textAlign = 'center';
    ctx.fillStyle = '#09090b';
    ctx.font = '600 24px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
    ctx.fillText(kpi.value, cx, kpiY + 46);
    ctx.fillStyle = '#71717a';
    ctx.font = '400 14px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
    ctx.fillText(kpi.label, cx, kpiY + 74);
  });
  ctx.textAlign = 'left';

  // 热力图区域
  const layout = buildHeatmapLayout(year, props.weekStartsOn);
  const dayUsages = buildDayUsageIndex(props.series?.days ?? []);
  const thresholds = resolveHeatmapThresholds([...dayUsages.values()]);

  const gridBoxX = 64;
  const gridBoxY = 272;
  const gridBoxW = width - 128;
  const gridBoxH = 198;
  ctx.fillStyle = '#ffffff';
  drawRoundedRect(ctx, gridBoxX, gridBoxY, gridBoxW, gridBoxH, 14);
  ctx.fill();
  ctx.strokeStyle = '#e4e4e7';
  ctx.lineWidth = 1.5;
  ctx.stroke();

  const padX = 24;
  const usableW = gridBoxW - padX * 2;
  const pitch = Math.floor(usableW / layout.columnCount);
  const cellSize = Math.max(8, pitch - 3);
  const actualGridW = layout.columnCount * pitch - 3;
  const startX = gridBoxX + Math.floor((gridBoxW - actualGridW) / 2);
  const startY = gridBoxY + 46;

  // 月份标签
  ctx.fillStyle = '#a1a1aa';
  ctx.font = '400 12px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
  const monthFmt = new Intl.DateTimeFormat(activeLocale, {month: 'short'});
  for (const label of layout.months) {
    const text = monthFmt.format(new Date(Date.UTC(2024, label.month - 1, 1)));
    ctx.fillText(text, startX + label.column * pitch, startY - 12);
  }

  for (const week of layout.weeks) {
    for (const cell of week) {
      if (!cell.inYear) continue;
      const val = dayUsages.get(cell.day) ?? 0;
      const level = resolveHeatmapLevel(val, thresholds);
      ctx.fillStyle = colors[level];
      drawRoundedRect(ctx, startX + cell.column * pitch, startY + cell.row * pitch, cellSize, cellSize, 3);
      ctx.fill();
    }
  }

  // 底部 Top 3 分布摘要
  const topItems = (props.breakdown?.items ?? []).slice(0, 3);
  ctx.fillStyle = '#71717a';
  ctx.font = '500 14px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
  if (topItems.length > 0) {
    // 标出口径：这份 Top 3 是按模型还是按工作区、近 7 天还是全部，不写出来就只是一排名字。
    const breakdown = props.breakdown;
    if (breakdown) {
      const groupLabel = t(breakdown.groupBy === 'WORKSPACE'
          ? 'settings.profile.breakdownByWorkspace'
          : 'settings.profile.breakdownByModel');
      const rangeLabel = t(breakdown.range === '7D'
          ? 'settings.profile.range7D'
          : breakdown.range === 'ALL'
            ? 'settings.profile.rangeAll'
            : 'settings.profile.range30D');
      ctx.fillStyle = '#a1a1aa';
      ctx.font = '400 13px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
      ctx.fillText(`${groupLabel} · ${rangeLabel}`, 64, 504);
      ctx.fillStyle = '#71717a';
      ctx.font = '500 14px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
    }
    const summaryLine = topItems
      .map((item) => `${resolveBreakdownItemLabel(item)} (${formatCompactCount(item.totalTokens, activeLocale)})`)
      .join('   ·   ');
    ctx.fillText(summaryLine, 64, 526);
  }

  // 右下角生成日期：用本机日期，不能用 UTC 串（东八区 0~8 点会少一天）
  ctx.textAlign = 'right';
  ctx.fillStyle = '#a1a1aa';
  ctx.font = '400 13px -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif';
  ctx.fillText(`Generated ${localIsoDay()}`, width - 64, 566);
  ctx.textAlign = 'left';
}

watch(
  () => [props.open, props.summary, props.series, props.breakdown, props.weekStartsOn, props.palette, props.includeAutomation, locale.value],
  async () => {
    if (!props.open) return;
    await nextTick();
    renderCard();
  },
  {immediate: true},
);

function downloadPng(): void {
  const canvas = canvasRef.value;
  if (!canvas) return;
  const link = document.createElement('a');
  const stamp = localIsoDay().replace(/-/g, '');
  link.download = `lingxi-activity-card-${stamp}.png`;
  link.href = canvas.toDataURL('image/png');
  link.click();
}
</script>

<template>
  <LxModal
    :open="open"
    :aria-label="t('settings.profile.shareCardTitle')"
    overlay-class="z-50 bg-black/50 backdrop-blur-xs"
    panel-class="w-full max-w-2xl rounded-2xl border border-lx-border bg-lx-surface-elevated p-5 shadow-2xl"
    transition-name="lx-modal"
    @close="emit('close')"
  >
    <div class="mb-3 flex items-center justify-between gap-3">
      <h4 class="text-sm font-semibold text-lx-primary">{{ t('settings.profile.shareCardTitle') }}</h4>
      <button
        type="button"
        class="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-md text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary"
        :aria-label="t('common.close')"
        @click="emit('close')"
      >✕</button>
    </div>

    <div class="overflow-hidden rounded-xl border border-lx-border-subtle bg-lx-surface-sunken p-2">
      <canvas ref="canvasRef" class="block h-auto w-full rounded-lg" />
    </div>

    <div class="mt-4 flex items-center justify-end gap-2">
      <button
        type="button"
        class="cursor-pointer rounded-lg border border-lx-border-subtle px-3 py-1.5 text-xs font-medium text-lx-secondary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
        @click="emit('close')"
      >{{ t('common.close') }}</button>
      <button
        type="button"
        class="cursor-pointer rounded-lg bg-lx-accent px-3.5 py-1.5 text-xs font-medium text-lx-on-accent transition-opacity hover:opacity-90"
        data-role="download-share-card"
        @click="downloadPng"
      >{{ t('settings.profile.shareCardDownload') }}</button>
    </div>
  </LxModal>
</template>
