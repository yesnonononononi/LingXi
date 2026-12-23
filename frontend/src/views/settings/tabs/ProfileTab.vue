<script setup lang="ts">
/**
 * 用户资料 tab：累计用量 + Token 活动热力图 + 用量分布 + 统计与提醒偏好 + 档案与导出。
 */

import {computed, onMounted, ref} from 'vue';
import {t, useI18n} from '../../../i18n';
import LxInput from '../../../components/common/LxInput.vue';
import LxSwitch from '../../../components/common/LxSwitch.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import ActivityHeatmapPanel from '../../../components/stats/ActivityHeatmapPanel.vue';
import TokenUsageBar from '../../../components/stats/TokenUsageBar.vue';
import TokenUsageBreakdownCard from '../../../components/stats/TokenUsageBreakdownCard.vue';
import ProfileShareCardModal from '../../../components/stats/ProfileShareCardModal.vue';
import ProfileArchiveModal, {type ProfileArchiveMode} from '../../../components/stats/ProfileArchiveModal.vue';
import {useDailyTokenUsage} from '../../../composables/useDailyTokenUsage';
import {useTokenUsageSummary} from '../../../composables/useTokenUsageSummary';
import {toast} from '../../../composables/useToast';
import {useConfirm} from '../../../composables/useConfirm';
import {TokenUsageStatsAPI} from '../../../services/stats';
import {UserConfigAPI} from '../../../services/userConfig';
import {isOk} from '../../../utils/api';
import {formatCompactCount} from '../../../utils/tokenUsageFormat';
import {
  DEFAULT_PROFILE_STATS,
  resolveProfileStats,
  type HeatmapPalette,
  type HeatmapWeekStart,
  type ProfileStatsConfig,
  type TokenUsageBreakdownVO,
  type TokenUsageGroupBy,
  type TokenUsageRange,
  type TokenUsageStatsQueryParams,
} from '../../../types/tokenUsage';

const {locale} = useI18n();
const {confirm} = useConfirm();

const prefs = ref<ProfileStatsConfig>({...DEFAULT_PROFILE_STATS});
const prefsLoaded = ref(false);
const prefsSaving = ref(false);

const thresholdWan = ref<number>(Math.round(DEFAULT_PROFILE_STATS.dailyAlertThresholdTokens / 10_000));

const currentQueryParams = (): TokenUsageStatsQueryParams => ({
  includeAutomation: prefs.value.includeAutomation,
  timeZone: prefs.value.businessTimeZone,
});

const {
  series,
  loading: heatmapLoading,
  errorMsg: heatmapError,
  reload: reloadHeatmap,
} = useDailyTokenUsage({
  autoLoad: false,
  getParams: currentQueryParams,
});

const {
  summary,
  loading: usageLoading,
  errorMsg: usageError,
  reload: reloadSummary,
} = useTokenUsageSummary({
  autoLoad: false,
  getParams: currentQueryParams,
});

const breakdownGroupBy = ref<TokenUsageGroupBy>('MODEL');
const breakdownRange = ref<TokenUsageRange>('30D');
const breakdown = ref<TokenUsageBreakdownVO | null>(null);
const breakdownLoading = ref(false);
const breakdownError = ref('');
let breakdownSeq = 0;
let breakdownAbort: AbortController | null = null;

async function reloadBreakdown(): Promise<void> {
  breakdownSeq += 1;
  const current = breakdownSeq;
  breakdownAbort?.abort();
  const controller = new AbortController();
  breakdownAbort = controller;
  breakdownLoading.value = true;
  breakdownError.value = '';
  try {
    const res = await TokenUsageStatsAPI.breakdown(
      {
        groupBy: breakdownGroupBy.value,
        range: breakdownRange.value,
        includeAutomation: prefs.value.includeAutomation,
        timeZone: prefs.value.businessTimeZone,
        limit: 8,
      },
      controller.signal,
    );
    if (current !== breakdownSeq) return;
    if (!isOk(res.code) || !res.data) {
      breakdownError.value = t('settings.profile.breakdownLoadFailed');
      return;
    }
    breakdown.value = res.data;
  } catch (error) {
    if (current !== breakdownSeq) return;
    console.error('[ProfileTab] 加载用量分布失败:', error);
    breakdownError.value = t('settings.profile.breakdownLoadFailed');
  } finally {
    if (current === breakdownSeq) {
      breakdownLoading.value = false;
      breakdownAbort = null;
    }
  }
}

