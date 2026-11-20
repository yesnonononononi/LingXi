<script setup lang="ts">
/**
 * 用户资料 tab。
 *
 * <p>定位是「活动图的常规入口」：大部分人不会为了看一眼热力图去点侧栏再进独立页面，
 * 但每天都会打开设置。所以这里放紧凑版热力图，点「打开完整页面」再进 `/activity`
 * 看宽屏版。</p>
 *
 * <p><b>为什么这里不自己取数</b>：取数与派生都在 {@link useActivityYear}，版式在
 * {@link ActivityHeatmapPanel}。tab 里再写一遍 `fetchYear + buildHeatmapLayout` 的话，
 * 口径改动只会在两处里改一处——这正是要避免的技术债。</p>
 */

import {t} from '../../../i18n';
import {useRouter} from 'vue-router';
import ActivityHeatmapPanel from '../../../components/stats/ActivityHeatmapPanel.vue';
import {useActivityYear} from '../../../composables/useActivityYear';

const {years, year, activity, loading, errorMsg, selectYear} = useActivityYear();

/**
 * 「打开完整页面」直接走路由，不往上发事件。
 *
 * <p>和侧栏底部入口同一口径（见 SidebarFooterBar 的注释）：这是**页面导航**，
 * 不是设置内部状态变更。而且这里不需要额外「先关弹窗」——路由切换会卸载 ChatView，
 * 挂在它 Teleport 里的设置弹窗跟着一起消失。</p>
 */
const router = useRouter();
const openActivityPage = (): void => {
  void router.push('/activity');
};
</script>

<template>
  <div class="flex flex-col gap-4" data-role="settings-profile-tab">
    <div>
      <h4 class="text-sm font-semibold text-lx-primary">{{ t('settings.profile.title') }}</h4>
      <p class="mt-1 text-xs text-lx-faint">{{ t('settings.profile.description') }}</p>
    </div>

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
        @open-full="openActivityPage"
      />
    </section>
  </div>
</template>
