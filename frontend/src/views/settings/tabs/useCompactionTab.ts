import {computed, onMounted, ref, watch} from 'vue';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {ModelAPI} from '../../../services/model';
import {CompactionSettingsAPI} from '../../../services/compaction';
import {isOk} from '../../../utils/api';
import {t} from '../../../i18n';
import type {CompactionParamsVO, ModelConfigVO, ProviderModelGroupVO} from '../../../types/chat';
import type {SelectOption} from '../../../types/ui';
import {isChatModel, isImageModel, isSpeechModel, isTranscriptionModel} from '../../../utils/modelCapabilities';
import {providerGroupedOptions} from '../../../utils/modelOptions';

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
 * <p>生图模型不并入：图片能力与文本模型互斥，它仍是独立的能力选择。语音模型同理，
 * 但朗读与语音输入现实里不是同一个模型，所以在同一张卡里分成两路选。</p>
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

  /**
   * 目录模型 + 所属组的提供商名。
   *
   * <p>组上的名字权威：模型自身可能没带 `providerName`（后端按 provider_config 聚合下发），
   * 只读模型的字段会让分组退化成「未分组」。</p>
   */
  const models = computed<(ModelConfigVO & {providerName: string})[]>(() => groups.value.flatMap(group => (group.models ?? []).map(model => ({
    ...model,
    providerName: (group.providerName ?? model.providerName ?? '').trim(),
  }))));

  /** 只有凭据齐备的文本模型能当旁路模型：选一个没密钥的行，旁路调用必然在对话中途炸。 */
  const readyModels = computed(() => models.value.filter(model => model.credentialConfigured && isChatModel(model)));

  // ---- 旁路模型 ----
  const bypassSelectedId = computed(() => (store.bypassModelId == null ? '' : String(store.bypassModelId)));
  const bypassOptions = computed<SelectOption<string>[]>(() => [
    {value: '', label: t('settings.compaction.bypassNone')},
    ...providerGroupedOptions(readyModels.value, model => String(model.id ?? '')),
  ]);
  const bypassDisabled = computed(() => !store.loaded || loading.value || store.savingKeys.has('bypassModelId'));
  /** 选中的模型已经不在列表里（被删/归属变化）：必须明说，别让开关显示「已启用」却什么都没做。 */
  const bypassUnavailable = computed(() => bypassSelectedId.value !== ''
    && !bypassOptions.value.some(option => option.value === bypassSelectedId.value));
  const bypassMissingKey = computed(() => {
    if (bypassSelectedId.value === '') return false;
    const entry = models.value.find(model => String(model.id) === bypassSelectedId.value);
    return entry != null && !entry.credentialConfigured;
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
  const imageOptions = computed<SelectOption<string>[]>(() => [
    {value: '', label: t('settings.compaction.imageDisabled')},
    ...providerGroupedOptions(
      models.value.filter(model => model.credentialConfigured && isImageModel(model)),
      model => String(model.id ?? ''),
    ),
  ]);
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

  // ---- 语音模型（朗读 / 语音输入两路，同属一张卡，候选各自过滤） ----
  const speechModels = computed(() => models.value.filter(model => model.credentialConfigured && isSpeechModel(model)));
  const transcriptionModels = computed(() => models.value.filter(model => model.credentialConfigured && isTranscriptionModel(model)));
  /** 两路只要有任一路没有候选就提示去建行：合成与转写不能共选一行。 */
  const audioModelsMissing = computed(() => speechModels.value.length === 0 || transcriptionModels.value.length === 0);

  const speechSelectedId = computed(() => (store.speechModelId == null ? '' : String(store.speechModelId)));
  const speechOptions = computed<SelectOption<string>[]>(
    () => [{value: '', label: t('settings.compaction.speechOff')},
      ...providerGroupedOptions(speechModels.value, model => String(model.id ?? ''))],
  );
  const speechDisabled = computed(() => !store.loaded || loading.value || store.savingKeys.has('speechModelId'));
  const speechUnavailable = computed(() => speechSelectedId.value !== ''
    && !speechOptions.value.some(option => option.value === speechSelectedId.value));
  const speechSaveError = ref('');

  async function chooseSpeech(value: string) {
    if (speechDisabled.value) return;
    speechSaveError.value = '';
    const id = value || null;
    if (!await store.patch('speechModelId', id, {speechModelId: id})) {
      speechSaveError.value = t('settings.compaction.saveFailed');
    }
  }

  const transcriptionSelectedId = computed(() => (store.transcriptionModelId == null ? '' : String(store.transcriptionModelId)));
  const transcriptionOptions = computed<SelectOption<string>[]>(
    () => [{value: '', label: t('settings.compaction.transcriptionOff')},
      ...providerGroupedOptions(transcriptionModels.value, model => String(model.id ?? ''))],
  );
  const transcriptionDisabled = computed(() => !store.loaded || loading.value
    || store.savingKeys.has('transcriptionModelId'));
  const transcriptionUnavailable = computed(() => transcriptionSelectedId.value !== ''
    && !transcriptionOptions.value.some(option => option.value === transcriptionSelectedId.value));
  const transcriptionSaveError = ref('');

  async function chooseTranscription(value: string) {
    if (transcriptionDisabled.value) return;
    transcriptionSaveError.value = '';
    const id = value || null;
    if (!await store.patch('transcriptionModelId', id, {transcriptionModelId: id})) {
      transcriptionSaveError.value = t('settings.compaction.saveFailed');
    }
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
    speechSelectedId, speechOptions, speechDisabled, speechUnavailable, speechSaveError, chooseSpeech,
    transcriptionSelectedId, transcriptionOptions, transcriptionDisabled, transcriptionUnavailable,
    transcriptionSaveError, chooseTranscription, audioModelsMissing,
    params, loading, loadError, paramsError, saveError, load,
  };
}
