/**
 * 401 自愈失败后「就地重新接入」弹窗的唯一状态。
 *
 * <p>后端对所有请求统一鉴权（回环也一样），凭证过期或后端身份变化时请求会拿到 401。
 * 自愈（凭设备私钥重新握手）也失败时，唯一可行的恢复路径是用户输入一次接入码重新接入。
 * 通道层只调用 {@link requestRemotePairing}，弹窗与状态都在这里收口。</p>
 */
import {reactive} from 'vue';
import {probeRemoteInstanceId} from '../utils/activeBackend';
import {isDesktopApp, resolveBackendOrigin} from '../utils/apiConfig';
import {reloadPage, type DesktopAPI} from '../utils/platform';
import {t} from '../i18n';

/** 接入码长度：后端启动期接入码是 6 位数字。 */
export const PAIRING_CODE_LENGTH = 6;

/** 这些失败源于后端故障或本地参数问题，填接入码无法恢复，不应误弹配对弹窗。 */
const NON_PAIRING_REASONS = new Set([
  'BACKEND_UNREACHABLE',
  'BACKEND_ERROR',
  'INVALID_URL',
  'INVALID_ARGUMENT',
  'INTERNAL',
]);

/** 判断某次握手失败原因是否值得弹出「重新接入后端」弹窗。 */
export function shouldPromptRemotePairing(reason: string | null): boolean {
  return !reason || !NON_PAIRING_REASONS.has(reason);
}

interface RemotePairingState {
  open: boolean;
  baseUrl: string;
  /** 触发原因（主进程握手失败 code，如 IDENTITY_CHANGED）；null 表示未知。 */
  reason: string | null;
  submitting: boolean;
  error: string | null;
  /** 当前地址对应的旧后端记录（instanceId）：身份变化时要先删掉它才能重接。 */
  staleInstanceId: string | null;
}

const state = reactive<RemotePairingState>({
  open: false,
  baseUrl: '',
  reason: null,
  submitting: false,
  error: null,
  staleInstanceId: null
});

/** 用户本次页面生命周期里关过一次：后续 401 不再自动弹出来打扰。 */
let dismissed = false;

function desktopApi(): DesktopAPI | undefined {
  return typeof window === 'undefined' ? undefined : window.desktopAPI;
}

function normalizeBase(url: string): string {
  return url.trim().replace(/\/+$/, '');
}

/**
 * 收到 401（且自愈失败）时打开弹窗；非桌面端、非配对类故障或已经开着时什么都不做。
 *
 * @param reason 主进程握手失败的机器可读 code（IDENTITY_CHANGED / NOT_PAIRED 等）
 */
export function requestRemotePairing(reason: string | null = null): void {
  if (!shouldPromptRemotePairing(reason)) return;
  if (state.open || state.submitting || dismissed) return;
  const api = desktopApi();
  if (!isDesktopApp() || !api?.bootstrapRemote) return;

  state.baseUrl = resolveBackendOrigin();
  state.reason = reason;
  state.error = null;
  state.open = true;
  void loadStaleRecord();
}

/** 找当前地址对应的旧后端记录：身份变了要先删它才能重新接入。 */
async function loadStaleRecord(): Promise<void> {
  const api = desktopApi();
  if (!api?.listRemoteBackends) return;
  try {
    const entries = await api.listRemoteBackends();
    const current = normalizeBase(state.baseUrl);
    let match = entries.find(entry => normalizeBase(entry.baseUrl) === current) ?? null;
    if (!match) {
      // 隧道重开后端口变了，台账里的地址对不上：问一次后端是谁，再按身份认回那条旧记录
      const remoteInstanceId = await probeRemoteInstanceId(state.baseUrl);
      match = entries.find(entry => entry.instanceId === remoteInstanceId) ?? null;
    }
    state.staleInstanceId = match ? match.instanceId : null;
  } catch {
    state.staleInstanceId = null;
  }
}

/** 删掉当前后端的旧记录（身份变化后的恢复动作）。 */
export async function removeStaleBackend(): Promise<void> {
  const api = desktopApi();
  const instanceId = state.staleInstanceId;
  if (!api?.removeRemoteBackend || !instanceId || state.submitting) return;

  state.submitting = true;
  state.error = null;
  try {
    await api.removeRemoteBackend(instanceId);
    state.staleInstanceId = null;
    state.reason = null;
  } catch (error) {
    state.error = describeBackendIpcError(error, t('settings.remote.reconnectFailed'));
  } finally {
    state.submitting = false;
  }
}

/**
 * 提交接入码：成功后返回 true，由弹窗放完成功动画后再调 {@link finishRemotePairing}。
 *
 * @param rawCode 用户输入的接入码（非数字会被剔除）
 */
export async function submitRemotePairing(rawCode: string): Promise<boolean> {
  const api = desktopApi();
  const code = rawCode.replace(/\D/g, '');
  if (!api?.bootstrapRemote || state.submitting || code.length !== PAIRING_CODE_LENGTH) return false;

  state.submitting = true;
  state.error = null;
  try {
    await api.bootstrapRemote({baseUrl: state.baseUrl, code, kind: 'DESKTOP'});
    return true;
  } catch (error) {
    state.error = describeBackendIpcError(error, t('settings.remote.reconnectFailed'));
    return false;
  } finally {
    state.submitting = false;
  }
}

/** 接入成功：关弹窗并重载页面，让所有请求带着新凭证重新拉一遍。 */
export async function finishRemotePairing(): Promise<void> {
  state.open = false;
  state.error = null;
  dismissed = true;
  await reloadPage();
}

/** 关闭弹窗（取消）：本次页面生命周期内不再被 401 自动弹出。 */
export function closeRemotePairing(): void {
  if (state.submitting) return;
  state.open = false;
  state.error = null;
  dismissed = true;
}

/**
 * 后端接入类 IPC 失败的对外文案。
 *
 * <p>Tauri 命令失败时把 {@code Result<T, String>} 直接拒绝成裸字符串；
 * 同时也兼容普通 {@code Error} 实例。只认 {@code instanceof Error} 会把裸字符串当成空串，
 * 真实原因（如「后端返回非 JSON 响应」）会被兜底文案盖掉。</p>
 *
 * @param error    宿主拒绝值
 * @param fallback 无可用文案时的兜底
 */
export function describeBackendIpcError(error: unknown, fallback: string): string {
  const raw = typeof error === 'string' ? error : error instanceof Error ? error.message : '';
  return raw.trim() || fallback;
}

export function useRemotePairing() {
  return {state, requestRemotePairing, submitRemotePairing, finishRemotePairing, closeRemotePairing, removeStaleBackend};
}
