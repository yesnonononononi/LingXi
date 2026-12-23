<script setup lang="ts">
/**
 * 用户资料 tab。
 *
 * <p>定位是「活动图的常驻入口」：大部分人不会为了看一眼热力图去跳页，但每天都会打开设置。
 * 这里放紧凑版热力图，不进独立页面——独立页面只是同一张图的宽屏版，多一个入口
 * 就多一条要维护的跳转路径，收益抵不上成本。</p>
 *
 * <p><b>为什么这里不自己取数</b>：取数与派生都在 {@link useDailyTokenUsage} /
 * {@link useTokenUsageSummary}，版式在 {@link ActivityHeatmapPanel} /
 * {@link TokenUsageBar}。tab 里再写一遍 `fetchSeries + buildHeatmapLayout` 的话，
 * 口径改动只会在两处里改一处——这正是要避免的技术债。</p>
 *
 * <p><b>累计用量为什么排在热力图上面</b>：它是「一句话就能看完」的结论，
 * 热力图是「需要盯着看」的细节。结论在上、细节在下，符合打开设置时先看总量的预期。</p>
 */

import {ref} from 'vue';
import {t} from '../../../i18n';
import ActivityHeatmapPanel from '../../../components/stats/ActivityHeatmapPanel.vue';
import TokenUsageBar from '../../../components/stats/TokenUsageBar.vue';
import {useDailyTokenUsage} from '../../../composables/useDailyTokenUsage';
import {useTokenUsageSummary} from '../../../composables/useTokenUsageSummary';
import {toast} from '../../../composables/useToast';
import {useConfirm} from '../../../composables/useConfirm';
import {TokenUsageStatsAPI} from '../../../services/stats';
import {isOk} from '../../../utils/api';

const {series, loading, errorMsg, reload} = useDailyTokenUsage();
const {summary, loading: usageLoading, errorMsg: usageError, reload: reloadSummary} = useTokenUsageSummary();
const {confirm} = useConfirm();
const resetting = ref(false);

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
    void reloadSummary();
    reload(true);
  } catch (error) {
    console.error('[ProfileTab] 重置 Token 用量统计失败:', error);
    toast(t('settings.profile.resetUsageFailed'), 'danger');
  } finally {
    resetting.value = false;
  }
}
</script>

<template>
  <div class="flex flex-col gap-4" data-role="settings-profile-tab">
    <section>
      <TokenUsageBar
        :summary="summary"
        :title="t('settings.profile.usageTitle')"
        :loading="usageLoading"
        :error-msg="usageError"
      />
    </section>

    <section class="rounded-xl border border-lx-border-subtle bg-lx-surface p-4">
      <div class="mb-2 flex items-center justify-between gap-2">
        <h5 class="text-xs font-semibold text-lx-primary">{{ t('settings.profile.activityTitle') }}</h5>
        <div class="flex items-center gap-1">
          <button
            type="button"
            class="cursor-pointer rounded-md px-2 py-0.5 text-xs font-medium text-lx-danger transition-colors hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
            :disabled="resetting || loading"
            data-role="reset-token-usage"
            @click="handleResetUsage"
          >{{ t('settings.profile.resetUsageAction') }}</button>
          <button
            type="button"
            class="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-md text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-40"
            :disabled="loading"
            :title="t('activity.refresh')"
            :aria-label="t('activity.refresh')"
            data-role="activity-refresh"
            @click="reload(true)"
          >
            <svg
              class="h-3.5 w-3.5"
              :class="{ 'animate-spin': loading }"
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
        :loading="loading"
        :error-msg="errorMsg"
        :show-summary="false"
        compact
      />
    </section>
  </div>
</template>
