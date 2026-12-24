import type {Result} from '../services/types';
import {isOk} from './api';
import {isDesktopApp} from './apiConfig';
import type {RemoteBackendEntry} from './platform';

/**
 * 远端后端 SSH 来源绑定与按需临时隧道控制辅助。
 *
 * <p>远端后端只绑远端回环端口，本机不维护后台心跳长连接；切换目标时按需向本机后端
 * 建立一条临时本地转发隧道，切回本机或换目标时关闭旧隧道。</p>
 */

const DEPLOYED_BINDINGS_KEY = 'lx.ssh.deployedBackends';
const RECENT_SSH_HOSTS_KEY = 'lx.ssh.recentHosts';
const MAX_DEPLOYED_BINDINGS = 30;
const TUNNEL_OPEN_TIMEOUT_MS = 30_000;
const TUNNEL_CLOSE_TIMEOUT_MS = 2_000;

export interface RemoteSshDeployBinding {
  readonly instanceId: string;
  readonly target: string;
  readonly configPath: string | null;
  readonly profile: string | null;
  readonly updatedAt: number;
}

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

interface RecentSshHostRecord {
  readonly target: string;
  readonly configPath?: string | null;
}

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage === 'undefined' ? null : localStorage;
  } catch {
    return null;
  }
}

function isNonDefaultLoopbackUrl(baseUrl: string, localOrigin: string): boolean {
  try {
    const parsed = new URL(baseUrl);
    const host = parsed.hostname.toLowerCase();
    const isLoopback = host === '127.0.0.1' || host === 'localhost' || host === '::1' || host === '[::1]';
    if (!isLoopback) return false;
    if (!localOrigin) return true;
    return baseUrl.trim().replace(/\/+$/, '') !== localOrigin.trim().replace(/\/+$/, '');
  } catch {
    return false;
  }
}

