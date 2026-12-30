<script setup lang="ts">
import {computed, inject, onMounted, ref, watch} from 'vue';
import {SETTINGS_SUBVIEW_ACTIVE_KEY} from '../settingsNav';
import {useModelsTab} from './useModelsTab';
import {useTheme} from '../../../composables/useTheme';
import {useI18n} from '../../../i18n';
import ModelInvocationField from '../../../components/model/ModelInvocationField.vue';
import ModelProtocolField from '../../../components/model/ModelProtocolField.vue';
import ModelVisionField from '../../../components/model/ModelVisionField.vue';
import ModelHeaderEditor from '../../../components/model/ModelHeaderEditor.vue';
import ModelsAdvancedSettings from './ModelsAdvancedSettings.vue';
import ModelSelectTrigger from '../../../components/model/ModelSelectTrigger.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import LxListCard from '../../../components/common/LxListCard.vue';
import LxCheckbox from '../../../components/common/LxCheckbox.vue';
import BatchModelsForm from './BatchModelsForm.vue';
import {useModelImportCopy} from './useModelImportCopy';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import LxInput from '../../../components/common/LxInput.vue';
import {capabilityLabel, modelCapabilityOf} from '../../../utils/modelCapabilities';

const props = defineProps<{
  isDark?: boolean;
}>();

const { t } = useI18n();
const importCopy = useModelImportCopy();
const { isDark: globalIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? globalIsDark.value);

// 全局配置（流式开关与重试参数）由底部高级设置区消费；这里只负责在进入页签时拉一次，
// 否则用户直接打开「模型」页签时开关永远 disabled。
const configStore = useUserConfigStore();
onMounted(() => {
  configStore.load();
});

const emit = defineEmits<{
  (e: 'modelUpdated'): void;
  (e: 'openCompaction'): void;
}>();

const {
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
  isRemoteModelDropdownOpen,
  remoteModelSearch,
  fetchRemoteModelError,
  filteredRemoteModels,
  loadAll,
  startAddProvider,
  startEditProvider,
  saveProviderForm,
  deleteProvider,
  startAddModel,
  startEditModel,
  handleProviderChange,
  providerBaseUrl,
  cancelForm,
  saveModelForm,
  handleDeleteModel,
  handleFetchRemoteModels,
  handleSelectRemoteModel,
} = useModelsTab(() => emit('modelUpdated'));

const ungroupedLabel = computed(() => t('settings.models.ungrouped'));

/** 模型表单的提供方下拉：空归属显示为「未分组」(0)，后端据此解除归属。 */
const providerOptions = computed(() => [
  ...providers.value.map(provider => ({
    label: provider.name,
    value: String(provider.id),
    avatar: provider.icon ?? undefined,
  })),
  { label: ungroupedLabel.value, value: '0' },
]);

const selectedProviderValue = computed<string>({
  get: () => String(modelForm.value.providerConfigId ?? 0),
  set: (value) => handleProviderChange(value === '0' ? 0 : value),
});

const groupTitle = (name?: string | null) => name?.trim() || ungroupedLabel.value;

/**
 * 聚合分组里没有密钥与排序字段，编辑要走完整 provider 记录；
 * 找不到（悬空引用/未分组）就不提供编辑入口。
 */
const editProviderOfGroup = (providerConfigId?: string | number | null) => {
  if (providerConfigId === null || providerConfigId === undefined) return;
  const provider = providers.value.find(item => String(item.id) === String(providerConfigId));
  if (provider) startEditProvider(provider);
};

const setSubViewActive = inject(SETTINGS_SUBVIEW_ACTIVE_KEY, () => {});
const modelFormSubTab = ref<'basic' | 'other'>('basic');
watch(mode, (next) => {
  setSubViewActive(next !== 'list');
  if (next === 'model-form') modelFormSubTab.value = 'basic';
}, { immediate: true });
const underlineTabBase = 'relative inline-flex items-center gap-1.5 pb-2.5 text-xs transition cursor-pointer';

