/**
 * 重载后的远端 SSH 隧道自愈。
 *
 * <p>临时 SSH 隧道的本地转发端口随会话生灭：会话断开后，台账 {@code backends.json} 与渲染层
 * {@code localStorage} 里记的仍是那个已经拒连的端口，而重载不会重开隧道。首屏请求于是全打向死地址，
 * 界面上只剩「后端服务不可用」，用户除了手动点一次「切换后端」没有别的出路。</p>
 *
 * <p>这里只补那一件事：当前后端不是本机默认后端、连不上、且台账里这条记录带 SSH 来源时，
 * 按指数退避重开隧道并切到新端口。本机默认后端由首屏门控负责拉起；手填地址与局域网后端没有
 * 隧道可开，重试也换不来可用地址，都不进入重试。</p>
 */

import {onMounted} from 'vue';
import type {RemoteBackendEntry} from '../utils/platform';
import {isDesktopApp, resolveBackendOrigin} from '../utils/apiConfig';
import {
  findCurrentBackend,
  isBackendReady,
  isLocalBackendOrigin,
  listRemoteBackends,
  switchRemoteBackend,
} from '../utils/remoteBackend';
import {
  openRemoteTunnelViaLocalBackend,
  type RemoteTunnelRequest,
  type RemoteTunnelResult,
} from '../utils/remoteTunnel';

/** 一次重载里最多重开多少次隧道。 */
export const TUNNEL_RECOVERY_MAX_ATTEMPTS = 20;
/** 首次退避间隔，此后每次翻倍。 */
export const TUNNEL_RECOVERY_BASE_DELAY_MS = 500;
/** 单次退避上限。 */
export const TUNNEL_RECOVERY_MAX_DELAY_MS = 10_000;

/** 自愈依赖：默认走真实实现，测试注入假实现以观测退避节奏。 */
export interface TunnelRecoveryDeps {
  probeReady: (origin: string) => Promise<boolean>;
  listBackends: () => Promise<RemoteBackendEntry[]>;
  openTunnel: (request: RemoteTunnelRequest) => Promise<RemoteTunnelResult>;
  switchBackend: (baseUrl: string) => Promise<boolean>;
  sleep: (ms: number) => Promise<void>;
}

const DEFAULT_DEPS: TunnelRecoveryDeps = {
  probeReady: isBackendReady,
  listBackends: listRemoteBackends,
  openTunnel: openRemoteTunnelViaLocalBackend,
  switchBackend: switchRemoteBackend,
  sleep: ms => new Promise<void>(resolve => setTimeout(resolve, ms)),
};

/**
 * 第 {@code retry} 次重试前的等待时长：500ms 起逐次翻倍，封顶 10 秒。
 *
 * @param retry 1 起的重试序号；第 1 次尝试立即开隧道，不等待
 */
export function recoveryRetryDelayMs(retry: number): number {
  const doublings = Math.max(0, retry - 1);
  return Math.min(TUNNEL_RECOVERY_BASE_DELAY_MS * 2 ** doublings, TUNNEL_RECOVERY_MAX_DELAY_MS);
}

/**
 * 重载后接回远端隧道：当前后端不可用且带 SSH 来源时，按指数退避重开并切到新端口。
 *
 * @returns 是否已恢复（已切到新隧道，或复探发现原地址重新可用）
 */
export async function recoverRemoteTunnelOnBoot(deps: TunnelRecoveryDeps = DEFAULT_DEPS): Promise<boolean> {
  if (!isDesktopApp()) return false;
  const origin = resolveBackendOrigin();
  if (!origin || isLocalBackendOrigin(origin)) return false;
  if (await deps.probeReady(origin)) return false;

  const entry = findCurrentBackend(await deps.listBackends(), null, origin);
  const target = entry?.sshTarget?.trim();
  if (!entry || !target) return false;

  const request: RemoteTunnelRequest = {
    target,
    configPath: entry.sshConfigPath ?? null,
    profile: entry.sshProfile ?? null,
  };
  for (let attempt = 1; attempt <= TUNNEL_RECOVERY_MAX_ATTEMPTS; attempt += 1) {
    if (attempt > 1) {
      await deps.sleep(recoveryRetryDelayMs(attempt - 1));
      // 探测超时也可能只是慢：原地址若已恢复，就不再摘掉本来还能用的隧道
      if (await deps.probeReady(origin)) return true;
    }
    try {
      const result = await deps.openTunnel(request);
      if (result.failure === null && result.baseUrl) {
        return await deps.switchBackend(result.baseUrl);
      }
    } catch {
      // 本机后端未就绪、开隧道超时等失败都按一次失败计，下一轮退避再试
    }
  }
  return false;
}

/** 页面重载（含切换后端之后的同一次重载）挂载时接上远端隧道自愈。 */
export function useRemoteTunnelRecovery(): void {
  onMounted(() => {
    void recoverRemoteTunnelOnBoot();
  });
}
