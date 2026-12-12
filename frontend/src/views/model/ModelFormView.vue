<script setup lang='ts'>
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {useRoute, useRouter} from 'vue-router';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {ModelAPI, ProviderAPI} from '../../services/api';
import {useTheme} from '../../composables/useTheme';
import {useConfirm} from '../../composables/useConfirm';
import type {ModelConfigPayload, OpenAIModelItem, ProviderConfigVO} from '../../types/chat';
import {modelCapabilityOf, modelProtocolOf, type ModelCapability, type ModelProtocol} from '../../utils/modelCapabilities';
import ModelAdvancedOptions from '../../components/model/ModelAdvancedOptions.vue';
import SettingsSelect from '../../components/common/SettingsSelect.vue';
import LxSkeleton from '../../components/common/LxSkeleton.vue';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import LxInput from '../../components/common/LxInput.vue';

const route = useRoute();
const router = useRouter();
const { confirm } = useConfirm();

// 主题：接入全局共享主题状态（与聊天页共用偏好）
const { isDark, toggleTheme } = useTheme();

// 有 :id 参数为更新模式，否则为新增模式
const modelId = computed(() => String(route.params.id ?? ''));
const isEdit = computed(() => modelId.value !== '');

const emptyForm = () => ({ modelName: '', baseUrl: '', apiKey: '', vision: false, capability: 'CHAT' as ModelCapability,
  protocol: 'OPENAI' as ModelProtocol, useProvider: true, followProviderEndpoint: false,
  providerConfigId: '' as string | number });
const form = ref(emptyForm());
const providers = ref<ProviderConfigVO[]>([]);
const selectedProvider = computed(() =>
  providers.value.find(item => String(item.id) === String(form.value.providerConfigId)) ?? null);
/** 跟随时展示解析结果：地址输入框禁用，改用占位显示真实会请求的端点。 */
const followedEndpoint = computed(() => (form.value.protocol === 'ANTHROPIC'
  ? selectedProvider.value?.messagesEndpoint
  : selectedProvider.value?.chatEndpoint) ?? '');
const handleProviderChange = () => {
  if (!form.value.providerConfigId) {
    form.value.followProviderEndpoint = false;
    return;
  }
  // 还没写过端点就默认跟随提供商，先不弄一份副本；写过就是用户自己的覆盖。
  if (!form.value.baseUrl.trim()) form.value.followProviderEndpoint = true;
};

/**
 * 提供方下拉。value 一律按字符串进出，回写时**保留后端原始 id**：
 * provider id 可能超出 Number 安全整数范围（如 9007199254740993），
 * 中间若被 Number() 过一遍就会静默改号。
 */
const providerSelectOptions = computed(() => [
  { value: '', label: t('settings.models.ungrouped') },
  ...providers.value.map(provider => ({ value: String(provider.id), label: provider.name })),
]);

const selectProvider = (value: string) => {
  const provider = providers.value.find(item => String(item.id) === value);
  form.value.providerConfigId = provider ? provider.id : '';
  handleProviderChange();
};
const formError = ref('');
const loading = ref(false);
const submitting = ref(false);
/** 编辑模式下后端反馈的密钥配置状态（三态展示：已配置 / 未配置） */
const credentialConfigured = ref(false);
const clearing = ref(false);
const toast = ref('');
const toastType = ref<'success' | 'error'>('success');
let toastTimer: number | undefined;
const showToast = (text: string, type: 'success' | 'error' = 'success') => {
  toast.value = text;
  toastType.value = type;
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => {
    toast.value = '';
  }, 2500);
};

let detailRevision = 0;