function reloadAllStats(forceHeatmap = true): void {
  const params = currentQueryParams();
  void reloadSummary(params);
  reloadHeatmap(forceHeatmap, params);
  void reloadBreakdown();
}

async function loadInitial(): Promise<void> {
  try {
    const res = await UserConfigAPI.current();
    if (isOk(res.code) && res.data?.profileStats) {
      prefs.value = resolveProfileStats(res.data.profileStats);
      thresholdWan.value = Math.round(prefs.value.dailyAlertThresholdTokens / 10_000);
    }
  } catch (error) {
    console.warn('[ProfileTab] 读取统计偏好失败，使用默认值:', error);
  } finally {
    prefsLoaded.value = true;
    reloadAllStats(false);
  }
}

async function updatePrefs(patch: Partial<ProfileStatsConfig>, affectsBackendStats: boolean): Promise<void> {
  const previous = {...prefs.value};
  prefs.value = resolveProfileStats({...prefs.value, ...patch});
  prefsSaving.value = true;
  try {
    const res = await UserConfigAPI.updateCurrent({profileStats: patch});
    if (!isOk(res.code)) {
      prefs.value = previous;
      thresholdWan.value = Math.round(previous.dailyAlertThresholdTokens / 10_000);
      toast(res.errMsg || t('settings.profile.prefsSaveFailed'), 'danger');
      return;
    }
    if (affectsBackendStats) {
      reloadAllStats(true);
    }
  } catch (error) {
    prefs.value = previous;
    thresholdWan.value = Math.round(previous.dailyAlertThresholdTokens / 10_000);
    console.error('[ProfileTab] 保存统计偏好失败:', error);
    toast(t('settings.profile.prefsSaveFailed'), 'danger');
  } finally {
    prefsSaving.value = false;
  }
}

function handleToggleIncludeAutomation(): void {
  void updatePrefs({includeAutomation: !prefs.value.includeAutomation}, true);
}

function handleChangeWeekStart(value: HeatmapWeekStart): void {
  if (prefs.value.weekStartsOn === value) return;
  void updatePrefs({weekStartsOn: value}, false);
}

function handleChangePalette(value: HeatmapPalette): void {
  if (prefs.value.heatmapPalette === value) return;
  void updatePrefs({heatmapPalette: value}, false);
}

function handleToggleDailyAlert(): void {
  const nextEnabled = !prefs.value.dailyAlertEnabled;
  const nextTokens = Math.max(0, Math.round((Number(thresholdWan.value) || 0) * 10_000));
  void updatePrefs(
    {dailyAlertEnabled: nextEnabled, dailyAlertThresholdTokens: nextTokens},
    true,
  );
}

function handleCommitThreshold(): void {
  const sanitizedWan = Math.max(0, Math.round(Number(thresholdWan.value) || 0));
  thresholdWan.value = sanitizedWan;
  const nextTokens = sanitizedWan * 10_000;
  if (nextTokens === prefs.value.dailyAlertThresholdTokens) return;
  void updatePrefs({dailyAlertThresholdTokens: nextTokens}, true);
}

function handleChangeTimeZone(value: string): void {
  if (!value || value === prefs.value.businessTimeZone) return;
  void updatePrefs({businessTimeZone: value}, true);
}

function handleBreakdownGroupBy(value: TokenUsageGroupBy): void {
  if (breakdownGroupBy.value === value) return;
  breakdownGroupBy.value = value;
  void reloadBreakdown();
}

function handleBreakdownRange(value: TokenUsageRange): void {
  if (breakdownRange.value === value) return;
  breakdownRange.value = value;
  void reloadBreakdown();
}

const timeZoneOptions = computed(() => {
  const base = [
    {value: 'SYSTEM', label: t('settings.profile.timeZoneSystem')},
    {value: 'Asia/Shanghai', label: 'Asia/Shanghai (UTC+8)'},
    {value: 'Asia/Tokyo', label: 'Asia/Tokyo (UTC+9)'},
    {value: 'Asia/Singapore', label: 'Asia/Singapore (UTC+8)'},
    {value: 'UTC', label: 'UTC (UTC+0)'},
    {value: 'Europe/London', label: 'Europe/London'},
    {value: 'America/New_York', label: 'America/New_York'},
    {value: 'America/Los_Angeles', label: 'America/Los_Angeles'},
  ];
  const current = prefs.value.businessTimeZone;
  if (current && !base.some((item) => item.value === current)) {
    base.push({value: current, label: current});
  }
  return base;
});

