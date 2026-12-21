<script setup lang="ts">
import {computed, onMounted, ref, watch} from 'vue';
import {t} from '../../../i18n';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {useToast} from '../../../composables/useToast';
import {isElectron} from '../../../utils/platform';
import {
  ACTION_TIMEOUT_OPTIONS,
  ZOOM_OPTIONS,
  formatStorageBytes,
  normalizeDomainRule,
  type BrowserDataInfo,
  type BrowserNewWindowBehavior,
  type BrowserSearchEngine,
  type BrowserSettingsPatch,
} from '../../../types/browserSettings';

defineProps<{
  isDark?: boolean;
}>();

const store = useUserConfigStore();
const {toast} = useToast();

const settings = computed(() => store.browserSettings);
const settingsDisabled = computed(
  () => !store.loaded || store.savingKeys.has('browserSettings'),
);
const uaSanitizationDisabled = computed(
  () => !store.loaded || store.savingKeys.has('browserUaSanitization'),
);

const newDomainInput = ref('');
const customSearchDraft = ref('');
const proxyUrlDraft = ref('');

const hasDesktopBridge = computed(
  () => isElectron() && Boolean(window.electronAPI?.browserSettings),
);
const dataInfo = ref<BrowserDataInfo | null>(null);
const clearingData = ref(false);

const syncDraftsFromStore = () => {
  customSearchDraft.value = settings.value.customSearchUrl;
  proxyUrlDraft.value = settings.value.proxyUrl;
};

watch(
  () => [settings.value.customSearchUrl, settings.value.proxyUrl],
  syncDraftsFromStore,
  {immediate: true},
);

const savePatch = async (patch: BrowserSettingsPatch): Promise<boolean> => {
  const ok = await store.patchBrowserSettings(patch);
  if (!ok) {
    toast(t('settings.browser.errSettingsSave'), 'danger');
  }
  return ok;
};

const toggleUaSanitization = async (next: boolean): Promise<void> => {
  const ok = await store.patch('browserUaSanitization', next, {browserUaSanitization: next});
  if (!ok) {
    toast(t('settings.browser.errUaSanitizationSave'), 'danger');
  }
};

const addBlockedDomain = async (): Promise<void> => {
  const normalized = normalizeDomainRule(newDomainInput.value);
  if (!normalized) {
    toast(t('settings.browser.errInvalidDomain'), 'danger');
    return;
  }
  if (settings.value.blockedDomains.includes(normalized)) {
    toast(t('settings.browser.errDuplicateDomain'), 'info');
    return;
  }
  const ok = await savePatch({
    blockedDomains: [...settings.value.blockedDomains, normalized],
  });
  if (ok) {
    newDomainInput.value = '';
  }
};

const removeBlockedDomain = async (domain: string): Promise<void> => {
  await savePatch({
    blockedDomains: settings.value.blockedDomains.filter((d) => d !== domain),
  });
};

const commitCustomSearchUrl = async (): Promise<void> => {
  const trimmed = customSearchDraft.value.trim();
  if (trimmed === settings.value.customSearchUrl) return;
  await savePatch({customSearchUrl: trimmed});
};

const commitProxyUrl = async (): Promise<void> => {
  const trimmed = proxyUrlDraft.value.trim();
  if (trimmed === settings.value.proxyUrl) return;
  await savePatch({proxyUrl: trimmed});
};

const searchEngineOptions: ReadonlyArray<{value: BrowserSearchEngine; labelKey: string}> = [
  {value: 'bing', labelKey: 'settings.browser.engineBing'},
  {value: 'google', labelKey: 'settings.browser.engineGoogle'},
  {value: 'baidu', labelKey: 'settings.browser.engineBaidu'},
  {value: 'duckduckgo', labelKey: 'settings.browser.engineDuckDuckGo'},
  {value: 'custom', labelKey: 'settings.browser.engineCustom'},
];

const newWindowOptions: ReadonlyArray<{value: BrowserNewWindowBehavior; labelKey: string}> = [
  {value: 'tab', labelKey: 'settings.browser.newWindowTab'},
  {value: 'external', labelKey: 'settings.browser.newWindowExternal'},
];

const loadDataInfo = async (): Promise<void> => {
  const api = window.electronAPI?.browserSettings;
  if (!api) return;
  try {
    const res = await api.getDataInfo();
    if (res.ok) {
      dataInfo.value = res.data;
    }
  } catch {
    // 非桌面环境或目录尚未创建时静默忽略
  }
};

