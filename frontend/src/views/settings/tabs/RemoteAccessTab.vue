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
import {computed, onMounted, ref} from 'vue';
import LxInput from '../../../components/common/LxInput.vue';
import {useI18n} from '../../../i18n';
import {RemoteAccessAPI, type RemoteDevice, type RemotePairingCode} from '../../../services/remote';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {getApiBaseUrl, isDesktopApp, setApiBaseUrl} from '../../../utils/apiConfig';
import {resetApiToken} from '../../../utils/apiToken';
import {isOk} from '../../../utils/api';
import {reloadPage, type RemoteBackendEntry} from '../../../utils/platform';
import type {Result} from '../../../services/types';

const props = defineProps<{
  isDark?: boolean;
}>();

const { t } = useI18n();

const pairingCode = ref<RemotePairingCode | null>(null);
const devices = ref<RemoteDevice[]>([]);
const busy = ref(false);
const error = ref('');

const backends = ref<RemoteBackendEntry[]>([]);
const connectError = ref('');
const form = ref({baseUrl: '', alias: '', code: ''});
const desktop = isDesktopApp();
const currentBaseUrl = computed(() => getApiBaseUrl());

/** 页内分栏：与「数据管理」同一套骨架，进来先看后端，需要时再切另一栏。 */
type RemoteSection = 'backends' | 'code' | 'devices';
const activeSection = ref<RemoteSection>('backends');
const sections = computed<{ key: RemoteSection; label: string }[]>(() => [
  { key: 'backends', label: t('settings.remote.tabBackends') },
  { key: 'code', label: t('settings.remote.tabCode') },
  { key: 'devices', label: t('settings.remote.tabDevices') },
]);

const isDark = computed(() => props.isDark === true);

/** 面板样式常量：同一语义只定义一次，避免各处各写一套后漂移。 */
const tabBtn = 'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer';
const sectionDesc = 'text-lx-fs-sm leading-relaxed text-lx-muted';
const rowTitle = 'text-lx-fs-md font-medium text-lx-secondary';
const rowDesc = 'mt-1 text-lx-fs-sm text-lx-muted';
const secondaryBtn = computed(() => [
  'shrink-0 rounded-full border px-3 py-1 text-xs transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed',
  isDark.value
    ? 'border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover'
    : 'border-lx-border-strong text-lx-secondary hover:bg-lx-canvas-subtle',
].join(' '));
const primaryBtn = 'shrink-0 rounded-full bg-lx-accent px-3 py-1 text-xs font-medium text-lx-on-accent transition hover:bg-lx-accent-hover disabled:opacity-50 cursor-pointer disabled:cursor-not-allowed';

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

/** 统一收口：业务失败（HTTP 200 + code 非成功）与传输失败都落到同一条提示上。 */
async function run<T>(action: () => Promise<Result<T>>, fallback: string): Promise<Outcome<T>> {
  try {
    const result = await action();
    if (!isOk(result.code)) {
      const message = (result.errMsg ?? '').trim();
      error.value = message || fallback;
      return { ok: false, data: null };
    }
    error.value = '';
    return { ok: true, data: (result.data ?? null) as T | null };
  } catch (e) {
    error.value = resolveUserFacingMessage(e, fallback);
    return { ok: false, data: null };
  }
}

async function refreshDevices(): Promise<void> {
  const outcome = await run(() => RemoteAccessAPI.devices(), t('settings.remote.failed'));
  if (outcome.ok && outcome.data) {
    devices.value = outcome.data;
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
      await refreshDevices();
    }
  } finally {
    busy.value = false;
  }
}

/** 已记着的后端清单；主进程是唯一真源，这里只读。 */
async function refreshBackends(): Promise<void> {
  const api = window.electronAPI;
  if (!api?.listRemoteBackends) {
    return;
  }
  try {
    backends.value = await api.listRemoteBackends();
  } catch {
    // 读不到就当作「一台都没记」：接入入口仍然可用，用户不会被卡在空列表上。
    backends.value = [];
  }
}

/** 用接入码接入一台后端；后端身份不符时主进程会明确报错，这里原样展示。 */
async function connectBackend(): Promise<void> {
  const api = window.electronAPI;
  if (!api?.bootstrapRemote || busy.value) {
    return;
  }
  busy.value = true;
  connectError.value = '';
  try {
    await api.bootstrapRemote({
      baseUrl: form.value.baseUrl.trim(),
      code: form.value.code.trim(),
      deviceName: form.value.alias.trim() || undefined,
      kind: 'DESKTOP',
    });
    form.value = { baseUrl: '', alias: '', code: '' };
    await refreshBackends();
  } catch (e) {
    connectError.value = e instanceof Error ? e.message : t('settings.remote.connectFailed');
  } finally {
    busy.value = false;
  }
}

