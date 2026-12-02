import {computed, onMounted, ref, watch} from 'vue';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {ModelAPI} from '../../../services/model';
import {CompactionSettingsAPI} from '../../../services/compaction';
import {isOk} from '../../../utils/api';
import {t} from '../../../i18n';
import type {CompactionParamsVO, ProviderModelGroupVO} from '../../../types/chat';
import {isImageModel} from '../../../utils/modelCapabilities';

/** 旁路开关字段名：与后端 UserConfig 字段一一对应，做 patch 的键。 */
export type BypassSwitchKey = 'bypassCompaction' | 'bypassPrediction' | 'bypassSessionNaming' | 'autoMemoryDistill';

/** 单个旁路开关的展示描述符。 */
export interface BypassSwitchItem {
  key: BypassSwitchKey;
  testId: string;
  title: string;
  description: string;
  enabled: boolean;
  disabled: boolean;
  onToggle: (next: boolean) => void;
}

/**
 * 其它模型配置页的状态与动作。
 *
 * <p><b>旁路模型只有一个</b>：压缩、指令预测、会话命名、记忆沉淀共用同一个模型，
 * 每个功能只留一个开关。开关与模型配置解耦 —— 开关亮着但模型没配时，页面给警告，
 * 保存照常放行，运行时该功能静默跳过（后端 {@code BypassSettings#active} 是唯一判据）。</p>
 *
 * <p>生图模型不并入：图片能力与文本模型互斥，它仍是独立的能力选择。</p>
 */
