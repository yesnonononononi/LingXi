import {computed, ref, watch} from 'vue';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {t} from '../../../i18n';

/** 重试次数上限：与后端 {@code UserConfig.MAX_MODEL_RETRIES} 对齐，越界在这里就拦住。 */
export const MAX_RETRY_COUNT = 10;
/** 重试间隔的输入区间（秒）：后端存毫秒，界面按秒收，避免用户填 10000 这种数字。 */
export const MIN_RETRY_DELAY_SECONDS = 1;
export const MAX_RETRY_DELAY_SECONDS = 60;

/**
 * 解析重试次数：只接受 0~{@link MAX_RETRY_COUNT} 的整数。
 *
 * <p>入参可能是 number：`<input type="number">` 上的 `v-model` 由 Vue 转成数值，
 * 清空时才是空串。这里统一 stringify 再判，别对 number 调 `.trim()`。</p>
 *
 * <p>越界返回 null 而不是夹紧：夹紧会让用户填的数字和生效的数字不一致，
 * 而这条配置的调错成本是「以为没重试 / 以为在重试」。</p>
 */
export function parseRetryCount(raw: string | number): number | null {
  const text = String(raw).trim();
  if (!/^\d+$/.test(text)) return null;
  const value = Number(text);
  return value > MAX_RETRY_COUNT ? null : value;
}

/** 解析重试间隔（秒）并换算成毫秒；非整数秒或越界返回 null。入参口径同 {@link parseRetryCount}。 */
export function parseRetryDelayMs(raw: string | number): number | null {
  const text = String(raw).trim();
  if (!/^\d+$/.test(text)) return null;
  const seconds = Number(text);
  if (seconds < MIN_RETRY_DELAY_SECONDS || seconds > MAX_RETRY_DELAY_SECONDS) return null;
  return seconds * 1000;
}

/** 毫秒 → 秒（后端回读值转成输入框草稿）。 */
export function toDelaySeconds(delayMs: number): number {
  return Math.round(delayMs / 1000);
}

/**
 * 模型页「高级设置」区的交互状态：流式开关 + 重试参数。
 *
 * <p>重试两个输入框用草稿值而不是直接双向绑后端值：数字输入框每敲一个字符就落库，
 * 会把「15」保存成「1」再保存成「15」，中途还发两次请求。</p>
 */
export function useModelAdvancedSettings() {
  const store = useUserConfigStore();

  // type="number" 的 v-model 会写回 number（清空时是空串），草稿因此按 string | number 收。
  const retriesDraft = ref<string | number>(String(store.modelMaxRetries));
  const delayDraft = ref<string | number>(String(toDelaySeconds(store.modelMaxRetryDelayMs)));
  const error = ref('');
  const saved = ref('');

  const saving = computed(() => store.savingKeys.has('modelMaxRetries')
    || store.savingKeys.has('modelMaxRetryDelayMs'));
  const streamChatDisabled = computed(() => !store.loaded || store.savingKeys.has('streamChat'));

  /** 后端值（载入/回读/回滚）变了就刷新草稿；保存中不刷新，否则会把用户正在编辑的输入打回去。 */
  const syncDrafts = (): void => {
    retriesDraft.value = String(store.modelMaxRetries);
    delayDraft.value = String(toDelaySeconds(store.modelMaxRetryDelayMs));
  };
  watch([() => store.modelMaxRetries, () => store.modelMaxRetryDelayMs], () => {
    if (!saving.value) syncDrafts();
  });

  const toggleStreamChat = async (next: boolean): Promise<void> => {
    await store.patch('streamChat', next, {streamChat: next});
  };

  /** 保存重试参数：两项一起提交，失败时草稿回到后端真值，不留下半套配置。 */
  const saveRetries = async (): Promise<boolean> => {
    const count = parseRetryCount(retriesDraft.value);
    const delayMs = parseRetryDelayMs(delayDraft.value);
    if (count === null || delayMs === null) {
      saved.value = '';
      error.value = t('settings.models.retryInvalid');
      return false;
    }
    error.value = '';
    const ok = await store.saveModelRetry(count, delayMs);
    if (ok) {
      saved.value = t('settings.models.retrySaved');
    } else {
      saved.value = '';
      error.value = t('settings.models.retrySaveFailed');
    }
    syncDrafts();
    return ok;
  };

  return {
    store,
    retriesDraft,
    delayDraft,
    error,
    saved,
    saving,
    streamChatDisabled,
    toggleStreamChat,
    saveRetries,
  };
}
