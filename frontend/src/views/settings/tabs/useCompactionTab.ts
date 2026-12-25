import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {ModelAPI} from '../../../services/model';
import {CompactionSettingsAPI} from '../../../services/compaction';
import {SpeechAPI, type LocalSpeechModelVO, type LocalSpeechOverviewVO, type SpeechCapability} from '../../../services/speech';
import {isOk} from '../../../utils/api';
import {t} from '../../../i18n';
import type {CompactionParamsVO, ModelConfigVO, ProviderModelGroupVO, ReasoningEffort} from '../../../types/chat';
import type {SelectOption} from '../../../types/ui';
import type {TranscriptionMode} from '../../../utils/enum';
import {
  CUSTOM_REASONING_EFFORT,
  isCustomReasoningEffort,
  normalizeReasoningEffort,
  validateReasoningEffort,
} from '../../../utils/enum';
import {reasoningEffortOptions} from '../../../composables/useReasoningEffort';
import {formatBytes} from '../../../types/update';
import {isChatModel, isImageModel, isSpeechModel, isTranscriptionModel} from '../../../utils/modelCapabilities';
import {providerGroupedOptions} from '../../../utils/modelOptions';
import {toast} from '../../../composables/useToast';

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

/** 本地语音模型展示行（随当前识别语言动态计算质量与推荐标记）。 */
export interface LocalSpeechModelRow {
  model: LocalSpeechModelVO;
  qualityKey: string;
  qualityLabel: string;
  unsupported: boolean;
  recommended: boolean;
  active: boolean;
  sizeText: string;
  diskText: string;
  busy: boolean;
}

