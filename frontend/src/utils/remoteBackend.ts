/**
 * 桌面端已知后端读取与切换的共用辅助。
 *
 * <p>「设置 → 远程接入」与左上角「应用 → 切换后端」菜单走同一条切换链路：
 * 写目标地址、清掉内存里的旧凭证缓存、通过主进程重载主窗口，避免两处各写一套后漂移。</p>
 */
import {isDesktopApp, resolveBackendOrigin, setApiBaseUrl} from './apiConfig';
import {resetApiToken} from './apiToken';
import {reloadPage, type RemoteBackendEntry} from './platform';
import {
  closeRemoteTunnelsViaLocalBackend,
  openRemoteTunnelViaLocalBackend,
  recordRemoteSshBinding,
  resolveSshBindingForEntry,
} from './remoteTunnel';

const TUNNEL_PROBE_TIMEOUT_MS = 1_200;
let switchingBackend = false;

function normalizeBaseUrl(url: string): string {
  return url.trim().replace(/\/+$/, '');
}

/** 读取主进程记录的已知后端列表；非桌面端或读取失败时返回空数组。 */
export async function listRemoteBackends(): Promise<RemoteBackendEntry[]> {
  if (!isDesktopApp()) {
    return [];
  }
  const api = window.desktopAPI;
  if (!api?.listRemoteBackends) {
    return [];
  }
  try {
    return await api.listRemoteBackends();
  } catch {
    // 读不到就当作「一台都没记」：接入入口仍然可用，用户不会被卡在空列表上。
    return [];
  }
}

/** 判断某条后端记录是否为当前正在使用的后端。 */
export function isCurrentBackend(
  entry: Pick<RemoteBackendEntry, 'baseUrl'>,
  currentBaseUrl = resolveBackendOrigin(),
): boolean {
  return normalizeBaseUrl(entry.baseUrl) === normalizeBaseUrl(currentBaseUrl);
}

/**
 * 解析后端展示名：有自定义别名优先展示别名；本机默认后端留空时走 i18n 文案，其余回落地址。
 */
export function resolveBackendDisplayName(
  entry: Pick<RemoteBackendEntry, 'alias' | 'baseUrl'>,
  localLabel: string,
): string {
  const alias = entry.alias.trim();
  if (alias) {
    return alias;
  }
  // 本机后端没有自定义别名：文案不写死在主进程，由调用方按当前语言给出
  const localOrigin = isDesktopApp() ? (window.desktopAPI?.defaultBackendOrigin ?? '') : '';
  if (localOrigin && normalizeBaseUrl(entry.baseUrl) === normalizeBaseUrl(localOrigin)) {
    return localLabel;
  }
  return entry.baseUrl;
}

/**
 * 切换当前连接的后端地址并重载页面。
 *
 * <p>重载必须走 {@code platform.reloadPage()}，与「视图 → 重载页面」同一条链路：
 * 渲染层直接 {@code location.reload()} 会被主窗口的 {@code will-navigate} 防拖放门禁拦掉，
 * 页面不会真的重载，切了后端等于没切。</p>
 */
export function switchRemoteBackend(baseUrl: string): void {
  setApiBaseUrl(baseUrl);
  resetApiToken();
  void reloadPage();
}

async function isBackendReady(baseUrl: string): Promise<boolean> {
  try {
    const response = await fetch(`${normalizeBaseUrl(baseUrl)}/startup/ready`, {
      cache: 'no-store',
      signal: AbortSignal.timeout(TUNNEL_PROBE_TIMEOUT_MS),
    });
    return response.ok;
  } catch {
    return false;
  }
}

/**
 * 统一的后端切换入口：
 * - 切回本机默认后端时 best-effort 关闭旧临时 SSH 隧道；
 * - 切换到 SSH 远端且旧隧道端口不可达时，经本机后端按需临时建立新隧道后再切换。
 */
export async function switchToBackendEntry(
  entry: Pick<RemoteBackendEntry, 'instanceId' | 'alias' | 'baseUrl'>,
  options?: {onOpeningTunnel?: (target: string) => void},
): Promise<{ok: boolean; error?: string}> {
  if (switchingBackend) return {ok: false};
  switchingBackend = true;
  try {
    const localOrigin = isDesktopApp() ? (window.desktopAPI?.defaultBackendOrigin ?? '') : '';
    const isLocalTarget = Boolean(localOrigin) && normalizeBaseUrl(entry.baseUrl) === normalizeBaseUrl(localOrigin);
    if (isLocalTarget) {
      if (isCurrentBackend(entry)) {
        return {ok: true};
      }
      await closeRemoteTunnelsViaLocalBackend();
      switchRemoteBackend(entry.baseUrl);
      return {ok: true};
    }

    const binding = resolveSshBindingForEntry(entry);
    if (binding) {
      if (await isBackendReady(entry.baseUrl)) {
        if (isCurrentBackend(entry)) {
          return {ok: true};
        }
        switchRemoteBackend(entry.baseUrl);
        return {ok: true};
      }
      options?.onOpeningTunnel?.(binding.target);
      const result = await openRemoteTunnelViaLocalBackend({
        target: binding.target,
        configPath: binding.configPath,
        profile: binding.profile,
      });
      if (result.failure !== null) {
        return {ok: false, error: result.failure.message || result.failure.code};
      }
      if (!result.baseUrl) {
        return {ok: false, error: 'SSH 隧道已建立但未返回本地地址'};
      }
      recordRemoteSshBinding({
        instanceId: result.instanceId || entry.instanceId,
        target: binding.target,
        configPath: binding.configPath,
        profile: binding.profile,
      });
      switchRemoteBackend(result.baseUrl);
      return {ok: true};
    }

    if (isCurrentBackend(entry)) {
      return {ok: true};
    }
    switchRemoteBackend(entry.baseUrl);
    return {ok: true};
  } catch (error) {
    return {
      ok: false,
      error: error instanceof Error ? error.message : '建立 SSH 隧道失败',
    };
  } finally {
    switchingBackend = false;
  }
}
