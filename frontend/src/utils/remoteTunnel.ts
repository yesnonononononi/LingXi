import type {Result} from '../services/types';
import {isOk} from './api';
import {isDesktopApp} from './apiConfig';
import {authFetchFor} from './apiToken';

/**
 * 按需临时 SSH 隧道控制辅助。
 *
 * <p>SSH 来源（{@code sshTarget} / {@code sshConfigPath} / {@code sshProfile}）以主进程
 * {@code backends.json} 为唯一真源，本模块不再在 {@code localStorage} 维护并行副本；
 * 鉴权复用 {@link authFetchFor}，确保不污染当前活跃远端后端的凭证槽位。</p>
 */

const TUNNEL_OPEN_TIMEOUT_MS = 30_000;
const TUNNEL_CLOSE_TIMEOUT_MS = 2_000;

export interface RemoteTunnelFailure {
  readonly stage: string;
  readonly code: string;
  readonly message: string;
}

export interface RemoteTunnelResult {
  readonly target: string;
  readonly baseUrl: string | null;
  readonly instanceId: string | null;
  readonly fingerprint: string | null;
  readonly appVersion: string | null;
  readonly protocolVersion: number | null;
  readonly failure: RemoteTunnelFailure | null;
}

export interface RemoteTunnelRequest {
  readonly target: string;
  readonly configPath?: string | null;
  readonly profile?: string | null;
}

function resolveLocalOrigin(): string {
  if (!isDesktopApp()) {
    throw new Error('仅桌面端支持通过本机后端管理 SSH 隧道');
  }
  const localOrigin = window.desktopAPI?.defaultBackendOrigin?.trim().replace(/\/+$/, '');
  if (!localOrigin) {
    throw new Error('未获取到本机后端地址');
  }
  return localOrigin;
}

/** 显式直连本机后端，按需打开一条通往远端既有后端的临时 SSH 隧道。 */
export async function openRemoteTunnelViaLocalBackend(
  request: RemoteTunnelRequest,
): Promise<RemoteTunnelResult> {
  const localOrigin = resolveLocalOrigin();
  const trimmedConfig = request.configPath?.trim();
  const trimmedProfile = request.profile?.trim();
  const body = JSON.stringify({
    target: request.target.trim(),
    ...(trimmedConfig ? {configPath: trimmedConfig} : {}),
    ...(trimmedProfile ? {profile: trimmedProfile} : {}),
  });
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), TUNNEL_OPEN_TIMEOUT_MS);
  try {
    const response = await authFetchFor(localOrigin, `${localOrigin}/ssh/remote/tunnel`, {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body,
      signal: controller.signal,
    });
    if (!response.ok) {
      throw new Error(`本机后端请求失败（HTTP ${response.status}）`);
    }
    const envelope = (await response.json()) as Result<RemoteTunnelResult>;
    if (!isOk(envelope.code) || !envelope.data) {
      throw new Error(envelope.errMsg?.trim() || '建立 SSH 隧道失败');
    }
    return envelope.data;
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new Error('建立 SSH 隧道超时，请检查 SSH 连接后重试');
    }
    throw error;
  } finally {
    window.clearTimeout(timer);
  }
}

/** 切回本机前 best-effort 关闭本机后端持有的临时 SSH 隧道，失败不阻塞切换。 */
export async function closeRemoteTunnelsViaLocalBackend(): Promise<void> {
  if (!isDesktopApp()) return;
  const localOrigin = window.desktopAPI?.defaultBackendOrigin?.trim().replace(/\/+$/, '');
  if (!localOrigin) return;
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), TUNNEL_CLOSE_TIMEOUT_MS);
  try {
    await authFetchFor(localOrigin, `${localOrigin}/ssh/remote/tunnel`, {
      method: 'DELETE',
      signal: controller.signal,
    });
  } catch {
    // 清理失败不阻塞切回本机
  } finally {
    window.clearTimeout(timer);
  }
}
