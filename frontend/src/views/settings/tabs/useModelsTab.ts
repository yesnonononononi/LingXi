import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {ModelAPI, ProviderAPI} from '../../../services/api';
import type {ModelConfigVO, OpenAIModelItem, ProviderConfigVO, ProviderModelGroupVO,} from '../../../types/chat';
import {
  HEADER_ERROR_MESSAGE_KEYS,
  ModelHeaderError,
  type ModelHeaderRow,
  rowsFromHeaders,
  rowsToHeaders,
} from '../../../utils/modelRequestHeaders';
import {isOk} from '../../../utils/api';
import {useModelImportCopy} from './useModelImportCopy';
import {useConfirm} from '../../../composables/useConfirm';
import {toast} from '../../../composables/useToast';
import {useI18n} from '../../../i18n';
import {modelCapabilityOf, modelIdentity, modelProtocolOf, type ModelCapability, type ModelProtocol}
  from '../../../utils/modelCapabilities';

export type ModelsTabMode = 'list' | 'provider-form' | 'model-form' | 'batch-form';

interface ProviderForm {
  id: string | number | null;
  name: string;
  icon: string;
  apiKey: string;
  baseUrl: string;
  /** 提供商默认请求头；模型表单可覆盖或有选择地屏蔽同名头。 */
  headers: ModelHeaderRow[];
}

interface ModelForm {
  id: string | number | null;
  providerConfigId: string | number | null;
  modelName: string;
  baseUrl: string;
  apiKey: string;
  vision: boolean;
  /** 接口用途；与模型名一起构成身份。 */
  capability: ModelCapability;
  /** 线路协议；决定框架用哪套实现发请求，生图与语音只有 OpenAI 兼容一套。 */
  protocol: ModelProtocol;
  /** 开启后实时读取提供方密钥，模型不保存副本。 */
  useProvider: boolean;
  /** 开启后端点跟随提供商实时解析，模型不保存副本。 */
  followProviderEndpoint: boolean;
  /** 模型级请求头覆盖；屏蔽开关为真时提交空串。 */
  headers: ModelHeaderRow[];
}