// 路由复用表单时必须清空能力声明，旧详情响应不能覆盖新模型。
const loadDetail = async () => {
  const revision = ++detailRevision;
  form.value = emptyForm();
  credentialConfigured.value = false;
  formError.value = '';
  loading.value = isEdit.value;
  if (!isEdit.value) return;
  const selectedId = modelId.value;
  try {
    const res = await ModelAPI.findById(selectedId);
    if (revision !== detailRevision) return;
    if (isOk(res.code) && res.data) {
      form.value = {
        vision: res.data.vision,
        capability: modelCapabilityOf(res.data),
        protocol: modelProtocolOf(res.data),
        useProvider: res.data.useProvider,
        // 跟随时后端返回的是解析结果，只用于展示；提交时空串重新表达「跟随」。
        followProviderEndpoint: res.data.followProviderEndpoint ?? !res.data.baseUrl,
        providerConfigId: res.data.providerConfigId ?? '',
        modelName: res.data.modelName ?? '',
        baseUrl: res.data.baseUrl ?? '',
        // 掩码值不回填输入框：留空 = 保留（三态语义），避免把掩码当成新密钥提交
        apiKey: ''
      };
      credentialConfigured.value = res.data.credentialConfigured ?? false;
    } else {
            formError.value = t('model.loadFailed');
    }
  } catch {
    if (revision === detailRevision) formError.value = t('model.loadFailed');
  } finally {
    if (revision === detailRevision) loading.value = false;
  }
};

watch(modelId, loadDetail, { immediate: true });

// 切到跟随时丢掉手填副本：输入框禁用，展示交给提供商解析结果。
watch(() => form.value.followProviderEndpoint, follow => {
  if (follow) form.value.baseUrl = '';
});

const validate = () => {
  if (!form.value.modelName.trim()) {
        formError.value = t('settings.models.errNameRequired');
    return false;
  }
  if (!form.value.followProviderEndpoint && !form.value.baseUrl.trim()) {
        formError.value = t('model.endpointRequired');
    return false;
  }
  // 端点跟随提供商时必须有提供商可跟。
  if (form.value.followProviderEndpoint && !form.value.providerConfigId) {
    formError.value = t('settings.models.errProviderRequired');
    return false;
  }
  // 独立密钥编辑留空时保留原值，提供方密钥始终由后端读取。
  if (form.value.useProvider && !form.value.providerConfigId) {
    formError.value = t('settings.models.errProviderRequired');
    return false;
  }
  if (!isEdit.value && !form.value.useProvider && !form.value.apiKey.trim()) {
    formError.value = t('model.apiKeyRequired');
    return false;
  }
  return true;
};

const submit = async () => {
  formError.value = '';
  if (!validate()) return;
  submitting.value = true;
  try {
    const key = form.value.apiKey.trim();
    // apiKey 留空时不携带该字段（「保留」），带值即替换（「新增/替换」）；清除走 clearKey
    const payload: ModelConfigPayload = {
      vision: form.value.vision,
      capability: form.value.capability,
      // 生图与语音只有 OpenAI 兼容一套，对话才需要选协议。
      protocol: form.value.capability === 'CHAT' ? form.value.protocol : 'OPENAI',
      useProvider: form.value.useProvider,
      providerConfigId: form.value.providerConfigId || 0,
      modelName: form.value.modelName.trim(),
      // 跟随提供商时传空串：后端把空端点归一为「不存副本」，并即时校验能解析出端点。
      baseUrl: form.value.followProviderEndpoint ? '' : form.value.baseUrl.trim()
    };
    if (key && !form.value.useProvider) payload.apiKey = key;
    const res = isEdit.value
      ? await ModelAPI.update({ id: modelId.value, ...payload })
      : await ModelAPI.add(payload);
    if (isOk(res.code)) {
            showToast(isEdit.value ? t('model.saveSuccess') : t('model.addSuccess'));
      window.setTimeout(() => router.push('/models'), 600);
    } else {
      formError.value = res.errMsg || (isEdit.value ? t('model.saveFailed') : t('model.addFailed'));
    }
  } catch {
    formError.value = `${isEdit.value ? t('model.saveFailed') : t('model.addFailed')}`;
  } finally {
    submitting.value = false;
  }
};

