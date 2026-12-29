<script setup lang="ts">
/**
 * 设置 → 远程接入。
 *
 * <p>三件事，按页内分栏拆开：管理本客户端记着的后端（本机与远端），把一次性接入码交给别的设备，
 * 以及管理已经登记进来的设备台账。一屏只放一件事，标签本身就是这一块的标题。</p>
 *
 * <p>信任模型参照 SSH：每台后端有唯一实例标识与签署密钥指纹，客户端首次接入时记下来，
 * 之后指纹不符就停下来让用户确认 —— 客户端分不清「后端被重建」和「有人在链路上冒充」，
 * 所以两条都不自动放行。</p>
 *
 * <p>撤销设备的语义是「删台账行」，所以该设备手上的令牌会被后端立即判定为无效 ——
 * 界面上不需要「等待生效」这类中间态。当前设备不允许撤销，否则本客户端会立刻失去资格。</p>
 */
import {computed, onMounted, ref, watch} from 'vue';
import LxInput from '../../../components/common/LxInput.vue';
import {useI18n} from '../../../i18n';
import {RemoteAccessAPI, type RemoteDevice, type RemotePairingCode} from '../../../services/remote';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isDesktopApp, resolveBackendOrigin} from '../../../utils/apiConfig';
import {isOk} from '../../../utils/api';
import {type RemoteBackendEntry} from '../../../utils/platform';
import {describeBackendIpcError} from '../../../composables/useRemotePairing';
import {
  isCurrentBackend,
  listRemoteBackends,
  resolveBackendDisplayName,
  switchBackendWithFeedback,
  switchRemoteBackend,
} from '../../../utils/remoteBackend';
import {
  clearActiveBackendInstanceId,
  peekActiveBackendInstanceId,
  refreshActiveBackendInstanceId,
} from '../../../utils/activeBackend';
import type {Result} from '../../../services/types';
import {toast} from '../../../composables/useToast';

type RemoteSection = 'backends' | 'code' | 'devices';
type BackendSubTab = 'list' | 'connect';
type DeviceFilter = 'ALL' | 'DESKTOP' | 'MOBILE';

const props = withDefaults(defineProps<{
  isDark?: boolean;
  section?: RemoteSection;
  hideSectionTabs?: boolean;
}>(), {
  hideSectionTabs: false,
});

const { t } = useI18n();

const pairingCode = ref<RemotePairingCode | null>(null);
const devices = ref<RemoteDevice[]>([]);
const busy = ref(false);
const devicesLoading = ref(false);

const backends = ref<RemoteBackendEntry[]>([]);
const backendSubTab = ref<BackendSubTab>('list');
const deviceFilter = ref<DeviceFilter>('ALL');
const confirmingDeviceId = ref<string | null>(null);
const form = ref({baseUrl: '', alias: '', deviceName: '', code: '', sshTarget: ''});
const desktop = isDesktopApp();
const currentBaseUrl = computed(() => resolveBackendOrigin());

/** 页内分栏：与「数据管理」同一套骨架，进来先看后端，需要时再切另一栏。 */
const activeSection = ref<RemoteSection>(props.section ?? 'backends');
watch(() => props.section, (next) => {
  if (next) activeSection.value = next;
});
const sections = computed<{ key: RemoteSection; label: string }[]>(() => [
  { key: 'backends', label: t('settings.remote.tabBackends') },
  { key: 'code', label: t('settings.remote.tabCode') },
  { key: 'devices', label: t('settings.remote.tabDevices') },
]);

const desktopDeviceCount = computed(() => devices.value.filter(d => d.kind === 'DESKTOP').length);
const mobileDeviceCount = computed(() => devices.value.filter(d => d.kind !== 'DESKTOP').length);
const filteredDevices = computed(() => {
  if (deviceFilter.value === 'ALL') return devices.value;
  if (deviceFilter.value === 'DESKTOP') return devices.value.filter(d => d.kind === 'DESKTOP');
  return devices.value.filter(d => d.kind !== 'DESKTOP');
});

const isDark = computed(() => props.isDark === true);