const labelClass = 'block text-xs font-medium text-lx-primary-soft mb-1.5';
const ghostBtnClass =
  'h-8 px-3 rounded-xl border border-lx-border text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover hover:text-lx-primary transition cursor-pointer';
const primaryBtnClass =
  'inline-flex items-center justify-center h-8 px-3.5 rounded-xl text-xs font-medium bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent transition cursor-pointer shrink-0 active:scale-[0.98]';
const dangerBtnClass =
  'h-8 px-2.5 rounded-xl text-xs font-medium text-lx-danger hover:bg-lx-danger-soft transition cursor-pointer';
const addRowClass =
  'w-full py-2.5 text-lx-fs-sm flex items-center justify-center gap-1.5 border-t border-lx-border-faint text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer';
const capabilityBadgeClass =
  'shrink-0 text-lx-fs-xs px-1.5 py-0.5 rounded-full border border-lx-border-subtle text-lx-faint tracking-tight';
</script>

<template>
  <div class="h-full min-h-0 flex flex-col">
    <!-- ============================== 列表 ============================== -->
    <div v-if="mode === 'list'" class="h-full min-h-0 flex flex-col gap-4">
      <div class="shrink-0 flex items-center justify-between gap-3">
        <p class="text-lx-fs-sm leading-relaxed text-lx-muted min-w-0">
          {{ t('settings.models.subtitle') }}
        </p>
        <div class="shrink-0 flex items-center gap-2">
          <button
            type="button"
            data-testid="open-compaction"
            @click="emit('openCompaction')"
            :class="ghostBtnClass"
          >
            {{ t('settings.nav.compaction') }}
          </button>
          <button
            type="button"
            @click="startAddProvider()"
            :class="primaryBtnClass"
          >
            {{ t('settings.models.addProvider') }}
          </button>
        </div>
      </div>

      <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-4 pr-1 pb-2 [scrollbar-gutter:stable]">
      <LxSkeleton v-if="isModelLoading" variant="cards" :rows="3" :label="t('settings.models.loading')" />

      <div v-else-if="modelErrorMsg" class="py-6 text-center text-xs text-lx-danger space-y-2 rounded-2xl border border-dashed border-lx-border-subtle">
        <p>{{ modelErrorMsg }}</p>
        <button
          type="button"
          @click="loadAll"
          :class="ghostBtnClass"
        >
          {{ t('common.retry') }}
        </button>
      </div>

      <div v-else class="space-y-3">
        <div
          v-if="catalogGroups.length === 0"
          class="py-12 text-center text-xs border border-dashed rounded-2xl border-lx-border-subtle text-lx-faint"
        >
          {{ t('settings.models.empty') }}
        </div>

        <!-- 提供商卡片：图标 + 名称 + 模型数 + 编辑/删除，下挂模型列表 -->
        <LxListCard v-for="(group, groupIndex) in catalogGroups" :key="group.providerConfigId ?? `ungrouped-${groupIndex}`" as="section" flush>
          <div class="flex items-center justify-between gap-2 px-4 py-3 border-b border-lx-border-faint">
            <div class="flex items-center gap-2 min-w-0">
              <ProviderIcon :icon="group.providerIcon" :name="group.providerName" :size="18" />
              <span class="font-semibold text-xs text-lx-primary truncate">
                {{ groupTitle(group.providerName) }}
              </span>
              <span
                class="shrink-0 text-lx-fs-xs px-2 py-0.5 rounded-full border border-lx-border-subtle text-lx-muted tracking-tight"
              >{{ t('settings.models.providerModels', { count: group.modelCount }) }}</span>
            </div>
            <div v-if="group.providerConfigId" class="flex items-center gap-1.5 shrink-0">
              <button type="button" :class="ghostBtnClass" @click="startBatchModels(group.providerConfigId)">
                {{ importCopy.batch }}
              </button>
              <button type="button" :class="ghostBtnClass" @click="editProviderOfGroup(group.providerConfigId)">
                {{ t('common.edit') }}
              </button>
              <button
                type="button"
                :class="dangerBtnClass"
                @click="deleteProvider({ id: group.providerConfigId, name: groupTitle(group.providerName) })"
              >
                {{ t('common.remove') }}
              </button>
            </div>
          </div>

          <div>
            <div
              v-for="(item, itemIndex) in group.models"
              :key="item.id"
              :class="[
                'flex items-center justify-between gap-3 px-4 py-2.5 hover:bg-lx-surface-hover transition-colors',
                itemIndex > 0 ? 'border-t border-lx-border-faint' : ''
              ]"
            >
              <div class="flex items-center gap-2 min-w-0">
                <span class="text-xs truncate text-lx-secondary">
                  {{ item.modelName || t('settings.models.unnamed') }}
                </span>
                <!-- 能力徽章：用途说明这一行为哪种请求服务，识图说明能否直接读图。 -->
                <span :class="capabilityBadgeClass">{{ capabilityLabel(modelCapabilityOf(item)) }}</span>
                <span v-if="item.vision" :class="capabilityBadgeClass">{{ t('settings.models.capabilityVision') }}</span>
              </div>
              <div class="flex items-center gap-1 shrink-0">
                <button type="button" :data-testid="`model-edit-${item.id}`" class="text-lx-fs-sm px-2.5 py-1 rounded-lg transition cursor-pointer text-lx-muted hover:text-lx-primary hover:bg-lx-surface-selected" @click="startEditModel(item)">
                  {{ t('common.edit') }}
                </button>
                <button type="button" class="text-lx-fs-sm px-2.5 py-1 rounded-lg transition cursor-pointer text-lx-danger hover:bg-lx-danger-soft" @click="handleDeleteModel(item)">
                  {{ t('common.remove') }}
                </button>
              </div>
            </div>

            <div v-if="group.models.length === 0" class="px-4 py-3 text-lx-fs-sm text-lx-faint">
              {{ t('settings.models.emptyGroup') }}
            </div>

            <button type="button" :class="addRowClass" @click="startAddModel(group.providerConfigId ?? null)">
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
              </svg>
              {{ t('settings.models.addModel') }}
            </button>
          </div>
        </LxListCard>
      </div>

      <!-- 高级设置：流式输出与重试策略都是「影响所有对话」的低频项，收在列表底部默认折叠 -->
      <ModelsAdvancedSettings />
      </div>
    </div>

    <!-- ========================== 提供商表单 ========================== -->
    <div v-else-if="mode === 'provider-form'" class="h-full min-h-0 flex flex-col gap-4">
      <div class="shrink-0 flex items-center justify-between pb-3 border-b border-lx-border-faint">
        <div class="flex items-center gap-2">
          <button
            type="button"
            @click="cancelForm"
            :title="t('settings.models.backToList')"
            class="p-1.5 rounded-xl text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer"
          >
            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15 19l-7-7 7-7" />
            </svg>
          </button>
          <h4 class="text-sm font-bold tracking-tight text-lx-primary">
            {{ providerForm.id !== null ? t('settings.models.editProviderHeading') : t('settings.models.addProviderHeading') }}
          </h4>
        </div>
        <span class="text-lx-fs-sm text-lx-muted">{{ t('settings.models.providerFormSubtitle') }}</span>
      </div>

      <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-3.5 pr-1 pb-2 [scrollbar-gutter:stable]">
        <div v-if="providerForm.id === null" class="flex items-center gap-3 text-xs text-lx-muted" aria-label="steps">
          <span class="text-lx-accent font-medium">1 · {{ importCopy.connection }}</span><span>→</span><span>2 · {{ importCopy.selection }}</span>
        </div>
        <div>
          <label :class="labelClass">{{ t('settings.models.providerNameLabel') }} <span class="text-lx-danger">*</span></label>
          <LxInput v-model="providerForm.name" data-testid="provider-name" :placeholder="t('settings.models.providerNamePlaceholder')" class="w-full h-9" />
        </div>

        <div>
          <label for="provider-base-url" :class="labelClass">{{ t('settings.models.baseUrlLabel') }} <span class="text-lx-danger">*</span></label>
          <LxInput id="provider-base-url" v-model="providerForm.baseUrl" :placeholder="t('settings.models.baseUrlPlaceholder')" class="w-full h-9" />
          <p class="mt-1 text-lx-fs-sm text-lx-faint">{{ importCopy.urlHelp }}</p>
        </div>

        <div>
          <label :class="labelClass">{{ t('settings.models.providerIconLabel') }}</label>
          <div class="flex items-center gap-2">
            <LxInput
              v-model="providerForm.icon"
              :placeholder="t('settings.models.providerIconPlaceholder')"
              class="flex-1 min-w-0 h-9"
            />
            <ProviderIcon
              v-if="providerForm.icon.trim()"
              :icon="providerForm.icon"
              :name="providerForm.name"
              :size="24"
            />
          </div>
          <p class="mt-1 text-lx-fs-sm text-lx-faint">
            {{ t('settings.models.providerIconHelp') }}
          </p>
        </div>

        <div>
          <label :class="labelClass">{{ t('settings.models.providerApiKeyLabel') }}</label>
          <div class="relative">
            <LxInput
              v-model="providerForm.apiKey"
              data-testid="provider-api-key"
              :type="showApiKey ? 'text' : 'password'"
              :placeholder="providerForm.id !== null ? t('settings.models.apiKeyEditPlaceholder') : t('settings.models.providerApiKeyPlaceholder')"
              class="w-full h-9 pr-10"
            />
            <button
              type="button"
              @click="showApiKey = !showApiKey"
              class="absolute right-2.5 top-1/2 -translate-y-1/2 text-lx-muted hover:text-lx-primary cursor-pointer p-1 transition"
              :title="showApiKey ? t('settings.models.hideKey') : t('settings.models.showKey')"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M15 12a3 3 0 11-6 0 3 3 0 016 0z" />
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M2.458 12C3.732 7.943 7.523 5 12 5c4.478 0 8.268 2.943 9.542 7-1.274 4.057-5.064 7-9.542 7-4.477 0-8.268-2.943-9.542-7z" />
              </svg>
            </button>
          </div>
          <p class="mt-1 text-lx-fs-sm text-lx-faint">
            {{ importCopy.keyHelp }}
          </p>
        </div>

        <ModelHeaderEditor v-model="providerForm.headers" />

        <div v-if="providerFormError" class="text-xs text-lx-danger font-medium">{{ providerFormError }}</div>
      </div>

      <div class="shrink-0 flex items-center justify-end gap-2.5 border-t border-lx-border-faint pt-3">
        <button type="button" @click="cancelForm" :class="[ghostBtnClass, 'h-9 px-4']">{{ t('common.cancel') }}</button>
        <button
          type="button"
          @click="saveProviderForm"
          :disabled="isSubmitting"
          :class="[
            'inline-flex items-center justify-center h-9 px-5 rounded-xl text-xs font-medium text-lx-on-accent transition cursor-pointer',
            isSubmitting ? 'bg-lx-accent opacity-60 cursor-not-allowed' : 'bg-lx-accent hover:bg-lx-accent-hover active:scale-[0.98]'
          ]"
        >
          {{ isSubmitting ? t('common.saving') : providerForm.id === null ? importCopy.next : t('common.save') }}
        </button>
      </div>
    </div>

    <!-- ============================ 模型表单 ============================ -->
    <div v-else-if="mode === 'batch-form'" class="flex-1 min-h-0 overflow-y-auto overscroll-contain pr-1 pb-2 [scrollbar-gutter:stable]">
      <BatchModelsForm v-if="batchProvider" :key="batchProvider.id"
        :provider="batchProvider" :existing-keys="batchExistingKeys" :is-dark="isDark"
        @back="cancelForm" @edit="startEditProvider(batchProvider)" @updated="refreshAfterChange" />
      <div v-else class="space-y-3 text-xs" role="alert">
        <p>{{ t('settings.models.errLoadConfig') }}</p>
        <button type="button" :class="ghostBtnClass" @click="cancelForm">{{ importCopy.back }}</button>
      </div>
    </div>

    <div v-else-if="mode === 'model-form'" class="h-full min-h-0 flex flex-col gap-4">
      <div class="shrink-0 flex items-center justify-between pb-3 border-b border-lx-border-faint">
        <div class="flex items-center gap-2">
          <button
            type="button"
            @click="cancelForm"
            :title="t('settings.models.backToList')"
            class="p-1.5 rounded-xl text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer"
          >
            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15 19l-7-7 7-7" />
            </svg>
          </button>
          <h4 class="text-sm font-bold tracking-tight text-lx-primary">
            {{ modelForm.id !== null ? t('settings.models.editHeading') : t('settings.models.addModelHeading') }}
          </h4>
        </div>
        <span class="text-lx-fs-sm text-lx-muted">{{ t('settings.models.modelFormSubtitle') }}</span>
      </div>

      <div role="tablist" class="shrink-0 flex items-center gap-5 border-b border-lx-border-faint">
        <button
          type="button"
          role="tab"
          :aria-selected="modelFormSubTab === 'basic'"
          data-testid="model-form-tab-basic"
          :class="[underlineTabBase, modelFormSubTab === 'basic' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="modelFormSubTab = 'basic'"
        >
          <span>{{ t('settings.models.formTabBasic') }}</span>
          <span v-if="modelFormSubTab === 'basic'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="modelFormSubTab === 'other'"
          data-testid="model-form-tab-other"
          :class="[underlineTabBase, modelFormSubTab === 'other' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="modelFormSubTab = 'other'"
        >
          <span>{{ t('settings.models.formTabOther') }}</span>
          <span v-if="modelFormSubTab === 'other'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
      </div>

      <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain pr-1 pb-2 [scrollbar-gutter:stable]">
        <div v-show="modelFormSubTab === 'basic'" role="tabpanel" class="space-y-4">
        <div>
          <label :class="labelClass">{{ t('settings.models.providerSelectLabel') }}</label>
          <SettingsSelect
            id="model-provider-select"
            :label="t('settings.models.providerSelectLabel')"
            :model-value="selectedProviderValue"
            :options="providerOptions"
            :placeholder="ungroupedLabel"
            @update:model-value="selectedProviderValue = $event"
          >
            <template #trigger="{ selected, isOpen: menuOpen }">
              <ModelSelectTrigger :selected="selected" :is-open="menuOpen" :placeholder="ungroupedLabel" />
            </template>
          </SettingsSelect>
          <p class="mt-1 text-lx-fs-sm text-lx-faint">
            {{ t('settings.models.providerSelectHelp') }}
          </p>
        </div>

        <div class="model-dropdown-container relative" @click.stop>
          <label :class="labelClass">{{ t('settings.models.modelNameLabel') }} <span class="text-lx-danger">*</span></label>
          <div class="flex items-center gap-2">
            <LxInput v-model="modelForm.modelName" :placeholder="t('settings.models.modelNamePlaceholder')" class="flex-1 min-w-0 h-9" />
            <button
              type="button"
              :disabled="isFetchingRemoteModels"
              @click="handleFetchRemoteModels"
              :class="[
                'h-9 px-3 rounded-xl text-xs font-medium shrink-0 flex items-center gap-1.5 transition border border-lx-border cursor-pointer select-none',
                isFetchingRemoteModels
                  ? 'opacity-60 cursor-not-allowed bg-lx-field-bg dark:bg-lx-surface-sunken text-lx-muted'
                  : 'bg-lx-accent-soft text-lx-accent hover:bg-lx-surface-hover'
              ]"
            >
              <svg v-if="isFetchingRemoteModels" class="w-3.5 h-3.5 animate-spin" fill="none" viewBox="0 0 24 24">
                <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
                <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4z"></path>
              </svg>
              <span>{{ isFetchingRemoteModels ? t('settings.models.fetching') : t('settings.models.fetchModels') }}</span>
            </button>
          </div>

          <transition name="dropdown-down-center">
            <div
              v-if="isRemoteModelDropdownOpen"
              class="absolute left-0 right-0 mt-1 max-h-60 overflow-hidden rounded-xl border border-lx-border lx-material-popover text-lx-primary py-1 z-30 flex flex-col text-xs origin-top"
            >
              <div class="p-2 border-b border-lx-border-faint">
                <LxInput
                  v-model="remoteModelSearch"
                  :placeholder="t('settings.models.searchModels')"
                  size="sm"
                  class="w-full"
                  @click.stop
                />
              </div>
              <div v-if="isFetchingRemoteModels" class="py-4 text-center text-lx-muted">
                {{ t('settings.models.fetchingRemote') }}
              </div>
              <div v-else-if="fetchRemoteModelError" class="p-3 text-lx-danger break-all space-y-1">
                <div class="font-medium">{{ t('settings.models.fetchFailed') }}</div>
                <div class="text-lx-fs-sm opacity-90">{{ fetchRemoteModelError }}</div>
              </div>
              <div v-else-if="filteredRemoteModels.length === 0" class="py-4 text-center text-lx-muted">
                {{ remoteModelSearch ? t('settings.models.noMatch') : t('settings.models.errNoRemote') }}
              </div>
              <div v-else class="overflow-y-auto max-h-48 scrollbar-thin py-0.5">
                <div
                  v-for="item in filteredRemoteModels"
                  :key="item.id"
                  @click="handleSelectRemoteModel(item.id)"
                  :class="[
                    'px-3 py-1.5 cursor-pointer flex items-center justify-between transition',
                    modelForm.modelName === item.id
                      ? 'text-lx-accent font-medium bg-lx-accent-soft'
                      : 'text-lx-secondary hover:bg-lx-surface-selected'
                  ]"
                >
                  <div class="font-mono text-xs truncate">{{ item.id }}</div>
                  <div v-if="item.owned_by" class="text-lx-fs-xs text-lx-muted truncate ml-2">{{ item.owned_by }}</div>
                </div>
              </div>
            </div>
          </transition>
        </div>

        <div>
          <div class="flex items-center justify-between gap-3 mb-1.5">
            <label class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.models.endpointLabel') }}
              <span v-if="!modelForm.followProviderEndpoint" class="text-lx-danger">*</span>
            </label>
            <label
              class="flex items-center gap-1.5 text-xs select-none"
              :class="modelForm.providerConfigId ? 'cursor-pointer' : 'cursor-not-allowed opacity-60'"
            >
              <LxCheckbox
                v-model="modelForm.followProviderEndpoint"
                :disabled="!modelForm.providerConfigId"
                data-testid="model-follow-endpoint"
              />
              <span class="text-lx-secondary">{{ t('settings.models.useProviderEndpointLabel') }}</span>
            </label>
          </div>

          <LxInput
            v-model="modelForm.baseUrl"
            :disabled="modelForm.followProviderEndpoint"
            :placeholder="modelForm.followProviderEndpoint
              ? (providerBaseUrl(modelForm.providerConfigId) || t('settings.models.useProviderEndpointPlaceholder'))
              : t('settings.models.endpointPlaceholder')"
            class="w-full h-9"
          />
          <p class="mt-1 text-[11px] text-lx-muted">{{ t('settings.models.useProviderEndpointHelp') }}</p>
        </div>

        <div>
          <div class="flex items-center justify-between gap-3 mb-1.5">
            <label class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.models.apiKeyLabel') }}
              <span v-if="modelForm.id === null && !modelForm.useProvider" class="text-lx-danger">*</span>
            </label>
            <label class="flex items-center gap-1.5 text-xs cursor-pointer select-none">
              <LxCheckbox
                v-model="modelForm.useProvider"
                data-testid="model-use-provider"
              />
              <span class="text-lx-secondary">{{ t('settings.models.useProviderApiKeyLabel') }}</span>
            </label>
          </div>

          <div class="relative">
            <LxInput
              v-model="modelForm.apiKey"
              :type="showApiKey ? 'text' : 'password'"
              :disabled="modelForm.useProvider"
              :placeholder="modelForm.useProvider
                ? t('settings.models.useProviderApiKeyPlaceholder')
                : (modelForm.id !== null ? t('settings.models.apiKeyEditPlaceholder') : t('settings.models.apiKeyAddPlaceholder'))"
              class="w-full h-9 pr-10"
            />
            <button
              type="button"
              @click="showApiKey = !showApiKey"
              class="absolute right-2.5 top-1/2 -translate-y-1/2 text-lx-muted hover:text-lx-primary cursor-pointer p-1 transition"
              :title="showApiKey ? t('settings.models.hideKey') : t('settings.models.showKey')"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M15 12a3 3 0 11-6 0 3 3 0 016 0z" />
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M2.458 12C3.732 7.943 7.523 5 12 5c4.478 0 8.268 2.943 9.542 7-1.274 4.057-5.064 7-9.542 7-4.477 0-8.268-2.943-9.542-7z" />
              </svg>
            </button>
          </div>
          <p class="mt-1 text-[11px] text-lx-muted">{{ t('settings.models.useProviderApiKeyHelp') }}</p>
        </div>

        </div>

        <div v-show="modelFormSubTab === 'other'" role="tabpanel" class="space-y-4">
          <ModelHeaderEditor v-model="modelForm.headers" allow-suppress />

          <ModelInvocationField v-model="modelForm.capability" :is-dark="isDark" />

          <ModelProtocolField v-if="modelForm.capability === 'CHAT'" v-model="modelForm.protocol" :is-dark="isDark" />

          <ModelVisionField v-model="modelForm.vision" :is-dark="isDark" />
        </div>
      </div>

      <div v-if="modelFormError" class="shrink-0 text-xs text-lx-danger font-medium">{{ modelFormError }}</div>

      <div class="shrink-0 flex items-center justify-end gap-2.5 border-t border-lx-border-faint pt-3">
        <button type="button" @click="cancelForm" :class="[ghostBtnClass, 'h-9 px-4']">{{ t('common.cancel') }}</button>
        <button
          type="button"
          @click="saveModelForm"
          :disabled="isSubmitting"
          :class="[
            'inline-flex items-center justify-center h-9 px-5 rounded-xl text-xs font-medium text-lx-on-accent transition cursor-pointer',
            isSubmitting ? 'bg-lx-accent opacity-60 cursor-not-allowed' : 'bg-lx-accent hover:bg-lx-accent-hover active:scale-[0.98]'
          ]"
        >
          {{ isSubmitting ? t('common.saving') : t('common.save') }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 下拉菜单向下展开动画 (顶部居中对齐) */
.dropdown-down-center-enter-active {
  transition: opacity 0.2s cubic-bezier(0.16, 1, 0.3, 1), transform 0.2s cubic-bezier(0.16, 1, 0.3, 1);
  transform-origin: top center;
}

.dropdown-down-center-leave-active {
  transition: opacity 0.15s ease-in, transform 0.15s ease-in;
  transform-origin: top center;
}

.dropdown-down-center-enter-from {
  opacity: 0;
  transform: translateY(-8px) scaleY(0.85);
}

.dropdown-down-center-leave-from {
  opacity: 1;
  transform: translateY(0) scaleY(1);
}

.dropdown-down-center-leave-to {
  opacity: 0;
  transform: translateY(-6px) scaleY(0.9);
}
</style>