/** 清除已配置密钥（三态之「清除」，独立端点，禁用空值表达） */
const clearKey = async () => {
    const ok = await confirm({
    title: t('model.clearKeyTitle'),
    content: t('model.clearKeyContent'),
    type: 'warning',
    confirmText: t('model.clear')
  });
  if (!ok) return;
  clearing.value = true;
  try {
    const res = await ModelAPI.clearCredential(modelId.value);
    if (isOk(res.code)) {
      credentialConfigured.value = false;
      form.value.useProvider = false;
      form.value.apiKey = '';
            showToast(t('model.keyCleared'));
    } else {
      showToast(t('model.clearFailed'), 'error');
    }
  } catch {
    showToast(t('model.clearFailed'), 'error');
  } finally {
    clearing.value = false;
  }
};

const goBack = () => router.push('/models');

const rootClass = computed(() => [
  'min-h-dvh w-full font-sans',
  isDark.value ? 'bg-lx-panel-surface-strong text-lx-primary-soft' : 'bg-lx-canvas-subtle text-lx-primary',
]);
const headerClass = computed(() => [
  'sticky top-0 z-20 h-14 px-4 flex items-center justify-between border-b backdrop-blur select-none',
  isDark.value ? 'bg-lx-panel-surface-strong/90 border-lx-panel-border' : 'bg-lx-surface-hover border-lx-border',
]);
const themeBtnClass = computed(() => [
  'p-2 rounded-xl border transition',
  isDark.value ? 'bg-lx-panel-surface border-lx-panel-border text-lx-warning hover:bg-lx-panel-hover' : 'bg-lx-canvas-subtle border-lx-border text-lx-tertiary hover:bg-lx-surface-sunken',
]);
const mutedText = computed(() => (isDark.value ? 'mt-1 text-xs text-lx-muted' : 'mt-1 text-xs text-lx-faint'));
const btnClass = computed(() => [
  'px-3 py-1.5 rounded-lg text-xs border transition disabled:opacity-40 disabled:cursor-not-allowed',
  isDark.value ? 'border-lx-panel-border text-lx-tertiary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-tertiary hover:bg-lx-surface-hover',
]);
const cardClass = computed(() => ['rounded-2xl border overflow-hidden', isDark.value ? 'border-lx-panel-border bg-lx-panel-surface-strong' : 'border-lx-border bg-lx-surface']);
const dividerClass = computed(() => (isDark.value ? 'border-lx-panel-border' : 'border-lx-border'));
const labelClass = computed(() => (isDark.value ? 'text-xs text-lx-muted' : 'text-xs text-lx-tertiary'));
const toastClass = computed(() => [
  'fixed bottom-6 left-1/2 -translate-x-1/2 z-50 px-4 py-2 rounded-xl text-xs shadow-lg',
  toastType.value === 'success' ? 'bg-lx-success text-lx-on-accent' : 'bg-lx-danger text-lx-on-accent',
]);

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
  const provider = providers.value.find(item => String(item.id) === String(form.value.providerConfigId));
  if (!provider || !provider.baseUrl?.trim()) {
    formError.value = t('model.baseUrlRequired');
    return;
  }

  isFetchingRemoteModels.value = true;
  fetchRemoteModelError.value = '';
  isRemoteModelDropdownOpen.value = true;
  remoteModelSearch.value = '';

  try {
    const res = await ProviderAPI.discoverModels({
      providerConfigId: provider.id,
      apiKey: form.value.useProvider ? undefined : form.value.apiKey.trim() || undefined,
    });
    if (!isOk(res.code) || !res.data) throw new Error(res.errMsg || t('model.fetchModelsFailed'));
    const validItems: OpenAIModelItem[] = res.data;

    remoteModelList.value = validItems;
    if (validItems.length === 0) {
            fetchRemoteModelError.value = t('model.noRemoteModels');
    }
  } catch (err: any) {
    console.error('获取模型列表失败:', err);
    fetchRemoteModelError.value = err.message || t('model.fetchModelsFailed');
  } finally {
    isFetchingRemoteModels.value = false;
  }
};