/** 面板样式常量：同一语义只定义一次，避免各处各写一套后漂移。 */
const tabBtn = 'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer';
const sectionDesc = 'text-lx-fs-sm leading-relaxed text-lx-muted';
const rowTitle = 'text-lx-fs-md font-medium text-lx-secondary';
const rowDesc = 'mt-1 text-lx-fs-sm text-lx-muted';
const formField = 'space-y-1.5';
const formLabel = 'block text-xs font-medium text-lx-secondary';
const formHint = 'text-[11.5px] leading-relaxed text-lx-muted';
const secondaryBtn = computed(() => [
  'shrink-0 rounded-lg border px-2.5 py-1 text-xs font-medium transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed',
  isDark.value
    ? 'border-lx-border-subtle bg-lx-surface text-lx-primary hover:bg-lx-surface-hover'
    : 'border-lx-border-subtle bg-lx-surface text-lx-primary hover:bg-lx-canvas-subtle',
].join(' '));
const primaryBtn = 'shrink-0 rounded-lg bg-lx-accent px-3.5 py-1.5 text-xs font-medium text-lx-on-accent transition hover:bg-lx-accent-hover disabled:opacity-50 cursor-pointer disabled:cursor-not-allowed';
const textActionBtn = 'shrink-0 rounded-md px-2 py-1 text-xs text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
const dangerTextBtn = 'shrink-0 rounded-md px-2 py-1 text-xs text-lx-muted transition hover:bg-lx-danger/10 hover:text-lx-danger cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
const dangerConfirmBtn = 'shrink-0 rounded-md border border-lx-danger/30 bg-lx-danger/10 px-2.5 py-1 text-xs font-medium text-lx-danger transition hover:bg-lx-danger/15 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
const underlineTabBase = 'relative inline-flex cursor-pointer items-center gap-1.5 pb-2.5 pt-1 text-[13px] transition-colors';

/**
 * 请求结论：{@code ok} 表示业务是否成功，{@code data} 是成功时的载荷。
 *
 * <p>两者必须分开：撤销这类端点成功时也没有载荷，用「data 非空」判成功会把
 * 成功的撤销当成失败，后续刷新被跳过，列表项永远删不掉。</p>
 */
interface Outcome<T> {
  ok: boolean;
  data: T | null;
}

/** 统一收口：业务失败（HTTP 200 + code 非成功）与传输失败都走全局 toast。 */
async function run<T>(action: () => Promise<Result<T>>, fallback: string): Promise<Outcome<T>> {
  try {
    const result = await action();
    if (!isOk(result.code)) {
      const message = (result.errMsg ?? '').trim();
      toast(message || fallback, 'danger');
      return { ok: false, data: null };
    }
    return { ok: true, data: (result.data ?? null) as T | null };
  } catch (e) {
    toast(resolveUserFacingMessage(e, fallback), 'danger');
    return { ok: false, data: null };
  }
}

async function refreshDevices(): Promise<void> {
  devicesLoading.value = true;
  try {
    const outcome = await run(() => RemoteAccessAPI.devices(), t('settings.remote.failed'));
    if (outcome.ok && outcome.data) {
      devices.value = outcome.data;
    }
  } finally {
    devicesLoading.value = false;
  }
}

async function generateCode(): Promise<void> {
  busy.value = true;
  try {
    const outcome = await run(() => RemoteAccessAPI.createPairingCode(), t('settings.remote.failed'));
    if (outcome.data) {
      pairingCode.value = outcome.data;
    }
  } finally {
    busy.value = false;
  }
}

async function revoke(deviceId: string): Promise<void> {
  busy.value = true;
  try {
    // 业务失败会带后端中文文案（例如「不能撤销当前正在使用的设备」），直接展示即可。
    const outcome = await run(() => RemoteAccessAPI.revoke(deviceId), t('settings.remote.failed'));
    if (outcome.ok) {
      confirmingDeviceId.value = null;
      await refreshDevices();
    }
  } finally {
    busy.value = false;
  }
}

/** 已记着的后端清单；主进程是唯一真源，这里只读。 */
async function refreshBackends(): Promise<void> {
  backends.value = await listRemoteBackends();
  void refreshActiveBackendInstanceId(backends.value, currentBaseUrl.value);
}

/** 某条记录是否正在使用：解析出后端身份就认身份，没解析出来才退回按地址。 */
function isActiveEntry(entry: RemoteBackendEntry): boolean {
  const activeId = peekActiveBackendInstanceId();
  return activeId ? entry.instanceId === activeId : isCurrentBackend(entry, currentBaseUrl.value);
}