const alertBannerText = computed(() => {
  const s = summary.value;
  if (!s?.alertTriggered) return '';
  return t('settings.profile.alertTriggeredBadge', {
    used: formatCompactCount(s.todayTokens, locale.value),
    threshold: formatCompactCount(s.dailyAlertThresholdTokens ?? prefs.value.dailyAlertThresholdTokens, locale.value),
  });
});

const shareCardOpen = ref(false);
const archiveModalOpen = ref(false);
const resetting = ref(false);
const archiveModalMode = ref<ProfileArchiveMode>('export');

function openArchiveModal(mode: ProfileArchiveMode): void {
  archiveModalMode.value = mode;
  archiveModalOpen.value = true;
}

/**
 * 重置 Token 用量统计：清空后端账本（累计用量 / 热力图 / 用量分布同源），随后重新拉取。
 *
 * <p>清空不可撤销，所以先过危险确认框；后端同时记下清空水位，避免下一次结算把旧轮次写回来。</p>
 */
async function handleResetUsage(): Promise<void> {
  const confirmed = await confirm({
    type: 'danger',
    title: t('settings.profile.resetUsageConfirmTitle'),
    content: t('settings.profile.resetUsageConfirmContent'),
    warning: t('settings.profile.resetUsageConfirmWarning'),
    confirmText: t('settings.profile.resetUsageConfirmText'),
    cancelText: t('common.cancel'),
  });
  if (!confirmed) return;
  resetting.value = true;
  try {
    const res = await TokenUsageStatsAPI.resetUsage();
    if (!isOk(res.code)) {
      toast(res.errMsg || t('settings.profile.resetUsageFailed'), 'danger');
      return;
    }
    toast(t('settings.profile.resetUsageDone'), 'success');
    reloadAllStats(true);
  } catch (error) {
    console.error('[ProfileTab] 重置 Token 用量统计失败:', error);
    toast(t('settings.profile.resetUsageFailed'), 'danger');
  } finally {
    resetting.value = false;
  }
}

onMounted(() => {
  void loadInitial();
});
</script>

