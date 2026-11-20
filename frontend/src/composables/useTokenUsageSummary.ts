/**
 * 累计 Token 用量的组合式状态：取数 + 加载/失败态。
 *
 * <p><b>为什么单独成 composable 而不是写在 tab 里</b>：与 {@link useDailyTokenUsage} 同一个理由 ——
 * 「用户资料」tab 目前是唯一入口，但一旦欢迎页或独立统计页也要展示同一条读数，
 * 写在 tab 里的取数逻辑就变成「只改一处」的例外。这里只做状态编排，
 * 格式化仍然只发生在 {@link formatCompactCount} 这些纯函数里。</p>
 *
 * <p><b>为什么不放进 pinia store</b>：这份读数没有跨页面共享的缓存需求
 * （每次打开设置页重取一次就是最新值，后端快照本身就只在终态之后变化），
 * 为一个消费者建 store 只会多一层要维护的全局状态。</p>
 */

import {onMounted, ref, type Ref} from 'vue';
import {TokenUsageStatsAPI} from '../services/stats';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {TokenUsageSummaryVO} from '../types/tokenUsage';

export interface TokenUsageSummaryState {
  summary: Ref<TokenUsageSummaryVO | null>;
  loading: Ref<boolean>;
  errorMsg: Ref<string>;
  reload: () => Promise<void>;
}

/**
 * @returns 读数、加载态、失败文案与重新取数入口。
 */
export function useTokenUsageSummary(): TokenUsageSummaryState {
  const summary = ref<TokenUsageSummaryVO | null>(null);
  const loading = ref(false);
  const errorMsg = ref('');

  const reload = async (): Promise<void> => {
    loading.value = true;
    errorMsg.value = '';
    const controller = new AbortController();
    try {
      const result = await TokenUsageStatsAPI.summary(controller.signal);
      if (!isOk(result.code) || !result.data) {
        errorMsg.value = t('settings.profile.loadFailed');
        return;
      }
      summary.value = result.data;
    } catch (error) {
      console.error('[useTokenUsageSummary] 加载累计用量失败:', error);
      errorMsg.value = t('settings.profile.loadFailed');
    } finally {
      loading.value = false;
    }
  };

  onMounted(() => {
    void reload();
  });

  return {summary, loading, errorMsg, reload};
}