/** 用接入码接入一台后端；后端身份不符时主进程会明确报错，这里原样展示。 */
async function connectBackend(): Promise<void> {
  const api = window.desktopAPI;
  if (!api?.bootstrapRemote || busy.value) {
    return;
  }
  busy.value = true;
  try {
    await api.bootstrapRemote({
      baseUrl: form.value.baseUrl.trim(),
      code: form.value.code.trim(),
      deviceName: form.value.deviceName.trim() || undefined,
      alias: form.value.alias.trim() || undefined,
      kind: 'DESKTOP',
      sshTarget: form.value.sshTarget.trim() || undefined,
    });
    form.value = { baseUrl: '', alias: '', deviceName: '', code: '', sshTarget: '' };
    await refreshBackends();
    backendSubTab.value = 'list';
  } catch (e) {
    toast(describeBackendIpcError(e, t('settings.remote.connectFailed')), 'danger');
  } finally {
    busy.value = false;
  }
}

async function removeBackend(entry: RemoteBackendEntry): Promise<void> {
  const api = window.desktopAPI;
  if (!api?.removeRemoteBackend) {
    return;
  }
  const active = isActiveEntry(entry);
  busy.value = true;
  try {
    await api.removeRemoteBackend(entry.instanceId);
    if (active) {
      // 删的是正在用的这台：地址与凭证都指向一台不再有记录的机器，回本机默认后端
      clearActiveBackendInstanceId();
      await switchRemoteBackend('');
      return;
    }
    await refreshBackends();
  } finally {
    busy.value = false;
  }
}

/**
 * 切换后端：地址换了整棵请求树都要重来，重载页面是最省事也最不容易漏的做法。
 *
 * <p>重载必须走 {@code platform.reloadPage()}，与「视图 → 重载页面」同一条链路：
 * 渲染层直接 {@code location.reload()} 会被主窗口的 {@code will-navigate} 防拖放门禁拦掉，
 * 页面不会真的重载，切了后端等于没切。注意 Ctrl+R 默认快捷键是禁用的，不靠它。</p>
 */
function switchBackend(entry: RemoteBackendEntry): void {
  void switchBackendWithFeedback(entry);
}

function isLocalOrigin(baseUrl: string): boolean {
  try {
    const host = new URL(baseUrl).hostname;
    return host === 'localhost' || host === '127.0.0.1' || host === '::1' || host === '[::1]';
  } catch {
    return false;
  }
}

async function copyText(value: string): Promise<void> {
  if (!navigator.clipboard?.writeText) return;
  try {
    await navigator.clipboard.writeText(value);
    toast(t('common.copied'), 'success');
  } catch {
    // 复制失败不改变任何状态：地址仍然可见，用户可手抄。
  }
}

/** 过期时刻按本地时间展示；解析不出来就给原文，不假装成有效时间。 */
function formatExpiry(raw: string): string {
  const at = new Date(raw);
  return Number.isNaN(at.getTime()) ? raw : at.toLocaleTimeString();
}

/** 指纹很长，列表里只留前缀；完整值放 title，排错时能复制。 */
function shortFingerprint(value: string | undefined | null): string {
  if (!value) {
    return '';
  }
  return value.length > 26 ? `${value.slice(0, 26)}…` : value;
}

onMounted(() => {
  void refreshDevices();
  void refreshBackends();
});
</script>