const TRANSCRIPTION_LANGUAGE_CODES = ['zh', 'en', 'ja', 'ko', 'yue', 'fr', 'de', 'es'] as const;
const TRANSCRIPTION_LANGUAGE_NATIVE_NAMES: Record<string, string> = {
  zh: '中文 (zh)',
  en: 'English (en)',
  ja: '日本語 (ja)',
  ko: '한국어 (ko)',
  yue: '粤语 (yue)',
  fr: 'Français (fr)',
  de: 'Deutsch (de)',
  es: 'Español (es)',
};
const LOCAL_POLL_INTERVAL_MS = 800;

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
  async function chooseBypass(value: string) {
    if (bypassDisabled.value) return;
    const id = value || null;
    if (!await store.patch('bypassModelId', id, {bypassModelId: id})) {
      toast(t('settings.compaction.saveFailed'), 'danger');
    }
  }

  // ---- 旁路思考强度 ----
  /** 当前档位：'' = 沿用全局；命中预设以外即自定义强度。 */
  const bypassEffort = computed<ReasoningEffort | ''>(() => store.bypassReasoningEffort);
  const bypassEffortOptions = computed<SelectOption<string>[]>(() => [
    {value: '', label: t('settings.compaction.bypassEffortFollowGlobal')},
    ...reasoningEffortOptions.map(option => ({value: option.value as string, label: option.label})),
    {value: CUSTOM_REASONING_EFFORT, label: t('reasoning.customOption')},
  ]);
  const bypassEffortDisabled = computed(() => !store.loaded || loading.value
    || store.savingKeys.has('bypassReasoningEffort'));
  /** 自定义输入态：选「自定义…」展开输入框，合法才落库，失败保留现场供重试。 */
  const bypassEffortCustomOpen = ref(false);
  const bypassEffortDraft = ref('');
  const bypassEffortError = ref('');
  /**
   * 下拉回显的档位：已落库的是自定义强度时钉在「自定义…」上，否则按存入值回显。
   *
   * <p>自定义强度不在选项表里，直接拿字面量当 modelValue 会让下拉找不到选中项而显示空白。</p>
   */
  const bypassEffortMode = computed(() => (
    bypassEffortCustomOpen.value || isCustomReasoningEffort(bypassEffort.value)
      ? CUSTOM_REASONING_EFFORT : bypassEffort.value));
  /** 自定义输入框是否可见：下拉选在「自定义…」或落库值本身就是自定义强度。 */
  const bypassEffortCustomVisible = computed(() => bypassEffortMode.value === CUSTOM_REASONING_EFFORT);

  watch(bypassEffort, value => {
    if (isCustomReasoningEffort(value)) bypassEffortDraft.value = value;
  }, {immediate: true});

  async function saveBypassEffort(value: string): Promise<boolean> {
    const ok = await store.patch('bypassReasoningEffort', value, {bypassReasoningEffort: value || null});
    if (!ok) toast(t('settings.compaction.saveFailed'), 'danger');
    return ok;
  }

  async function chooseBypassEffort(value: string) {
    if (bypassEffortDisabled.value) return;
    bypassEffortError.value = '';
    if (value === CUSTOM_REASONING_EFFORT) {
      bypassEffortDraft.value = isCustomReasoningEffort(bypassEffort.value) ? bypassEffort.value : '';
      bypassEffortCustomOpen.value = true;
      return;
    }
    bypassEffortCustomOpen.value = false;
    if (value === bypassEffort.value) return;
    await saveBypassEffort(value);
  }

  async function confirmBypassEffortCustom() {
    if (bypassEffortDisabled.value || !bypassEffortCustomVisible.value) return;
    const reason = validateReasoningEffort(bypassEffortDraft.value);
    if (reason !== null) {
      bypassEffortError.value = reason === 'tooLong'
        ? t('reasoning.invalidTooLong')
        : reason === 'whitespace'
          ? t('reasoning.invalidWhitespace')
          : t('reasoning.invalidEmpty');
      return;
    }
    bypassEffortError.value = '';
    const effort = normalizeReasoningEffort(bypassEffortDraft.value) ?? '';
    if (await saveBypassEffort(effort)) {
      // 输入恰好命中预设时回到普通档位（自定义强度则继续留在自定义态，输入框仍展示它）。
      bypassEffortCustomOpen.value = isCustomReasoningEffort(effort);
    }
  }

  // ---- 旁路开关 ----
  const switchEnabled = (key: BypassSwitchKey): boolean => (
    key === 'autoMemoryDistill' ? store.autoMemoryDistill : store[key] === true
  );
  const switchDisabled = (key: BypassSwitchKey): boolean => (
    !store.loaded || loading.value || store.savingKeys.has(key)
  );

  async function toggleBypass(key: BypassSwitchKey, next: boolean) {
    if (switchDisabled(key)) return;
    if (!await store.patch(key, next, {[key]: next})) {
      toast(t('settings.compaction.saveFailed'), 'danger');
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
  const imageModelDisabled = computed(() => !store.loaded || loading.value
    || store.savingKeys.has('imageModelId'));
  const imageLimitDisabled = computed(() => !store.loaded || loading.value
    || store.savingKeys.has('imageGenerationMaxCalls'));
  const imageLimitDraft = ref('');
  watch(() => store.imageGenerationMaxCalls, value => { imageLimitDraft.value = value == null ? '' : String(value); }, {immediate: true});

  async function chooseImage(value: string) {
    if (imageModelDisabled.value) return;
    const id = value || null;
    if (!await store.patch('imageModelId', id, {imageModelId: id})) toast(t('settings.compaction.saveFailed'), 'danger');
  }

  async function saveImageLimit() {
    if (imageLimitDisabled.value) return;
    const raw = String(imageLimitDraft.value ?? '');
    const value = Number(raw);
    if (raw.trim() === '' || !Number.isInteger(value) || value < 0 || value > 20) {
      toast(t('settings.compaction.imageLimitError'), 'danger');
      return;
    }
    if (!await store.patch('imageGenerationMaxCalls', value, {imageGenerationMaxCalls: value})) {
      toast(t('settings.compaction.saveFailed'), 'danger');
    }
    imageLimitDraft.value = store.imageGenerationMaxCalls == null ? '' : String(store.imageGenerationMaxCalls);
  }

  // ---- 语音模型（朗读 / 语音输入两路，同属一张卡，候选各自过滤） ----
  const speechModels = computed(() => models.value.filter(model => model.credentialConfigured && isSpeechModel(model)));
  const transcriptionModels = computed(() => models.value.filter(model => model.credentialConfigured && isTranscriptionModel(model)));

  const isModeDisabled = (field: 'speechMode' | 'transcriptionMode') => (
    !store.loaded || loading.value || store.savingKeys.has(field)
  );

  async function chooseMode(field: 'speechMode' | 'transcriptionMode', mode: TranscriptionMode) {
    if (isModeDisabled(field) || mode === store[field]) return;
    const payload = field === 'speechMode' ? {speechMode: mode} : {transcriptionMode: mode};
    if (!await store.patch(field, mode, payload)) {
      toast(t('settings.compaction.saveFailed'), 'danger');
    }
  }

  const speechMode = computed<TranscriptionMode>(() => store.speechMode);
  const speechModeDisabled = computed(() => isModeDisabled('speechMode'));
  const chooseSpeechMode = (mode: TranscriptionMode) => chooseMode('speechMode', mode);

  const transcriptionMode = computed<TranscriptionMode>(() => store.transcriptionMode);
  const transcriptionModeDisabled = computed(() => isModeDisabled('transcriptionMode'));
  const chooseTranscriptionMode = (mode: TranscriptionMode) => chooseMode('transcriptionMode', mode);

  const anyLocalSpeechMode = computed(() => speechMode.value === 'LOCAL' || transcriptionMode.value === 'LOCAL');

  const transcriptionLanguage = computed<string>(() => store.transcriptionLanguage ?? '');
  const transcriptionLanguageOptions = computed<SelectOption<string>[]>(() => [
    {value: '', label: t('settings.compaction.transcriptionLangAuto')},
    ...TRANSCRIPTION_LANGUAGE_CODES.map(code => ({
      value: code,
      label: TRANSCRIPTION_LANGUAGE_NATIVE_NAMES[code] ?? code,
    })),
  ]);
  const transcriptionLanguageDisabled = computed(() => !store.loaded || loading.value
    || store.savingKeys.has('transcriptionLanguage'));

  async function chooseTranscriptionLanguage(value: string) {
    if (transcriptionLanguageDisabled.value) return;
    const lang = value || null;
    if (!await store.patch('transcriptionLanguage', lang, {transcriptionLanguage: lang})) {
      toast(t('settings.compaction.saveFailed'), 'danger');
    }
  }

  const localOverview = ref<LocalSpeechOverviewVO | null>(null);
  const localModelsError = ref('');
  const localModelsBusyIds = ref(new Set<string>());
  const localRuntimeBusy = ref(false);
  const localStatusAnnouncement = ref('');
  let pollTimer: ReturnType<typeof setTimeout> | null = null;
  let disposed = false;

  /** 仅在云端模式下缺失对应云端模型时提示去模型页添加。 */
  const audioModelsMissing = computed(() => (speechMode.value === 'CLOUD' && speechModels.value.length === 0)
    || (transcriptionMode.value === 'CLOUD' && transcriptionModels.value.length === 0));

  const speechSelectedId = computed(() => (store.speechModelId == null ? '' : String(store.speechModelId)));
  const speechOptions = computed<SelectOption<string>[]>(
    () => [{value: '', label: t('settings.compaction.speechOff')},
      ...providerGroupedOptions(speechModels.value, model => String(model.id ?? ''))],
  );
  const speechDisabled = computed(() => !store.loaded || loading.value || store.savingKeys.has('speechModelId'));
  const speechUnavailable = computed(() => speechSelectedId.value !== ''
    && !speechOptions.value.some(option => option.value === speechSelectedId.value));

  async function chooseSpeech(value: string) {
    if (speechDisabled.value) return;
    const id = value || null;
    if (!await store.patch('speechModelId', id, {speechModelId: id})) {
      toast(t('settings.compaction.saveFailed'), 'danger');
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

  async function chooseTranscription(value: string) {
    if (transcriptionDisabled.value) return;
    const id = value || null;
    if (!await store.patch('transcriptionModelId', id, {transcriptionModelId: id})) {
      toast(t('settings.compaction.saveFailed'), 'danger');
    }
  }

  const qualityLabelOf = (quality: string): string => {
    switch (quality) {
      case 'good': return t('settings.compaction.localModelQualityGood');
      case 'fair': return t('settings.compaction.localModelQualityFair');
      case 'poor': return t('settings.compaction.localModelQualityPoor');
      case 'unsupported': return t('settings.compaction.localModelQualityUnsupported');
      default: return t('settings.compaction.localModelQualityUnknown');
    }
  };

  const effectiveLangKey = computed(() => transcriptionLanguage.value || 'auto');

  const buildLocalModelRows = (capability: SpeechCapability): LocalSpeechModelRow[] => {
    const overview = localOverview.value;
    if (!overview) return [];
    const isAsr = capability === 'ASR';
    const langKey = isAsr ? effectiveLangKey.value : 'auto';
    const activeId = isAsr ? store.localTranscriptionModelId : store.localSpeechModelId;
    return overview.models
      .filter(model => model.capability === capability)
      .map(model => {
        const quality = isAsr ? String(model.qualityByLang[langKey] ?? '') : '';
        const sizeBytes = model.sizeBytes ?? 0;
        const diskBytes = model.status === 'INSTALLED' ? Math.max(0, model.diskBytes ?? 0) : 0;
        return {
          model,
          qualityKey: quality,
          qualityLabel: isAsr ? qualityLabelOf(quality) : '',
          unsupported: isAsr && quality === 'unsupported',
          recommended: model.recommendedFor.includes(langKey),
          active: activeId === model.id,
          sizeText: sizeBytes > 0 ? formatBytes(sizeBytes) : '—',
          diskText: diskBytes > 0
            ? `${t('settings.compaction.localModelOnDisk')} ${formatBytes(diskBytes)}`
            : '',
          busy: localModelsBusyIds.value.has(model.id),
        };
      });
  };

  const localTranscriptionModelRows = computed<LocalSpeechModelRow[]>(() => buildLocalModelRows('ASR'));
  const localSpeechModelRows = computed<LocalSpeechModelRow[]>(() => buildLocalModelRows('TTS'));

  const hasActiveLocalDownload = (overview: LocalSpeechOverviewVO | null): boolean => {
    if (!overview) return false;
    return overview.runtime.status === 'DOWNLOADING'
      || overview.models.some(model => model.status === 'DOWNLOADING');
  };

  const stopPolling = (): void => {
    if (pollTimer != null) {
      clearTimeout(pollTimer);
      pollTimer = null;
    }
  };

  const schedulePolling = (): void => {
    stopPolling();
    if (disposed || !hasActiveLocalDownload(localOverview.value)) return;
    pollTimer = setTimeout(() => {
      pollTimer = null;
      void reloadLocalModels();
    }, LOCAL_POLL_INTERVAL_MS);
  };

  const applyLocalOverview = (next: LocalSpeechOverviewVO): void => {
    const previous = localOverview.value;
    const newlyInstalled = next.models.filter(model => {
      const prev = previous?.models.find(item => item.id === model.id);
      return prev?.status === 'DOWNLOADING' && model.status === 'INSTALLED';
    });
    const runtimeJustInstalled = previous?.runtime.status === 'DOWNLOADING'
      && next.runtime.status === 'INSTALLED';
    localOverview.value = next;
    localModelsError.value = '';
    if (runtimeJustInstalled) {
      localStatusAnnouncement.value = t('settings.compaction.localRuntimeInstalledNotice');
    }
    if (newlyInstalled.length > 0) {
      localStatusAnnouncement.value = `${newlyInstalled.map(item => item.name).join('、')} · ${t('settings.compaction.localModelReadyNotice')}`;
      const shouldReloadConfig = newlyInstalled.some(item => (
        (item.capability === 'ASR' && store.localTranscriptionModelId == null)
        || (item.capability === 'TTS' && store.localSpeechModelId == null)
      ));
      if (shouldReloadConfig) {
        void store.load(true);
      }
    }
    schedulePolling();
  };

  async function reloadLocalModels() {
    try {
      const result = await SpeechAPI.localModels();
      if (isOk(result.code) && result.data) {
        applyLocalOverview(result.data);
      } else {
        localModelsError.value = t('settings.compaction.localModelsLoadFailed');
      }
    } catch (error) {
      console.error('读取本地语音模型失败:', error);
      localModelsError.value = t('settings.compaction.localModelsLoadFailed');
    }
  }

  const withLocalBusy = async (id: string, action: () => Promise<void>): Promise<void> => {
    const next = new Set(localModelsBusyIds.value);
    next.add(id);
    localModelsBusyIds.value = next;
    try {
      await action();
    } finally {
      const done = new Set(localModelsBusyIds.value);
      done.delete(id);
      localModelsBusyIds.value = done;
    }
  };

  async function downloadLocalModel(id: string) {
    await withLocalBusy(id, async () => {
      try {
        const result = await SpeechAPI.startLocalModelDownload(id);
        if (!isOk(result.code) || !result.data) {
          toast(result.errMsg || t('settings.compaction.localModelsActionFailed'), 'danger');
          return;
        }
        applyLocalOverview(result.data);
      } catch (error) {
        console.error('启动本地语音模型下载失败:', error);
        toast(t('settings.compaction.localModelsActionFailed'), 'danger');
      }
    });
  }

  async function cancelLocalModelDownload(id: string) {
    await withLocalBusy(id, async () => {
      try {
        const result = await SpeechAPI.cancelLocalModelDownload(id);
        if (!isOk(result.code) || !result.data) {
          toast(result.errMsg || t('settings.compaction.localModelsActionFailed'), 'danger');
          return;
        }
        applyLocalOverview(result.data);
      } catch (error) {
        console.error('取消本地语音模型下载失败:', error);
        toast(t('settings.compaction.localModelsActionFailed'), 'danger');
      }
    });
  }

  async function chooseLocalModel(field: 'localTranscriptionModelId' | 'localSpeechModelId', id: string) {
    if (!store.loaded || store.savingKeys.has(field)) return;
    const payload = field === 'localSpeechModelId'
      ? {localSpeechModelId: id}
      : {localTranscriptionModelId: id};
    if (!await store.patch(field, id, payload)) {
      toast(t('settings.compaction.saveFailed'), 'danger');
    }
  }

  const chooseLocalTranscriptionModel = (id: string) => chooseLocalModel('localTranscriptionModelId', id);
  const chooseLocalSpeechModel = (id: string) => chooseLocalModel('localSpeechModelId', id);

  async function deleteLocalModel(id: string) {
    await withLocalBusy(id, async () => {
      try {
        const wasActive = store.localTranscriptionModelId === id || store.localSpeechModelId === id;
        const result = await SpeechAPI.deleteLocalModel(id);
        if (!isOk(result.code) || !result.data) {
          toast(result.errMsg || t('settings.compaction.localModelsActionFailed'), 'danger');
          return;
        }
        applyLocalOverview(result.data);
        localStatusAnnouncement.value = t('settings.compaction.localModelDeletedNotice');
        if (wasActive) {
          await store.load(true);
        }
      } catch (error) {
        console.error('删除本地语音模型失败:', error);
        toast(t('settings.compaction.localModelsActionFailed'), 'danger');
      }
    });
  }

  async function uninstallLocalRuntime() {
    if (localRuntimeBusy.value) return;
    localRuntimeBusy.value = true;
    try {
      const result = await SpeechAPI.uninstallLocalRuntime();
      if (!isOk(result.code) || !result.data) {
        toast(result.errMsg || t('settings.compaction.localModelsActionFailed'), 'danger');
        return;
      }
      applyLocalOverview(result.data);
      localStatusAnnouncement.value = t('settings.compaction.localRuntimeUninstalledNotice');
    } catch (error) {
      console.error('卸载本地语音推理运行时失败:', error);
      toast(t('settings.compaction.localModelsActionFailed'), 'danger');
    } finally {
      localRuntimeBusy.value = false;
    }
  }

  async function installLocalRuntime() {
    if (localRuntimeBusy.value) return;
    localRuntimeBusy.value = true;
    try {
      const result = await SpeechAPI.installLocalRuntime();
      if (!isOk(result.code) || !result.data) {
        toast(result.errMsg || t('settings.compaction.localModelsActionFailed'), 'danger');
        return;
      }
      applyLocalOverview(result.data);
    } catch (error) {
      console.error('安装本地语音推理运行时失败:', error);
      toast(t('settings.compaction.localModelsActionFailed'), 'danger');
    } finally {
      localRuntimeBusy.value = false;
    }
  }

  async function cancelLocalRuntimeDownload() {
    if (localRuntimeBusy.value) return;
    localRuntimeBusy.value = true;
    try {
      const result = await SpeechAPI.cancelLocalRuntimeDownload();
      if (!isOk(result.code) || !result.data) {
        toast(result.errMsg || t('settings.compaction.localModelsActionFailed'), 'danger');
        return;
      }
      applyLocalOverview(result.data);
    } catch (error) {
      console.error('取消本地语音推理运行时下载失败:', error);
      toast(t('settings.compaction.localModelsActionFailed'), 'danger');
    } finally {
      localRuntimeBusy.value = false;
    }
  }

  async function load() {
    loading.value = true;
    loadError.value = '';
    paramsError.value = '';
    localModelsError.value = '';
    try {
      const [config, catalog, compaction, localModels] = await Promise.allSettled([
        store.load(true),
        ModelAPI.catalog(),
        CompactionSettingsAPI.params(),
        SpeechAPI.localModels(),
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
      // 本地模型管理接口独立容错：失败不阻断云端配置与其它设置。
      if (localModels.status === 'fulfilled' && isOk(localModels.value.code) && localModels.value.data) {
        applyLocalOverview(localModels.value.data);
      } else {
        localOverview.value = null;
        localModelsError.value = t('settings.compaction.localModelsLoadFailed');
      }
    } catch (error) {
      console.error('载入旁路模型配置失败:', error);
      loadError.value = t('settings.compaction.loadFailed');
    } finally {
      loading.value = false;
    }
  }

  onMounted(load);
  onBeforeUnmount(() => {
    disposed = true;
    stopPolling();
  });

  return {
    store,
    bypassSelectedId, bypassOptions, bypassDisabled, bypassUnavailable, bypassMissingKey,
    chooseBypass,
    bypassEffortMode, bypassEffortOptions, bypassEffortDisabled,
    bypassEffortCustomVisible, bypassEffortDraft, bypassEffortError,
    chooseBypassEffort, confirmBypassEffortCustom,
    bypassSwitches, bypassNotConfigured, readyModelsEmpty,
    imageSelectedId, imageOptions, imageUnavailable, imageModelDisabled, imageLimitDisabled,
    imageLimitDraft, chooseImage, saveImageLimit,
    speechSelectedId, speechOptions, speechDisabled, speechUnavailable, chooseSpeech,
    transcriptionSelectedId, transcriptionOptions, transcriptionDisabled, transcriptionUnavailable,
    chooseTranscription, audioModelsMissing,
    speechMode, speechModeDisabled, chooseSpeechMode,
    transcriptionMode, transcriptionModeDisabled, chooseTranscriptionMode,
    anyLocalSpeechMode,
    transcriptionLanguage, transcriptionLanguageOptions, transcriptionLanguageDisabled, chooseTranscriptionLanguage,
    localOverview, localTranscriptionModelRows, localSpeechModelRows,
    localModelsError, localRuntimeBusy, localStatusAnnouncement,
    reloadLocalModels, downloadLocalModel, cancelLocalModelDownload,
    chooseLocalTranscriptionModel, chooseLocalSpeechModel, deleteLocalModel,
    installLocalRuntime, cancelLocalRuntimeDownload, uninstallLocalRuntime,
    params, loading, loadError, paramsError, load,
  };
}
