/**
 * 桌面端已知后端读取与切换的共用辅助。
 *
 * <p>「设置 → 远程接入」与顶栏后端切换器（`HostSwitcher`）走同一条切换链路：
 * 写目标地址、清掉内存里的旧凭证缓存、通过主进程重载主窗口，避免两处各写一套后漂移。</p>
 */
import {dismiss, toast} from '../composables/useToast';
import {t} from '../i18n';
import {isDesktopApp, resolveBackendOrigin, setApiBaseUrl} from './apiConfig';
import {resetApiToken} from './apiToken';
import {reloadPage, type RemoteBackendEntry} from './platform';
import {closeRemoteTunnelsViaLocalBackend, openRemoteTunnelViaLocalBackend} from './remoteTunnel';

const TUNNEL_PROBE_TIMEOUT_MS = 1_200;
const OPENING_TOAST_DURATION_MS = 30_000;
/** 并发去重：一次切换进行中时忽略后续重复点击，避免同时打开多条 SSH 会话。 */
let switchingBackend = false;

export type SwitchableBackendEntry = Pick<
  RemoteBackendEntry,
  'instanceId' | 'baseUrl' | 'sshTarget' | 'sshConfigPath' | 'sshProfile'
>;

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
 * 统一的后端切换入口（SSH 来源直接读取主进程真源字段）：
 * - 切回本机默认后端时 best-effort 关闭旧临时 SSH 隧道；
 * - 切换到带 {@code sshTarget} 的远端且旧隧道端口不可达时，经本机后端按需临时建立新隧道后再切换。
 */
export async function switchToBackendEntry(
  entry: SwitchableBackendEntry,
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

    const sshTarget = entry.sshTarget?.trim();
    if (sshTarget) {
      if (await isBackendReady(entry.baseUrl)) {
        if (isCurrentBackend(entry)) {
          return {ok: true};
        }
        switchRemoteBackend(entry.baseUrl);
        return {ok: true};
      }
      options?.onOpeningTunnel?.(sshTarget);
      const result = await openRemoteTunnelViaLocalBackend({
        target: sshTarget,
        configPath: entry.sshConfigPath ?? null,
        profile: entry.sshProfile ?? null,
      });
      if (result.failure !== null) {
        return {ok: false, error: result.failure.message || result.failure.code};
      }
      if (!result.baseUrl) {
        return {ok: false, error: 'SSH 隧道已建立但未返回本地地址'};
      }
      if (result.instanceId && entry.instanceId && result.instanceId !== entry.instanceId) {
        await closeRemoteTunnelsViaLocalBackend();
        return {ok: false, error: t('settings.remote.tunnelIdentityMismatch', {target: sshTarget})};
      }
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

/** 带统一轻提示反馈的后端切换入口（菜单条与设置页共用）。 */
export async function switchBackendWithFeedback(entry: SwitchableBackendEntry): Promise<void> {
  let toastId: number | null = null;
  const result = await switchToBackendEntry(entry, {
    onOpeningTunnel: target => {
      toastId = toast(t('settings.remote.openingTunnel', {target}), 'info', OPENING_TOAST_DURATION_MS);
    },
  });
  if (toastId !== null) {
    dismiss(toastId);
  }
  if (!result.ok && result.error) {
    toast(result.error || t('settings.remote.openTunnelFailed'), 'danger');
  }
}
