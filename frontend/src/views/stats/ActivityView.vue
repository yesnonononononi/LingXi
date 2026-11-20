<script setup lang="ts">
/**
 * 活动热力图页面。
 *
 * <p>职责只有三件：提供页面外壳（标题栏、返回、刷新）、把年份状态交给
 * {@link useActivityYear}、把数据和回调交给 {@link ActivityHeatmapPanel}。
 * 日期排布与分档在纯函数层，取数在 store，版式在面板组件——
 * 这里出现任何一项都说明分层被破坏了。</p>
 */

import {useRouter} from 'vue-router';
import {t} from '../../i18n';
import {useActivityYear} from '../../composables/useActivityYear';
import ActivityHeatmapPanel from '../../components/stats/ActivityHeatmapPanel.vue';

const router = useRouter();
const {years, year, activity, loading, errorMsg, selectYear, reload} = useActivityYear();

const backToChat = (): void => {
  router.push('/');
};
</script>

<template>
  <div class="min-h-screen w-screen bg-lx-canvas font-sans text-lx-primary" data-role="activity-view">
    <header class="sticky top-0 z-10 flex h-14 items-center justify-between border-b border-lx-border-subtle px-4 backdrop-blur">
      <div class="flex items-center gap-3">
        <button
          type="button"
          class="rounded-lg border border-lx-border px-3 py-1.5 text-xs text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
          data-role="activity-back"
          @click="backToChat"
        >{{ t('activity.backToChat') }}</button>
        <h1 class="text-sm font-bold tracking-wide">{{ t('activity.title') }}</h1>
      </div>
      <button
        type="button"
        class="rounded-lg border border-lx-border px-3 py-1.5 text-xs text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-40"
        :disabled="loading"
        data-role="activity-refresh"
        @click="reload(true)"
      >{{ t('activity.refresh') }}</button>
    </header>

    <main class="mx-auto flex max-w-5xl items-start gap-6 px-4 py-6">
      <section class="min-w-0 flex-1 rounded-xl border border-lx-border-subtle bg-lx-surface p-4">
        <ActivityHeatmapPanel
          :activity="activity"
          :year="year"
          :years="years"
          :loading="loading"
          :error-msg="errorMsg"
          @select-year="selectYear"
        />
      </section>
    </main>
  </div>
</template>