<template>
  <div class="flex flex-col gap-4" data-role="settings-profile-tab">
    <!-- 1. 累计用量 -->
    <section>
      <TokenUsageBar
        :summary="summary"
        :title="t('settings.profile.usageTitle')"
        :loading="usageLoading"
        :error-msg="usageError"
      />
      <p
        v-if="alertBannerText"
        class="mt-2 rounded-lg border border-amber-500/30 bg-amber-500/10 px-3 py-1.5 text-xs text-amber-600 dark:text-amber-400"
        data-role="token-alert-banner"
      >
        {{ alertBannerText }}
      </p>
    </section>

    <!-- 2. Token 活动热力图 -->
    <section class="rounded-xl border border-lx-border-subtle bg-lx-surface p-4">
      <div class="mb-2 flex items-center justify-between gap-2">
        <h5 class="text-xs font-semibold text-lx-primary">{{ t('settings.profile.activityTitle') }}</h5>
        <div class="flex items-center gap-1">
          <button
            type="button"
            class="cursor-pointer rounded-md px-2 py-0.5 text-xs font-medium text-lx-danger transition-colors hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
            :disabled="resetting || heatmapLoading"
            data-role="reset-token-usage"
            @click="handleResetUsage"
          >{{ t('settings.profile.resetUsageAction') }}</button>
          <button
            type="button"
            class="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-md text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-40"
            :disabled="heatmapLoading"
            :title="t('activity.refresh')"
            :aria-label="t('activity.refresh')"
            data-role="activity-refresh"
            @click="reloadAllStats(true)"
          >
            <svg
              class="h-3.5 w-3.5"
              :class="{ 'animate-spin': heatmapLoading }"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M20 7v5h-5" />
              <path d="M20 12a8 8 0 1 0-2 5" />
            </svg>
          </button>
        </div>
      </div>
      <ActivityHeatmapPanel
        :series="series"
        :loading="heatmapLoading"
        :error-msg="heatmapError"
        :show-summary="false"
        :week-starts-on="prefs.weekStartsOn"
        :palette="prefs.heatmapPalette"
        compact
      />
    </section>

    <!-- 3. 用量分布 -->
    <TokenUsageBreakdownCard
      :breakdown="breakdown"
      :group-by="breakdownGroupBy"
      :range="breakdownRange"
      :palette="prefs.heatmapPalette"
      :loading="breakdownLoading"
      :error-msg="breakdownError"
      @update:group-by="handleBreakdownGroupBy"
      @update:range="handleBreakdownRange"
    />

    <!-- 4. 统计与提醒 -->
    <section class="space-y-2" data-role="profile-stats-prefs">
      <h5 class="text-xs font-semibold text-lx-primary">{{ t('settings.profile.prefsTitle') }}</h5>
      <div class="divide-y divide-lx-border-subtle rounded-xl border border-lx-border-subtle bg-lx-surface">
        <!-- 计入定时任务与子代理用量 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.includeAutomationTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.includeAutomationDesc') }}</p>
          </div>
          <LxSwitch
            :model-value="prefs.includeAutomation"
            :label="t('settings.profile.includeAutomationTitle')"
            :disabled="!prefsLoaded || prefsSaving"
            data-role="pref-include-automation"
            @update:model-value="handleToggleIncludeAutomation"
          />
        </div>

        <!-- 热力图周起始日 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.weekStartTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.weekStartDesc') }}</p>
          </div>
          <div
            class="flex shrink-0 items-center gap-0.5 rounded-lg border border-lx-border-subtle p-0.5"
            role="group"
            data-role="pref-week-start"
          >
            <button
              type="button"
              class="cursor-pointer rounded-md px-2.5 py-0.5 text-lx-fs-sm transition-colors"
              :class="prefs.weekStartsOn === 'MONDAY'
                ? 'bg-lx-surface-hover font-medium text-lx-primary'
                : 'text-lx-faint hover:text-lx-primary'"
              :disabled="!prefsLoaded || prefsSaving"
              @click="handleChangeWeekStart('MONDAY')"
            >{{ t('settings.profile.weekStartMon') }}</button>
            <button
              type="button"
              class="cursor-pointer rounded-md px-2.5 py-0.5 text-lx-fs-sm transition-colors"
              :class="prefs.weekStartsOn === 'SUNDAY'
                ? 'bg-lx-surface-hover font-medium text-lx-primary'
                : 'text-lx-faint hover:text-lx-primary'"
              :disabled="!prefsLoaded || prefsSaving"
              @click="handleChangeWeekStart('SUNDAY')"
            >{{ t('settings.profile.weekStartSun') }}</button>
          </div>
        </div>

        <!-- 热力图配色 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.paletteTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.paletteDesc') }}</p>
          </div>
          <div
            class="flex shrink-0 items-center gap-0.5 rounded-lg border border-lx-border-subtle p-0.5"
            role="group"
            data-role="pref-heatmap-palette"
          >
            <button
              type="button"
              class="cursor-pointer rounded-md px-2.5 py-0.5 text-lx-fs-sm transition-colors"
              :class="prefs.heatmapPalette === 'BLUE'
                ? 'bg-lx-surface-hover font-medium text-lx-primary'
                : 'text-lx-faint hover:text-lx-primary'"
              :disabled="!prefsLoaded || prefsSaving"
              @click="handleChangePalette('BLUE')"
            >{{ t('settings.profile.paletteBlue') }}</button>
            <button
              type="button"
              class="cursor-pointer rounded-md px-2.5 py-0.5 text-lx-fs-sm transition-colors"
              :class="prefs.heatmapPalette === 'GREEN'
                ? 'bg-lx-surface-hover font-medium text-lx-primary'
                : 'text-lx-faint hover:text-lx-primary'"
              :disabled="!prefsLoaded || prefsSaving"
              @click="handleChangePalette('GREEN')"
            >{{ t('settings.profile.paletteGreen') }}</button>
            <button
              type="button"
              class="cursor-pointer rounded-md px-2.5 py-0.5 text-lx-fs-sm transition-colors"
              :class="prefs.heatmapPalette === 'GRAY'
                ? 'bg-lx-surface-hover font-medium text-lx-primary'
                : 'text-lx-faint hover:text-lx-primary'"
              :disabled="!prefsLoaded || prefsSaving"
              @click="handleChangePalette('GRAY')"
            >{{ t('settings.profile.paletteGray') }}</button>
          </div>
        </div>

        <!-- 单日 Token 用量提醒 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.dailyAlertTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.dailyAlertDesc') }}</p>
          </div>
          <div class="flex shrink-0 items-center gap-2.5">
            <div class="flex items-center gap-1 rounded-lg bg-lx-field-bg px-2 py-1">
              <LxInput
                v-model.number="thresholdWan"
                variant="plain"
                size="sm"
                align="right"
                type="number"
                min="0"
                step="100"
                :label="t('settings.profile.dailyAlertTitle')"
                class="w-16 tabular-nums"
                :disabled="!prefsLoaded || prefsSaving"
                data-role="pref-alert-threshold"
                @blur="handleCommitThreshold"
                @keydown.enter.prevent="handleCommitThreshold"
              />
              <span class="text-lx-fs-xs text-lx-faint">{{ t('settings.profile.dailyAlertUnit') }}</span>
            </div>
            <LxSwitch
              :model-value="prefs.dailyAlertEnabled"
              :label="t('settings.profile.dailyAlertTitle')"
              :disabled="!prefsLoaded || prefsSaving"
              data-role="pref-daily-alert"
              @update:model-value="handleToggleDailyAlert"
            />
          </div>
        </div>

        <!-- 默认业务时区 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.timeZoneTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.timeZoneDesc') }}</p>
          </div>
          <SettingsSelect
            id="profile-business-timezone"
            data-role="pref-business-timezone"
            :label="t('settings.profile.timeZoneTitle')"
            :model-value="prefs.businessTimeZone"
            :options="timeZoneOptions"
            :disabled="!prefsLoaded || prefsSaving"
            class="max-w-[210px] shrink-0"
            @update:model-value="handleChangeTimeZone"
          />
        </div>
      </div>
    </section>

    <!-- 5. 档案与导出 -->
    <section class="space-y-2" data-role="profile-archive-section">
      <h5 class="text-xs font-semibold text-lx-primary">{{ t('settings.profile.archiveTitle') }}</h5>
      <div class="divide-y divide-lx-border-subtle rounded-xl border border-lx-border-subtle bg-lx-surface">
        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.shareCardRowTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.shareCardRowDesc') }}</p>
          </div>
          <button
            type="button"
            class="shrink-0 cursor-pointer rounded-lg border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition-colors hover:bg-lx-surface-hover"
            data-role="open-share-card"
            @click="shareCardOpen = true"
          >{{ t('settings.profile.shareCardAction') }}</button>
        </div>

        <div class="flex items-center justify-between gap-4 px-4 py-3">
          <div class="min-w-0">
            <div class="text-xs font-medium text-lx-primary">{{ t('settings.profile.packageRowTitle') }}</div>
            <p class="mt-0.5 text-lx-fs-sm text-lx-muted">{{ t('settings.profile.packageRowDesc') }}</p>
          </div>
          <div class="flex shrink-0 items-center gap-2">
            <button
              type="button"
              class="cursor-pointer rounded-lg border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition-colors hover:bg-lx-surface-hover"
              data-role="open-archive-import"
              @click="openArchiveModal('import')"
            >{{ t('settings.profile.importPackage') }}</button>
            <button
              type="button"
              class="cursor-pointer rounded-lg border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition-colors hover:bg-lx-surface-hover"
              data-role="open-archive-export"
              @click="openArchiveModal('export')"
            >{{ t('settings.profile.exportPackage') }}</button>
          </div>
        </div>
      </div>
    </section>

    <ProfileShareCardModal
      :open="shareCardOpen"
      :summary="summary"
      :series="series"
      :breakdown="breakdown"
      :week-starts-on="prefs.weekStartsOn"
      :palette="prefs.heatmapPalette"
      :include-automation="prefs.includeAutomation"
      @close="shareCardOpen = false"
    />

    <ProfileArchiveModal
      :open="archiveModalOpen"
      :mode="archiveModalMode"
      @close="archiveModalOpen = false"
      @imported="loadInitial()"
    />
  </div>
</template>