const handleSelectRemoteModel = (name: string) => {
  form.value.modelName = name;
  isRemoteModelDropdownOpen.value = false;
  formError.value = '';
};

const handleDocumentClick = (e: MouseEvent) => {
  const target = e.target as HTMLElement | null;
  if (!target?.closest('.model-dropdown-container')) {
    isRemoteModelDropdownOpen.value = false;
  }
};

onMounted(() => {
  window.addEventListener('click', handleDocumentClick);
  ProviderAPI.list().then(res => {
    if (isOk(res.code)) providers.value = res.data ?? [];
    else formError.value = res.errMsg || t('model.loadFailed');
  }).catch(() => { formError.value = t('model.loadFailed'); });
});

onBeforeUnmount(() => {
  window.removeEventListener('click', handleDocumentClick);
  if (toastTimer) window.clearTimeout(toastTimer);
});
</script>

<template>
  <SlotOutlet name="model.form.view" kind="single" :owner="{ isDark, isEdit }">
    <div :class='rootClass'>
    <header :class='headerClass'>
      <div class='flex items-center gap-3'>
                <button @click='goBack' :class='btnClass'>{{ t('model.backToListBtn') }}</button>
        <h1 class='text-sm font-bold tracking-wide'>{{ isEdit ? t('model.editTitle') : t('model.addTitle') }}</h1>
      </div>
      <button @click='toggleTheme' :class='themeBtnClass'>{{ isDark ? '☀️' : '🌙' }}</button>
    </header>

    <main class='max-w-2xl mx-auto px-4 py-6'>
      <div :class='cardClass'>
        <div class='px-5 py-4 border-b' :class='dividerClass'>
                    <h2 class='text-sm font-semibold'>{{ isEdit ? t('model.editConfigTitle') : t('model.addConfigTitle') }}</h2>
          <p :class='mutedText'>{{ isEdit ? t('model.modelIdLabel', { id: modelId }) : t('model.addConfigHint') }}</p>
        </div>

        <LxSkeleton v-if='loading' variant='form' :label="t('common.loading')" class='px-5 py-5' />

        <div v-else class='px-5 py-5 space-y-4'>
          <div class='space-y-1.5'>
            <label :class='labelClass'>{{ t('settings.models.providerSelectLabel') }}</label>
            <SettingsSelect
              id='model-provider'
              data-testid='model-provider'
              :label="t('settings.models.providerSelectLabel')"
              :model-value="String(form.providerConfigId ?? '')"
              :options="providerSelectOptions"
              @update:model-value="selectProvider"
            />
          </div>
          <div class='model-dropdown-container relative space-y-1.5' @click.stop>
            <label :class='labelClass'>{{ t('model.nameLabel') }} <span class='text-lx-danger'>*</span></label>
            <div class='flex items-center gap-2'>
              <LxInput v-model='form.modelName' size="md" class='flex-1 min-w-0' />
              <button
                type='button'
                :disabled='isFetchingRemoteModels'
                @click='handleFetchRemoteModels'
                class='px-3 py-2 rounded-lg text-xs font-medium shrink-0 flex items-center gap-1.5 transition border cursor-pointer select-none bg-lx-accent/10 border-lx-accent/30 text-lx-accent hover:bg-lx-accent-hover/20 disabled:opacity-50 disabled:cursor-not-allowed'
              >
                <svg v-if='isFetchingRemoteModels' class='w-3.5 h-3.5 animate-spin' fill='none' viewBox='0 0 24 24'>
                  <circle class='opacity-25' cx='12' cy='12' r='10' stroke='currentColor' stroke-width='4'></circle>
                  <path class='opacity-75' fill='currentColor' d='M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z'></path>
                </svg>
                <svg v-else class='w-3.5 h-3.5' fill='none' stroke='currentColor' viewBox='0 0 24 24'>
                  <path stroke-linecap='round' stroke-linejoin='round' stroke-width='2' d='M4 4v5h.582m15.356 2A8.001 8.001 0 004.582 9m0 0H9m11 11v-5h-.581m0 0a8.003 8.003 0 01-15.357-2m15.357 2H15' />
                </svg>
                <span>{{ isFetchingRemoteModels ? t('model.fetchingModels') : t('model.fetchModels') }}</span>
                <svg class='w-3 h-3 text-lx-muted' fill='none' stroke='currentColor' viewBox='0 0 24 24'>
                  <path stroke-linecap='round' stroke-linejoin='round' stroke-width='2' d='M19 9l-7 7-7-7' />
                </svg>
              </button>
            </div>

            <!-- 下拉列表 -->
            <div
              v-if='isRemoteModelDropdownOpen'
              :class="['absolute left-0 right-0 mt-1 max-h-60 overflow-hidden rounded-xl border shadow-xl py-1 z-30 flex flex-col text-xs', isDark ? 'bg-lx-panel-surface border-lx-panel-border' : 'bg-lx-surface border-lx-border']"
            >
              <div v-if='remoteModelList.length > 5' class='p-2 border-b' :class='dividerClass'>
                <LxInput
                  v-model='remoteModelSearch'
                  :placeholder='t("model.searchModels")'
                  size="sm"
                  class='w-full'
                  @click.stop
                />
              </div>
              <div v-if='isFetchingRemoteModels' class='py-4 text-center text-lx-muted flex items-center justify-center gap-2'>
                <svg class='w-3.5 h-3.5 animate-spin text-lx-accent' fill='none' viewBox='0 0 24 24'>
                  <circle class='opacity-25' cx='12' cy='12' r='10' stroke='currentColor' stroke-width='4'></circle>
                  <path class='opacity-75' fill='currentColor' d='M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z'></path>
                </svg>
                <span>{{ t('model.requestingModels') }}</span>
              </div>
              <div v-else-if='fetchRemoteModelError' class='p-3 text-lx-danger break-all space-y-1'>
                <div class='font-medium flex items-center gap-1.5'>
                  <svg class='w-3.5 h-3.5 shrink-0' fill='none' stroke='currentColor' viewBox='0 0 24 24'>
                    <path stroke-linecap='round' stroke-linejoin='round' stroke-width='2' d='M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z' />
                  </svg>
                  <span>{{ t('model.fetchFailed') }}</span>
                </div>
                <div class='text-lx-fs-sm opacity-90'>{{ fetchRemoteModelError }}</div>
              </div>
              <div v-else-if='filteredRemoteModels.length === 0' class='py-4 text-center text-lx-muted'>
                {{ remoteModelSearch ? t('model.noMatchedModels') : t('model.noRemoteModels') }}
              </div>
              <div v-else class='overflow-y-auto max-h-48 scrollbar-thin py-0.5'>
                <div
                  v-for='item in filteredRemoteModels'
                  :key='item.id'
                  @click='handleSelectRemoteModel(item.id)'
                  :class="[
                    'px-3 py-1.5 cursor-pointer flex items-center justify-between transition',
                    isDark ? 'hover:bg-lx-surface-hover' : 'hover:bg-lx-surface-sunken',
                    form.modelName === item.id ? 'text-lx-accent font-medium bg-lx-accent/10' : ''
                  ]"
                >
                  <div class='min-w-0 pr-2'>
                    <div class='font-mono text-xs truncate'>{{ item.id }}</div>
                    <div v-if='item.owned_by' class='text-lx-fs-xs text-lx-muted truncate'>
                      {{ t('model.organization', { owner: item.owned_by }) }}
                    </div>
                  </div>
                  <svg v-if='form.modelName === item.id' class='w-3.5 h-3.5 text-lx-accent shrink-0 ml-2' fill='none' stroke='currentColor' viewBox='0 0 24 24'>
                    <path stroke-linecap='round' stroke-linejoin='round' stroke-width='2' d='M5 13l4 4L19 7' />
                  </svg>
                </div>
              </div>
            </div>
          </div>
          <div class='space-y-1.5'>
            <label :class='labelClass'>{{ t("settings.models.endpointLabel") }} <span v-if='!form.followProviderEndpoint' class='text-lx-danger'>*</span></label>
            <label class='flex items-start gap-2 text-xs'>
              <input v-model='form.followProviderEndpoint' :disabled='!form.providerConfigId' data-testid='model-follow-endpoint' type='checkbox' />
              <span>{{ t('settings.models.useProviderEndpointLabel') }}
                <span class='block mt-1 opacity-60'>{{ t('settings.models.useProviderEndpointHelp') }}</span>
              </span>
            </label>
            <LxInput
              v-model='form.baseUrl'
              :disabled='form.followProviderEndpoint'
              class='w-full'
              :placeholder='form.followProviderEndpoint
                ? (followedEndpoint || t("settings.models.useProviderEndpointPlaceholder"))
                : t("model.baseUrlPlaceholder")'
            />
          </div>
          <div class='space-y-1.5'>
            <div class='flex items-center justify-between gap-2'>
              <label :class='labelClass'>API Key <span v-if='!isEdit && !form.useProvider' class='text-lx-danger'>*</span></label>
              <span
                v-if='isEdit && credentialConfigured'
                                class='inline-flex items-center px-2 py-0.5 rounded-full bg-lx-success/10 text-lx-success text-lx-fs-sm font-medium'
              >{{ t('model.keyConfigured') }}</span>
              <span
                v-else-if='isEdit'
                class='inline-flex items-center px-2 py-0.5 rounded-full bg-lx-surface-active/10 text-lx-muted text-lx-fs-sm'
              >{{ t('model.notConfigured') }}</span>
            </div>
            <label class='flex items-start gap-2 text-xs'>
              <input v-model='form.useProvider' data-testid='model-use-provider' type='checkbox' />
              <span>{{ t('settings.models.useProviderApiKeyLabel') }}
                <span class='block mt-1 opacity-60'>{{ t('settings.models.useProviderApiKeyHelp') }}</span>
              </span>
            </label>
            <LxInput
              v-model='form.apiKey'
              :disabled='form.useProvider'
              class='w-full'
              :placeholder='form.useProvider ? t("settings.models.useProviderApiKeyPlaceholder") : isEdit
                ? (credentialConfigured ? t("model.keyHintConfigured") : t("model.keyHintEmpty"))
                : "API Key"'
              autocomplete='off'
            />
            <button
              v-if='isEdit && credentialConfigured && !form.useProvider'
              type='button'
              :disabled='clearing'
              @click='clearKey'
              class='text-lx-fs-sm text-lx-danger hover:text-lx-danger-hover transition cursor-pointer disabled:opacity-50'
            >{{ clearing ? t('model.clearing') : t('model.clearKey') }}</button>
          </div>

          <ModelAdvancedOptions v-model:vision="form.vision" v-model:capability="form.capability"
            v-model:protocol="form.protocol" :is-dark="isDark" />
          <p v-if='formError' class='text-lx-fs-sm text-lx-danger'>{{ formError }}</p>

                    <div class='flex justify-end gap-2 pt-2'>
            <button @click='goBack' :class='btnClass'>{{ t('common.cancel') }}</button>
            <button :disabled='submitting' @click='submit' class='px-4 py-2 rounded-lg text-xs font-semibold bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent transition disabled:opacity-50'>{{ submitting ? t('model.submitting') : (isEdit ? t('model.saveChanges') : t('model.confirmAdd')) }}</button>
          </div>
        </div>
      </div>
    </main>

    <div v-if='toast' :class='toastClass'>{{ toast }}</div>
  </div>
  </SlotOutlet>
</template>
