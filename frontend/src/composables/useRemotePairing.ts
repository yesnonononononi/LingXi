/**
 * 401 自愈失败后「就地重新接入」弹窗的唯一状态。
 *
 * <p>后端对所有请求统一鉴权（回环也一样），凭证过期或后端身份变化时请求会拿到 401。
 * 自愈（凭设备私钥重新握手）也失败时，唯一可行的恢复路径是用户输入一次接入码重新接入。
 * 通道层只调用 {@link requestRemotePairing}，弹窗与状态都在这里收口。</p>
 */
import {reactive} from 'vue';
import {isDesktopApp, resolveBackendOrigin} from '../utils/apiConfig';
import {reloadPage, type ElectronAPI} from '../utils/platform';
import {t} from '../i18n';

/** 接入码长度：后端启动期接入码是 6 位数字。 */
export const PAIRING_CODE_LENGTH = 6;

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

function electron(): ElectronAPI | undefined {
  return typeof window === 'undefined' ? undefined : window.electronAPI;
}

function normalizeBase(url: string): string {
  return url.trim().replace(/\/+$/, '');
}

/**
 * 收到 401（且自愈失败）时打开弹窗；非桌面端或已经开着时什么都不做。
 *
 * @param reason 主进程握手失败的机器可读 code（IDENTITY_CHANGED / NOT_PAIRED 等）
 */
export function requestRemotePairing(reason: string | null = null): void {
  if (state.open || state.submitting || dismissed) return;
  const api = electron();
  if (!isDesktopApp() || !api?.bootstrapRemote) return;

  state.baseUrl = resolveBackendOrigin();
  state.reason = reason;
  state.error = null;
  state.open = true;
  void loadStaleRecord();
}

/** 找当前地址在客户端记着的旧后端记录：身份变了要先删它才能重新接入。 */
async function loadStaleRecord(): Promise<void> {
  const api = electron();
  if (!api?.listRemoteBackends) return;
  try {
    const entries = await api.listRemoteBackends();
    const current = normalizeBase(state.baseUrl);
    const match = entries.find(entry => normalizeBase(entry.baseUrl) === current);
    state.staleInstanceId = match ? match.instanceId : null;
  } catch {
    state.staleInstanceId = null;
  }
}

/** 删掉当前后端的旧记录（身份变化后的恢复动作）。 */
export async function removeStaleBackend(): Promise<void> {
  const api = electron();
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
  const api = electron();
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
 * <p>宿主的拒绝有两种形态：Electron 抛 {@code Error}，Tauri 把命令的 {@code Result<T, String>}
 * 直接拒绝成裸字符串。只认 {@code instanceof Error} 会把后者当成空串，真实原因
 * （如「后端返回非 JSON 响应」）被兜底文案盖掉，弹窗上只剩一句「检查接入码」。</p>
 *
 * @param error    宿主拒绝值
 * @param fallback 无可用文案时的兜底
 */
export function describeBackendIpcError(error: unknown, fallback: string): string {
  const raw = typeof error === 'string' ? error : error instanceof Error ? error.message : '';
  // 主进程抛错经 Electron IPC 会带 "Error invoking remote method '…': Error: " 前缀，去掉后才是给用户看的话。
  const cleaned = raw.replace(/^Error invoking remote method '[^']*':\s*(?:Error:\s*)?/, '').trim();
  return cleaned || fallback;
}

export function useRemotePairing() {
  return {state, requestRemotePairing, submitRemotePairing, finishRemotePairing, closeRemotePairing, removeStaleBackend};
}
