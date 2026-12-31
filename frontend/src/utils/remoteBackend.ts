/**
 * 桌面端已知后端读取与切换的共用辅助。
 *
 * <p>「设置 → 远程接入」与左上角「应用 → 切换后端」菜单走同一条切换链路：
 * 写目标地址、清掉内存里的旧凭证缓存、通过主进程重载主窗口，避免两处各写一套后漂移。</p>
 */
import {dismiss, toast} from '../composables/useToast';
import {t} from '../i18n';
import {peekActiveBackendInstanceId} from './activeBackend';
import {isDesktopApp, resolveBackendOrigin, setApiBaseUrl} from './apiConfig';
import {resetApiToken} from './apiToken';
import {reloadPage, type RemoteBackendEntry} from './platform';
import {closeRemoteTunnelsViaLocalBackend, openRemoteTunnelViaLocalBackend} from './remoteTunnel';

const TUNNEL_PROBE_TIMEOUT_MS = 1_200;
const OPENING_TOAST_DURATION_MS = 30_000;
/** 并发去重：一次切换在途时忽略后续调用（顶栏菜单、设置页与 SSH 弹窗共用），避免重复开 SSH 会话，也避免把刚认领好的地址又翻掉。 */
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

/** 当前档位的本机默认后端 origin；非桌面端为空串。 */
function localBackendOrigin(): string {
  return isDesktopApp() ? (window.desktopAPI?.defaultBackendOrigin ?? '') : '';
}

/** 该地址是否就是当前档位的本机默认后端。 */
export function isLocalBackendOrigin(baseUrl = resolveBackendOrigin()): boolean {
  const localOrigin = localBackendOrigin();
  return Boolean(localOrigin) && normalizeBaseUrl(baseUrl) === normalizeBaseUrl(localOrigin);
}

/**
 * 某条记录是否就是当前正在使用的后端。
 *
 * <p>解析出当前后端身份时只认身份：本地转发端口会被别的隧道复用，地址相同不等于同一台；
 * 拿不到身份时才退回按地址匹配。</p>
 */
export function isCurrentBackendEntry(
  entry: Pick<RemoteBackendEntry, 'instanceId' | 'baseUrl'>,
  currentBaseUrl = resolveBackendOrigin(),
): boolean {
  const activeInstanceId = peekActiveBackendInstanceId();
  if (activeInstanceId) {
    return entry.instanceId === activeInstanceId;
  }
  return isCurrentBackend(entry, currentBaseUrl);
}

/**
 * 从已知后端里找出当前这台。
 *
 * <p>拿到后端身份（instanceId）就只认身份：地址会随隧道重开换端口，端口还会被别的隧道复用，
 * 拿地址当联结键会挂到别的主机上；拿不到身份时才退回地址匹配。</p>
 */
export function findCurrentBackend(
  entries: readonly RemoteBackendEntry[],
  instanceId: string | null,
  currentBaseUrl = resolveBackendOrigin(),
): RemoteBackendEntry | null {
  if (instanceId) {
    return entries.find(entry => entry.instanceId === instanceId) ?? null;
  }
  return entries.find(entry => isCurrentBackend(entry, currentBaseUrl)) ?? null;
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
  const localOrigin = localBackendOrigin();
  if (localOrigin && normalizeBaseUrl(entry.baseUrl) === normalizeBaseUrl(localOrigin)) {
    return localLabel;
  }
  return entry.baseUrl;
}

/** 是否正有一次切后端在途；后台恢复路径靠它避让用户的手动切换。 */
export function isSwitchingBackend(): boolean {
  return switchingBackend;
}

/**
 * 切换当前连接的后端地址并重载页面。
 *
 * <p>同一时刻只放行一次切换：认领要走一次跨进程往返，期间再点其它后端只会把刚认领好的地址
 * 又翻掉，因此并发判据在这里收口。</p>
 *
 * @returns 是否真的执行了切换；已有切换在途时返回 false
 */
export async function switchRemoteBackend(baseUrl: string): Promise<boolean> {
  if (switchingBackend) return false;
  switchingBackend = true;
  try {
    await applyBackendSwitch(baseUrl);
    return true;
  } finally {
    switchingBackend = false;
  }
}

