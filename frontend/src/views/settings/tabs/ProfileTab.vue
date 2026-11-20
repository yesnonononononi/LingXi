<script setup lang="ts">
/**
 * 用户资料 tab。
 *
 * <p>定位是「活动图的常驻入口」：大部分人不会为了看一眼热力图去跳页，但每天都会打开设置。
 * 这里放紧凑版热力图，不进独立页面——独立页面只是同一张图的宽屏版，多一个入口
 * 就多一条要维护的跳转路径，收益抵不上成本。</p>
 *
 * <p><b>为什么这里不自己取数</b>：取数与派生都在 {@link useActivityYear} /
 * {@link useTokenUsageSummary}，版式在 {@link ActivityHeatmapPanel} /
 * {@link TokenUsageBar}。tab 里再写一遍 `fetchYear + buildHeatmapLayout` 的话，
 * 口径改动只会在两处里改一处——这正是要避免的技术债。</p>
 *
 * <p><b>累计用量为什么排在热力图上面</b>：它是「一句话就能看完」的结论，
 * 热力图是「需要盯着看」的细节。结论在上、细节在下，符合打开设置时先看总量的预期。</p>
 */

import {t} from '../../../i18n';
import ActivityHeatmapPanel from '../../../components/stats/ActivityHeatmapPanel.vue';
import TokenUsageBar from '../../../components/stats/TokenUsageBar.vue';
import {useActivityYear} from '../../../composables/useActivityYear';
import {useTokenUsageSummary} from '../../../composables/useTokenUsageSummary';

const {years, year, activity, loading, errorMsg, selectYear} = useActivityYear();
const {summary, loading: usageLoading, errorMsg: usageError} = useTokenUsageSummary();
</script>

<template>
  <div class="flex flex-col gap-4" data-role="settings-profile-tab">
    <div>
      <h4 class="text-sm font-semibold text-lx-primary">{{ t('settings.profile.title') }}</h4>
    </div>

    <section>
      <TokenUsageBar
        :summary="summary"
        :title="t('settings.profile.usageTitle')"
        :loading="usageLoading"
        :error-msg="usageError"
      />
    </section>

    <section class="rounded-xl border border-lx-border-subtle bg-lx-surface p-4">
      <div class="mb-2 flex items-baseline justify-between gap-2">
        <h5 class="text-xs font-semibold text-lx-primary">{{ t('settings.profile.activityTitle') }}</h5>
        <span class="text-lx-fs-sm text-lx-faint">{{ t('activity.metricUserMessage') }}</span>
      </div>
      <ActivityHeatmapPanel
        :activity="activity"
        :year="year"
        :years="years"
        :loading="loading"
        :error-msg="errorMsg"
        compact
        @select-year="selectYear"
      />
    </section>
  </div>
</template>