function readAllBindings(storage: Storage | null): RemoteSshDeployBinding[] {
  if (!storage) return [];
  try {
    const raw = storage.getItem(DEPLOYED_BINDINGS_KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    const deduped = new Map<string, RemoteSshDeployBinding>();
    for (const item of parsed) {
      if (!item || typeof item !== 'object') continue;
      const candidate = item as Record<string, unknown>;
      if (
        typeof candidate.instanceId !== 'string' || !candidate.instanceId.trim() ||
        typeof candidate.target !== 'string' || !candidate.target.trim() ||
        typeof candidate.updatedAt !== 'number' || !Number.isFinite(candidate.updatedAt)
      ) {
        continue;
      }
      const instanceId = candidate.instanceId.trim();
      const prev = deduped.get(instanceId);
      if (!prev || candidate.updatedAt > prev.updatedAt) {
        deduped.set(instanceId, {
          instanceId,
          target: candidate.target.trim(),
          configPath: typeof candidate.configPath === 'string' && candidate.configPath.trim()
            ? candidate.configPath.trim()
            : null,
          profile: typeof candidate.profile === 'string' && candidate.profile.trim()
            ? candidate.profile.trim()
            : null,
          updatedAt: candidate.updatedAt,
        });
      }
    }
    return [...deduped.values()]
      .sort((a, b) => b.updatedAt - a.updatedAt)
      .slice(0, MAX_DEPLOYED_BINDINGS);
  } catch {
    return [];
  }
}

function readRecentSshHosts(storage: Storage | null): RecentSshHostRecord[] {
  if (!storage) return [];
  try {
    const raw = storage.getItem(RECENT_SSH_HOSTS_KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    const result: RecentSshHostRecord[] = [];
    for (const item of parsed) {
      if (!item || typeof item !== 'object') continue;
      const candidate = item as Record<string, unknown>;
      if (typeof candidate.target !== 'string' || !candidate.target.trim()) continue;
      result.push({
        target: candidate.target.trim(),
        configPath: typeof candidate.configPath === 'string' && candidate.configPath.trim()
          ? candidate.configPath.trim()
          : null,
      });
    }
    return result;
  } catch {
    return [];
  }
}

/** 记录或更新某远端实例对应的 SSH 来源，供切换时按需建立临时隧道。 */
export function recordRemoteSshBinding(
  binding: Omit<RemoteSshDeployBinding, 'updatedAt'> & {updatedAt?: number},
): void {
  const instanceId = binding.instanceId.trim();
  const target = binding.target.trim();
  if (!instanceId || !target) return;
  const storage = getLocalStorage();
  if (!storage) return;
  const nextEntry: RemoteSshDeployBinding = {
    instanceId,
    target,
    configPath: binding.configPath?.trim() ? binding.configPath.trim() : null,
    profile: binding.profile?.trim() ? binding.profile.trim() : null,
    updatedAt: binding.updatedAt ?? Date.now(),
  };
  const next = [
    nextEntry,
    ...readAllBindings(storage).filter(item => item.instanceId !== instanceId),
  ]
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, MAX_DEPLOYED_BINDINGS);
  try {
    storage.setItem(DEPLOYED_BINDINGS_KEY, JSON.stringify(next));
  } catch {
    // 存储配额受限或隐私模式禁用时静默降级
  }
}

/** 按后端实例标识查找显式记录的 SSH 部署来源。 */
export function findRemoteSshBinding(instanceId: string | null | undefined): RemoteSshDeployBinding | null {
  const key = instanceId?.trim();
  if (!key) return null;
  return readAllBindings(getLocalStorage()).find(item => item.instanceId === key) ?? null;
}

/**
 * 解析某条已知后端记录对应的 SSH 来源：
 * 1. 优先命中显式记录的 {@code instanceId -> SSH} 绑定；
 * 2. 兼容老记录：若地址是非本机默认端口的回环地址且别名命中最近 SSH 主机，按该目标建隧道。
 */
export function resolveSshBindingForEntry(
  entry: Pick<RemoteBackendEntry, 'instanceId' | 'alias' | 'baseUrl'>,
): RemoteSshDeployBinding | null {
  const explicit = findRemoteSshBinding(entry.instanceId);
  if (explicit) return explicit;
  const localOrigin = isDesktopApp() ? (window.desktopAPI?.defaultBackendOrigin ?? '') : '';
  const alias = entry.alias.trim();
  if (!alias || !isNonDefaultLoopbackUrl(entry.baseUrl, localOrigin)) {
    return null;
  }
  const matched = readRecentSshHosts(getLocalStorage()).find(
    item => item.target.toLowerCase() === alias.toLowerCase(),
  );
  if (!matched) return null;
  return {
    instanceId: entry.instanceId,
    target: matched.target,
    configPath: matched.configPath ?? null,
    profile: null,
    updatedAt: 0,
  };
}

async function resolveLocalToken(localOrigin: string, forceRefresh: boolean): Promise<string | null> {
  const api = window.desktopAPI;
  if (!api) return null;
  if (!forceRefresh && api.authToken) {
    const cached = await api.authToken(localOrigin).catch(() => null);
    if (cached) return cached;
  }
  if (api.renewRemoteToken) {
    const renewed = await api.renewRemoteToken(localOrigin).catch(() => null);
    return renewed?.token ?? null;
  }
  return null;
}

async function fetchLocalBackend(
  path: string,
  init: {method: string; body?: string; timeoutMs: number},
): Promise<Response> {
  if (!isDesktopApp()) {
    throw new Error('仅桌面端支持通过本机后端管理 SSH 隧道');
  }
  const localOrigin = window.desktopAPI?.defaultBackendOrigin?.trim().replace(/\/+$/, '');
  if (!localOrigin) {
    throw new Error('未获取到本机后端地址');
  }
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), init.timeoutMs);
  try {
    let token = await resolveLocalToken(localOrigin, false);
    const send = (bearer: string | null) =>
      fetch(`${localOrigin}${path}`, {
        method: init.method,
        headers: {
          ...(init.body ? {'Content-Type': 'application/json'} : {}),
          ...(bearer ? {Authorization: `Bearer ${bearer}`} : {}),
        },
        body: init.body,
        signal: controller.signal,
      });

    let response = await send(token);
    if (response.status === 401) {
      token = await resolveLocalToken(localOrigin, true);
      if (token) {
        response = await send(token);
      }
    }
    return response;
  } finally {
    window.clearTimeout(timer);
  }
}

/** 显式直连本机后端，按需打开一条通往远端既有后端的临时 SSH 隧道。 */
export async function openRemoteTunnelViaLocalBackend(
  request: RemoteTunnelRequest,
): Promise<RemoteTunnelResult> {
  const trimmedConfig = request.configPath?.trim();
  const trimmedProfile = request.profile?.trim();
  const body = JSON.stringify({
    target: request.target.trim(),
    ...(trimmedConfig ? {configPath: trimmedConfig} : {}),
    ...(trimmedProfile ? {profile: trimmedProfile} : {}),
  });
  try {
    const response = await fetchLocalBackend('/ssh/remote/tunnel', {
      method: 'POST',
      body,
      timeoutMs: TUNNEL_OPEN_TIMEOUT_MS,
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
  }
}

/** 切回本机前 best-effort 关闭本机后端持有的临时 SSH 隧道，失败不阻塞切换。 */
export async function closeRemoteTunnelsViaLocalBackend(): Promise<void> {
  if (!isDesktopApp()) return;
  try {
    await fetchLocalBackend('/ssh/remote/tunnel', {
      method: 'DELETE',
      timeoutMs: TUNNEL_CLOSE_TIMEOUT_MS,
    });
  } catch {
    // 清理失败不阻塞切回本机
  }
}