<template>
  <div class="h-full min-h-0 flex flex-col text-lx-fs-md text-lx-secondary">
    <!-- 分栏：标签即标题，一屏只放一件事 -->
    <div v-if="!hideSectionTabs" role="tablist" class="shrink-0 flex items-center gap-1 border-b border-lx-border-faint pb-2">
      <button
        v-for="section in sections"
        :key="section.key"
        type="button"
        role="tab"
        :aria-selected="activeSection === section.key"
        :data-testid="`remote-section-${section.key}`"
        :class="[tabBtn, activeSection === section.key
          ? 'bg-lx-surface-selected font-medium text-lx-primary'
          : 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-secondary']"
        @click="activeSection = section.key"
      >
        {{ section.label }}
      </button>
    </div>

    <!-- 已知后端：下划线二级 Tab（已保存后端 / 接入新后端） -->
    <section v-show="activeSection === 'backends'" role="tabpanel" :class="hideSectionTabs ? 'flex-1 min-h-0 flex flex-col gap-4' : 'flex-1 min-h-0 flex flex-col gap-4 pt-4'" data-testid="remote-backends">
      <p :class="[sectionDesc, 'shrink-0']">{{ t('settings.remote.backendsHint') }}</p>

      <p v-if="!desktop" class="shrink-0 text-lx-fs-sm text-lx-warning">{{ t('settings.remote.backendUnavailable') }}</p>

      <template v-else>
        <div role="tablist" :aria-label="t('settings.remote.tabBackends')" class="shrink-0 flex items-center gap-5 border-b border-lx-border-faint">
          <button
            type="button"
            role="tab"
            :aria-selected="backendSubTab === 'list'"
            data-testid="backend-subtab-list"
            :class="[underlineTabBase, backendSubTab === 'list' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
            @click="backendSubTab = 'list'"
          >
            <span>{{ t('settings.remote.backendSubtabList') }}</span>
            <span class="text-[11px] font-normal tabular-nums text-lx-faint">{{ backends.length }}</span>
            <span v-if="backendSubTab === 'list'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="backendSubTab === 'connect'"
            data-testid="backend-subtab-connect"
            :class="[underlineTabBase, backendSubTab === 'connect' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
            @click="backendSubTab = 'connect'"
          >
            <span>{{ t('settings.remote.backendSubtabConnect') }}</span>
            <span v-if="backendSubTab === 'connect'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
          </button>
        </div>

        <!-- 子页签 1：已保存后端 -->
        <div v-if="backendSubTab === 'list'" class="flex-1 min-h-0 flex flex-col overflow-hidden rounded-xl border border-lx-border-subtle bg-lx-surface-card">
          <div v-if="!backends.length" class="flex flex-1 min-h-0 flex-col items-center justify-center gap-3 px-4 py-9 text-center text-xs text-lx-muted">
            <p>{{ t('settings.remote.backendsEmpty') }}</p>
            <button type="button" :class="secondaryBtn" @click="backendSubTab = 'connect'">
              {{ t('settings.remote.backendGoConnect') }}
            </button>
          </div>
          <ul v-else class="flex-1 min-h-0 overflow-y-auto overscroll-contain divide-y divide-lx-border-faint [scrollbar-gutter:stable]">
            <li
              v-for="entry in backends"
              :key="entry.instanceId"
              class="flex items-center justify-between gap-4 px-4 py-3.5 transition-colors hover:bg-lx-surface-hover/50"
              :class="isActiveEntry(entry) ? 'bg-lx-canvas-subtle/60' : ''"
            >
              <div class="min-w-0 flex-1 space-y-1">
                <div class="flex items-center gap-2">
                  <span
                    class="h-1.5 w-1.5 shrink-0 rounded-full"
                    :class="isActiveEntry(entry) ? 'bg-emerald-500' : 'bg-lx-border-strong'"
                    aria-hidden="true"
                  />
                  <span class="truncate text-[13.5px] font-medium text-lx-primary">{{ resolveBackendDisplayName(entry, t('settings.remote.backendLocalName')) }}</span>
                  <span
                    class="shrink-0 text-xs"
                    :class="isActiveEntry(entry) ? 'font-medium text-lx-secondary' : 'text-lx-muted'"
                  >
                    {{ isActiveEntry(entry)
                      ? t('settings.remote.backendCurrent')
                      : (isLocalOrigin(entry.baseUrl) ? t('settings.remote.backendLocal') : t('settings.remote.backendRemote')) }}
                  </span>
                  <span
                    v-if="entry.sshTarget"
                    class="shrink-0 rounded bg-lx-surface-hover px-1.5 py-0.5 font-mono text-[10.5px] text-lx-muted"
                  >
                    SSH · {{ entry.sshTarget }}
                  </span>
                </div>
                <div class="flex flex-wrap items-center gap-x-2.5 gap-y-1 pl-3.5 font-mono text-xs text-lx-muted">
                  <button
                    type="button"
                    class="max-w-full cursor-pointer truncate text-lx-secondary transition-colors hover:text-lx-primary hover:underline"
                    :title="t('settings.remote.copy')"
                    @click="copyText(entry.baseUrl)"
                  >{{ entry.baseUrl }}</button>
                  <span v-if="entry.fingerprint" class="text-lx-faint select-none">·</span>
                  <button
                    v-if="entry.fingerprint"
                    type="button"
                    class="max-w-full cursor-pointer truncate text-lx-muted transition-colors hover:text-lx-primary hover:underline"
                    :title="`${t('settings.remote.fingerprint')} ${entry.fingerprint}`"
                    @click="copyText(entry.fingerprint)"
                  >{{ shortFingerprint(entry.fingerprint) }}</button>
                </div>
              </div>
              <div class="flex shrink-0 items-center gap-1.5">
                <button
                  v-if="!isActiveEntry(entry) || entry.sshTarget"
                  type="button"
                  :disabled="busy"
                  :class="secondaryBtn"
                  @click="switchBackend(entry)"
                >{{ isActiveEntry(entry)
                  ? t('settings.remote.backendReconnectShort')
                  : t('settings.remote.backendSwitchShort') }}</button>
                <button
                  type="button"
                  :disabled="busy"
                  :class="dangerTextBtn"
                  @click="removeBackend(entry)"
                >{{ t('settings.remote.backendRemoveShort') }}</button>
              </div>
            </li>
          </ul>
        </div>

        <!-- 子页签 2：接入新后端 -->
        <div v-else class="flex-1 min-h-0 overflow-y-auto overscroll-contain pr-1 pb-2 [scrollbar-gutter:stable]">
        <form
          class="space-y-4 rounded-xl border border-lx-border-subtle bg-lx-surface-card p-5"
          @submit.prevent="connectBackend"
        >
          <div :class="formField">
            <label :class="formLabel">{{ t('settings.remote.connectBaseUrl') }}</label>
            <LxInput
              v-model="form.baseUrl"
              type="url"
              required
              size="sm"
              class="w-full font-mono"
              :label="t('settings.remote.connectBaseUrl')"
              :placeholder="t('settings.remote.connectBaseUrl')"
            />
          </div>

          <div :class="formField">
            <label :class="formLabel">{{ t('settings.remote.connectCode') }}</label>
            <LxInput
              v-model="form.code"
              required
              inputmode="numeric"
              size="sm"
              class="w-full font-mono tracking-widest"
              :label="t('settings.remote.connectCode')"
              :placeholder="t('settings.remote.reconnectCodeAria')"
            />
            <p :class="formHint">{{ t('settings.remote.connectHint') }}</p>
          </div>

          <div :class="formField">
            <label :class="formLabel">{{ t('settings.remote.connectAlias') }}</label>
            <LxInput
              v-model="form.alias"
              size="sm"
              class="w-full"
              :label="t('settings.remote.connectAlias')"
              :placeholder="t('settings.remote.connectAlias')"
            />
          </div>

          <div :class="formField">
            <label :class="formLabel">{{ t('settings.remote.connectDeviceName') }}</label>
            <LxInput
              v-model="form.deviceName"
              size="sm"
              class="w-full"
              :label="t('settings.remote.connectDeviceName')"
              :placeholder="t('settings.remote.connectDeviceNamePlaceholder')"
            />
          </div>

          <div :class="formField">
            <label :class="formLabel">{{ t('settings.remote.connectSshTarget') }}</label>
            <LxInput
              v-model="form.sshTarget"
              size="sm"
              class="w-full font-mono"
              :label="t('settings.remote.connectSshTarget')"
              :placeholder="t('settings.remote.connectSshTargetPlaceholder')"
            />
            <p :class="formHint">{{ t('settings.remote.connectSshTargetHint') }}</p>
          </div>

          <div class="flex flex-wrap items-center justify-between gap-3 border-t border-lx-border-faint pt-3.5">
            <p class="text-xs leading-relaxed text-lx-muted">{{ t('settings.remote.backendConnectTrustNote') }}</p>
            <div class="flex shrink-0 items-center gap-2">
              <button type="button" :class="textActionBtn" @click="backendSubTab = 'list'">
                {{ t('settings.remote.backendBackToList') }}
              </button>
              <button type="submit" :disabled="busy" :class="primaryBtn">
                {{ t('settings.remote.connectSubmit') }}
              </button>
            </div>
          </div>
        </form>
        </div>
      </template>
    </section>

    <!-- 接入码：交给另一台设备的一次性入场券 -->
    <section v-show="activeSection === 'code'" role="tabpanel" :class="hideSectionTabs ? 'flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-4 pr-1 pb-2 [scrollbar-gutter:stable]' : 'flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-4 pt-4 pr-1 pb-2 [scrollbar-gutter:stable]'" data-testid="remote-code">
      <p :class="sectionDesc">{{ t('settings.remote.description') }}</p>
      <div class="flex items-start justify-between gap-4">
        <div class="min-w-0">
          <p :class="rowTitle">{{ t('settings.remote.pairing') }}</p>
          <p :class="rowDesc">{{ t('settings.remote.pairingHint') }}</p>
        </div>
        <button type="button" :disabled="busy" :class="primaryBtn" @click="generateCode">
          {{ t('settings.remote.generate') }}
        </button>
      </div>

      <div v-if="pairingCode" class="space-y-3 border-t border-lx-border-faint pt-4">
        <div class="flex items-baseline gap-3">
          <span class="font-mono text-2xl tracking-[0.3em] text-lx-primary">{{ pairingCode.code }}</span>
          <span class="text-lx-fs-sm text-lx-muted">{{ t('settings.remote.expiresAt', { time: formatExpiry(pairingCode.expiresAt) }) }}</span>
        </div>
        <div>
          <p class="text-lx-fs-sm text-lx-muted">{{ t('settings.remote.addressHint', { port: pairingCode.port }) }}</p>
          <ul v-if="pairingCode.addresses.length" class="mt-2 flex flex-wrap gap-2">
            <li v-for="address in pairingCode.addresses" :key="address">
              <button
                type="button"
                class="rounded-full border border-lx-border-strong px-2.5 py-1 font-mono text-xs text-lx-secondary transition hover:bg-lx-surface-hover cursor-pointer"
                :title="t('settings.remote.copy')"
                @click="copyText(`${address}:${pairingCode.port}`)"
              >{{ address }}:{{ pairingCode.port }}</button>
            </li>
          </ul>
          <p v-else class="mt-2 text-lx-fs-sm text-lx-warning">{{ t('settings.remote.addressesEmpty') }}</p>
        </div>
      </div>
    </section>

    <!-- 设备台账：方案 A（下划线类型筛选 + 分组台账 + 行内撤销确认） -->
    <section v-show="activeSection === 'devices'" role="tabpanel" :class="hideSectionTabs ? 'flex-1 min-h-0 flex flex-col gap-4' : 'flex-1 min-h-0 flex flex-col gap-4 pt-4'" data-testid="remote-devices">
      <div class="shrink-0 flex flex-wrap items-center justify-between gap-3">
        <p :class="sectionDesc">{{ t('settings.remote.devicesDesc') }}</p>
        <button type="button" :disabled="devicesLoading || busy" :class="secondaryBtn" @click="refreshDevices">
          {{ t('settings.remote.devicesRefresh') }}
        </button>
      </div>

      <div role="tablist" :aria-label="t('settings.remote.devices')" class="shrink-0 flex items-center gap-5 border-b border-lx-border-faint">
        <button
          type="button"
          role="tab"
          :aria-selected="deviceFilter === 'ALL'"
          :class="[underlineTabBase, deviceFilter === 'ALL' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="deviceFilter = 'ALL'; confirmingDeviceId = null"
        >
          <span>{{ t('settings.remote.devicesFilterAll') }}</span>
          <span class="text-[11px] font-normal tabular-nums text-lx-faint">{{ devices.length }}</span>
          <span v-if="deviceFilter === 'ALL'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="deviceFilter === 'DESKTOP'"
          :class="[underlineTabBase, deviceFilter === 'DESKTOP' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="deviceFilter = 'DESKTOP'; confirmingDeviceId = null"
        >
          <span>{{ t('settings.remote.devicesFilterDesktop') }}</span>
          <span class="text-[11px] font-normal tabular-nums text-lx-faint">{{ desktopDeviceCount }}</span>
          <span v-if="deviceFilter === 'DESKTOP'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="deviceFilter === 'MOBILE'"
          :class="[underlineTabBase, deviceFilter === 'MOBILE' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
          @click="deviceFilter = 'MOBILE'; confirmingDeviceId = null"
        >
          <span>{{ t('settings.remote.devicesFilterMobile') }}</span>
          <span class="text-[11px] font-normal tabular-nums text-lx-faint">{{ mobileDeviceCount }}</span>
          <span v-if="deviceFilter === 'MOBILE'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
        </button>
      </div>

      <div class="flex-1 min-h-0 flex flex-col overflow-hidden rounded-xl border border-lx-border-subtle bg-lx-surface-card">
        <p v-if="!devices.length" class="px-4 py-9 text-center text-xs text-lx-muted">
          {{ t('settings.remote.devicesEmpty') }}
        </p>
        <p v-else-if="!filteredDevices.length" class="px-4 py-9 text-center text-xs text-lx-muted">
          {{ t('settings.remote.devicesFilterEmpty') }}
        </p>
        <ul v-else class="flex-1 min-h-0 overflow-y-auto overscroll-contain divide-y divide-lx-border-faint [scrollbar-gutter:stable]">
          <li
            v-for="device in filteredDevices"
            :key="device.deviceId"
            class="flex items-center justify-between gap-4 px-4 py-3.5 transition-colors hover:bg-lx-surface-hover/50"
          >
            <div class="flex min-w-0 flex-1 items-start gap-3">
              <span class="mt-0.5 flex h-4 w-4 shrink-0 items-center justify-center text-lx-muted" aria-hidden="true">
                <svg v-if="device.kind === 'DESKTOP'" class="h-4 w-4" fill="none" stroke="currentColor" viewBox="0 0 20 20">
                  <rect x="2.5" y="3.5" width="15" height="10" rx="1.8" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                  <path d="M7.5 16.5h5M10 13.5v3" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else class="h-4 w-4" fill="none" stroke="currentColor" viewBox="0 0 20 20">
                  <rect x="5.5" y="2.5" width="9" height="15" rx="2" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                  <path d="M9.5 14.8h1" stroke-width="1.5" stroke-linecap="round" />
                </svg>
              </span>
              <div class="min-w-0 flex-1 space-y-0.5">
                <div class="flex items-center gap-2">
                  <span class="truncate text-[13.5px] font-medium text-lx-primary">{{ device.name }}</span>
                  <span class="shrink-0 text-xs text-lx-muted">
                    {{ device.kind === 'DESKTOP' ? t('settings.remote.kindDesktop') : t('settings.remote.kindMobile') }}
                  </span>
                </div>
                <div class="flex flex-wrap items-center gap-x-2.5 gap-y-0.5 font-mono text-xs text-lx-muted">
                  <button
                    type="button"
                    class="max-w-full cursor-pointer truncate text-left transition-colors hover:text-lx-primary hover:underline"
                    :title="t('settings.remote.copy')"
                    @click="copyText(device.deviceId)"
                  >{{ device.deviceId }}</button>
                  <span v-if="device.fingerprint" class="text-lx-faint select-none">·</span>
                  <button
                    v-if="device.fingerprint"
                    type="button"
                    class="max-w-full cursor-pointer truncate text-left transition-colors hover:text-lx-primary hover:underline"
                    :title="device.fingerprint"
                    @click="copyText(device.fingerprint)"
                  >{{ shortFingerprint(device.fingerprint) }}</button>
                </div>
              </div>
            </div>
            <div class="flex shrink-0 items-center gap-1.5">
              <template v-if="confirmingDeviceId === device.deviceId">
                <button type="button" :disabled="busy" :class="textActionBtn" @click="confirmingDeviceId = null">
                  {{ t('common.cancel') }}
                </button>
                <button type="button" :disabled="busy" :class="dangerConfirmBtn" @click="revoke(device.deviceId)">
                  {{ t('settings.remote.revokeConfirm') }}
                </button>
              </template>
              <button
                v-else
                type="button"
                :disabled="busy"
                :class="dangerTextBtn"
                @click="confirmingDeviceId = device.deviceId"
              >{{ t('settings.remote.revoke') }}</button>
            </div>
          </li>
        </ul>
      </div>
    </section>
  </div>
</template>