/** 切换目标的真实 origin：空串表示回到当前档位的本机默认后端。 */
function resolveSwitchTarget(baseUrl: string): string {
  return normalizeBaseUrl(baseUrl) || localBackendOrigin();
}

/**
 * 真正执行一次切换：认领地址 → 写地址 → 清内存凭证 → 重载；并发判据由调用方持有。
 *
 * <p>切换前先让主进程认领地址：临时 SSH 隧道按需重开会换一个本地转发端口，而 {@code backends.json}
 * 里那条记录的 baseUrl 只在主进程认领时才刷新，渲染层只改自己的 localStorage。
 * 若不先认领就重载，重载首帧读到的已知后端列表仍是旧端口，当前后端匹配落空会被展示成本机桌面端，
 * 直到用户点开切换菜单才自愈。</p>
 *
 * <p>认领失败不阻断切换：未接入或不可达的后端由重载后的凭证分支给出接入入口。</p>
 *
 * <p>重载必须走 {@code platform.reloadPage()}，与「视图 → 重载页面」同一条链路：
 * 渲染层直接 {@code location.reload()} 会被主窗口的 {@code will-navigate} 防拖放门禁拦掉，
 * 页面不会真的重载，切了后端等于没切。</p>
 */
async function applyBackendSwitch(baseUrl: string): Promise<void> {
  await claimBackendOrigin(baseUrl);
  // 离开远端回到本机默认后端：宿主持有的临时 SSH 隧道再没有人用，切走前顺手关掉（失败不阻塞切换）
  const leavingRemote = !isLocalBackendOrigin();
  if (leavingRemote && isLocalBackendOrigin(resolveSwitchTarget(baseUrl))) {
    await closeRemoteTunnelsViaLocalBackend();
  }
  setApiBaseUrl(baseUrl);
  resetApiToken();
  void reloadPage();
}

/**
 * 让主进程认领该地址：地址未记在 {@code backends.json} 时，主进程会先向后端核对实例标识与指纹，
 * 命中同一条记录后把它的 baseUrl 刷成新地址。
 *
 * <p>认领只做身份核对与刷地址，不取凭证、不握手，也不再往远端送本机接入码；超时 3s，
 * 等不到或失败都直接放过，由后续的切换照常进行。</p>
 */
async function claimBackendOrigin(baseUrl: string): Promise<void> {
  const claim = isDesktopApp() ? window.desktopAPI?.claimRemoteBackend : undefined;
  if (!claim) return;
  await claim(baseUrl).catch(() => null);
}

/** 探一次后端的就绪端点；临时隧道的转发端口随会话生灭，不可当常量地址使。 */
export async function isBackendReady(baseUrl: string, timeoutMs = TUNNEL_PROBE_TIMEOUT_MS): Promise<boolean> {
  try {
    const response = await fetch(`${normalizeBaseUrl(baseUrl)}/startup/ready`, {
      cache: 'no-store',
      signal: AbortSignal.timeout(timeoutMs),
    });
    return response.ok;
  } catch {
    return false;
  }
}

/**
 * 统一的后端切换入口（SSH 来源直接读取主进程真源字段）：
 * - 「就是当前这台」按身份判定，拿不到身份才退回地址；
 * - 切换到带 {@code sshTarget} 的远端且旧隧道端口不可达时，经本机后端按需临时建立新隧道后再切换。
 */
export async function switchToBackendEntry(
  entry: SwitchableBackendEntry,
  options?: {onOpeningTunnel?: (target: string) => void},
): Promise<{ok: boolean; error?: string}> {
  if (switchingBackend) return {ok: false};
  switchingBackend = true;
  try {
    const isLocalTarget = isLocalBackendOrigin(entry.baseUrl);
    if (isLocalTarget) {
      if (isCurrentBackendEntry(entry)) {
        return {ok: true};
      }
      await applyBackendSwitch(entry.baseUrl);
      return {ok: true};
    }

    const sshTarget = entry.sshTarget?.trim();
    if (sshTarget) {
      if (await isBackendReady(entry.baseUrl)) {
        if (isCurrentBackendEntry(entry)) {
          return {ok: true};
        }
        await applyBackendSwitch(entry.baseUrl);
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
      await applyBackendSwitch(result.baseUrl);
      return {ok: true};
    }

    if (isCurrentBackendEntry(entry)) {
      return {ok: true};
    }
    await applyBackendSwitch(entry.baseUrl);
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