export function useCompactionTab() {
  const store = useUserConfigStore();
  const groups = ref<ProviderModelGroupVO[]>([]);
  const params = ref<CompactionParamsVO | null>(null);
  const loading = ref(true);
  const loadError = ref('');
  /** 只影响「高级设置」一块：参数读取失败不该把模型选择一起藏起来。 */
  const paramsError = ref('');
  const saveError = ref('');

  const models = computed(() => groups.value.flatMap(group => (group.models ?? []).map(model => ({
    model,
    providerName: (group.providerName ?? model.providerName ?? '').trim(),
  }))));

  /** 只有凭据齐备的文本模型能当旁路模型：选一个没密钥的行，旁路调用必然在对话中途炸。 */
  const readyModels = computed(() => models.value.filter(entry => entry.model.credentialConfigured && !isImageModel(entry.model)));

  // ---- 旁路模型 ----
  const bypassSelectedId = computed(() => (store.bypassModelId == null ? '' : String(store.bypassModelId)));
  const bypassOptions = computed(() => [
    {value: '', label: t('settings.compaction.bypassNone')},
    ...readyModels.value.map(entry => ({
      value: String(entry.model.id),
      label: buildModelLabel(entry.providerName, entry.model.modelName),
      desc: entry.model.baseUrl ?? undefined,
    })),
  ]);
  const bypassDisabled = computed(() => !store.loaded || loading.value || store.savingKeys.has('bypassModelId'));
  /** 选中的模型已经不在列表里（被删/归属变化）：必须明说，别让开关显示「已启用」却什么都没做。 */
  const bypassUnavailable = computed(() => bypassSelectedId.value !== ''
    && !bypassOptions.value.some(option => option.value === bypassSelectedId.value));
  const bypassMissingKey = computed(() => {
    if (bypassSelectedId.value === '') return false;
    const entry = models.value.find(item => String(item.model.id) === bypassSelectedId.value);
    return entry != null && !entry.model.credentialConfigured;
  });
  const bypassSaveError = ref('');
  async function chooseBypass(value: string) {
    if (bypassDisabled.value) return;
    bypassSaveError.value = '';
    const id = value || null;
    if (!await store.patch('bypassModelId', id, {bypassModelId: id})) {
      bypassSaveError.value = t('settings.compaction.saveFailed');
    }
  }

  // ---- 旁路开关 ----
  const switchEnabled = (key: BypassSwitchKey): boolean => (
    key === 'autoMemoryDistill' ? store.autoMemoryDistill : store[key] === true
  );
  const switchDisabled = (key: BypassSwitchKey): boolean => (
    !store.loaded || loading.value || store.savingKeys.has(key)
  );
  const switchError = ref('');

  async function toggleBypass(key: BypassSwitchKey, next: boolean) {
    if (switchDisabled(key)) return;
    switchError.value = '';
    if (!await store.patch(key, next, {[key]: next})) {
      switchError.value = t('settings.compaction.saveFailed');
    }
  }

  /** 一个可用的文本模型都没有：给「去添加模型」的引导，而不是让下拉孤零零只挂一个空项。 */
  const readyModelsEmpty = computed(() => readyModels.value.length === 0);

  const anySwitchOn = computed(() => (['bypassCompaction', 'bypassPrediction', 'bypassSessionNaming', 'autoMemoryDistill'] as BypassSwitchKey[])
    .some(key => switchEnabled(key)));
  /** 开关亮着但旁路模型没配：只警告，不拦截保存。设备运行时那些功能会静默跳过。 */
  const bypassNotConfigured = computed(() => store.loaded && store.bypassModelId == null && anySwitchOn.value);

  const bypassSwitches = computed<BypassSwitchItem[]>(() => [    {
      key: 'bypassCompaction',
      testId: 'bypass-compaction-switch',
      title: t('settings.compaction.switchCompaction'),
      description: t('settings.compaction.switchCompactionHelp'),
      enabled: switchEnabled('bypassCompaction'),
      disabled: switchDisabled('bypassCompaction'),
      onToggle: next => toggleBypass('bypassCompaction', next),
    },
    {
      key: 'bypassPrediction',
      testId: 'bypass-prediction-switch',
      title: t('settings.compaction.switchPrediction'),
      description: t('settings.compaction.switchPredictionHelp'),
      enabled: switchEnabled('bypassPrediction'),
      disabled: switchDisabled('bypassPrediction'),
      onToggle: next => toggleBypass('bypassPrediction', next),
    },
    {
      key: 'bypassSessionNaming',
      testId: 'bypass-session-naming-switch',
      title: t('settings.compaction.switchSessionNaming'),
      description: t('settings.compaction.switchSessionNamingHelp'),
      enabled: switchEnabled('bypassSessionNaming'),
      disabled: switchDisabled('bypassSessionNaming'),
      onToggle: next => toggleBypass('bypassSessionNaming', next),
    },
    {
      key: 'autoMemoryDistill',
      testId: 'bypass-memory-distill-switch',
      title: t('settings.compaction.switchMemoryDistill'),
      description: t('settings.compaction.switchMemoryDistillHelp'),
      enabled: switchEnabled('autoMemoryDistill'),
      disabled: switchDisabled('autoMemoryDistill'),
      onToggle: next => toggleBypass('autoMemoryDistill', next),
    },
  ]);

  // ---- 生图模型（独立一路） ----
  const imageSelectedId = computed(() => store.imageModelId == null ? '' : String(store.imageModelId));
  const imageOptions = computed(() => [{value: '', label: t('settings.compaction.imageDisabled')},
    ...models.value.filter(entry => entry.model.credentialConfigured && isImageModel(entry.model)).map(entry => ({
      value: String(entry.model.id), label: buildModelLabel(entry.providerName, entry.model.modelName), desc: entry.model.baseUrl ?? undefined,
    }))]);
  const imageUnavailable = computed(() => imageSelectedId.value !== ''
    && !imageOptions.value.some(option => option.value === imageSelectedId.value));
  const imageDisabled = computed(() => !store.loaded || loading.value
    || store.savingKeys.has('imageModelId') || store.savingKeys.has('imageGenerationMaxCalls'));
  const imageSaveError = ref('');
  const imageLimitDraft = ref('');
  watch(() => store.imageGenerationMaxCalls, value => { imageLimitDraft.value = value == null ? '' : String(value); }, {immediate: true});

  async function chooseImage(value: string) {
    if (imageDisabled.value) return;
    imageSaveError.value = '';
    const id = value || null;
    if (!await store.patch('imageModelId', id, {imageModelId: id})) imageSaveError.value = t('settings.compaction.saveFailed');
  }

  async function saveImageLimit() {
    if (imageDisabled.value) return;
    imageSaveError.value = '';
    const raw = String(imageLimitDraft.value ?? '');
    const value = Number(raw);
    if (raw.trim() === '' || !Number.isInteger(value) || value < 0 || value > 20) {
      imageSaveError.value = t('settings.compaction.imageLimitError');
      return;
    }
    if (!await store.patch('imageGenerationMaxCalls', value, {imageGenerationMaxCalls: value})) {
      imageSaveError.value = t('settings.compaction.saveFailed');
    }
    imageLimitDraft.value = store.imageGenerationMaxCalls == null ? '' : String(store.imageGenerationMaxCalls);
  }

  // ---- 项目 wiki 容量（两个独立数值，各自单字段保存） ----
  /** 目录最多展示篇数的输入草稿：与 store 生效值单向同步，保存成功后回填。 */
  const wikiEntriesDraft = ref('');
  /** 单篇 wiki 高水位 token 上限的输入草稿。 */
  const wikiTokensDraft = ref('');
  const wikiEntriesError = ref('');
  const wikiTokensError = ref('');
  watch(() => store.wikiMaxEntries, value => {
    wikiEntriesDraft.value = value == null ? '' : String(value);
  }, {immediate: true});
  watch(() => store.wikiMaxTokens, value => {
    wikiTokensDraft.value = value == null ? '' : String(value);
  }, {immediate: true});

  const wikiEntriesDisabled = computed(() => !store.loaded || loading.value || store.savingKeys.has('wikiMaxEntries'));
  const wikiTokensDisabled = computed(() => !store.loaded || loading.value || store.savingKeys.has('wikiMaxTokens'));

  /** 保存「目录最多展示篇数」：范围 1~200。 */
  async function saveWikiMaxEntries() {
    if (wikiEntriesDisabled.value) return;
    wikiEntriesError.value = '';
    const raw = String(wikiEntriesDraft.value ?? '');
    const value = Number(raw);
    if (raw.trim() === '' || !Number.isInteger(value) || value < 1 || value > 200) {
      wikiEntriesError.value = t('settings.compaction.wikiMaxEntriesError');
      return;
    }
    if (!await store.patch('wikiMaxEntries', value, {wikiMaxEntries: value})) {
      wikiEntriesError.value = t('settings.compaction.saveFailed');
    }
    wikiEntriesDraft.value = store.wikiMaxEntries == null ? '' : String(store.wikiMaxEntries);
  }

  /** 保存「单篇高水位 token 上限」：范围 200~100000。 */
  async function saveWikiMaxTokens() {
    if (wikiTokensDisabled.value) return;
    wikiTokensError.value = '';
    const raw = String(wikiTokensDraft.value ?? '');
    const value = Number(raw);
    if (raw.trim() === '' || !Number.isInteger(value) || value < 200 || value > 100000) {
      wikiTokensError.value = t('settings.compaction.wikiMaxTokensError');
      return;
    }
    if (!await store.patch('wikiMaxTokens', value, {wikiMaxTokens: value})) {
      wikiTokensError.value = t('settings.compaction.saveFailed');
    }
    wikiTokensDraft.value = store.wikiMaxTokens == null ? '' : String(store.wikiMaxTokens);
  }

  async function load() {
    loading.value = true;
    loadError.value = '';
    paramsError.value = '';
    try {
      const [config, catalog, compaction] = await Promise.allSettled([
        store.load(true),
        ModelAPI.catalog(),
        CompactionSettingsAPI.params(),
      ]);
      if (config.status === 'rejected' || !config.value
        || catalog.status === 'rejected' || !isOk(catalog.value.code)) {
        throw new Error(t('config.loadFailed'));
      }
      groups.value = catalog.value.data ?? [];
      // 参数接口独立处理传输与业务错误，避免只读参数故障阻断模型选择。
      if (compaction.status === 'fulfilled' && isOk(compaction.value.code) && compaction.value.data) {
        params.value = compaction.value.data;
      } else {
        params.value = null;
        paramsError.value = t('settings.compaction.loadFailed');
      }
    } catch (error) {
      console.error('载入旁路模型配置失败:', error);
      loadError.value = t('settings.compaction.loadFailed');
    } finally {
      loading.value = false;
    }
  }

  watch(() => store.bypassModelId, () => { bypassSaveError.value = ''; });
  onMounted(load);

  return {
    store,
    bypassSelectedId, bypassOptions, bypassDisabled, bypassUnavailable, bypassMissingKey,
    bypassSaveError, chooseBypass,
    bypassSwitches, bypassNotConfigured, switchError, readyModelsEmpty,
    imageSelectedId, imageOptions, imageUnavailable, imageDisabled, imageSaveError,
    imageLimitDraft, chooseImage, saveImageLimit,
    wikiEntriesDraft, wikiTokensDraft, wikiEntriesError, wikiTokensError,
    wikiEntriesDisabled, wikiTokensDisabled, saveWikiMaxEntries, saveWikiMaxTokens,
    params, loading, loadError, paramsError, saveError, load,
  };
}

/** 下拉展示名：有提供商时用「提供商/模型」，与模型页的分组口径一致。 */
function buildModelLabel(providerName: string, modelName?: string | null): string {
  const name = (modelName ?? '').trim();
  return providerName ? providerName + '/' + name : name;
}
