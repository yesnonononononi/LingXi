import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {MemoryAPI} from '../../../services/memory';
import {extractErrorMessage} from '../../../utils/error';
import {usePersonalizationCopy} from './personalizationCopy';

/**
 * 「记忆」分栏的用户级长期记忆只读展示。
 *
 * <p>与 {@code useMemoryCapacity} 分开：那边是可改的容量上限（单字段即时保存），这里是磁盘正文快照，
 * 只读、进页现取一次，不进任何表单草稿，也不与保存状态耦合。</p>
 */
export function useUserMemory() {
  const copy = usePersonalizationCopy();
  const content = ref('');
  const tokens = ref(0);
  const maxTokens = ref(0);
  const loading = ref(true);
  const error = ref('');
  let generation = 0;

  /** 超限只提示：正文照原样展示，不在界面里替用户改写文件。 */
  const overLimit = computed(() => maxTokens.value > 0 && tokens.value > maxTokens.value);
  const usageText = computed(() => (maxTokens.value > 0
    ? `${tokens.value} / ${maxTokens.value} token`
    : `${tokens.value} token`));

  async function load() {
    const request = ++generation;
    loading.value = true;
    error.value = '';
    try {
      const result = await MemoryAPI.userMemory();
      if (request !== generation) return;
      if (result.code !== 1) throw new Error(result.errMsg || copy.value.userMemoryLoadFailed);
      content.value = result.data?.content ?? '';
      tokens.value = result.data?.tokens ?? 0;
      maxTokens.value = result.data?.maxTokens ?? 0;
    } catch (cause) {
      if (request === generation) error.value = extractErrorMessage(cause);
    } finally {
      if (request === generation) loading.value = false;
    }
  }

  onMounted(load);
  onBeforeUnmount(() => { generation++; });
  return {content, tokens, maxTokens, loading, error, overLimit, usageText, load};
}
