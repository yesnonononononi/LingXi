import {computed, onMounted, ref, watch} from 'vue';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {usePersonalizationCopy} from './personalizationCopy';

/**
 * 项目 wiki 的两项容量（目录篇数上限 / 单篇 token 上限）。
 *
 * <p>它们是本地单例设置里的独立字段，走 `patch` 单字段即时保存，因此**不进**个性设置的表单草稿：
 * 混进草稿会变成「改了不点保存就没生效」，与同页其它即时生效项的行为相反。</p>
 */
export function useMemoryCapacity() {
  const store = useUserConfigStore();
  const copy = usePersonalizationCopy();
  const entriesDraft = ref('');
  const tokensDraft = ref('');
  const entriesError = ref('');
  const tokensError = ref('');

  // 生效值来自后端（已含缺省），这里只做单向同步；保存成功后由 store 回推草稿。
  watch(() => store.wikiMaxEntries, value => {
    entriesDraft.value = value == null ? '' : String(value);
  }, {immediate: true});
  watch(() => store.wikiMaxTokens, value => {
    tokensDraft.value = value == null ? '' : String(value);
  }, {immediate: true});

  const entriesDisabled = computed(() => !store.loaded || store.savingKeys.has('wikiMaxEntries'));
  const tokensDisabled = computed(() => !store.loaded || store.savingKeys.has('wikiMaxTokens'));

  /** 保存「目录最多列出篇数」：范围 1~200。 */
  async function saveEntries() {
    if (entriesDisabled.value) return;
    entriesError.value = '';
    const raw = String(entriesDraft.value ?? '');
    const value = Number(raw);
    if (raw.trim() === '' || !Number.isInteger(value) || value < 1 || value > 200) {
      entriesError.value = copy.value.memoryEntriesError;
      return;
    }
    if (!await store.patch('wikiMaxEntries', value, {wikiMaxEntries: value})) {
      entriesError.value = copy.value.memorySaveFailed;
    }
    entriesDraft.value = store.wikiMaxEntries == null ? '' : String(store.wikiMaxEntries);
  }

  /** 保存「单篇 token 上限」：范围 200~100000。 */
  async function saveTokens() {
    if (tokensDisabled.value) return;
    tokensError.value = '';
    const raw = String(tokensDraft.value ?? '');
    const value = Number(raw);
    if (raw.trim() === '' || !Number.isInteger(value) || value < 200 || value > 100000) {
      tokensError.value = copy.value.memoryTokensError;
      return;
    }
    if (!await store.patch('wikiMaxTokens', value, {wikiMaxTokens: value})) {
      tokensError.value = copy.value.memorySaveFailed;
    }
    tokensDraft.value = store.wikiMaxTokens == null ? '' : String(store.wikiMaxTokens);
  }

  onMounted(() => {
    if (!store.loaded) void store.load(true);
  });

  return {
    copy, entriesDraft, tokensDraft, entriesError, tokensError,
    entriesDisabled, tokensDisabled, saveEntries, saveTokens,
  };
}
