<script setup lang="ts">
/**
 * 设置 → 远程接入。
 *
 * <p>只做两件事：把一次性配对码交给用户，以及管理已经配对进来的设备台账。
 * 撤销设备的语义是「删台账行」，所以已签发 token 会被后端立即判定为无效 ——
 * 界面上不需要「等待生效」这类中间态。</p>
 *
 * <p>本机桌面端在列表里禁撤销：它是渲染层自己的身份，撤掉等于把当前窗口锁在门外。</p>
 */
import {onMounted, ref} from 'vue';
import {useI18n} from '../../../i18n';
import {RemoteAccessAPI, type RemoteDevice, type RemotePairingCode} from '../../../services/remote';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isOk} from '../../../utils/api';
import type {Result} from '../../../services/types';

const { t } = useI18n();

const pairingCode = ref<RemotePairingCode | null>(null);
const devices = ref<RemoteDevice[]>([]);
const busy = ref(false);
const error = ref('');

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
    // 业务失败会带后端中文文案（例如「本机桌面端不可撤销」），直接展示即可。
    const outcome = await run(() => RemoteAccessAPI.revoke(deviceId), t('settings.remote.failed'));
    if (outcome.ok) {
      await refreshDevices();
    }
  } finally {
    busy.value = false;
  }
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

onMounted(() => {
  void refreshDevices();
});
</script>

<template>
  <div class="space-y-6">
    <header>
      <h2 class="text-sm font-semibold text-lx-primary">{{ t('settings.remote.title') }}</h2>
      <p class="mt-1 text-xs leading-relaxed text-lx-muted">{{ t('settings.remote.description') }}</p>
    </header>

    <p
      v-if="error"
      class="rounded-lg border border-lx-border bg-lx-surface-hover px-3 py-2 text-xs text-lx-secondary"
    >{{ error }}</p>

    <!-- 配对码 -->
    <section class="rounded-xl border border-lx-border-faint bg-lx-panel-surface p-4">
      <div class="flex items-start justify-between gap-4">
        <div class="min-w-0">
          <h3 class="text-xs font-semibold text-lx-secondary">{{ t('settings.remote.pairing') }}</h3>
          <p class="mt-1 text-xs text-lx-muted">{{ t('settings.remote.pairingHint') }}</p>
        </div>
        <button
          type="button"
          class="shrink-0 rounded-lg bg-lx-accent px-3 py-1.5 text-xs font-medium text-lx-on-accent transition hover:bg-lx-accent-hover disabled:opacity-50 cursor-pointer disabled:cursor-not-allowed"
          :disabled="busy"
          @click="generateCode"
        >{{ t('settings.remote.generate') }}</button>
      </div>

      <div v-if="pairingCode" class="mt-4 space-y-3">
        <div class="flex items-baseline gap-3">
          <span class="font-mono text-2xl tracking-[0.3em] text-lx-primary">{{ pairingCode.code }}</span>
          <span class="text-xs text-lx-muted">{{ t('settings.remote.expiresAt', { time: formatExpiry(pairingCode.expiresAt) }) }}</span>
        </div>
        <div>
          <p class="text-xs text-lx-muted">{{ t('settings.remote.addressHint', { port: pairingCode.port }) }}</p>
          <ul v-if="pairingCode.addresses.length" class="mt-2 flex flex-wrap gap-2">
            <li v-for="address in pairingCode.addresses" :key="address">
              <button
                type="button"
                class="rounded-md border border-lx-border-faint px-2 py-1 font-mono text-xs text-lx-secondary transition hover:bg-lx-surface-hover cursor-pointer"
                :title="t('settings.remote.copy')"
                @click="copyText(`${address}:${pairingCode.port}`)"
              >{{ address }}:{{ pairingCode.port }}</button>
            </li>
          </ul>
          <p v-else class="mt-2 text-xs text-lx-warning">{{ t('settings.remote.addressesEmpty') }}</p>
        </div>
      </div>
    </section>

    <!-- 设备台账 -->
    <section class="rounded-xl border border-lx-border-faint bg-lx-panel-surface p-4">
      <h3 class="text-xs font-semibold text-lx-secondary">{{ t('settings.remote.devices') }}</h3>
      <p v-if="!devices.length" class="mt-2 text-xs text-lx-muted">{{ t('settings.remote.devicesEmpty') }}</p>
      <ul v-else class="mt-3 divide-y divide-lx-border-faint">
        <li
          v-for="device in devices"
          :key="device.deviceId"
          class="flex items-center justify-between gap-3 py-2"
        >
          <div class="min-w-0">
            <p class="truncate text-xs text-lx-secondary">
              {{ device.name }}
              <span class="ml-1 text-lx-muted">
                {{ device.kind === 'DESKTOP' ? t('settings.remote.kindDesktop') : t('settings.remote.kindMobile') }}
              </span>
            </p>
            <p class="truncate font-mono text-[11px] text-lx-faint">{{ device.deviceId }}</p>
          </div>
          <button
            v-if="device.kind !== 'DESKTOP'"
            type="button"
            class="shrink-0 rounded-lg border border-lx-border px-2.5 py-1 text-xs text-lx-secondary transition hover:bg-lx-surface-hover disabled:opacity-50 cursor-pointer disabled:cursor-not-allowed"
            :disabled="busy"
            @click="revoke(device.deviceId)"
          >{{ t('settings.remote.revoke') }}</button>
        </li>
      </ul>
    </section>
  </div>
</template>