const handleOpenDataDir = async (): Promise<void> => {
  const api = window.electronAPI?.browserSettings;
  if (!api) return;
  try {
    const res = await api.openDataDir();
    if (!res.ok) {
      toast(res.error || t('settings.browser.errDataAction'), 'danger');
    }
  } catch {
    toast(t('settings.browser.errDataAction'), 'danger');
  }
};

const handleClearData = async (): Promise<void> => {
  const api = window.electronAPI?.browserSettings;
  if (!api || clearingData.value) return;
  clearingData.value = true;
  try {
    const res = await api.clearData();
    if (!res.ok) {
      toast(res.error || t('settings.browser.errDataAction'), 'danger');
      return;
    }
    dataInfo.value = {
      dataDir: res.data.dataDir,
      dataSizeBytes: res.data.dataSizeBytes,
    };
    toast(t('settings.browser.sessionDataCleared'), 'success');
  } catch {
    toast(t('settings.browser.errDataAction'), 'danger');
  } finally {
    clearingData.value = false;
  }
};

onMounted(async () => {
  await store.load();
  syncDraftsFromStore();
  void loadDataInfo();
});
</script>

<template>
  <div class="space-y-6" data-testid="browser-settings-tab">
    <!-- 1. 自动化操控（Agent 行为） -->
    <section class="space-y-3">
      <div class="space-y-1">
        <h3 class="text-sm font-semibold text-lx-primary">
          {{ t('settings.browser.automationSectionTitle') }}
        </h3>
        <p class="text-xs leading-relaxed text-lx-muted">
          {{ t('settings.browser.automationSectionDesc') }}
        </p>
      </div>

      <div class="divide-y divide-lx-border-subtle rounded-2xl border border-lx-border-subtle bg-lx-surface-card">
        <div class="flex items-center justify-between gap-4 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.autoOpenPanelTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.autoOpenPanelDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-auto-open-panel-switch"
            :aria-checked="settings.autoOpenPanel"
            :disabled="settingsDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              settings.autoOpenPanel ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="savePatch({autoOpenPanel: !settings.autoOpenPanel})"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                settings.autoOpenPanel ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <div class="flex items-center justify-between gap-4 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.showAgentHudTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.showAgentHudDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-show-agent-hud-switch"
            :aria-checked="settings.showAgentHud"
            :disabled="settingsDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              settings.showAgentHud ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="savePatch({showAgentHud: !settings.showAgentHud})"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                settings.showAgentHud ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <div class="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.actionTimeoutTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.actionTimeoutDesc') }}
            </p>
          </div>
          <div class="inline-flex shrink-0 items-center gap-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken p-0.5">
            <button
              v-for="sec in ACTION_TIMEOUT_OPTIONS"
              :key="sec"
              type="button"
              :disabled="settingsDisabled"
              :class="[
                'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                settings.actionTimeoutSec === sec
                  ? 'bg-lx-accent text-lx-on-accent font-medium shadow-xs'
                  : 'text-lx-muted hover:text-lx-primary',
              ]"
              @click="savePatch({actionTimeoutSec: sec})"
            >
              {{ t('settings.browser.timeoutSeconds', {sec}) }}
            </button>
          </div>
        </div>
      </div>
    </section>

    <!-- 2. 安全与访问边界 -->
    <section class="space-y-3">
      <div class="space-y-1">
        <h3 class="text-sm font-semibold text-lx-primary">
          {{ t('settings.browser.securitySectionTitle') }}
        </h3>
        <p class="text-xs leading-relaxed text-lx-muted">
          {{ t('settings.browser.securitySectionDesc') }}
        </p>
      </div>

      <div class="divide-y divide-lx-border-subtle rounded-2xl border border-lx-border-subtle bg-lx-surface-card">
        <div class="flex items-center justify-between gap-4 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.allowLocalNetworkTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.allowLocalNetworkDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-allow-local-network-switch"
            :aria-checked="settings.allowLocalNetwork"
            :disabled="settingsDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              settings.allowLocalNetwork ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="savePatch({allowLocalNetwork: !settings.allowLocalNetwork})"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                settings.allowLocalNetwork ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <div class="flex items-center justify-between gap-4 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.confirmSensitiveTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.confirmSensitiveDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-confirm-sensitive-switch"
            :aria-checked="settings.confirmSensitiveActions"
            :disabled="settingsDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              settings.confirmSensitiveActions ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="savePatch({confirmSensitiveActions: !settings.confirmSensitiveActions})"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                settings.confirmSensitiveActions ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <div class="space-y-3 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.blockedDomainsTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.blockedDomainsDesc') }}
            </p>
          </div>

          <div class="flex items-center gap-2">
            <input
              v-model="newDomainInput"
              type="text"
              :disabled="settingsDisabled"
              :placeholder="t('settings.browser.blockedDomainPlaceholder')"
              class="min-w-0 flex-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken px-3 py-1.5 text-xs text-lx-primary outline-none transition placeholder:text-lx-faint focus:border-lx-border-strong"
              @keydown.enter.prevent="addBlockedDomain"
            />
            <button
              type="button"
              :disabled="settingsDisabled || !newDomainInput.trim()"
              class="shrink-0 rounded-xl border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
              @click="addBlockedDomain"
            >
              {{ t('settings.browser.addDomain') }}
            </button>
          </div>

          <div v-if="settings.blockedDomains.length > 0" class="flex flex-wrap gap-1.5">
            <span
              v-for="domain in settings.blockedDomains"
              :key="domain"
              class="inline-flex items-center gap-1.5 rounded-lg border border-lx-border-subtle bg-lx-surface-sunken px-2.5 py-1 text-xs text-lx-primary-soft"
            >
              <span class="font-mono">{{ domain }}</span>
              <button
                type="button"
                :disabled="settingsDisabled"
                class="text-lx-muted transition hover:text-lx-primary cursor-pointer disabled:opacity-40"
                :aria-label="domain"
                @click="removeBlockedDomain(domain)"
              >
                ×
              </button>
            </span>
          </div>
          <p v-else class="text-xs text-lx-faint">
            {{ t('settings.browser.blockedDomainsEmpty') }}
          </p>
        </div>
      </div>
    </section>

    <!-- 3. 内嵌浏览器与会话数据 -->
    <section class="space-y-3">
      <div class="space-y-1">
        <h3 class="text-sm font-semibold text-lx-primary">
          {{ t('settings.browser.embeddedSectionTitle') }}
        </h3>
        <p class="text-xs leading-relaxed text-lx-muted">
          {{ t('settings.browser.embeddedSectionDesc') }}
        </p>
      </div>

      <div class="divide-y divide-lx-border-subtle rounded-2xl border border-lx-border-subtle bg-lx-surface-card">
        <!-- UA 清洗 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.uaSanitizationTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.uaSanitizationDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-ua-sanitization-switch"
            :aria-checked="store.browserUaSanitization"
            :aria-label="t('settings.browser.uaSanitizationToggleLabel')"
            :disabled="uaSanitizationDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              store.browserUaSanitization ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="toggleUaSanitization(!store.browserUaSanitization)"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                store.browserUaSanitization ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <!-- 默认搜索引擎 -->
        <div class="space-y-2.5 px-4 py-3.5">
          <div class="flex flex-wrap items-center justify-between gap-3">
            <div class="min-w-0">
              <h4 class="text-xs font-medium text-lx-primary-soft">
                {{ t('settings.browser.searchEngineTitle') }}
              </h4>
              <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
                {{ t('settings.browser.searchEngineDesc') }}
              </p>
            </div>
            <div class="inline-flex shrink-0 flex-wrap items-center gap-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken p-0.5">
              <button
                v-for="opt in searchEngineOptions"
                :key="opt.value"
                type="button"
                :disabled="settingsDisabled"
                :class="[
                  'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                  settings.searchEngine === opt.value
                    ? 'bg-lx-accent text-lx-on-accent font-medium shadow-xs'
                    : 'text-lx-muted hover:text-lx-primary',
                ]"
                @click="savePatch({searchEngine: opt.value})"
              >
                {{ t(opt.labelKey) }}
              </button>
            </div>
          </div>

          <div v-if="settings.searchEngine === 'custom'" class="flex items-center gap-2">
            <input
              v-model="customSearchDraft"
              type="text"
              :disabled="settingsDisabled"
              :placeholder="t('settings.browser.customSearchUrlPlaceholder')"
              class="min-w-0 flex-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken px-3 py-1.5 text-xs text-lx-primary outline-none transition placeholder:text-lx-faint focus:border-lx-border-strong"
              @blur="commitCustomSearchUrl"
              @keydown.enter.prevent="commitCustomSearchUrl"
            />
            <button
              type="button"
              :disabled="settingsDisabled || customSearchDraft.trim() === settings.customSearchUrl"
              class="shrink-0 rounded-xl border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
              @click="commitCustomSearchUrl"
            >
              {{ t('settings.browser.saveAction') }}
            </button>
          </div>
        </div>

        <!-- 新窗口打开方式 -->
        <div class="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.newWindowTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.newWindowDesc') }}
            </p>
          </div>
          <div class="inline-flex shrink-0 items-center gap-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken p-0.5">
            <button
              v-for="opt in newWindowOptions"
              :key="opt.value"
              type="button"
              :disabled="settingsDisabled"
              :class="[
                'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                settings.newWindowBehavior === opt.value
                  ? 'bg-lx-accent text-lx-on-accent font-medium shadow-xs'
                  : 'text-lx-muted hover:text-lx-primary',
              ]"
              @click="savePatch({newWindowBehavior: opt.value})"
            >
              {{ t(opt.labelKey) }}
            </button>
          </div>
        </div>

        <!-- 页面默认缩放 -->
        <div class="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.defaultZoomTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.defaultZoomDesc') }}
            </p>
          </div>
          <div class="inline-flex shrink-0 flex-wrap items-center gap-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken p-0.5">
            <button
              v-for="zoom in ZOOM_OPTIONS"
              :key="zoom"
              type="button"
              :disabled="settingsDisabled"
              :class="[
                'rounded-lg px-2 py-1 text-xs transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                settings.defaultZoom === zoom
                  ? 'bg-lx-accent text-lx-on-accent font-medium shadow-xs'
                  : 'text-lx-muted hover:text-lx-primary',
              ]"
              @click="savePatch({defaultZoom: zoom})"
            >
              {{ zoom }}%
            </button>
          </div>
        </div>

        <!-- 开发者工具 -->
        <div class="flex items-center justify-between gap-4 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.allowDevtoolsTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.allowDevtoolsDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-allow-devtools-switch"
            :aria-checked="settings.allowDevtools"
            :disabled="settingsDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              settings.allowDevtools ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="savePatch({allowDevtools: !settings.allowDevtools})"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                settings.allowDevtools ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>

        <!-- 自定义代理 -->
        <div class="space-y-2.5 px-4 py-3.5">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.proxyUrlTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.proxyUrlDesc') }}
            </p>
          </div>
          <div class="flex items-center gap-2">
            <input
              v-model="proxyUrlDraft"
              type="text"
              :disabled="settingsDisabled"
              :placeholder="t('settings.browser.proxyUrlPlaceholder')"
              class="min-w-0 flex-1 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken px-3 py-1.5 font-mono text-xs text-lx-primary outline-none transition placeholder:font-sans placeholder:text-lx-faint focus:border-lx-border-strong"
              @blur="commitProxyUrl"
              @keydown.enter.prevent="commitProxyUrl"
            />
            <button
              type="button"
              :disabled="settingsDisabled || proxyUrlDraft.trim() === settings.proxyUrl"
              class="shrink-0 rounded-xl border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
              @click="commitProxyUrl"
            >
              {{ t('settings.browser.saveAction') }}
            </button>
          </div>
        </div>

        <!-- 本地会话与缓存数据（桌面端） -->
        <div v-if="hasDesktopBridge" class="space-y-2.5 px-4 py-3.5">
          <div class="flex flex-wrap items-start justify-between gap-3">
            <div class="min-w-0 flex-1">
              <h4 class="text-xs font-medium text-lx-primary-soft">
                {{ t('settings.browser.sessionDataTitle') }}
              </h4>
              <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
                {{ t('settings.browser.sessionDataDesc') }}
              </p>
              <p v-if="dataInfo" class="mt-1.5 truncate font-mono text-xs text-lx-faint" :title="dataInfo.dataDir">
                {{ dataInfo.dataDir }} · {{ t('settings.browser.sessionDataSize', {size: formatStorageBytes(dataInfo.dataSizeBytes)}) }}
              </p>
            </div>
            <div class="flex shrink-0 items-center gap-2">
              <button
                type="button"
                class="rounded-xl border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer"
                @click="handleOpenDataDir"
              >
                {{ t('settings.browser.sessionDataOpenDir') }}
              </button>
              <button
                type="button"
                :disabled="clearingData"
                class="rounded-xl border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
                @click="handleClearData"
              >
                {{ clearingData ? t('settings.browser.sessionDataClearing') : t('settings.browser.sessionDataClear') }}
              </button>
            </div>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>