async function removeBackend(entry: RemoteBackendEntry): Promise<void> {
  const api = window.electronAPI;
  if (!api?.removeRemoteBackend) {
    return;
  }
  busy.value = true;
  try {
    await api.removeRemoteBackend(entry.instanceId);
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
  setApiBaseUrl(entry.baseUrl);
  resetApiToken();
  void reloadPage();
}

async function copyText(value: string): Promise<void> {
  try {
    await navigator.clipboard?.writeText(value);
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
function shortFingerprint(value: string | undefined): string {
  if (!value) {
    return '';
  }
  return value.length > 24 ? `${value.slice(0, 24)}…` : value;
}

onMounted(() => {
  void refreshDevices();
  void refreshBackends();
});
</script>

<template>
  <div class="text-lx-fs-md text-lx-secondary">
    <!-- 分栏：标签即标题，一屏只放一件事 -->
    <div role="tablist" class="flex items-center gap-1 border-b border-lx-border-faint pb-2">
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

    <p :class="['mt-3', sectionDesc]">{{ t('settings.remote.description') }}</p>

    <p
      v-if="error"
      class="mt-3 rounded-lg border border-lx-border-faint bg-lx-surface-hover px-3 py-2 text-lx-fs-sm text-lx-secondary"
    >{{ error }}</p>

    <!-- 已知后端：客户端记着哪些后端，以及再接入一台 -->
    <section v-show="activeSection === 'backends'" role="tabpanel" class="pt-4" data-testid="remote-backends">
      <p :class="sectionDesc">{{ t('settings.remote.backendsHint') }}</p>

      <p v-if="!desktop" class="mt-2 text-lx-fs-sm text-lx-warning">{{ t('settings.remote.backendUnavailable') }}</p>

      <template v-else>
        <p v-if="!backends.length" class="mt-3 text-lx-fs-sm text-lx-muted">{{ t('settings.remote.backendsEmpty') }}</p>
        <ul v-else class="mt-2 divide-y divide-lx-border-faint">
          <li
            v-for="entry in backends"
            :key="entry.instanceId"
            class="flex items-start justify-between gap-4 py-3"
          >
            <div class="min-w-0">
              <p :class="rowTitle">
                {{ entry.alias }}
                <span
                  v-if="entry.baseUrl === currentBaseUrl"
                  class="ml-1 text-xs font-normal text-lx-accent"
                >{{ t('settings.remote.backendCurrent') }}</span>
              </p>
              <p class="mt-1 truncate font-mono text-lx-fs-sm text-lx-tertiary">{{ entry.baseUrl }}</p>
              <p
                class="mt-0.5 truncate font-mono text-lx-fs-sm text-lx-muted"
                :title="`${t('settings.remote.fingerprint')} ${entry.fingerprint}`"
              >{{ shortFingerprint(entry.fingerprint) }}</p>
            </div>
            <div class="flex shrink-0 gap-1.5">
              <button
                v-if="entry.baseUrl !== currentBaseUrl"
                type="button"
                :disabled="busy"
                :class="secondaryBtn"
                @click="switchBackend(entry)"
              >{{ t('settings.remote.backendSwitch') }}</button>
              <button
                type="button"
                :disabled="busy"
                :class="secondaryBtn"
                @click="removeBackend(entry)"
              >{{ t('settings.remote.backendRemove') }}</button>
            </div>
          </li>
        </ul>

        <form class="mt-4 border-t border-lx-border-faint pt-4" @submit.prevent="connectBackend">
          <p :class="rowTitle">{{ t('settings.remote.connectTitle') }}</p>
          <p :class="rowDesc">{{ t('settings.remote.connectHint') }}</p>
          <div class="mt-2 flex flex-wrap items-center gap-2">
            <LxInput
              v-model="form.baseUrl"
              type="url"
              required
              size="sm"
              class="min-w-0 flex-1 font-mono"
              :label="t('settings.remote.connectBaseUrl')"
              :placeholder="t('settings.remote.connectBaseUrl')"
            />
            <LxInput
              v-model="form.alias"
              size="sm"
              class="w-32"
              :label="t('settings.remote.connectAlias')"
              :placeholder="t('settings.remote.connectAlias')"
            />
            <LxInput
              v-model="form.code"
              required
              inputmode="numeric"
              size="sm"
              class="w-28 font-mono tracking-widest"
              :label="t('settings.remote.connectCode')"
              :placeholder="t('settings.remote.connectCode')"
            />
            <button type="submit" :disabled="busy" :class="primaryBtn">
              {{ t('settings.remote.connectSubmit') }}
            </button>
          </div>
          <p v-if="connectError" class="mt-2 text-lx-fs-sm text-lx-warning">{{ connectError }}</p>
        </form>
      </template>
    </section>

    <!-- 接入码：交给另一台设备的一次性入场券 -->
    <section v-show="activeSection === 'code'" role="tabpanel" class="pt-4" data-testid="remote-code">
      <div class="flex items-start justify-between gap-4">
        <div class="min-w-0">
          <p :class="rowTitle">{{ t('settings.remote.pairing') }}</p>
          <p :class="rowDesc">{{ t('settings.remote.pairingHint') }}</p>
        </div>
        <button type="button" :disabled="busy" :class="primaryBtn" @click="generateCode">
          {{ t('settings.remote.generate') }}
        </button>
      </div>

      <div v-if="pairingCode" class="mt-4 space-y-3 border-t border-lx-border-faint pt-4">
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

    <!-- 设备台账：谁还能进来，以及把人请出去 -->
    <section v-show="activeSection === 'devices'" role="tabpanel" class="pt-4" data-testid="remote-devices">
      <p v-if="!devices.length" class="text-lx-fs-sm text-lx-muted">{{ t('settings.remote.devicesEmpty') }}</p>
      <ul v-else class="divide-y divide-lx-border-faint">
        <li
          v-for="device in devices"
          :key="device.deviceId"
          class="flex items-start justify-between gap-4 py-3"
        >
          <div class="min-w-0">
            <p :class="rowTitle">
              {{ device.name }}
              <span class="ml-1 text-xs font-normal text-lx-muted">
                {{ device.kind === 'DESKTOP' ? t('settings.remote.kindDesktop') : t('settings.remote.kindMobile') }}
              </span>
            </p>
            <p class="mt-1 truncate font-mono text-lx-fs-sm text-lx-tertiary">{{ device.deviceId }}</p>
          </div>
          <button
            type="button"
            :disabled="busy"
            :class="secondaryBtn"
            @click="revoke(device.deviceId)"
          >{{ t('settings.remote.revoke') }}</button>
        </li>
      </ul>
    </section>
  </div>
</template>