export function useModelsTab(emit: (e: 'modelUpdated') => void) {
  const { t } = useI18n();
  const importCopy = useModelImportCopy();
  const { confirm, notice } = useConfirm();

  /** 请求头行校验失败按 code 取文案；其它异常原样报出，不吞成空白。 */
  const headerErrorText = (error: unknown): string => {
    if (error instanceof ModelHeaderError) {
      const {name, variable} = error.details;
      return t(HEADER_ERROR_MESSAGE_KEYS[error.code], {name: name ?? '', variable: variable ?? ''});
    }
    return error instanceof Error ? error.message : '';
  };

  const catalogGroups = ref<ProviderModelGroupVO[]>([]);
  const providers = ref<ProviderConfigVO[]>([]);
  const isModelLoading = ref(false);
  const modelErrorMsg = ref('');
  const mode = ref<ModelsTabMode>('list');
  const isSubmitting = ref(false);
  const showApiKey = ref(false);

  const providerForm = ref<ProviderForm>(emptyProviderForm());
  const providerFormError = ref('');
  const modelForm = ref<ModelForm>(emptyModelForm());
  const modelFormError = ref('');
  const batchProviderId = ref<string | number | null>(null);
  const batchProvider = computed(() => providers.value.find(provider => String(provider.id) === String(batchProviderId.value)));
  /** 批量添加的可选项排除已存在行：同名但用途不同的行不算已存在。 */
  const batchExistingKeys = computed(() => catalogGroups.value
    .find(group => String(group.providerConfigId) === String(batchProviderId.value))?.models
    .map(model => modelIdentity(model.modelName ?? '', modelCapabilityOf(model))) ?? []);

  const startBatchModels = (id: string | number) => {
    batchProviderId.value = id;
    mode.value = 'batch-form';
  };

  function emptyProviderForm(): ProviderForm {
    return { id: null, name: '', icon: '', apiKey: '', baseUrl: '', headers: [] };
  }

  function emptyModelForm(): ModelForm {
    return {
      id: null,
      providerConfigId: null,
      modelName: '',
      baseUrl: '',
      apiKey: '',
      vision: false,
      capability: 'CHAT',
      protocol: 'OPENAI',
      useProvider: true,
      followProviderEndpoint: true,
      headers: [],
    };
  }

  const loadAll = async () => {
    isModelLoading.value = true;
    modelErrorMsg.value = '';
    try {
      const [catalogRes, providerRes] = await Promise.all([
        ModelAPI.catalog(),
        ProviderAPI.list(),
      ]);
      if (isOk(catalogRes.code)) {
        catalogGroups.value = catalogRes.data ?? [];
      } else {
        modelErrorMsg.value = catalogRes.errMsg || t('settings.models.errLoadList');
      }
      if (isOk(providerRes.code)) {
        providers.value = providerRes.data ?? [];
      } else if (!modelErrorMsg.value) {
        modelErrorMsg.value = providerRes.errMsg || t('settings.models.errLoadList');
      }
    } catch {
      modelErrorMsg.value = t('settings.models.errLoadConfig');
    } finally {
      isModelLoading.value = false;
    }
  };

  const refreshAfterChange = async () => {
    await loadAll();
    emit('modelUpdated');
  };

  // ---------------------------------------------------------------- 提供商

  const startAddProvider = () => {
    providerForm.value = emptyProviderForm();
    providerFormError.value = '';
    showApiKey.value = false;
    mode.value = 'provider-form';
  };

  const startEditProvider = (provider: ProviderConfigVO) => {
    providerForm.value = {
      id: provider.id,
      name: provider.name ?? '',
      icon: provider.icon ?? '',
      apiKey: '',
      baseUrl: provider.baseUrl ?? '',
      headers: rowsFromHeaders(provider.headers),
    };
    providerFormError.value = '';
    showApiKey.value = false;
    mode.value = 'provider-form';
  };

  const saveProviderForm = async () => {
    providerFormError.value = '';
    const form = providerForm.value;
    if (!form.name.trim()) {
      providerFormError.value = t('settings.models.errProviderNameRequired');
      return;
    }
    if (form.id === null && !form.baseUrl.trim()) {
      providerFormError.value = t('settings.models.errProviderBaseUrlRequired');
      return;
    }
    if (form.id === null && !form.apiKey.trim()) {
      providerFormError.value = t('settings.models.errApiKeyRequired');
      return;
    }
    let headers: Record<string, string>;
    try {
      headers = rowsToHeaders(form.headers);
    } catch (error) {
      providerFormError.value = headerErrorText(error);
      return;
    }
    isSubmitting.value = true;
    try {
      const payload = {
        name: form.name.trim(),
        baseUrl: form.baseUrl.trim(),
        // 始终回传：空串表示清除图标（后端把 blank 归一成 null），传 null 会被判为「不修改」。
        icon: form.icon.trim(),
        apiKey: form.apiKey.trim() || undefined,
        // 整份回传：脱敏值原样带回即保持库中原值，删掉的行会从库里移除。
        headers,
      };
      const res = form.id === null
        ? await ProviderAPI.add(payload)
        : await ProviderAPI.update({ id: form.id, ...payload });
      if (isOk(res.code)) {
        toast(form.id === null
          ? t('settings.models.toastProviderAdded')
          : t('settings.models.toastProviderUpdated'), 'success');
        if (form.id === null && typeof res.data !== 'string') {
          providerFormError.value = t('settings.models.errSave');
          return;
        }
        const createdId = form.id === null ? res.data : null;
        await refreshAfterChange();
        if (typeof createdId === 'string') startBatchModels(createdId);
        else mode.value = 'list';
      } else {
        providerFormError.value = res.errMsg || t('settings.models.errSave');
      }
    } catch {
      providerFormError.value = t('settings.models.errNetwork');
    } finally {
      isSubmitting.value = false;
    }
  };

  const deleteProvider = async (provider: { id: string | number; name: string }) => {
    const ok = await confirm({
      title: t('settings.models.confirmDeleteProviderTitle'),
      content: t('settings.models.confirmDeleteProviderContent', { name: provider.name }),
      type: 'danger',
      confirmText: t('common.remove'),
    });
    if (!ok) return;
    try {
      const res = await ProviderAPI.deleteById(provider.id);
      if (isOk(res.code)) {
        toast(t('settings.models.toastProviderDeleted'), 'success');
        await refreshAfterChange();
      } else {
        void notice(res.errMsg || t('settings.models.errDelete'));
      }
    } catch {
      void notice(t('settings.models.errDeleteRetry'));
    }
  };

  // ---------------------------------------------------------------- 模型

  const startAddModel = (providerConfigId?: string | number | null) => {
    modelForm.value = {
      ...emptyModelForm(),
      providerConfigId: providerConfigId ?? null,
      // 归属提供商时默认跟随它的地址；未归属时无处可跟，必须自己填。
      followProviderEndpoint: providerConfigId !== null && providerConfigId !== undefined && providerConfigId !== '',
    };
    modelFormError.value = '';
    showApiKey.value = false;
    isRemoteModelDropdownOpen.value = false;
    remoteModelList.value = [];
    mode.value = 'model-form';
  };

  const startEditModel = (item: ModelConfigVO) => {
    modelForm.value = {
      id: item.id ?? null,
      providerConfigId: item.providerConfigId ?? null,
      modelName: item.modelName ?? '',
      // 跟随时后端给的是解析结果，只用于展示；提交时空串重新表达「跟随」。
      baseUrl: item.baseUrl ?? '',
      apiKey: '', // 展示掩码不回填；编辑留空保留数据库中的原值。
      vision: item.vision,
      capability: modelCapabilityOf(item),
      protocol: modelProtocolOf(item),
      useProvider: item.useProvider,
      followProviderEndpoint: item.followProviderEndpoint ?? !item.baseUrl,
      headers: rowsFromHeaders(item.headers, {allowSuppress: true}),
    };
    modelFormError.value = '';
    showApiKey.value = false;
    isRemoteModelDropdownOpen.value = false;
    remoteModelList.value = [];
    mode.value = 'model-form';
  };

  const providerBaseUrl = (providerConfigId?: string | number | null): string => {
    if (providerConfigId === null || providerConfigId === undefined) return '';
    const provider = providers.value.find(p => String(p.id) === String(providerConfigId));
    return provider?.baseUrl ?? '';
  };

  /** 切换提供方：跟随时无需改地址（实时解析）；还没写过端点就默认跟随；已有自定义端点保持不动。 */
  const handleProviderChange = (value: string | number | null) => {
    modelForm.value.providerConfigId = value;
    const grouped = value !== null && value !== undefined && value !== '';
    if (!grouped) {
      // 未分组无处可跟，必须自己填。
      modelForm.value.followProviderEndpoint = false;
      return;
    }
    if (modelForm.value.followProviderEndpoint || !modelForm.value.baseUrl.trim()) {
      modelForm.value.followProviderEndpoint = true;
      modelForm.value.baseUrl = '';
    }
  };

  const cancelForm = () => {
    mode.value = 'list';
    providerForm.value = emptyProviderForm();
    providerFormError.value = '';
    modelForm.value = emptyModelForm();
    modelFormError.value = '';
    isRemoteModelDropdownOpen.value = false;
    remoteModelList.value = [];
    fetchRemoteModelError.value = '';
  };

  /** 切到跟随时丢掉手填副本：输入框禁用，展示交给提供商解析结果。 */
  watch(() => modelForm.value.followProviderEndpoint, follow => {
    if (follow) modelForm.value.baseUrl = '';
  });

  const saveModelForm = async () => {
    modelFormError.value = '';
    const form = modelForm.value;
    if (!form.modelName.trim()) {
      modelFormError.value = t('settings.models.errNameRequired');
      return;
    }
    if (!form.followProviderEndpoint && !form.baseUrl.trim()) {
      modelFormError.value = t('settings.models.errBaseUrlInput');
      return;
    }
    if ((form.useProvider || form.followProviderEndpoint)
      && (!form.providerConfigId || Number(form.providerConfigId) <= 0)) {
      modelFormError.value = t('settings.models.errProviderRequired');
      return;
    }
    const reusesProviderKey = form.useProvider;
    if (form.id === null && !form.apiKey.trim() && !reusesProviderKey) {
      modelFormError.value = t('settings.models.errApiKeyRequired');
      return;
    }
    let headers: Record<string, string>;
    try {
      headers = rowsToHeaders(form.headers, {allowSuppress: true});
    } catch (error) {
      modelFormError.value = headerErrorText(error);
      return;
    }
    isSubmitting.value = true;
    try {
      // 归属「未分组」时显式传 0：后端按键「是否出现」判定，null 会被当成「不修改」。
      const providerConfigId = form.providerConfigId === null
        ? 0
        : Number(form.providerConfigId) > 0 ? form.providerConfigId : 0;
      const payload = {
        vision: form.vision,
        capability: form.capability,
        // 生图与语音只有 OpenAI 兼容一套，对话才需要选协议。
        protocol: form.capability === 'CHAT' ? form.protocol : 'OPENAI' as ModelProtocol,
        modelName: form.modelName.trim(),
        // 跟随提供商时传空串：后端把空端点归一为「不存副本」，并即时校验能解析出端点。
        baseUrl: form.followProviderEndpoint ? '' : form.baseUrl.trim(),
        // 提供方密钥只由后端实时读取，不回传模型密钥。
        apiKey: reusesProviderKey ? undefined : (form.apiKey.trim() || undefined),
        providerConfigId,
        useProvider: form.useProvider,
        // 整份回传：屏蔽开关的行就是空串，脱敏值原样带回即保持库中原值。
        headers,
      };
      const res = form.id === null
        ? await ModelAPI.add(payload)
        : await ModelAPI.update({ id: form.id, ...payload });
      if (isOk(res.code)) {
        toast(form.id === null
          ? t('settings.models.toastAdded')
          : t('settings.models.toastUpdated'), 'success');
        mode.value = 'list';
        await refreshAfterChange();
      } else {
        modelFormError.value = res.errMsg || (form.id === null
          ? t('settings.models.errAdd')
          : t('settings.models.errSave'));
      }
    } catch {
      modelFormError.value = t('settings.models.errNetwork');
    } finally {
      isSubmitting.value = false;
    }
  };

  const handleDeleteModel = async (item: ModelConfigVO) => {
    if (!item.id) return;
    const ok = await confirm({
      title: t('settings.models.confirmDeleteTitle'),
      content: t('settings.models.confirmDeleteContent', { name: item.modelName || t('settings.models.unnamed') }),
      type: 'danger',
      confirmText: t('common.remove'),
    });
    if (!ok) return;
    try {
      const res = await ModelAPI.deleteById(item.id);
      if (isOk(res.code)) {
        toast(t('settings.models.toastDeleted'), 'success');
        await refreshAfterChange();
      } else {
        void notice(res.errMsg || t('settings.models.errDelete'));
      }
    } catch {
      void notice(t('settings.models.errDeleteRetry'));
    }
  };

  // ---------------------------------------------------------- 远程 /models

  const isFetchingRemoteModels = ref(false);
  const remoteModelList = ref<OpenAIModelItem[]>([]);
  const isRemoteModelDropdownOpen = ref(false);
  const remoteModelSearch = ref('');
  const fetchRemoteModelError = ref('');

  const filteredRemoteModels = computed(() => {
    const q = remoteModelSearch.value.trim().toLowerCase();
    if (!q) return remoteModelList.value;
    return remoteModelList.value.filter(m =>
      m.id.toLowerCase().includes(q) || (m.owned_by && m.owned_by.toLowerCase().includes(q))
    );
  });

  const handleFetchRemoteModels = async (e?: Event) => {
    e?.stopPropagation();
    // 模型列表来自提供商的 API 基础地址（/models），与模型自己的完整请求地址无关。
    const providerConfigId = modelForm.value.providerConfigId;
    if (!providerConfigId || !providerBaseUrl(providerConfigId).trim()) {
      modelFormError.value = t('settings.models.errProviderRequiredForModels');
      return;
    }

    isFetchingRemoteModels.value = true;
    fetchRemoteModelError.value = '';
    isRemoteModelDropdownOpen.value = true;
    remoteModelSearch.value = '';

    try {
      const res = await ProviderAPI.discoverModels({
        providerConfigId,
        apiKey: modelForm.value.useProvider ? undefined : modelForm.value.apiKey.trim() || undefined,
      });
      if (!isOk(res.code) || !res.data) throw new Error('模型发现失败');
      const validItems: OpenAIModelItem[] = res.data;

      remoteModelList.value = validItems;
      if (validItems.length === 0) {
        fetchRemoteModelError.value = t('settings.models.errNoRemote');
      }
    } catch {
      fetchRemoteModelError.value = importCopy.value.failureHint;
    } finally {
      isFetchingRemoteModels.value = false;
    }
  };

  const handleSelectRemoteModel = (name: string) => {
    modelForm.value.modelName = name;
    isRemoteModelDropdownOpen.value = false;
    modelFormError.value = '';
  };

  const handleDocumentClick = (e: MouseEvent) => {
    const target = e.target as HTMLElement | null;
    if (!target?.closest('.model-dropdown-container')) {
      isRemoteModelDropdownOpen.value = false;
    }
  };

  onMounted(() => {
    loadAll();
    window.addEventListener('click', handleDocumentClick);
  });

  onBeforeUnmount(() => {
    window.removeEventListener('click', handleDocumentClick);
  });

  return {
    catalogGroups,
    providers,
    isModelLoading,
    modelErrorMsg,
    mode,
    isSubmitting,
    showApiKey,
    providerForm,
    providerFormError,
    batchProvider,
    batchExistingKeys,
    startBatchModels,
    refreshAfterChange,
    modelForm,
    modelFormError,
    isFetchingRemoteModels,
    remoteModelList,
    isRemoteModelDropdownOpen,
    remoteModelSearch,
    fetchRemoteModelError,
    filteredRemoteModels,
    loadAll,
    loadModels: loadAll,
    startAddProvider,
    startEditProvider,
    saveProviderForm,
    deleteProvider,
    startAddModel,
    startEditModel,
    handleProviderChange,
    providerBaseUrl,
    cancelForm,
    cancelModelForm: cancelForm,
    saveModelForm,
    handleDeleteModel,
    handleFetchRemoteModels,
    handleSelectRemoteModel,
  };
}
